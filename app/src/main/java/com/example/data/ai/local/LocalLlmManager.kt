package com.example.data.ai.local

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.data.ai.AiAgentPlan
import com.example.data.ai.LunaContextMessage
import com.example.data.ai.LunaCoreIntelligence
import com.example.domain.AutonomousDecision
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.Closeable

private const val TAG = "LocalLlmManager"

enum class AiEngineMode(
    val wire: String,
    val label: String,
    val description: String
) {
    AUTO(
        wire = "auto",
        label = "Auto (Cloud + Local)",
        description = "Uses the cloud model (Gemini, or your own endpoint) when online and fails over to Luna's on-device runtime when offline."
    ),
    LOCAL_LLM(
        wire = "local_llm",
        label = "Local Neural LLM",
        description = "Runs 100% on-device using MediaPipe GenAI or Luna's embedded quantized Transformer & BPE tokenizer."
    ),
    GEMINI_CLOUD(
        wire = "gemini_cloud",
        label = "Gemini Cloud",
        description = "Routes dialogue and structured planning to the cloud model: Gemini by default, or your own OpenAI-compatible endpoint (palette: AI model)."
    )
}

data class LocalInferenceStatus(
    val activeRuntimeLabel: String = "Luna Embedded Neural LM + MediaPipe GenAI",
    val mediaPipeDependency: String = "com.google.mediapipe:tasks-genai:0.10.29",
    val embeddedModelId: String = "luna-embedded-transformer-1.0-q8",
    val architecture: String = "decoder-only-rope-swiglu-transformer",
    val quantization: String = "int8_per_row_symmetric",
    val tokenizerSummary: String = "Luna BPE (1024 tokens)",
    val weightsSummary: String = "weights_q8.bin (INT8 quantized)",
    val knowledgeFramesCount: Int = 0,
    val externalModelLoaded: Boolean = false,
    val externalModelName: String? = null,
    val externalBackend: String = "Standby (tap Import .task/.bin to accelerate)",
    val lastDetectedIntent: String = "ready",
    val lastPromptTokens: Int = 0,
    val lastGeneratedTokens: Int = 0,
    val lastInferenceTimeMs: Long = 0L,
    val lastTokensPerSecond: Float = 0f,
    val longTermMemoryCount: Int = 0,
    val lastCertaintyTier: String = "grounded",
    val lastVerificationSummary: String? = null
)

/**
 * Unified local inference coordinator orchestrating:
 * 1. Tier-1: User-imported `.task`/`.bin` LLMs running on `MediaPipeLlmRuntime` (`tasks-genai`).
 * 2. Tier-2: Always-ready embedded INT8 Transformer + BPE tokenizer (`LunaEmbeddedLmRuntime`)
 *    paired with `LunaLocalConversationalIntelligence` for immediate offline comprehension.
 */
class LocalLlmManager private constructor(
    private val context: Context?,
    private val mediaPipeRuntime: MediaPipeLlmRuntime?,
    private val embeddedRuntimeProvider: () -> LunaEmbeddedLmRuntime
) : Closeable {

    constructor(context: Context) : this(
        context = context.applicationContext,
        mediaPipeRuntime = MediaPipeLlmRuntime(context.applicationContext),
        embeddedRuntimeProvider = { LunaEmbeddedLmRuntime.loadFromAssets(context.applicationContext) }
    )

    private val embeddedRuntime: LunaEmbeddedLmRuntime by lazy {
        runCatching { embeddedRuntimeProvider() }
            .onFailure { Log.w(TAG, "Asset load failed, using embedded unit-test fallback", it) }
            .getOrElse { LunaEmbeddedLmRuntime.fallbackForUnitTests() }
    }

    @Volatile
    private var attachedMemoryStore: com.example.os.LocalMemoryStore? = null

    fun attachMemoryStore(store: com.example.os.LocalMemoryStore) {
        attachedMemoryStore = store
        _status.value = _status.value.copy(longTermMemoryCount = store.count())
    }

    private val conversationalEngine: LunaLocalConversationalIntelligence
        get() = LunaLocalConversationalIntelligence(embeddedRuntime, attachedMemoryStore)

    private val _installedModels = MutableStateFlow<List<InstalledLocalModel>>(emptyList())
    val installedModels: StateFlow<List<InstalledLocalModel>> = _installedModels.asStateFlow()

    private val _status = MutableStateFlow(buildInitialStatus())
    val status: StateFlow<LocalInferenceStatus> = _status.asStateFlow()

    val tokenizer: LunaBpeTokenizer
        get() = embeddedRuntime.tokenizer

    val embeddedModelConfig: EmbeddedModelConfig
        get() = embeddedRuntime.config

    suspend fun warmupAndRefresh() = withContext(Dispatchers.IO) {
        embeddedRuntime.config
        refreshModelsAndStatus()
    }

    fun refreshModelsAndStatus() {
        val models = mediaPipeRuntime?.listInstalledModels().orEmpty()
        _installedModels.value = models
        _status.value = buildSnapshot(
            prev = _status.value,
            models = models
        )
    }

    fun streamLocalDialogue(
        systemPrompt: String,
        userPrompt: String,
        historyContents: List<LunaContextMessage>
    ): Flow<String> = flow {
        val mp = mediaPipeRuntime
        if (mp != null && mp.isReady) {
            val formatted = formatPromptForExternalLlm(systemPrompt, historyContents, userPrompt)
            val promptTokens = mp.estimateTokenCount(formatted) ?: embeddedRuntime.tokenizer.countTokens(formatted)
            val startedMs = System.currentTimeMillis()
            var latest = ""
            mp.streamResponse(formatted).collect { cumulative ->
                if (cumulative.isNotBlank()) {
                    latest = cumulative
                    emit(cumulative)
                }
            }
            if (latest.isNotBlank()) {
                val elapsedMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
                val genTokens = mp.estimateTokenCount(latest) ?: embeddedRuntime.tokenizer.countTokens(latest)
                val tps = genTokens * 1000f / elapsedMs.toFloat()
                _status.value = _status.value.copy(
                    lastDetectedIntent = "mediapipe_genai_llm",
                    lastPromptTokens = promptTokens,
                    lastGeneratedTokens = genTokens,
                    lastInferenceTimeMs = elapsedMs,
                    lastTokensPerSecond = tps
                )
                return@flow
            }
        }

        // Tier-2: Always-ready embedded INT8 quantized Transformer + conversational engine
        val report = conversationalEngine.generateDialogueTurn(
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            historyContents = historyContents
        )
        val tps = report.generatedTokenCount * 1000f / report.inferenceTimeMs.coerceAtLeast(1L).toFloat()
        _status.value = buildSnapshot(_status.value, _installedModels.value).copy(
            lastDetectedIntent = report.detectedIntent,
            lastPromptTokens = report.promptTokenCount,
            lastGeneratedTokens = report.generatedTokenCount,
            lastInferenceTimeMs = report.inferenceTimeMs,
            lastTokensPerSecond = tps,
            longTermMemoryCount = attachedMemoryStore?.count() ?: _status.value.longTermMemoryCount,
            lastCertaintyTier = report.certaintyTier.label,
            lastVerificationSummary = report.verificationSummary
        )

        val chunks = report.reply.split(Regex("(?<=\\s)"))
        val acc = StringBuilder()
        var step = 0
        for (tok in chunks) {
            acc.append(tok)
            step++
            if (step % 3 == 0 || tok.endsWith("\n")) {
                emit(acc.toString())
                delay(6L)
            }
        }
        val finalReply = acc.toString().trim()
        if (finalReply.isNotEmpty()) {
            emit(finalReply)
        }
    }.catch { err ->
        Log.w(TAG, "MediaPipe generation failed; falling back to embedded neural LM", err)
        val report = conversationalEngine.generateDialogueTurn(
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            historyContents = historyContents
        )
        emit(report.reply)
    }.flowOn(Dispatchers.Default)

    fun planAgentCommandLocally(
        screenContext: String,
        userCommand: String
    ): AiAgentPlan = LunaCoreIntelligence.planCommand(
        screenContext = screenContext,
        userCommand = userCommand
    )

    fun replanAfterFailureLocally(
        originalIntent: String,
        failedStepSummary: String,
        failureReason: String,
        remainingStepsSummary: String,
        customInstruction: String = ""
    ): AiAgentPlan = LunaCoreIntelligence.replanAfterFailure(
        originalIntent = originalIntent,
        failedStepSummary = failedStepSummary,
        failureReason = failureReason,
        remainingStepsSummary = remainingStepsSummary,
        customInstruction = customInstruction
    )

    fun runAutonomousStepLocally(
        screenContext: String,
        observationSummary: String
    ): AutonomousDecision {
        val plan = planAgentCommandLocally(screenContext, observationSummary)
        return AutonomousDecision(
            goalSatisfied = plan.operations.isEmpty(),
            reasoning = plan.reply,
            nextSummary = plan.summary,
            operations = plan.operations
        )
    }

    suspend fun importModelFromUri(uri: Uri, preferredName: String? = null): InstalledLocalModel {
        val mp = mediaPipeRuntime ?: throw IllegalStateException("Android Context required to import external models.")
        val imported = mp.importModelFromUri(uri, preferredName)
        refreshModelsAndStatus()
        return imported
    }

    suspend fun loadExternalModel(modelPath: String): Result<String> {
        val mp = mediaPipeRuntime ?: return Result.failure(IllegalStateException("Android Context required."))
        val res = mp.loadModel(modelPath)
        refreshModelsAndStatus()
        return res
    }

    suspend fun unloadExternalModel() {
        mediaPipeRuntime?.unloadModel()
        refreshModelsAndStatus()
    }

    suspend fun deleteModel(modelPath: String): Boolean {
        val deleted = mediaPipeRuntime?.deleteModel(modelPath) ?: false
        refreshModelsAndStatus()
        return deleted
    }

    private fun formatPromptForExternalLlm(
        systemPrompt: String,
        historyContents: List<LunaContextMessage>,
        userPrompt: String
    ): String = buildString {
        if (systemPrompt.isNotBlank()) {
            appendLine("<start_of_turn>system")
            appendLine(systemPrompt.trim().take(1600))
            appendLine("<end_of_turn>")
        }
        val recent = historyContents.dropLast(1).takeLast(8)
        for (msg in recent) {
            val role = if (msg.role == "user") "user" else "model"
            val text = msg.parts.joinToString(" ") { it.text }.trim()
            if (text.isNotEmpty()) {
                appendLine("<start_of_turn>$role")
                appendLine(text.take(800))
                appendLine("<end_of_turn>")
            }
        }
        appendLine("<start_of_turn>user")
        appendLine(userPrompt.trim())
        appendLine("<end_of_turn>")
        append("<start_of_turn>model")
    }

    private fun buildInitialStatus(): LocalInferenceStatus = LocalInferenceStatus(
        activeRuntimeLabel = "Luna Embedded Neural LM + MediaPipe GenAI",
        mediaPipeDependency = "com.google.mediapipe:tasks-genai:0.10.29",
        embeddedModelId = "luna-embedded-transformer-1.0-q8",
        architecture = "decoder-only-rope-swiglu-transformer",
        quantization = "int8_per_row_symmetric",
        tokenizerSummary = "Luna BPE subword tokenizer",
        weightsSummary = "assets/luna_lm/weights_q8.bin",
        knowledgeFramesCount = 23
    )

    private fun buildSnapshot(
        prev: LocalInferenceStatus,
        models: List<InstalledLocalModel>
    ): LocalInferenceStatus {
        val cfg = embeddedRuntime.config
        val tok = embeddedRuntime.tokenizer
        val kbCount = embeddedRuntime.knowledgeFrames.size
        val loadedPath = mediaPipeRuntime?.loadedModelPath
        val loadedModel = models.firstOrNull { it.filePath == loadedPath }
        val isExternalLoaded = mediaPipeRuntime?.isReady == true && loadedModel != null
        val kbStr = if (cfg.weightsBytes > 0L) "${cfg.weightsBytes / 1024} KB INT8" else "in-memory test weights"
        return prev.copy(
            activeRuntimeLabel = if (isExternalLoaded) {
                "MediaPipe GenAI (${loadedModel?.displayName})"
            } else {
                "Luna Embedded Neural LM (${cfg.nLayers}L RoPE/SwiGLU INT8)"
            },
            embeddedModelId = cfg.modelId,
            architecture = cfg.architecture,
            quantization = cfg.quantization,
            tokenizerSummary = "Luna BPE (${tok.vocabSize} tokens, ${tok.mergesCount} merges)",
            weightsSummary = "weights_q8.bin ($kbStr, ${cfg.nLayers}x${cfg.dModel}d)",
            knowledgeFramesCount = kbCount,
            externalModelLoaded = isExternalLoaded,
            externalModelName = loadedModel?.displayName,
            externalBackend = mediaPipeRuntime?.activeBackendName ?: "Embedded Neural LM Only",
            longTermMemoryCount = attachedMemoryStore?.count() ?: prev.longTermMemoryCount
        )
    }

    override fun close() {
        runCatching { mediaPipeRuntime?.close() }
    }

    companion object {
        fun forUnitTests(
            runtime: LunaEmbeddedLmRuntime = LunaEmbeddedLmRuntime.fallbackForUnitTests()
        ): LocalLlmManager = LocalLlmManager(
            context = null,
            mediaPipeRuntime = null,
            embeddedRuntimeProvider = { runtime }
        )
    }
}
