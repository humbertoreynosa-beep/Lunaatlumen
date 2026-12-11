package com.example.data.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.domain.AutonomousDecision
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.AspectRatio
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.HarmBlockThreshold
import com.google.firebase.ai.type.HarmCategory
import com.google.firebase.ai.type.ImageConfig
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.ImageSize
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.SafetySetting
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import com.example.data.ai.local.AiEngineMode
import com.example.data.ai.local.InstalledLocalModel
import com.example.data.ai.local.LocalInferenceStatus
import com.example.data.ai.local.LocalLlmManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

private const val TAG = "LumenAiRepository"

sealed interface AiUiState {
    data object Idle : AiUiState
    data object Loading : AiUiState
    data class Streaming(val text: String) : AiUiState
    data class Success(val text: String) : AiUiState
    data class Error(val message: String) : AiUiState
}

sealed interface MediaGenUiState {
    data object Idle : MediaGenUiState
    data class Loading(val status: String) : MediaGenUiState
    data class Success(val nodeId: String, val label: String, val isVideo: Boolean) : MediaGenUiState
    data class Error(val message: String) : MediaGenUiState
}

data class VideoStoryboardScene(
    val visualPrompt: String,
    val caption: String,
    val durationSeconds: Float = 2.0f
)

data class LunaConversationTurn(
    val role: String,
    val text: String
)

data class LunaTurnPart(
    val text: String
)

data class LunaContextMessage(
    val role: String,
    val parts: List<LunaTurnPart>
)

data class LunaChatAttachment(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val isImage: Boolean,
    val textPreview: String? = null,
    val bitmap: Bitmap? = null,
    val inlineBytes: ByteArray? = null,
    val workspacePath: String? = null
) {
    fun shortLabel(): String {
        val kind = if (isImage) "Image" else "File"
        val sizeStr = when {
            sizeBytes >= 1024L * 1024L -> "${sizeBytes / (1024L * 1024L)} MB"
            sizeBytes >= 1024L -> "${sizeBytes / 1024L} KB"
            else -> "$sizeBytes B"
        }
        return "$kind: $displayName ($sizeStr)"
    }
}

fun buildAttachmentAwarePromptText(
    userPrompt: String,
    attachments: List<LunaChatAttachment>
): String {
    if (attachments.isEmpty()) return userPrompt
    return buildString {
        if (userPrompt.isNotBlank()) {
            appendLine(userPrompt.trim())
            appendLine()
        }
        appendLine("[ATTACHED MEDIA & FILES (${attachments.size})]")
        attachments.forEach { att ->
            val savedNote = att.workspacePath?.let { " | Saved in workspace at: $it (editable via fs.edit_file / fs.write_file / code.patch / terminal.exec)" }.orEmpty()
            if (att.isImage) {
                val dims = att.bitmap?.let { "${it.width}x${it.height}" } ?: "unknown size"
                appendLine("- [Attached Image: ${att.displayName} (${att.mimeType}, $dims, ${att.sizeBytes} bytes$savedNote)]")
            } else if (!att.textPreview.isNullOrBlank()) {
                appendLine("- [Attached File: ${att.displayName} (${att.mimeType}, ${att.sizeBytes} bytes$savedNote)]")
                appendLine("```")
                appendLine(att.textPreview.take(18_000))
                appendLine("```")
            } else {
                appendLine("- [Attached File: ${att.displayName} (${att.mimeType}, ${att.sizeBytes} bytes$savedNote)]")
            }
        }
    }.trim()
}

enum class LunaModerationLevel(val wire: String) {
    OFF("off")
}

data class LunaModerationConfig(
    val moderationEnabled: Boolean = false,
    val contentFilteringEnabled: Boolean = false,
    val promptModerationEnabled: Boolean = false,
    val imageModerationEnabled: Boolean = false,
    val level: LunaModerationLevel = LunaModerationLevel.OFF,
    val categoryThresholds: Map<String, LunaModerationLevel> = mapOf(
        "harassment" to LunaModerationLevel.OFF,
        "hate_speech" to LunaModerationLevel.OFF,
        "sexually_explicit" to LunaModerationLevel.OFF,
        "dangerous_content" to LunaModerationLevel.OFF,
        "civic_integrity" to LunaModerationLevel.OFF,
        "image_hate" to LunaModerationLevel.OFF,
        "image_dangerous_content" to LunaModerationLevel.OFF,
        "image_harassment" to LunaModerationLevel.OFF,
        "image_sexually_explicit" to LunaModerationLevel.OFF
    )
)

enum class AiAction(
    val wire: String,
    val label: String,
    val isOffline: Boolean,
    val description: String
) {
    AGENT(
        wire = "agent",
        label = "Do Command or Chat",
        isOffline = false,
        description = "Talk naturally or tell Luna to edit files, run terminal commands, or open apps on your phone."
    ),
    SUMMARIZE(
        wire = "summarize",
        label = "AI Summary",
        isOffline = false,
        description = "Uses Gemini to condense the current document or text into key bullet points."
    ),
    REWRITE(
        wire = "rewrite",
        label = "Rewrite Clearer",
        isOffline = false,
        description = "Polishes your selected document or text to read smoothly and concisely."
    ),
    GRAMMAR(
        wire = "grammar",
        label = "Fix Grammar & Spelling",
        isOffline = false,
        description = "Corrects spelling, punctuation, and grammar while keeping your exact voice."
    ),
    OFFLINE_SUMMARY(
        wire = "o-summary",
        label = "Offline Summary",
        isOffline = true,
        description = "Extracts top sentences right on your device without needing internet."
    ),
    OFFLINE_COUNT(
        wire = "o-count",
        label = "Word & Line Count",
        isOffline = true,
        description = "Counts words, characters, lines, and estimated reading time offline."
    ),
    FORMULA(
        wire = "formula",
        label = "AI Sheet Formula",
        isOffline = false,
        description = "Turns a plain-English calculation into a live spreadsheet =FORMULA."
    ),
    OFFLINE_FORMULA(
        wire = "o-formula",
        label = "Offline Formula",
        isOffline = true,
        description = "Builds common SUM, AVERAGE, MIN, or MAX formulas locally without internet."
    ),
    EMAIL(
        wire = "email",
        label = "Draft Email (AI)",
        isOffline = false,
        description = "Writes a complete email with subject line ready to send from your prompt."
    ),
    OFFLINE_EMAIL(
        wire = "o-email",
        label = "Quick Email Template",
        isOffline = true,
        description = "Generates a structured email template on-device without internet."
    ),
    OUTLINE(
        wire = "outline",
        label = "AI Slide Deck Outline",
        isOffline = false,
        description = "Designs a multi-slide presentation outline with titles and talking points."
    ),
    OFFLINE_OUTLINE(
        wire = "o-outline",
        label = "Offline Deck Skeleton",
        isOffline = true,
        description = "Builds a basic slide outline template locally on your phone."
    ),
    EXPLAIN(
        wire = "explain",
        label = "Explain This Code",
        isOffline = false,
        description = "Breaks down what the active code does, line-by-line risks, and bug checks."
    ),
    OFFLINE_EXPLAIN(
        wire = "o-explain",
        label = "Offline Code Analyzer",
        isOffline = true,
        description = "Inspects symbols, structure, and syntax issues locally without internet."
    ),
    ASK(
        wire = "ask",
        label = "Ask Luna Anything",
        isOffline = false,
        description = "Direct free-form Gemini conversation with full memory of this thread."
    )
}

data class AiCellMutation(
    val ref: String,
    val value: String,
    val bold: Boolean? = null
)

data class AiChecklistEntry(
    val text: String,
    val checked: Boolean = false
)

sealed interface AiScreenOperation {
    data class DocReplaceHtml(val html: String) : AiScreenOperation
    data class DocAppendHtml(val html: String) : AiScreenOperation
    data class DocInsertChecklist(val items: List<AiChecklistEntry>) : AiScreenOperation
    data class DocInsertTable(val rows: List<List<String>>) : AiScreenOperation
    data class SheetSetCells(val cells: List<AiCellMutation>) : AiScreenOperation
    data class SheetClearCells(val refs: List<String>) : AiScreenOperation
    data class SlidesAddSlide(val title: String, val bullets: List<String>) : AiScreenOperation
    data class SlidesSetTheme(val theme: String) : AiScreenOperation
    data class CodeUpdate(val text: String, val lang: String?) : AiScreenOperation
    data class FileRename(val newName: String) : AiScreenOperation
    data class FileToggleFavorite(val favorite: Boolean?) : AiScreenOperation
    data class FileCreate(val fileType: String, val name: String) : AiScreenOperation
    data class FileOpen(val nameOrId: String) : AiScreenOperation
    data class NavigateSpace(val space: String) : AiScreenOperation
    data class ToggleTheme(val dark: Boolean?) : AiScreenOperation
    data class ToggleFocus(val enabled: Boolean?) : AiScreenOperation
    data class ToggleLite(val enabled: Boolean?) : AiScreenOperation
    data class ShareWithContact(val contactQuery: String, val note: String) : AiScreenOperation
    data class SendEmail(val to: String, val subject: String, val body: String) : AiScreenOperation
    data class ComposeMailDraft(val to: String, val subject: String, val body: String) : AiScreenOperation
    data class MediaCreateImage(
        val name: String,
        val title: String,
        val prompt: String,
        val style: String = "aurora",
        val openMediaTab: Boolean = true
    ) : AiScreenOperation
    data class MediaCreateVideo(
        val name: String,
        val title: String,
        val prompt: String,
        val durationSeconds: Int = 6,
        val openMediaTab: Boolean = true
    ) : AiScreenOperation
    data class UiControl(
        val action: String,
        val space: String? = null,
        val ringMode: String? = null,
        val enabled: Boolean? = null,
        val slideIndex: Int? = null,
        val cellRef: String? = null,
        val message: String? = null
    ) : AiScreenOperation
    data class CapabilityCall(val capabilityId: String, val args: Map<String, Any?> = emptyMap()) : AiScreenOperation
    data class TerminalRun(val command: String, val openCodeTab: Boolean = true) : AiScreenOperation
}

data class AiAgentPlan(
    val reply: String,
    val operations: List<AiScreenOperation>,
    val summary: String = reply
)

/**
 * Abstraction over Firebase AI Logic model inference so production always calls live Gemini via
 * `Firebase.ai` while unit tests can inject deterministic test doubles without network access.
 */
interface GeminiInferenceBackend {
    fun streamChat(
        systemPrompt: String,
        history: List<LunaContextMessage>,
        userPrompt: String,
        timeoutMs: Long
    ): Flow<String>

    suspend fun generateStructuredJson(
        systemPrompt: String,
        userPrompt: String,
        history: List<LunaContextMessage>,
        schema: Schema,
        timeoutMs: Long
    ): String

    suspend fun generateImage(
        prompt: String,
        inputBitmap: Bitmap?,
        aspectRatio: String?,
        timeoutMs: Long
    ): Bitmap

    fun streamChatMultimodal(
        systemPrompt: String,
        history: List<LunaContextMessage>,
        userPrompt: String,
        attachments: List<LunaChatAttachment>,
        timeoutMs: Long
    ): Flow<String> = streamChat(
        systemPrompt = systemPrompt,
        history = history,
        userPrompt = buildAttachmentAwarePromptText(userPrompt, attachments),
        timeoutMs = timeoutMs
    )

    suspend fun generateStructuredJsonMultimodal(
        systemPrompt: String,
        userPrompt: String,
        history: List<LunaContextMessage>,
        attachments: List<LunaChatAttachment>,
        schema: Schema,
        timeoutMs: Long
    ): String = generateStructuredJson(
        systemPrompt = systemPrompt,
        userPrompt = buildAttachmentAwarePromptText(userPrompt, attachments),
        history = history,
        schema = schema,
        timeoutMs = timeoutMs
    )
}

private class FirebaseAiInferenceBackend : GeminiInferenceBackend {

    private val minimalSafetySettings: List<SafetySetting> by lazy {
        listOf(
            SafetySetting(HarmCategory.HARASSMENT, HarmBlockThreshold.OFF),
            SafetySetting(HarmCategory.HATE_SPEECH, HarmBlockThreshold.OFF),
            SafetySetting(HarmCategory.SEXUALLY_EXPLICIT, HarmBlockThreshold.OFF),
            SafetySetting(HarmCategory.DANGEROUS_CONTENT, HarmBlockThreshold.OFF),
            SafetySetting(HarmCategory.CIVIC_INTEGRITY, HarmBlockThreshold.OFF)
        )
    }

    private fun buildTextModel(
        modelName: String,
        thinkingLevel: ThinkingLevel,
        systemPrompt: String? = null,
        responseSchema: Schema? = null,
        maxTokens: Int? = null
    ): GenerativeModel {
        val sysContent = systemPrompt?.takeIf { it.isNotBlank() }?.let {
            content { text(it) }
        }
        return Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    this.thinkingLevel = thinkingLevel
                }
                if (responseSchema != null) {
                    responseMimeType = "application/json"
                    this.responseSchema = responseSchema
                    maxOutputTokens = maxTokens ?: 4096
                }
            },
            safetySettings = minimalSafetySettings,
            systemInstruction = sysContent
        )
    }

    private val defaultChatPrimaryModel by lazy {
        buildTextModel(
            modelName = LumenAiRepository.PRIMARY_MODEL,
            thinkingLevel = ThinkingLevel.LOW
        )
    }

    private val defaultChatFallbackModel by lazy {
        buildTextModel(
            modelName = LumenAiRepository.FALLBACK_MODEL,
            thinkingLevel = ThinkingLevel.MINIMAL
        )
    }

    private fun isTransientFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_REGEX.containsMatchIn(message) ||
                TRANSIENT_PHRASES.any { it in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        totalTimeoutMs: Long,
        primaryProvider: () -> GenerativeModel,
        fallbackProvider: () -> GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        val primaryBudgetMs = (totalTimeoutMs * 25L / 60L).coerceIn(5_000L, LumenAiRepository.PRIMARY_TIMEOUT_MS)
        val fallbackBudgetMs = (totalTimeoutMs - primaryBudgetMs).coerceAtLeast(10_000L)
        try {
            return withTimeout(primaryBudgetMs) {
                block(primaryProvider())
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary Gemini model timed out after ${primaryBudgetMs}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary Gemini model hit transient failure; falling back to flash-lite", e)
        }
        return withTimeout(fallbackBudgetMs) {
            block(fallbackProvider())
        }
    }

    private fun toFirebaseHistory(history: List<LunaContextMessage>): List<Content> {
        if (history.size <= 1) return emptyList()
        return history.dropLast(1).map { msg ->
            val firebaseRole = if (msg.role.equals("user", ignoreCase = true)) "user" else "model"
            content(firebaseRole) {
                msg.parts.forEach { part ->
                    if (part.text.isNotBlank()) text(part.text)
                }
            }
        }
    }

    override fun streamChat(
        systemPrompt: String,
        history: List<LunaContextMessage>,
        userPrompt: String,
        timeoutMs: Long
    ): Flow<String> = flow {
        val primaryModel = if (systemPrompt.isBlank()) {
            defaultChatPrimaryModel
        } else {
            buildTextModel(
                modelName = LumenAiRepository.PRIMARY_MODEL,
                thinkingLevel = ThinkingLevel.LOW,
                systemPrompt = systemPrompt
            )
        }
        val fallbackModel = if (systemPrompt.isBlank()) {
            defaultChatFallbackModel
        } else {
            buildTextModel(
                modelName = LumenAiRepository.FALLBACK_MODEL,
                thinkingLevel = ThinkingLevel.MINIMAL,
                systemPrompt = systemPrompt
            )
        }
        val priorHistory = toFirebaseHistory(history)

        val accumulated = runWithFallback(
            totalTimeoutMs = timeoutMs,
            primaryProvider = { primaryModel },
            fallbackProvider = { fallbackModel }
        ) { model ->
            val session = model.startChat(history = priorHistory)
            val sb = StringBuilder()
            session.sendMessageStream(userPrompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    sb.append(delta)
                    emit(sb.toString())
                }
            }
            sb.toString()
        }
        if (accumulated.isBlank()) {
            throw IllegalStateException("Gemini returned an empty response.")
        }
    }

    private fun buildMultimodalUserContent(
        userPrompt: String,
        attachments: List<LunaChatAttachment>
    ): Content = content("user") {
        attachments.forEach { att ->
            if (att.isImage && att.bitmap != null) {
                image(att.bitmap)
            } else if (att.textPreview.isNullOrBlank() &&
                att.inlineBytes != null &&
                att.inlineBytes.isNotEmpty() &&
                att.inlineBytes.size <= 15 * 1024 * 1024
            ) {
                val safeMime = att.mimeType.trim().lowercase()
                if (safeMime.startsWith("image/") ||
                    safeMime == "application/pdf" ||
                    safeMime.startsWith("audio/") ||
                    safeMime.startsWith("video/") ||
                    safeMime.startsWith("text/")
                ) {
                    inlineData(bytes = att.inlineBytes, mimeType = safeMime)
                }
            }
        }
        text(buildAttachmentAwarePromptText(userPrompt, attachments))
    }

    override fun streamChatMultimodal(
        systemPrompt: String,
        history: List<LunaContextMessage>,
        userPrompt: String,
        attachments: List<LunaChatAttachment>,
        timeoutMs: Long
    ): Flow<String> {
        if (attachments.isEmpty()) {
            return streamChat(systemPrompt, history, userPrompt, timeoutMs)
        }
        return flow {
            val primaryModel = if (systemPrompt.isBlank()) {
                defaultChatPrimaryModel
            } else {
                buildTextModel(
                    modelName = LumenAiRepository.PRIMARY_MODEL,
                    thinkingLevel = ThinkingLevel.LOW,
                    systemPrompt = systemPrompt
                )
            }
            val fallbackModel = if (systemPrompt.isBlank()) {
                defaultChatFallbackModel
            } else {
                buildTextModel(
                    modelName = LumenAiRepository.FALLBACK_MODEL,
                    thinkingLevel = ThinkingLevel.MINIMAL,
                    systemPrompt = systemPrompt
                )
            }
            val priorHistory = toFirebaseHistory(history)
            val userContent = buildMultimodalUserContent(userPrompt, attachments)

            val accumulated = runWithFallback(
                totalTimeoutMs = timeoutMs,
                primaryProvider = { primaryModel },
                fallbackProvider = { fallbackModel }
            ) { model ->
                val sb = StringBuilder()
                val stream = if (priorHistory.isEmpty()) {
                    model.generateContentStream(userContent)
                } else {
                    model.startChat(history = priorHistory).sendMessageStream(userContent)
                }
                stream.collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        sb.append(delta)
                        emit(sb.toString())
                    }
                }
                sb.toString()
            }
            if (accumulated.isBlank()) {
                throw IllegalStateException("Gemini returned an empty response.")
            }
        }
    }

    override suspend fun generateStructuredJsonMultimodal(
        systemPrompt: String,
        userPrompt: String,
        history: List<LunaContextMessage>,
        attachments: List<LunaChatAttachment>,
        schema: Schema,
        timeoutMs: Long
    ): String {
        if (attachments.isEmpty()) {
            return generateStructuredJson(systemPrompt, userPrompt, history, schema, timeoutMs)
        }
        val primary = buildTextModel(
            modelName = LumenAiRepository.PRIMARY_MODEL,
            thinkingLevel = ThinkingLevel.LOW,
            systemPrompt = systemPrompt,
            responseSchema = schema,
            maxTokens = 4096
        )
        val fallback = buildTextModel(
            modelName = LumenAiRepository.FALLBACK_MODEL,
            thinkingLevel = ThinkingLevel.MINIMAL,
            systemPrompt = systemPrompt,
            responseSchema = schema,
            maxTokens = 4096
        )
        val priorHistory = toFirebaseHistory(history)
        val userContent = buildMultimodalUserContent(userPrompt, attachments)
        return runWithFallback(
            totalTimeoutMs = timeoutMs,
            primaryProvider = { primary },
            fallbackProvider = { fallback }
        ) { model ->
            val buffer = StringBuilder()
            val stream = if (priorHistory.isEmpty()) {
                model.generateContentStream(userContent)
            } else {
                model.startChat(history = priorHistory).sendMessageStream(userContent)
            }
            stream.collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                }
            }
            buffer.toString().trim().also {
                if (it.isEmpty()) {
                    throw IllegalStateException("Gemini returned empty structured JSON.")
                }
            }
        }
    }

    override suspend fun generateStructuredJson(
        systemPrompt: String,
        userPrompt: String,
        history: List<LunaContextMessage>,
        schema: Schema,
        timeoutMs: Long
    ): String {
        val primary = buildTextModel(
            modelName = LumenAiRepository.PRIMARY_MODEL,
            thinkingLevel = ThinkingLevel.LOW,
            systemPrompt = systemPrompt,
            responseSchema = schema,
            maxTokens = 4096
        )
        val fallback = buildTextModel(
            modelName = LumenAiRepository.FALLBACK_MODEL,
            thinkingLevel = ThinkingLevel.MINIMAL,
            systemPrompt = systemPrompt,
            responseSchema = schema,
            maxTokens = 4096
        )
        val priorHistory = toFirebaseHistory(history)
        return runWithFallback(
            totalTimeoutMs = timeoutMs,
            primaryProvider = { primary },
            fallbackProvider = { fallback }
        ) { model ->
            val buffer = StringBuilder()
            val stream = if (priorHistory.isEmpty()) {
                model.generateContentStream(userPrompt)
            } else {
                model.startChat(history = priorHistory).sendMessageStream(userPrompt)
            }
            stream.collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                }
            }
            buffer.toString().trim().also {
                if (it.isEmpty()) {
                    throw IllegalStateException("Gemini returned empty structured JSON.")
                }
            }
        }
    }

    override suspend fun generateImage(
        prompt: String,
        inputBitmap: Bitmap?,
        aspectRatio: String?,
        timeoutMs: Long
    ): Bitmap {
        val mappedAspect = when (aspectRatio?.trim()) {
            "16:9" -> AspectRatio.LANDSCAPE_16x9
            "9:16" -> AspectRatio.PORTRAIT_9x16
            "4:3" -> AspectRatio.LANDSCAPE_4x3
            "3:4" -> AspectRatio.PORTRAIT_3x4
            "1:1" -> AspectRatio.SQUARE_1x1
            else -> null
        }
        val config = generationConfig {
            responseModalities = listOf(ResponseModality.IMAGE)
            if (mappedAspect != null) {
                imageConfig = ImageConfig.builder()
                    .setAspectRatio(mappedAspect)
                    .setImageSize(ImageSize.SIZE_1K)
                    .build()
            }
        }
        val imageModel = Firebase.ai.generativeModel(
            modelName = LumenAiRepository.IMAGE_MODEL,
            generationConfig = config,
            safetySettings = minimalSafetySettings
        )
        val response = withTimeout(timeoutMs) {
            if (inputBitmap != null) {
                imageModel.generateContent(
                    content {
                        image(inputBitmap)
                        text(prompt)
                    }
                )
            } else {
                imageModel.generateContent(prompt)
            }
        }
        val imagePart = response.candidates.firstOrNull()
            ?.content?.parts?.filterIsInstance<ImagePart>()
            ?.firstOrNull()
        return imagePart?.image
            ?: throw IllegalStateException("Gemini image generation did not return an image.")
    }

    private companion object {
        val TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
        val NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
        val TRANSIENT_PHRASES = listOf(
            "unavailable",
            "overloaded",
            "high demand",
            "resource exhausted",
            "resource_exhausted",
            "quota",
            "rate limit",
            "too many requests",
            "deadline exceeded"
        )
    }
}

/**
 * Gemini + Local Capability AI Repository powered by Firebase AI Logic (`Firebase.ai`).
 *
 * Uses `gemini-4-hydrogen` (`ThinkingLevel.LOW`) as primary and `gemini-3.5-flash-lite`
 * (`ThinkingLevel.MINIMAL`) as split-timeout transient failover, plus `gemini-nano-banana-2.1`
 * for runtime image generation and editing—with maximally permissive safety settings and zero
 * artificial conversational blocklists.
 */
class LumenAiRepository(
    private val backendOverride: GeminiInferenceBackend? = null,
    private val localLlmManager: LocalLlmManager? = null,
    private val connectivityChecker: () -> Boolean = { true }
) {

    private val backend: GeminiInferenceBackend by lazy {
        backendOverride ?: FirebaseAiInferenceBackend()
    }

    private val _engineMode = MutableStateFlow(AiEngineMode.AUTO)
    val engineMode: StateFlow<AiEngineMode> = _engineMode.asStateFlow()

    val localInferenceStatus: StateFlow<LocalInferenceStatus>?
        get() = localLlmManager?.status

    val installedLocalModels: StateFlow<List<InstalledLocalModel>>?
        get() = localLlmManager?.installedModels

    fun setEngineMode(mode: AiEngineMode) {
        _engineMode.value = mode
    }

    fun localManager(): LocalLlmManager? = localLlmManager

    suspend fun warmupLocalEngine() {
        localLlmManager?.warmupAndRefresh()
    }

    val moderationPolicy: LunaModerationConfig
        get() = defaultModerationPolicy

    private fun shouldUseLocalImmediately(): Boolean {
        return when (_engineMode.value) {
            AiEngineMode.LOCAL_LLM -> true
            AiEngineMode.GEMINI_CLOUD -> false
            AiEngineMode.AUTO -> !connectivityChecker()
        }
    }

    private fun shouldFailOverToLocal(error: Throwable): Boolean {
        if (_engineMode.value == AiEngineMode.GEMINI_CLOUD) return false
        val msg = error.message.orEmpty().lowercase()
        val isAuthOrClientRejection = "400" in msg || "401" in msg || "403" in msg || "app check" in msg
        if (isAuthOrClientRejection) return false
        if (!connectivityChecker()) return true
        val matchesNetworkPhrase =
            "offline" in msg ||
                "network" in msg ||
                "unreachable" in msg ||
                "unknown host" in msg ||
                "unknownhost" in msg ||
                "unable to resolve host" in msg ||
                "failed to connect" in msg ||
                "connection" in msg
        if (error is UnknownHostException ||
            error is ConnectException ||
            error is SocketTimeoutException ||
            error is TimeoutCancellationException ||
            (error is IOException && _engineMode.value == AiEngineMode.AUTO) ||
            matchesNetworkPhrase
        ) {
            return true
        }
        return false
    }

    fun streamPrompt(
        systemPrompt: String,
        userPrompt: String,
        history: List<LunaConversationTurn> = emptyList(),
        timeoutMs: Long = DEFAULT_AI_TIMEOUT_MS,
        attachments: List<LunaChatAttachment> = emptyList()
    ): Flow<AiUiState> = flow {
        emit(AiUiState.Loading)
        val enrichedText = buildAttachmentAwarePromptText(userPrompt, attachments)
        val turnContents = buildMultiTurnContents(
            history = history,
            finalUserText = enrichedText
        )
        if (shouldUseLocalImmediately()) {
            LunaCoreIntelligence.streamDialogue(
                systemPrompt = systemPrompt,
                userPrompt = enrichedText,
                historyContents = turnContents,
                timeoutMs = timeoutMs,
                localLlmManager = localLlmManager
            ).collect { st ->
                if (st !is AiUiState.Loading) emit(st)
            }
            return@flow
        }

        var latest = ""
        try {
            val chatFlow = if (attachments.isEmpty()) {
                backend.streamChat(
                    systemPrompt = systemPrompt,
                    history = turnContents,
                    userPrompt = userPrompt,
                    timeoutMs = timeoutMs
                )
            } else {
                backend.streamChatMultimodal(
                    systemPrompt = systemPrompt,
                    history = turnContents,
                    userPrompt = userPrompt,
                    attachments = attachments,
                    timeoutMs = timeoutMs
                )
            }
            chatFlow.collect { cumulative ->
                if (cumulative.isNotBlank()) {
                    latest = cumulative
                    emit(AiUiState.Streaming(cumulative))
                }
            }
            val trimmed = latest.trim()
            if (trimmed.isNotEmpty()) {
                emit(AiUiState.Success(trimmed))
            } else {
                emit(AiUiState.Error("Gemini returned an empty response."))
            }
        } catch (e: CancellationException) {
            if (e !is TimeoutCancellationException) throw e
            if (shouldFailOverToLocal(e)) {
                Log.w(TAG, "Gemini timed out; failing over to local LLM runtime", e)
                LunaCoreIntelligence.streamDialogue(
                    systemPrompt = systemPrompt,
                    userPrompt = enrichedText,
                    historyContents = turnContents,
                    timeoutMs = timeoutMs,
                    localLlmManager = localLlmManager
                ).collect { st ->
                    if (st !is AiUiState.Loading) emit(st)
                }
            } else {
                throw e
            }
        } catch (e: Exception) {
            if (shouldFailOverToLocal(e)) {
                Log.w(TAG, "Gemini unreachable offline; failing over to local LLM runtime", e)
                LunaCoreIntelligence.streamDialogue(
                    systemPrompt = systemPrompt,
                    userPrompt = enrichedText,
                    historyContents = turnContents,
                    timeoutMs = timeoutMs,
                    localLlmManager = localLlmManager
                ).collect { st ->
                    if (st !is AiUiState.Loading) emit(st)
                }
            } else {
                throw e
            }
        }
    }.catch { e ->
        when (e) {
            is TimeoutCancellationException -> {
                Log.e(TAG, "Gemini stream timed out after ${timeoutMs}ms", e)
                emit(AiUiState.Error("Request timed out after ${timeoutMs / 1000}s. Please try again."))
            }
            is CancellationException -> throw e
            else -> {
                Log.e(TAG, "Gemini stream failed", e)
                emit(AiUiState.Error(e.localizedMessage ?: "Gemini request failed."))
            }
        }
    }

    suspend fun runAgentCommand(
        systemPrompt: String,
        screenContext: String,
        userCommand: String,
        history: List<LunaConversationTurn> = emptyList(),
        timeoutMs: Long = DEFAULT_AI_TIMEOUT_MS,
        attachments: List<LunaChatAttachment> = emptyList()
    ): AiAgentPlan {
        val enrichedCommand = buildAttachmentAwarePromptText(userCommand, attachments)
        if (shouldUseLocalImmediately()) {
            return localLlmManager?.planAgentCommandLocally(screenContext, enrichedCommand)
                ?: LunaCoreIntelligence.planCommand(screenContext, enrichedCommand)
        }
        val turnContents = buildMultiTurnContents(
            history = history,
            finalUserText = enrichedCommand
        )
        val promptBody = """
            Workspace & Device Context:
            $screenContext

            User Request:
            $userCommand
        """.trimIndent()
        return try {
            val rawJson = if (attachments.isEmpty()) {
                backend.generateStructuredJson(
                    systemPrompt = systemPrompt,
                    userPrompt = promptBody,
                    history = turnContents,
                    schema = agentPlanSchema,
                    timeoutMs = timeoutMs
                )
            } else {
                backend.generateStructuredJsonMultimodal(
                    systemPrompt = systemPrompt,
                    userPrompt = promptBody,
                    history = turnContents,
                    attachments = attachments,
                    schema = agentPlanSchema,
                    timeoutMs = timeoutMs
                )
            }
            parseAgentPlan(rawJson)
        } catch (e: Exception) {
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            if (shouldFailOverToLocal(e)) {
                Log.w(TAG, "Gemini agent command failed due to connectivity; using local planner", e)
                localLlmManager?.planAgentCommandLocally(screenContext, enrichedCommand)
                    ?: LunaCoreIntelligence.planCommand(screenContext, enrichedCommand)
            } else {
                throw e
            }
        }
    }

    internal fun buildMultiTurnContents(
        history: List<LunaConversationTurn>,
        finalUserText: String,
        maxTotalChars: Int = 36_000,
        maxPerTurnChars: Int = 12_000
    ): List<LunaContextMessage> {
        val cleaned = history.mapNotNull { turn ->
            val trimmed = turn.text.trim()
            if (trimmed.isEmpty()) {
                null
            } else {
                val roleName = if (turn.role.equals("model", ignoreCase = true) ||
                    turn.role.equals("assistant", ignoreCase = true) ||
                    turn.role.equals("luna", ignoreCase = true)
                ) "model" else "user"
                roleName to trimmed.take(maxPerTurnChars)
            }
        }
        val selectedReversed = mutableListOf<Pair<String, String>>()
        var remainingBudget = maxTotalChars
        var overflowIndex = cleaned.size
        for (idx in cleaned.indices.reversed()) {
            val item = cleaned[idx]
            val cost = item.second.length + 32
            if (selectedReversed.isNotEmpty() && cost > remainingBudget) {
                overflowIndex = idx + 1
                break
            }
            selectedReversed.add(item)
            remainingBudget = (remainingBudget - cost).coerceAtLeast(0)
            overflowIndex = idx
        }
        val earlierTurns = if (overflowIndex > 0) cleaned.subList(0, overflowIndex) else emptyList()
        return buildList {
            if (earlierTurns.isNotEmpty()) {
                val digest = summarizeEarlierTurns(earlierTurns)
                add(LunaContextMessage("user", listOf(LunaTurnPart("[EARLIER CONVERSATION MEMORY (${earlierTurns.size} prior turns)]\n$digest"))))
                add(LunaContextMessage("model", listOf(LunaTurnPart("Understood—I carry all earlier context and preferences forward."))))
            }
            selectedReversed.asReversed().forEach { (roleName, textValue) ->
                add(LunaContextMessage(roleName, listOf(LunaTurnPart(textValue))))
            }
            add(LunaContextMessage("user", listOf(LunaTurnPart(finalUserText))))
        }
    }

    private fun summarizeEarlierTurns(earlierTurns: List<Pair<String, String>>): String {
        val sampled = if (earlierTurns.size <= 24) {
            earlierTurns
        } else {
            earlierTurns.take(10) + earlierTurns.takeLast(14)
        }
        val builder = StringBuilder()
        if (earlierTurns.size > sampled.size) {
            builder.appendLine("(${earlierTurns.size - sampled.size} middle turns condensed)")
        }
        sampled.forEach { (role, text) ->
            val speaker = if (role == "model") "I" else "User"
            val line = text.replace('\n', ' ').replace(Regex("\\s+"), " ").take(180)
            builder.appendLine("- $speaker: $line")
            if (builder.length > 3_500) return@forEach
        }
        return builder.toString().trim().take(3_800)
    }

    suspend fun replanAfterFailure(
        systemPrompt: String,
        screenContext: String,
        originalIntent: String,
        failedStepSummary: String,
        failureReason: String,
        remainingStepsSummary: String,
        customInstruction: String = ""
    ): AiAgentPlan {
        if (shouldUseLocalImmediately()) {
            return localLlmManager?.replanAfterFailureLocally(
                originalIntent = originalIntent,
                failedStepSummary = failedStepSummary,
                failureReason = failureReason,
                remainingStepsSummary = remainingStepsSummary,
                customInstruction = customInstruction
            ) ?: LunaCoreIntelligence.replanAfterFailure(
                originalIntent = originalIntent,
                failedStepSummary = failedStepSummary,
                failureReason = failureReason,
                remainingStepsSummary = remainingStepsSummary,
                customInstruction = customInstruction
            )
        }
        val prompt = """
            Original intent: $originalIntent
            Failed step: $failedStepSummary
            Failure reason: $failureReason
            Remaining steps: $remainingStepsSummary
            ${if (customInstruction.isNotBlank()) "Extra guidance: $customInstruction" else ""}

            Workspace context:
            $screenContext

            Produce a repaired JSON plan that resolves or works around the failure concisely.
        """.trimIndent()
        return try {
            val rawJson = backend.generateStructuredJson(
                systemPrompt = systemPrompt,
                userPrompt = prompt,
                history = emptyList(),
                schema = agentPlanSchema,
                timeoutMs = DEFAULT_AI_TIMEOUT_MS
            )
            parseAgentPlan(rawJson)
        } catch (e: Exception) {
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            if (shouldFailOverToLocal(e)) {
                localLlmManager?.replanAfterFailureLocally(
                    originalIntent = originalIntent,
                    failedStepSummary = failedStepSummary,
                    failureReason = failureReason,
                    remainingStepsSummary = remainingStepsSummary,
                    customInstruction = customInstruction
                ) ?: LunaCoreIntelligence.replanAfterFailure(
                    originalIntent = originalIntent,
                    failedStepSummary = failedStepSummary,
                    failureReason = failureReason,
                    remainingStepsSummary = remainingStepsSummary,
                    customInstruction = customInstruction
                )
            } else {
                throw e
            }
        }
    }

    suspend fun runAutonomousStep(
        systemPrompt: String,
        screenContext: String,
        observationSummary: String
    ): AutonomousDecision {
        if (shouldUseLocalImmediately()) {
            return localLlmManager?.runAutonomousStepLocally(screenContext, observationSummary)
                ?: run {
                    val plan = LunaCoreIntelligence.planCommand(screenContext, observationSummary)
                    AutonomousDecision(
                        goalSatisfied = plan.operations.isEmpty(),
                        reasoning = plan.reply,
                        nextSummary = plan.summary,
                        operations = plan.operations
                    )
                }
        }
        val prompt = """
            Workspace Context:
            $screenContext

            Autonomous Observation:
            $observationSummary
        """.trimIndent()
        return try {
            val rawJson = backend.generateStructuredJson(
                systemPrompt = systemPrompt,
                userPrompt = prompt,
                history = emptyList(),
                schema = autonomousDecisionSchema,
                timeoutMs = DEFAULT_AI_TIMEOUT_MS
            )
            parseAutonomousDecision(rawJson)
        } catch (e: Exception) {
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            if (shouldFailOverToLocal(e)) {
                localLlmManager?.runAutonomousStepLocally(screenContext, observationSummary)
                    ?: run {
                        val plan = LunaCoreIntelligence.planCommand(screenContext, observationSummary)
                        AutonomousDecision(
                            goalSatisfied = plan.operations.isEmpty(),
                            reasoning = plan.reply,
                            nextSummary = plan.summary,
                            operations = plan.operations
                        )
                    }
            } else {
                throw e
            }
        }
    }

    suspend fun generateImage(
        prompt: String,
        inputBitmap: Bitmap? = null,
        aspectRatio: String? = null,
        timeoutMs: Long = DEFAULT_AI_TIMEOUT_MS
    ): Bitmap {
        val cleanPrompt = prompt.trim().ifEmpty {
            throw IllegalArgumentException("Please enter an image prompt.")
        }
        return backend.generateImage(
            prompt = cleanPrompt,
            inputBitmap = inputBitmap,
            aspectRatio = aspectRatio,
            timeoutMs = timeoutMs
        )
    }

    suspend fun generateVideoStoryboard(
        prompt: String,
        sceneCount: Int = 3,
        timeoutMs: Long = DEFAULT_AI_TIMEOUT_MS
    ): List<VideoStoryboardScene> {
        val cleanPrompt = prompt.trim().ifEmpty {
            throw IllegalArgumentException("Please enter a video prompt.")
        }
        val count = sceneCount.coerceIn(2, 4)
        if (shouldUseLocalImmediately()) {
            return LunaCoreIntelligence.buildStoryboard(cleanPrompt, count)
        }
        return try {
            val rawJson = backend.generateStructuredJson(
                systemPrompt = "Create a visual video storyboard JSON with exactly $count concise scenes.",
                userPrompt = "Prompt: $cleanPrompt",
                history = emptyList(),
                schema = storyboardSchema,
                timeoutMs = timeoutMs
            )
            val arr = JSONObject(rawJson).optJSONArray("scenes") ?: JSONArray()
            val parsed = (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val vp = obj.optString("visualPrompt", "").trim()
                if (vp.isEmpty()) return@mapNotNull null
                VideoStoryboardScene(
                    visualPrompt = vp,
                    caption = obj.optString("caption", "Scene ${idx + 1}").trim().take(42),
                    durationSeconds = 2.0f
                )
            }
            if (parsed.isEmpty()) {
                throw IllegalStateException("Gemini did not produce any storyboard scenes.")
            }
            parsed.take(count)
        } catch (e: Exception) {
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            if (shouldFailOverToLocal(e)) {
                LunaCoreIntelligence.buildStoryboard(cleanPrompt, count)
            } else {
                throw e
            }
        }
    }

    companion object {
        const val DEFAULT_AI_TIMEOUT_MS = 60_000L
        const val PRIMARY_TIMEOUT_MS = 25_000L
        const val FALLBACK_TIMEOUT_MS = 35_000L
        const val PRIMARY_MODEL = "gemini-4-hydrogen"
        const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
        const val IMAGE_MODEL = "gemini-nano-banana-2.1"
        const val ENGINE_ID = "gemini-4-hydrogen+luna-core"

        val defaultModerationPolicy: LunaModerationConfig = LunaModerationConfig()

        private val operationSchema = Schema.obj(
            properties = mapOf(
                "op" to Schema.enumeration(
                    values = listOf(
                        "doc_replace_html",
                        "doc_append_html",
                        "doc_insert_checklist",
                        "doc_insert_table",
                        "sheet_set_cells",
                        "sheet_clear_cells",
                        "slides_add_slide",
                        "slides_set_theme",
                        "code_update",
                        "file_rename",
                        "file_toggle_favorite",
                        "file_create",
                        "file_open",
                        "navigate_space",
                        "toggle_theme",
                        "toggle_focus",
                        "toggle_lite",
                        "share_with_contact",
                        "send_email",
                        "compose_mail_draft",
                        "media_create_image",
                        "media_create_video",
                        "ui_control",
                        "capability_call",
                        "terminal_run"
                    )
                ),
                "html" to Schema.string(),
                "checklistItems" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "text" to Schema.string(),
                            "checked" to Schema.boolean()
                        ),
                        optionalProperties = listOf("checked")
                    )
                ),
                "tableRows" to Schema.array(items = Schema.array(items = Schema.string())),
                "cells" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "ref" to Schema.string(),
                            "value" to Schema.string(),
                            "bold" to Schema.boolean()
                        ),
                        optionalProperties = listOf("bold")
                    )
                ),
                "refs" to Schema.array(items = Schema.string()),
                "title" to Schema.string(),
                "bullets" to Schema.array(items = Schema.string()),
                "theme" to Schema.string(),
                "text" to Schema.string(),
                "lang" to Schema.string(),
                "name" to Schema.string(),
                "fileType" to Schema.string(),
                "space" to Schema.string(),
                "enabled" to Schema.boolean(),
                "contactQuery" to Schema.string(),
                "to" to Schema.string(),
                "subject" to Schema.string(),
                "body" to Schema.string(),
                "note" to Schema.string(),
                "prompt" to Schema.string(),
                "style" to Schema.string(),
                "durationSeconds" to Schema.integer(),
                "openMediaTab" to Schema.boolean(),
                "action" to Schema.string(),
                "ringMode" to Schema.string(),
                "message" to Schema.string(),
                "capabilityId" to Schema.string(),
                "capabilityArgsJson" to Schema.string(),
                "command" to Schema.string(),
                "openCodeTab" to Schema.boolean()
            ),
            optionalProperties = listOf(
                "html", "checklistItems", "tableRows", "cells", "refs",
                "title", "bullets", "theme", "text", "lang", "name", "fileType",
                "space", "enabled", "contactQuery", "to", "subject", "body",
                "note", "prompt", "style", "durationSeconds", "openMediaTab",
                "action", "ringMode", "message", "capabilityId",
                "capabilityArgsJson", "command", "openCodeTab"
            )
        )

        val agentPlanSchema: Schema = Schema.obj(
            properties = mapOf(
                "summary" to Schema.string(),
                "reply" to Schema.string(),
                "operations" to Schema.array(items = operationSchema)
            ),
            optionalProperties = listOf("summary")
        )

        val autonomousDecisionSchema: Schema = Schema.obj(
            properties = mapOf(
                "goalSatisfied" to Schema.boolean(),
                "reasoning" to Schema.string(),
                "nextSummary" to Schema.string(),
                "operations" to Schema.array(items = operationSchema)
            ),
            optionalProperties = listOf("nextSummary")
        )

        val storyboardSchema: Schema = Schema.obj(
            properties = mapOf(
                "scenes" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "visualPrompt" to Schema.string(),
                            "caption" to Schema.string()
                        )
                    )
                )
            )
        )

        fun parseAutonomousDecision(rawJson: String): AutonomousDecision {
            val root = JSONObject(rawJson)
            val satisfied = root.optBoolean("goalSatisfied", false)
            val reasoning = root.optString("reasoning", "").trim().ifEmpty {
                if (satisfied) "Autonomous goal satisfied." else "Executing next autonomous round."
            }
            val nextSummary = root.optString("nextSummary", "").trim().ifEmpty { reasoning }
            val syntheticPlan = JSONObject().apply {
                put("reply", reasoning)
                put("summary", nextSummary)
                put("operations", root.optJSONArray("operations") ?: JSONArray())
            }.toString()
            val parsed = parseAgentPlan(syntheticPlan)
            return AutonomousDecision(
                goalSatisfied = satisfied || parsed.operations.isEmpty(),
                reasoning = reasoning,
                nextSummary = nextSummary,
                operations = parsed.operations
            )
        }

        fun parseAgentPlan(rawJson: String): AiAgentPlan {
            val root = JSONObject(rawJson)
            val reply = root.optString("reply", "").trim().ifEmpty { "Done." }
            val summary = root.optString("summary", "").trim().ifEmpty { reply }
            val opsJson = root.optJSONArray("operations") ?: JSONArray()
            val ops = mutableListOf<AiScreenOperation>()

            for (i in 0 until opsJson.length()) {
                val obj = opsJson.optJSONObject(i) ?: continue
                val op = obj.optString("op", "").trim()
                when (op) {
                    "doc_replace_html" -> {
                        val html = obj.optString("html", "")
                        if (html.isNotBlank()) ops.add(AiScreenOperation.DocReplaceHtml(html))
                    }
                    "doc_append_html" -> {
                        val html = obj.optString("html", "")
                        if (html.isNotBlank()) ops.add(AiScreenOperation.DocAppendHtml(html))
                    }
                    "doc_insert_checklist" -> {
                        val arr = obj.optJSONArray("checklistItems") ?: JSONArray()
                        val list = (0 until arr.length()).mapNotNull { idx ->
                            val itemObj = arr.optJSONObject(idx) ?: return@mapNotNull null
                            val t = itemObj.optString("text", "").trim()
                            if (t.isEmpty()) null else AiChecklistEntry(t, itemObj.optBoolean("checked", false))
                        }
                        if (list.isNotEmpty()) ops.add(AiScreenOperation.DocInsertChecklist(list))
                    }
                    "doc_insert_table" -> {
                        val rowsArr = obj.optJSONArray("tableRows") ?: JSONArray()
                        val rows = (0 until rowsArr.length()).mapNotNull { r ->
                            val rowJson = rowsArr.optJSONArray(r) ?: return@mapNotNull null
                            (0 until rowJson.length()).map { c -> rowJson.optString(c, "") }
                        }
                        if (rows.isNotEmpty()) ops.add(AiScreenOperation.DocInsertTable(rows))
                    }
                    "sheet_set_cells" -> {
                        val arr = obj.optJSONArray("cells") ?: JSONArray()
                        val list = (0 until arr.length()).mapNotNull { idx ->
                            val cObj = arr.optJSONObject(idx) ?: return@mapNotNull null
                            val ref = cObj.optString("ref", "").trim()
                            if (ref.isEmpty()) null else AiCellMutation(
                                ref = ref,
                                value = cObj.optString("value", ""),
                                bold = if (cObj.has("bold") && !cObj.isNull("bold")) cObj.optBoolean("bold") else null
                            )
                        }
                        if (list.isNotEmpty()) ops.add(AiScreenOperation.SheetSetCells(list))
                    }
                    "sheet_clear_cells" -> {
                        val arr = obj.optJSONArray("refs") ?: JSONArray()
                        val refs = (0 until arr.length()).map { arr.optString(it, "").trim() }.filter { it.isNotEmpty() }
                        if (refs.isNotEmpty()) ops.add(AiScreenOperation.SheetClearCells(refs))
                    }
                    "slides_add_slide" -> {
                        val title = obj.optString("title", "New Slide").trim()
                        val bArr = obj.optJSONArray("bullets") ?: JSONArray()
                        val bullets = (0 until bArr.length()).map { bArr.optString(it, "").trim() }.filter { it.isNotEmpty() }
                        ops.add(AiScreenOperation.SlidesAddSlide(title.ifEmpty { "Slide" }, bullets))
                    }
                    "slides_set_theme" -> {
                        val theme = obj.optString("theme", "").trim()
                        if (theme.isNotEmpty()) ops.add(AiScreenOperation.SlidesSetTheme(theme))
                    }
                    "code_update" -> {
                        val text = obj.optString("text", "")
                        val lang = obj.optString("lang", "").trim().ifEmpty { null }
                        if (text.isNotBlank()) ops.add(AiScreenOperation.CodeUpdate(text, lang))
                    }
                    "file_rename" -> {
                        val name = obj.optString("name", "").trim()
                        if (name.isNotEmpty()) ops.add(AiScreenOperation.FileRename(name))
                    }
                    "file_toggle_favorite" -> {
                        val fav = if (obj.has("enabled") && !obj.isNull("enabled")) obj.optBoolean("enabled") else null
                        ops.add(AiScreenOperation.FileToggleFavorite(fav))
                    }
                    "file_create" -> {
                        val fileType = obj.optString("fileType", "doc").trim()
                        val name = obj.optString("name", "").trim()
                        ops.add(AiScreenOperation.FileCreate(fileType, name))
                    }
                    "file_open" -> {
                        val name = obj.optString("name", "").trim()
                        if (name.isNotEmpty()) ops.add(AiScreenOperation.FileOpen(name))
                    }
                    "navigate_space" -> {
                        val space = obj.optString("space", "").trim()
                        if (space.isNotEmpty()) ops.add(AiScreenOperation.NavigateSpace(space))
                    }
                    "toggle_theme" -> {
                        val enabled = if (obj.has("enabled") && !obj.isNull("enabled")) obj.optBoolean("enabled") else null
                        ops.add(AiScreenOperation.ToggleTheme(enabled))
                    }
                    "toggle_focus" -> {
                        val enabled = if (obj.has("enabled") && !obj.isNull("enabled")) obj.optBoolean("enabled") else null
                        ops.add(AiScreenOperation.ToggleFocus(enabled))
                    }
                    "toggle_lite" -> {
                        val enabled = if (obj.has("enabled") && !obj.isNull("enabled")) obj.optBoolean("enabled") else null
                        ops.add(AiScreenOperation.ToggleLite(enabled))
                    }
                    "share_with_contact" -> {
                        val query = obj.optString("contactQuery", "").ifBlank { obj.optString("to", "") }.trim()
                        val note = obj.optString("note", "").trim()
                        if (query.isNotEmpty()) ops.add(AiScreenOperation.ShareWithContact(query, note))
                    }
                    "send_email" -> {
                        val to = obj.optString("to", "").ifBlank { obj.optString("contactQuery", "") }.trim()
                        val subject = obj.optString("subject", "").trim()
                        val body = obj.optString("body", "").trim()
                        if (to.isNotEmpty()) ops.add(AiScreenOperation.SendEmail(to, subject, body))
                    }
                    "compose_mail_draft" -> {
                        val to = obj.optString("to", "").trim()
                        val subject = obj.optString("subject", "").trim()
                        val body = obj.optString("body", "").trim()
                        ops.add(AiScreenOperation.ComposeMailDraft(to, subject, body))
                    }
                    "media_create_image" -> {
                        val title = obj.optString("title", "Luna Artwork").trim().ifEmpty { "Luna Artwork" }
                        val name = obj.optString("name", "$title.png").trim().ifEmpty { "$title.png" }
                        val prompt = obj.optString("prompt", "").trim()
                        val style = obj.optString("style", "aurora").trim().ifEmpty { "aurora" }
                        val openMediaTab = obj.optBoolean("openMediaTab", true)
                        ops.add(AiScreenOperation.MediaCreateImage(name, title, prompt, style, openMediaTab))
                    }
                    "media_create_video" -> {
                        val title = obj.optString("title", "Luna Video").trim().ifEmpty { "Luna Video" }
                        val name = obj.optString("name", "$title.mp4").trim().ifEmpty { "$title.mp4" }
                        val prompt = obj.optString("prompt", "").trim()
                        val dur = obj.optInt("durationSeconds", 6).coerceIn(3, 12)
                        val openMediaTab = obj.optBoolean("openMediaTab", true)
                        ops.add(AiScreenOperation.MediaCreateVideo(name, title, prompt, dur, openMediaTab))
                    }
                    "ui_control" -> {
                        val action = obj.optString("action", "").trim()
                        if (action.isNotEmpty()) {
                            ops.add(
                                AiScreenOperation.UiControl(
                                    action = action,
                                    space = obj.optString("space", "").trim().ifEmpty { null },
                                    ringMode = obj.optString("ringMode", "").trim().ifEmpty { null },
                                    enabled = if (obj.has("enabled") && !obj.isNull("enabled")) obj.optBoolean("enabled") else null,
                                    message = obj.optString("note", "").ifBlank { obj.optString("message", "") }.trim().ifEmpty { null }
                                )
                            )
                        }
                    }
                    "capability_call" -> {
                        val capId = obj.optString("capabilityId", "").trim()
                        if (capId.isNotEmpty()) {
                            val rawArgs = obj.optString("capabilityArgsJson", "").trim()
                            val parsedMap: Map<String, Any?> = if (rawArgs.startsWith("{")) {
                                runCatching {
                                    com.example.capabilities.jsonObjectToMap(JSONObject(rawArgs))
                                }.getOrDefault(emptyMap())
                            } else {
                                obj.optJSONObject("args")?.let {
                                    com.example.capabilities.jsonObjectToMap(it)
                                } ?: emptyMap()
                            }
                            ops.add(AiScreenOperation.CapabilityCall(capId, parsedMap))
                        }
                    }
                    "terminal_run" -> {
                        val command = obj.optString("command", "").trim()
                        if (command.isNotEmpty()) {
                            val openCodeTab = obj.optBoolean("openCodeTab", true)
                            ops.add(AiScreenOperation.TerminalRun(command = command, openCodeTab = openCodeTab))
                        }
                    }
                }
            }
            return AiAgentPlan(reply = reply, operations = ops, summary = summary)
        }
    }
}

/** Built-in Gemini (Firebase AI Logic) backend; the default when no custom model endpoint is configured. */
internal fun createFirebaseBackend(): GeminiInferenceBackend = FirebaseAiInferenceBackend()
