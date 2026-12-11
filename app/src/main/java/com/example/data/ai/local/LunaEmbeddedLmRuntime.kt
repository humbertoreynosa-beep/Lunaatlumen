package com.example.data.ai.local

import android.content.Context
import org.json.JSONObject
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

data class EmbeddedModelConfig(
    val modelId: String,
    val architecture: String,
    val quantization: String,
    val vocabSize: Int,
    val dModel: Int,
    val nLayers: Int,
    val nHeads: Int,
    val headDim: Int,
    val dFf: Int,
    val maxSeqLen: Int,
    val weightsBytes: Long,
    val weightsSha256: String,
    val intentLabels: List<String>
)

data class KnowledgeFrame(
    val id: String,
    val domain: String,
    val title: String,
    val keywords: List<String>,
    val summary: String,
    val points: List<String>
)

data class KnowledgeMatch(
    val frame: KnowledgeFrame,
    val neuralCosine: Float,
    val hybridScore: Float
)

data class EmbeddedForwardResult(
    val pooledEmbedding: FloatArray,
    val lastHiddenState: FloatArray,
    val intentScores: Map<String, Float>,
    val topIntent: String,
    val topIntentConfidence: Float,
    val nextTokenLogits: FloatArray,
    val promptTokenCount: Int,
    val inferenceTimeMs: Long
)

data class QuantizedTensor(
    val name: String,
    val dtype: Int, // 1 = INT8_PER_ROW, 2 = FP32
    val rows: Int,
    val cols: Int,
    val scales: FloatArray?,
    val int8Data: ByteArray?,
    val weights: FloatArray
)

private class TransformerLayerWeights(
    val attnNorm: FloatArray,
    val wq: QuantizedTensor,
    val wk: QuantizedTensor,
    val wv: QuantizedTensor,
    val wo: QuantizedTensor,
    val ffnNorm: FloatArray,
    val wGate: QuantizedTensor,
    val wUp: QuantizedTensor,
    val wDown: QuantizedTensor
)

/**
 * Self-contained quantized INT8 neural Transformer inference runtime for Luna's embedded language model.
 *
 * Loads `assets/luna_lm/model_config.json`, `tokenizer.json`, `weights_q8.bin` (LULM v1 INT8 per-row
 * quantized weights), `knowledge_frames.json`, and `knowledge_vectors_q8.bin` completely offline.
 *
 * Executes:
 * - BPE subword tokenization
 * - Token embedding lookup
 * - Pre-norm RMSNorm + Multi-Head Causal Self-Attention with Rotary Positional Embeddings (RoPE) & KV Cache
 * - SwiGLU feed-forward network (`silu(x @ W_gate) * (x @ W_up) @ W_down`)
 * - Neural Intent classification head & LM vocabulary logit projection
 * - Temperature / Top-K / Top-P / Repetition-Penalty autoregressive token sampling
 */
class LunaEmbeddedLmRuntime private constructor(
    val config: EmbeddedModelConfig,
    val tokenizer: LunaBpeTokenizer,
    private val tensors: Map<String, QuantizedTensor>,
    val knowledgeFrames: List<KnowledgeFrame>,
    private val knowledgeVectors: FloatArray, // [frames.size * dModel], unit-normalized
    val knowledgeVectorRows: Int
) {
    private val tokEmb: QuantizedTensor = tensors.getValue("tok_emb")
    private val finalNorm: FloatArray = tensors.getValue("final_norm").weights
    private val intentHead: QuantizedTensor = tensors.getValue("intent_head")
    private val lmHead: QuantizedTensor = tensors.getValue("lm_head")

    private val layers: List<TransformerLayerWeights> = (0 until config.nLayers).map { idx ->
        TransformerLayerWeights(
            attnNorm = tensors.getValue("layers.$idx.attn_norm").weights,
            wq = tensors.getValue("layers.$idx.wq"),
            wk = tensors.getValue("layers.$idx.wk"),
            wv = tensors.getValue("layers.$idx.wv"),
            wo = tensors.getValue("layers.$idx.wo"),
            ffnNorm = tensors.getValue("layers.$idx.ffn_norm").weights,
            wGate = tensors.getValue("layers.$idx.w_gate"),
            wUp = tensors.getValue("layers.$idx.w_up"),
            wDown = tensors.getValue("layers.$idx.w_down")
        )
    }

    inner class KvCache(maxLen: Int = config.maxSeqLen) {
        val capacity: Int = maxLen
        val kCaches: Array<FloatArray> = Array(config.nLayers) { FloatArray(capacity * config.dModel) }
        val vCaches: Array<FloatArray> = Array(config.nLayers) { FloatArray(capacity * config.dModel) }
        var length: Int = 0
    }

    fun encodeAndInspect(text: String): EmbeddedForwardResult {
        val ids = tokenizer.encode(text, addBos = true, addEos = false)
        return forwardSequence(ids)
    }

    fun forwardSequence(tokenIds: IntArray): EmbeddedForwardResult {
        val startNs = System.nanoTime()
        val effectiveIds = if (tokenIds.isEmpty()) {
            intArrayOf(tokenizer.bosId)
        } else if (tokenIds.size > config.maxSeqLen) {
            tokenIds.copyOfRange(tokenIds.size - config.maxSeqLen, tokenIds.size)
        } else {
            tokenIds
        }

        val dModel = config.dModel
        val cache = KvCache(maxLen = effectiveIds.size.coerceAtLeast(16))
        val states = Array(effectiveIds.size) { FloatArray(dModel) }

        for (pos in effectiveIds.indices) {
            states[pos] = stepForward(effectiveIds[pos], pos, cache)
        }

        val pooled = poolStates(states, dModel)
        val lastHidden = states.last()

        val intentLogits = matVec(intentHead, pooled)
        val intentProbs = softmax(intentLogits)
        val intentMap = LinkedHashMap<String, Float>(config.intentLabels.size)
        var bestIdx = 0
        var bestProb = -1f
        config.intentLabels.forEachIndexed { idx, lbl ->
            val p = intentProbs.getOrElse(idx) { 0f }
            intentMap[lbl] = p
            if (p > bestProb) {
                bestProb = p
                bestIdx = idx
            }
        }
        val topIntent = config.intentLabels.getOrElse(bestIdx) { "casual_chat" }
        val nextTokenLogits = matVec(lmHead, lastHidden)
        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)

        return EmbeddedForwardResult(
            pooledEmbedding = pooled,
            lastHiddenState = lastHidden,
            intentScores = intentMap,
            topIntent = topIntent,
            topIntentConfidence = bestProb.coerceIn(0f, 1f),
            nextTokenLogits = nextTokenLogits,
            promptTokenCount = effectiveIds.size,
            inferenceTimeMs = elapsedMs
        )
    }

    /**
     * Executes a single incremental Transformer decode step using the KV-Cache and returns the
     * final normalized hidden state for `tokenId` at `pos`.
     */
    fun stepForward(tokenId: Int, pos: Int, cache: KvCache): FloatArray {
        val dModel = config.dModel
        val safeId = tokenId.coerceIn(0, tokEmb.rows - 1)
        val x = FloatArray(dModel)
        val embOffset = safeId * dModel
        System.arraycopy(tokEmb.weights, embOffset, x, 0, dModel)

        val cachePos = pos.coerceIn(0, cache.capacity - 1)
        val headDim = config.headDim
        val nHeads = config.nHeads
        val scale = 1f / sqrt(headDim.toFloat())
        val attnOut = FloatArray(dModel)
        val normed = FloatArray(dModel)

        for (layerIdx in layers.indices) {
            val layer = layers[layerIdx]
            rmsNormInto(x, layer.attnNorm, normed)

            val q = matVec(layer.wq, normed)
            val k = matVec(layer.wk, normed)
            val v = matVec(layer.wv, normed)
            applyRopeInPlace(q, cachePos, nHeads, headDim)
            applyRopeInPlace(k, cachePos, nHeads, headDim)

            val kCache = cache.kCaches[layerIdx]
            val vCache = cache.vCaches[layerIdx]
            System.arraycopy(k, 0, kCache, cachePos * dModel, dModel)
            System.arraycopy(v, 0, vCache, cachePos * dModel, dModel)

            attnOut.fill(0f)
            val attendLen = cachePos + 1
            val scores = FloatArray(attendLen)
            for (h in 0 until nHeads) {
                val headOff = h * headDim
                for (j in 0 until attendLen) {
                    var s = 0f
                    val kOff = j * dModel + headOff
                    for (d in 0 until headDim) {
                        s += q[headOff + d] * kCache[kOff + d]
                    }
                    scores[j] = s * scale
                }
                softmaxInPlace(scores)
                for (j in 0 until attendLen) {
                    val p = scores[j]
                    if (p <= 1e-6f) continue
                    val vOff = j * dModel + headOff
                    for (d in 0 until headDim) {
                        attnOut[headOff + d] += p * vCache[vOff + d]
                    }
                }
            }
            val projected = matVec(layer.wo, attnOut)
            for (d in 0 until dModel) x[d] += projected[d]

            // SwiGLU FFN
            rmsNormInto(x, layer.ffnNorm, normed)
            val gate = matVec(layer.wGate, normed)
            val up = matVec(layer.wUp, normed)
            val activated = FloatArray(gate.size)
            for (i in gate.indices) {
                val g = gate[i].coerceIn(-16f, 16f)
                val sig = 1f / (1f + exp(-g))
                activated[i] = (g * sig) * up[i]
            }
            val down = matVec(layer.wDown, activated)
            for (d in 0 until dModel) x[d] += down[d]
        }

        cache.length = maxOf(cache.length, cachePos + 1)
        val out = FloatArray(dModel)
        rmsNormInto(x, finalNorm, out)
        return out
    }

    /**
     * Autoregressive KV-cached token decoding using temperature, repetition penalty, top-k, and top-p.
     */
    fun generateAutoregressiveTokens(
        promptTokens: IntArray,
        maxNewTokens: Int = 24,
        temperature: Float = 0.7f,
        topK: Int = 24,
        topP: Float = 0.9f,
        repetitionPenalty: Float = 1.18f,
        seed: Int = 1337
    ): IntArray {
        val promptSlice = if (promptTokens.size > config.maxSeqLen - maxNewTokens) {
            promptTokens.copyOfRange(
                (promptTokens.size - (config.maxSeqLen - maxNewTokens)).coerceAtLeast(0),
                promptTokens.size
            )
        } else {
            promptTokens
        }
        val cache = KvCache(maxLen = (promptSlice.size + maxNewTokens + 4).coerceAtMost(config.maxSeqLen))
        var lastHidden = FloatArray(config.dModel)
        for (i in promptSlice.indices) {
            lastHidden = stepForward(promptSlice[i], i, cache)
        }

        val rng = Random(seed)
        val seen = promptSlice.toMutableList()
        val generated = ArrayList<Int>(maxNewTokens)
        var pos = promptSlice.size

        for (step in 0 until maxNewTokens) {
            if (pos >= cache.capacity) break
            val logits = matVec(lmHead, lastHidden)
            val nextId = sampleNextToken(
                logits = logits,
                recentIds = seen,
                temperature = temperature,
                topK = topK,
                topP = topP,
                repetitionPenalty = repetitionPenalty,
                rng = rng
            )
            if (nextId == tokenizer.eosId || nextId == tokenizer.endId || nextId == tokenizer.padId) {
                break
            }
            generated.add(nextId)
            seen.add(nextId)
            lastHidden = stepForward(nextId, pos, cache)
            pos++
        }
        return generated.toIntArray()
    }

    fun sampleNextToken(
        logits: FloatArray,
        recentIds: List<Int>,
        temperature: Float = 0.7f,
        topK: Int = 24,
        topP: Float = 0.9f,
        repetitionPenalty: Float = 1.18f,
        rng: Random = Random.Default
    ): Int {
        val adj = logits.copyOf()
        // Suppress control tokens except eos/end
        for (i in 0 until min(9, adj.size)) {
            if (i != tokenizer.eosId) adj[i] = -1e9f
        }
        for (id in recentIds.takeLast(32)) {
            if (id in adj.indices) {
                adj[id] = if (adj[id] > 0f) adj[id] / repetitionPenalty else adj[id] * repetitionPenalty
            }
        }
        if (temperature <= 0.05f) {
            var best = 0
            for (i in 1 until adj.size) if (adj[i] > adj[best]) best = i
            return best
        }
        val invTemp = 1f / temperature
        for (i in adj.indices) adj[i] *= invTemp

        // Top-K filter
        val k = topK.coerceIn(1, adj.size)
        val indexed = adj.indices.sortedByDescending { adj[it] }.take(k)
        val subLogits = FloatArray(indexed.size) { adj[indexed[it]] }
        val probs = softmax(subLogits)

        // Nucleus Top-P filter
        var cum = 0f
        var cutoff = probs.size
        for (i in probs.indices) {
            cum += probs[i]
            if (cum >= topP) {
                cutoff = i + 1
                break
            }
        }
        var total = 0f
        for (i in 0 until cutoff) total += probs[i]
        var r = rng.nextFloat() * total
        for (i in 0 until cutoff) {
            r -= probs[i]
            if (r <= 0f) return indexed[i]
        }
        return indexed.first()
    }

    fun retrieveKnowledge(
        queryEmbedding: FloatArray,
        queryText: String,
        topK: Int = 3
    ): List<KnowledgeMatch> {
        if (knowledgeFrames.isEmpty() || knowledgeVectorRows <= 0) return emptyList()
        val dModel = config.dModel
        val queryWords = WORD_REGEX.findAll(queryText.lowercase())
            .map { it.value }
            .filter { it.length >= 3 }
            .toSet()

        val scored = ArrayList<KnowledgeMatch>(knowledgeFrames.size)
        val rows = min(knowledgeFrames.size, knowledgeVectorRows)
        for (i in 0 until rows) {
            val frame = knowledgeFrames[i]
            val offset = i * dModel
            var cosSim = 0f
            for (d in 0 until dModel) {
                cosSim += queryEmbedding[d] * knowledgeVectors[offset + d]
            }
            var kwHits = 0
            for (kw in frame.keywords) {
                val kl = kw.lowercase()
                if (kl in queryText.lowercase() || kl in queryWords) {
                    kwHits++
                }
            }
            val titleHit = frame.title.lowercase().split(" ").count { it.length >= 4 && it in queryWords }
            val kwBoost = (kwHits * 0.16f + titleHit * 0.08f).coerceAtMost(0.65f)
            scored.add(
                KnowledgeMatch(
                    frame = frame,
                    neuralCosine = cosSim,
                    hybridScore = cosSim * 0.65f + kwBoost
                )
            )
        }
        return scored.sortedByDescending { it.hybridScore }.take(topK)
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        val n = min(a.size, b.size)
        var dot = 0f
        var na = 0f
        var nb = 0f
        for (i in 0 until n) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        val denom = sqrt(na) * sqrt(nb)
        return if (denom > 1e-8f) dot / denom else 0f
    }

    private fun matVec(tensor: QuantizedTensor, x: FloatArray): FloatArray {
        val rows = tensor.rows
        val cols = tensor.cols
        val w = tensor.weights
        val out = FloatArray(rows)
        val limit = min(cols, x.size)
        for (r in 0 until rows) {
            var sum = 0f
            val base = r * cols
            for (c in 0 until limit) {
                sum += w[base + c] * x[c]
            }
            out[r] = sum
        }
        return out
    }

    private fun rmsNormInto(x: FloatArray, weight: FloatArray, out: FloatArray) {
        var sq = 0f
        for (i in x.indices) sq += x[i] * x[i]
        val inv = 1f / sqrt(sq / x.size.coerceAtLeast(1) + 1e-6f)
        for (i in x.indices) {
            val w = if (i < weight.size) weight[i] else 1f
            out[i] = x[i] * inv * w
        }
    }

    private fun applyRopeInPlace(vec: FloatArray, pos: Int, nHeads: Int, headDim: Int) {
        for (h in 0 until nHeads) {
            val base = h * headDim
            var i = 0
            while (i + 1 < headDim) {
                val freq = 1.0 / Math.pow(10000.0, i.toDouble() / headDim.toDouble())
                val theta = pos * freq
                val c = cos(theta).toFloat()
                val s = sin(theta).toFloat()
                val x0 = vec[base + i]
                val x1 = vec[base + i + 1]
                vec[base + i] = x0 * c - x1 * s
                vec[base + i + 1] = x0 * s + x1 * c
                i += 2
            }
        }
    }

    private fun poolStates(states: Array<FloatArray>, dModel: Int): FloatArray {
        if (states.isEmpty()) return FloatArray(dModel)
        val acc = FloatArray(dModel)
        var wSum = 0f
        val denom = (states.size - 1).coerceAtLeast(1).toFloat()
        for (i in states.indices) {
            val w = 1f + i / denom
            wSum += w
            val st = states[i]
            for (d in 0 until dModel) acc[d] += w * st[d]
        }
        var sq = 0f
        for (d in 0 until dModel) {
            acc[d] /= wSum
            sq += acc[d] * acc[d]
        }
        val inv = 1f / sqrt(sq + 1e-8f)
        for (d in 0 until dModel) acc[d] *= inv
        return acc
    }

    private fun softmax(logits: FloatArray): FloatArray {
        val out = logits.copyOf()
        softmaxInPlace(out)
        return out
    }

    private fun softmaxInPlace(logits: FloatArray) {
        if (logits.isEmpty()) return
        var maxVal = logits[0]
        for (i in 1 until logits.size) if (logits[i] > maxVal) maxVal = logits[i]
        var sum = 0f
        for (i in logits.indices) {
            val e = exp((logits[i] - maxVal).coerceIn(-30f, 30f))
            logits[i] = e
            sum += e
        }
        val inv = 1f / (sum + 1e-12f)
        for (i in logits.indices) logits[i] *= inv
    }

    companion object {
        private val WORD_REGEX = Regex("[a-z0-9_]{3,}")
        const val ASSET_DIR = "luna_lm"

        fun loadFromAssets(context: Context): LunaEmbeddedLmRuntime {
            val configText = context.assets.open("$ASSET_DIR/model_config.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val tokenizer = LunaBpeTokenizer.fromAssets(context, "$ASSET_DIR/tokenizer.json")
            val weightsBytes = context.assets.open("$ASSET_DIR/weights_q8.bin").use { it.readBytes() }
            val framesText = context.assets.open("$ASSET_DIR/knowledge_frames.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val kvBytes = context.assets.open("$ASSET_DIR/knowledge_vectors_q8.bin").use { it.readBytes() }
            return buildFromRaw(configText, tokenizer, weightsBytes, framesText, kvBytes)
        }

        fun buildFromRaw(
            configJson: String,
            tokenizer: LunaBpeTokenizer,
            weightsBytes: ByteArray,
            framesJson: String,
            kvBytes: ByteArray
        ): LunaEmbeddedLmRuntime {
            val cfgObj = JSONObject(configJson)
            val intentArr = cfgObj.optJSONArray("intent_labels")
            val intents = ArrayList<String>(intentArr?.length() ?: 0)
            if (intentArr != null) {
                for (i in 0 until intentArr.length()) intents.add(intentArr.getString(i))
            }
            val config = EmbeddedModelConfig(
                modelId = cfgObj.getString("model_id"),
                architecture = cfgObj.getString("architecture"),
                quantization = cfgObj.getString("quantization"),
                vocabSize = cfgObj.getInt("vocab_size"),
                dModel = cfgObj.getInt("d_model"),
                nLayers = cfgObj.getInt("n_layers"),
                nHeads = cfgObj.getInt("n_heads"),
                headDim = cfgObj.getInt("head_dim"),
                dFf = cfgObj.getInt("d_ff"),
                maxSeqLen = cfgObj.getInt("max_seq_len"),
                weightsBytes = weightsBytes.size.toLong(),
                weightsSha256 = cfgObj.optString("weights_sha256", ""),
                intentLabels = intents
            )

            val tensors = parseLulmBinary(weightsBytes)
            val kvTensors = parseLulmBinary(kvBytes)
            val kvTensor = kvTensors["knowledge_emb"]

            val framesRoot = JSONObject(framesJson)
            val fArr = framesRoot.getJSONArray("frames")
            val frames = ArrayList<KnowledgeFrame>(fArr.length())
            for (i in 0 until fArr.length()) {
                val fo = fArr.getJSONObject(i)
                val kwArr = fo.getJSONArray("keywords")
                val kws = List(kwArr.length()) { kwArr.getString(it) }
                val ptArr = fo.getJSONArray("points")
                val pts = List(ptArr.length()) { ptArr.getString(it) }
                frames.add(
                    KnowledgeFrame(
                        id = fo.getString("id"),
                        domain = fo.getString("domain"),
                        title = fo.getString("title"),
                        keywords = kws,
                        summary = fo.getString("summary"),
                        points = pts
                    )
                )
            }

            return LunaEmbeddedLmRuntime(
                config = config,
                tokenizer = tokenizer,
                tensors = tensors,
                knowledgeFrames = frames,
                knowledgeVectors = kvTensor?.weights ?: FloatArray(0),
                knowledgeVectorRows = kvTensor?.rows ?: 0
            )
        }

        fun parseLulmBinary(bytes: ByteArray): Map<String, QuantizedTensor> {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(4)
            buf.get(magic)
            require(magic.contentEquals(byteArrayOf('L'.code.toByte(), 'U'.code.toByte(), 'L'.code.toByte(), 'M'.code.toByte()))) {
                "Invalid LULM binary magic header"
            }
            val version = buf.int
            require(version == 1) { "Unsupported LULM binary version: $version" }
            val tensorCount = buf.int
            val out = LinkedHashMap<String, QuantizedTensor>(tensorCount)
            for (t in 0 until tensorCount) {
                val nameLen = buf.short.toInt() and 0xFFFF
                val dtype = buf.get().toInt() and 0xFF
                val nameBytes = ByteArray(nameLen)
                buf.get(nameBytes)
                val name = String(nameBytes, Charsets.UTF_8)
                val rows = buf.int
                val cols = buf.int
                if (dtype == 1) {
                    val scales = FloatArray(rows)
                    for (r in 0 until rows) scales[r] = buf.float
                    val qBytes = ByteArray(rows * cols)
                    buf.get(qBytes)
                    val dequant = FloatArray(rows * cols)
                    var pos = 0
                    for (r in 0 until rows) {
                        val s = scales[r]
                        for (c in 0 until cols) {
                            dequant[pos] = qBytes[pos].toInt() * s
                            pos++
                        }
                    }
                    out[name] = QuantizedTensor(
                        name = name,
                        dtype = dtype,
                        rows = rows,
                        cols = cols,
                        scales = scales,
                        int8Data = qBytes,
                        weights = dequant
                    )
                } else if (dtype == 2) {
                    val fp = FloatArray(rows * cols)
                    for (i in fp.indices) fp[i] = buf.float
                    out[name] = QuantizedTensor(
                        name = name,
                        dtype = dtype,
                        rows = rows,
                        cols = cols,
                        scales = null,
                        int8Data = null,
                        weights = fp
                    )
                } else {
                    throw IllegalArgumentException("Unknown tensor dtype $dtype for $name")
                }
            }
            return out
        }

        /**
         * Creates a compact in-memory embedded runtime for pure-JVM tests without Android assets.
         */
        fun fallbackForUnitTests(): LunaEmbeddedLmRuntime {
            val tok = LunaBpeTokenizer.fallbackAscii()
            val dModel = 32
            val nLayers = 1
            val nHeads = 2
            val dFf = 64
            val vSize = tok.vocabSize
            val intents = listOf(
                "casual_chat", "explanation_concept", "code_help", "debugging",
                "math_formula", "brainstorm_creative", "writing_editing", "planning_productivity",
                "memory_recall", "workspace_inspect", "device_action", "system_security"
            )
            fun eye(rows: Int, cols: Int): QuantizedTensor {
                val w = FloatArray(rows * cols)
                for (r in 0 until min(rows, cols)) w[r * cols + r] = 0.5f
                return QuantizedTensor("test", 2, rows, cols, null, null, w)
            }
            val normW = FloatArray(dModel) { 1f }
            val tensors = linkedMapOf(
                "tok_emb" to QuantizedTensor("tok_emb", 2, vSize, dModel, null, null, FloatArray(vSize * dModel) { idx -> ((idx % 17) - 8) * 0.04f }),
                "final_norm" to QuantizedTensor("final_norm", 2, 1, dModel, null, null, normW),
                "intent_head" to eye(intents.size, dModel),
                "lm_head" to eye(vSize, dModel),
                "layers.0.attn_norm" to QuantizedTensor("layers.0.attn_norm", 2, 1, dModel, null, null, normW),
                "layers.0.wq" to eye(dModel, dModel),
                "layers.0.wk" to eye(dModel, dModel),
                "layers.0.wv" to eye(dModel, dModel),
                "layers.0.wo" to eye(dModel, dModel),
                "layers.0.ffn_norm" to QuantizedTensor("layers.0.ffn_norm", 2, 1, dModel, null, null, normW),
                "layers.0.w_gate" to eye(dFf, dModel),
                "layers.0.w_up" to eye(dFf, dModel),
                "layers.0.w_down" to eye(dModel, dFf)
            )
            val cfg = EmbeddedModelConfig(
                modelId = "luna-embedded-test-q8",
                architecture = "decoder-only-rope-swiglu-transformer",
                quantization = "int8_per_row_symmetric",
                vocabSize = vSize,
                dModel = dModel,
                nLayers = nLayers,
                nHeads = nHeads,
                headDim = dModel / nHeads,
                dFf = dFf,
                maxSeqLen = 256,
                weightsBytes = 0L,
                weightsSha256 = "",
                intentLabels = intents
            )
            return LunaEmbeddedLmRuntime(
                config = cfg,
                tokenizer = tok,
                tensors = tensors,
                knowledgeFrames = emptyList(),
                knowledgeVectors = FloatArray(0),
                knowledgeVectorRows = 0
            )
        }
    }
}
