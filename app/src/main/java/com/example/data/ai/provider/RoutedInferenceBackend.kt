package com.example.data.ai.provider

import android.graphics.Bitmap
import com.example.data.ai.GeminiInferenceBackend
import com.example.data.ai.LunaChatAttachment
import com.example.data.ai.LunaContextMessage
import com.google.firebase.ai.type.Schema
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * Chooses the inference backend per call: the user's own OpenAI-compatible endpoint when one is
 * configured, otherwise the built-in [default] (Gemini via Firebase). Because the choice is made on
 * every call, saving or clearing the endpoint takes effect immediately - no restart, no new repository.
 */
class RoutedInferenceBackend(
    private val store: ByoModelConfigStore,
    private val default: () -> GeminiInferenceBackend
) : GeminiInferenceBackend {

    private var byoConfig: ByoModelConfig? = null
    private var byoBackend: ByoModelBackend? = null

    /** The active custom endpoint, or null when requests go to the default backend. */
    fun activeEndpoint(): ByoModelConfig? = store.load()

    @Synchronized
    private fun current(): GeminiInferenceBackend {
        val cfg = store.load() ?: return default()
        if (cfg != byoConfig) {
            byoConfig = cfg
            byoBackend = ByoModelBackend(cfg, imageFallback = { runCatching(default).getOrNull() })
        }
        return byoBackend!!
    }

    override fun streamChat(
        systemPrompt: String,
        history: List<LunaContextMessage>,
        userPrompt: String,
        timeoutMs: Long
    ): Flow<String> = flow { emitAll(current().streamChat(systemPrompt, history, userPrompt, timeoutMs)) }

    override suspend fun generateStructuredJson(
        systemPrompt: String,
        userPrompt: String,
        history: List<LunaContextMessage>,
        schema: Schema,
        timeoutMs: Long
    ): String = current().generateStructuredJson(systemPrompt, userPrompt, history, schema, timeoutMs)

    override suspend fun generateImage(
        prompt: String,
        inputBitmap: Bitmap?,
        aspectRatio: String?,
        timeoutMs: Long
    ): Bitmap = current().generateImage(prompt, inputBitmap, aspectRatio, timeoutMs)

    override fun streamChatMultimodal(
        systemPrompt: String,
        history: List<LunaContextMessage>,
        userPrompt: String,
        attachments: List<LunaChatAttachment>,
        timeoutMs: Long
    ): Flow<String> = flow {
        emitAll(current().streamChatMultimodal(systemPrompt, history, userPrompt, attachments, timeoutMs))
    }

    override suspend fun generateStructuredJsonMultimodal(
        systemPrompt: String,
        userPrompt: String,
        history: List<LunaContextMessage>,
        attachments: List<LunaChatAttachment>,
        schema: Schema,
        timeoutMs: Long
    ): String = current().generateStructuredJsonMultimodal(systemPrompt, userPrompt, history, attachments, schema, timeoutMs)
}
