package com.example.data.ai.provider

import android.graphics.Bitmap
import com.example.data.ai.GeminiInferenceBackend
import com.example.data.ai.LumenAiRepository
import com.example.data.ai.LunaChatAttachment
import com.example.data.ai.LunaContextMessage
import com.google.firebase.ai.type.Schema
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.awaitClose
import java.io.IOException

/**
 * "Bring your own model" inference backend: routes Luna's chat and agent-planning calls to any
 * OpenAI-compatible endpoint (hosted, or an Ollama / LM Studio / llama.cpp / vLLM server on your LAN)
 * instead of Firebase AI Logic.
 *
 * Image generation is not part of the chat-completions API, so it is delegated to [imageFallback]
 * (Gemini via Firebase by default) and fails with an [IOException] when none is available.
 */
class ByoModelBackend(
    private val config: ByoModelConfig,
    private val imageFallback: () -> GeminiInferenceBackend? = { null }
) : GeminiInferenceBackend {

    private val client = OpenAiCompatibleClient(config)

    val description: String get() = config.describe()

    override fun streamChat(
        systemPrompt: String,
        history: List<LunaContextMessage>,
        userPrompt: String,
        timeoutMs: Long
    ): Flow<String> = callbackFlow {
        val handle = ByoCancelHandle()
        val messages = buildMessages(systemPrompt, history, userPrompt)
        val job = launch(Dispatchers.IO) {
            try {
                client.stream(messages, timeoutMs, handle) { cumulative -> trySendBlocking(cumulative) }
                close()
            } catch (e: Throwable) {
                close(e)
            }
        }
        awaitClose {
            handle.cancel()
            job.cancel()
        }
    }

    override suspend fun generateStructuredJson(
        systemPrompt: String,
        userPrompt: String,
        history: List<LunaContextMessage>,
        schema: Schema,
        timeoutMs: Long
    ): String = withContext(Dispatchers.IO) {
        val system = systemPrompt.trim() + "\n\n" + hintFor(schema)
        val messages = buildMessages(system, history, userPrompt)
        val handle = ByoCancelHandle()
        val work = async { client.complete(messages, jsonMode = true, timeoutMs = timeoutMs, handle = handle) }
        try {
            OpenAiCompatibleClient.extractJsonObject(work.await())
        } catch (e: CancellationException) {
            handle.cancel()
            throw e
        }
    }

    override suspend fun generateImage(
        prompt: String,
        inputBitmap: Bitmap?,
        aspectRatio: String?,
        timeoutMs: Long
    ): Bitmap {
        val fallback = imageFallback()
            ?: throw IOException("Image generation is not available on custom model endpoints (${config.describe()}).")
        return fallback.generateImage(prompt, inputBitmap, aspectRatio, timeoutMs)
    }

    private fun hintFor(schema: Schema): String = when {
        schema === LumenAiRepository.agentPlanSchema -> StructuredOutputHints.AGENT_PLAN
        schema === LumenAiRepository.autonomousDecisionSchema -> StructuredOutputHints.AUTONOMOUS_DECISION
        schema === LumenAiRepository.storyboardSchema -> StructuredOutputHints.STORYBOARD
        else -> StructuredOutputHints.GENERIC
    }

    internal companion object {
        /** Mirrors the Firebase backend: `history` ends with the current user turn, which is sent separately. */
        fun buildMessages(
            systemPrompt: String,
            history: List<LunaContextMessage>,
            userPrompt: String
        ): List<ByoChatMessage> {
            val out = mutableListOf<ByoChatMessage>()
            if (systemPrompt.isNotBlank()) out += ByoChatMessage("system", systemPrompt)
            if (history.size > 1) {
                history.dropLast(1).forEach { msg ->
                    val text = msg.parts.joinToString("\n") { it.text }.trim()
                    if (text.isNotEmpty()) {
                        val role = if (msg.role.equals("user", ignoreCase = true)) "user" else "assistant"
                        out += ByoChatMessage(role, text)
                    }
                }
            }
            out += ByoChatMessage("user", userPrompt)
            return out
        }
    }
}
