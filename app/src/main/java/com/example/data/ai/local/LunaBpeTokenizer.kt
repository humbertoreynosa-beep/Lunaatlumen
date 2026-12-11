package com.example.data.ai.local

import android.content.Context
import org.json.JSONObject
import java.io.InputStream

/**
 * Byte-Pair Encoding (BPE) subword tokenizer for Luna's embedded local language model.
 *
 * Loads vocabulary and ordered BPE merge rules from `assets/luna_lm/tokenizer.json` and performs
 * deterministic subword tokenization/detokenization completely offline on-device.
 */
class LunaBpeTokenizer private constructor(
    val vocab: Map<String, Int>,
    merges: List<Pair<String, String>>,
    val specialTokens: List<String>
) {
    private val idToToken: Array<String>
    private val mergeRanks: Map<Pair<String, String>, Int>
    private val specialTokenSet: Set<Int>

    val vocabSize: Int = vocab.size
    val mergesCount: Int = merges.size

    val padId: Int = vocab["<|pad|>"] ?: 0
    val bosId: Int = vocab["<|bos|>"] ?: 1
    val eosId: Int = vocab["<|eos|>"] ?: 2
    val unkId: Int = vocab["<|unk|>"] ?: 3
    val sysId: Int = vocab["<|sys|>"] ?: bosId
    val userId: Int = vocab["<|user|>"] ?: bosId
    val lunaId: Int = vocab["<|luna|>"] ?: bosId
    val ctxId: Int = vocab["<|ctx|>"] ?: bosId
    val endId: Int = vocab["<|end|>"] ?: eosId

    init {
        val maxId = (vocab.values.maxOrNull() ?: 0).coerceAtLeast(0)
        val arr = Array(maxId + 1) { "" }
        vocab.forEach { (tok, id) ->
            if (id in arr.indices) arr[id] = tok
        }
        idToToken = arr
        mergeRanks = merges.withIndex().associate { (idx, pair) -> pair to idx }
        specialTokenSet = specialTokens.mapNotNull { vocab[it] }.toSet()
    }

    fun encode(
        text: String,
        addBos: Boolean = false,
        addEos: Boolean = false
    ): IntArray {
        if (text.isEmpty() && !addBos && !addEos) return IntArray(0)
        val out = ArrayList<Int>(text.length / 2 + 4)
        if (addBos) out.add(bosId)
        if (text.isNotEmpty()) {
            PRETOKEN_REGEX.findAll(text).forEach { match ->
                val piece = match.value
                val direct = vocab[piece]
                if (direct != null) {
                    out.add(direct)
                } else {
                    encodePieceWithBpe(piece, out)
                }
            }
        }
        if (addEos) out.add(eosId)
        return out.toIntArray()
    }

    private fun encodePieceWithBpe(piece: String, out: MutableList<Int>) {
        if (piece.length == 1) {
            out.add(vocab[piece] ?: unkId)
            return
        }
        var syms = ArrayList<String>(piece.length).apply {
            for (ch in piece) add(ch.toString())
        }
        while (syms.size > 1) {
            var bestRank = Int.MAX_VALUE
            var bestIdx = -1
            for (i in 0 until syms.size - 1) {
                val rank = mergeRanks[syms[i] to syms[i + 1]]
                if (rank != null && rank < bestRank) {
                    bestRank = rank
                    bestIdx = i
                }
            }
            if (bestIdx < 0) break
            val merged = syms[bestIdx] + syms[bestIdx + 1]
            val next = ArrayList<String>(syms.size - 1)
            var i = 0
            while (i < syms.size) {
                if (i == bestIdx) {
                    next.add(merged)
                    i += 2
                } else {
                    next.add(syms[i])
                    i++
                }
            }
            syms = next
        }
        for (sym in syms) {
            out.add(vocab[sym] ?: unkId)
        }
    }

    fun decodeToken(id: Int, skipSpecialTokens: Boolean = true): String {
        if (skipSpecialTokens && id in specialTokenSet) return ""
        return if (id in idToToken.indices) idToToken[id] else ""
    }

    fun decode(ids: IntArray, skipSpecialTokens: Boolean = true): String {
        if (ids.isEmpty()) return ""
        val sb = StringBuilder(ids.size * 4)
        for (id in ids) {
            if (skipSpecialTokens && id in specialTokenSet) continue
            if (id in idToToken.indices) {
                sb.append(idToToken[id])
            }
        }
        return sb.toString()
    }

    fun tokenizePieces(text: String): List<String> {
        val ids = encode(text, addBos = false, addEos = false)
        return ids.map { decodeToken(it, skipSpecialTokens = false) }
    }

    fun countTokens(text: String): Int = encode(text, addBos = false, addEos = false).size

    companion object {
        private val PRETOKEN_REGEX = Regex("""[A-Za-z0-9_']+|[.,!?;:\-()\[\]{}<>=+/*`"' \n\t]|\S""")
        const val ASSET_TOKENIZER_PATH = "luna_lm/tokenizer.json"

        fun fromAssets(context: Context, assetPath: String = ASSET_TOKENIZER_PATH): LunaBpeTokenizer {
            return context.assets.open(assetPath).use { fromStream(it) }
        }

        fun fromStream(input: InputStream): LunaBpeTokenizer {
            val raw = input.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return fromJson(raw)
        }

        fun fromJson(rawJson: String): LunaBpeTokenizer {
            val root = JSONObject(rawJson)
            val vocabObj = root.getJSONObject("vocab")
            val vocab = LinkedHashMap<String, Int>(vocabObj.length())
            val keys = vocabObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                vocab[k] = vocabObj.getInt(k)
            }
            val mergesArr = root.optJSONArray("merges")
            val merges = ArrayList<Pair<String, String>>(mergesArr?.length() ?: 0)
            if (mergesArr != null) {
                for (i in 0 until mergesArr.length()) {
                    val pair = mergesArr.optJSONArray(i) ?: continue
                    if (pair.length() >= 2) {
                        merges.add(pair.getString(0) to pair.getString(1))
                    }
                }
            }
            val specialArr = root.optJSONArray("special_tokens")
            val specials = ArrayList<String>(specialArr?.length() ?: 0)
            if (specialArr != null) {
                for (i in 0 until specialArr.length()) {
                    specials.add(specialArr.getString(i))
                }
            }
            return LunaBpeTokenizer(vocab = vocab, merges = merges, specialTokens = specials)
        }

        /**
         * Lightweight in-memory fallback tokenizer when Android Context/assets are unavailable
         * in isolated pure-JVM unit tests.
         */
        fun fallbackAscii(): LunaBpeTokenizer {
            val specials = listOf("<|pad|>", "<|bos|>", "<|eos|>", "<|unk|>", "<|sys|>", "<|user|>", "<|luna|>", "<|ctx|>", "<|end|>")
            val vocab = LinkedHashMap<String, Int>()
            specials.forEachIndexed { idx, s -> vocab[s] = idx }
            for (c in 32..126) vocab[c.toChar().toString()] = vocab.size
            vocab["\n"] = vocab.size
            vocab["\t"] = vocab.size
            return LunaBpeTokenizer(vocab = vocab, merges = emptyList(), specialTokens = specials)
        }
    }
}
