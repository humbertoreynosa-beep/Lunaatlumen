package com.example.data.ai.provider

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.nio.charset.StandardCharsets

/**
 * Connection settings for a user-supplied, OpenAI-compatible chat endpoint.
 *
 * Works with anything that speaks `POST {base}/chat/completions`: OpenAI, OpenRouter, Together,
 * Groq, Anthropic's OpenAI-compatibility layer, and self-hosted servers such as Ollama,
 * LM Studio, llama.cpp `llama-server` and vLLM (including servers on the local network).
 */
data class ByoModelConfig(
    val baseUrl: String,
    val model: String,
    val apiKey: String = "",
    val temperature: Double? = null,
    val maxTokens: Int? = null,
    /** Ask the server for `response_format=json_object` on structured calls (auto-retried without it on HTTP 400). */
    val jsonMode: Boolean = true
) {
    val isUsable: Boolean get() = baseUrl.isNotBlank() && model.isNotBlank() && chatCompletionsUrl() != null

    /** Short, key-free label for UI and logs, e.g. `llama3.1 @ 192.168.1.20:11434`. */
    fun describe(): String {
        val host = runCatching { URI(baseUrl.trim()).authority }.getOrNull().orEmpty()
        return if (host.isBlank()) model else "$model @ $host"
    }

    /**
     * Normalises what people actually paste into a full chat-completions URL.
     *
     *  - `https://api.openai.com/v1`                    -> `.../v1/chat/completions`
     *  - `http://192.168.1.20:11434`                    -> `.../v1/chat/completions` (bare host gets `/v1`)
     *  - `https://host/v1/chat/completions`             -> unchanged
     */
    fun chatCompletionsUrl(): String? {
        val raw = baseUrl.trim().trimEnd('/')
        if (raw.isEmpty()) return null
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        if (uri.host.isNullOrBlank()) return null
        if (raw.endsWith("/chat/completions")) return raw
        val path = uri.path.orEmpty()
        return if (path.isEmpty()) "$raw/v1/chat/completions" else "$raw/chat/completions"
    }

    fun toJson(includeKey: Boolean = true): String = JSONObject().apply {
        put("base_url", baseUrl)
        put("model", model)
        if (includeKey && apiKey.isNotBlank()) put("api_key", apiKey)
        temperature?.let { put("temperature", it) }
        maxTokens?.let { put("max_tokens", it) }
        put("json_mode", jsonMode)
    }.toString(2)

    companion object {
        fun fromJson(text: String?): ByoModelConfig? {
            val clean = text?.trim().orEmpty()
            if (clean.isEmpty()) return null
            return try {
                val o = JSONObject(clean)
                val cfg = ByoModelConfig(
                    baseUrl = o.optString("base_url", "").trim(),
                    model = o.optString("model", "").trim(),
                    apiKey = o.optString("api_key", "").trim(),
                    temperature = if (o.has("temperature") && !o.isNull("temperature")) o.optDouble("temperature") else null,
                    maxTokens = if (o.has("max_tokens") && !o.isNull("max_tokens")) o.optInt("max_tokens") else null,
                    jsonMode = o.optBoolean("json_mode", true)
                )
                cfg.takeIf { it.isUsable }
            } catch (_: Exception) {
                null
            }
        }
    }
}

data class ByoChatMessage(val role: String, val content: String)

/** Lets another thread abort an in-flight blocking request (used when a coroutine collector is cancelled). */
class ByoCancelHandle {
    @Volatile var cancelled: Boolean = false
        private set
    @Volatile private var connection: HttpURLConnection? = null

    internal fun attach(conn: HttpURLConnection) {
        connection = conn
        if (cancelled) conn.disconnect()
    }

    fun cancel() {
        cancelled = true
        runCatching { connection?.disconnect() }
    }
}

/**
 * Minimal, dependency-free client for OpenAI-style chat completions (plain `HttpURLConnection`,
 * `org.json`). All calls are blocking: run them on `Dispatchers.IO`.
 */
class OpenAiCompatibleClient(private val config: ByoModelConfig) {

    fun buildRequestBody(messages: List<ByoChatMessage>, stream: Boolean, jsonMode: Boolean): String {
        val arr = JSONArray()
        messages.forEach { m ->
            arr.put(JSONObject().put("role", m.role).put("content", m.content))
        }
        val body = JSONObject()
            .put("model", config.model)
            .put("messages", arr)
            .put("stream", stream)
        config.temperature?.let { body.put("temperature", it) }
        config.maxTokens?.let { body.put("max_tokens", it) }
        if (jsonMode) body.put("response_format", JSONObject().put("type", "json_object"))
        return body.toString()
    }

    /** Single non-streaming completion. Returns the assistant text. */
    fun complete(
        messages: List<ByoChatMessage>,
        jsonMode: Boolean = false,
        timeoutMs: Long = 60_000L,
        handle: ByoCancelHandle = ByoCancelHandle()
    ): String {
        val wantJson = jsonMode && config.jsonMode
        return try {
            completeOnce(messages, wantJson, timeoutMs, handle)
        } catch (e: ByoHttpException) {
            // Some servers reject response_format; retry once without it.
            if (wantJson && e.code == 400) completeOnce(messages, false, timeoutMs, handle) else throw e
        }
    }

    private fun completeOnce(
        messages: List<ByoChatMessage>,
        jsonMode: Boolean,
        timeoutMs: Long,
        handle: ByoCancelHandle
    ): String {
        val conn = open(buildRequestBody(messages, stream = false, jsonMode = jsonMode), timeoutMs, handle)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw httpError(conn, code)
            val text = conn.inputStream.use { it.readBytes().toString(StandardCharsets.UTF_8) }
            return extractMessageContent(text)
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Streaming completion. [onCumulative] receives the full text so far after each delta (this is the
     * contract the rest of the app expects from its inference backends). Returns the final text.
     * Falls back transparently if the server ignores `stream=true` and answers with plain JSON.
     */
    fun stream(
        messages: List<ByoChatMessage>,
        timeoutMs: Long = 60_000L,
        handle: ByoCancelHandle = ByoCancelHandle(),
        onCumulative: (String) -> Unit
    ): String {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        val conn = open(buildRequestBody(messages, stream = true, jsonMode = false), timeoutMs, handle)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw httpError(conn, code)
            val contentType = conn.contentType.orEmpty().lowercase()
            if (!contentType.contains("event-stream")) {
                val text = extractMessageContent(conn.inputStream.use { it.readBytes().toString(StandardCharsets.UTF_8) })
                if (text.isNotEmpty()) onCumulative(text)
                return text
            }
            val sb = StringBuilder()
            BufferedReader(InputStreamReader(conn.inputStream, StandardCharsets.UTF_8)).use { reader ->
                while (true) {
                    if (handle.cancelled) throw IOException("Request cancelled")
                    if (System.nanoTime() > deadline) throw SocketTimeoutException("Model stream exceeded ${timeoutMs}ms")
                    val line = reader.readLine() ?: break
                    val delta = parseSseLine(line) ?: continue
                    if (delta == SSE_DONE) break
                    if (delta.isNotEmpty()) {
                        sb.append(delta)
                        onCumulative(sb.toString())
                    }
                }
            }
            return sb.toString()
        } finally {
            conn.disconnect()
        }
    }

    private fun open(body: String, timeoutMs: Long, handle: ByoCancelHandle): HttpURLConnection {
        val url = config.chatCompletionsUrl() ?: throw IOException("Model endpoint URL is not valid: ${config.baseUrl}")
        val conn = URI(url).toURL().openConnection() as HttpURLConnection
        handle.attach(conn)
        conn.requestMethod = "POST"
        conn.connectTimeout = 15_000
        conn.readTimeout = timeoutMs.coerceIn(5_000L, Int.MAX_VALUE.toLong()).toInt()
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Accept", "text/event-stream, application/json")
        if (config.apiKey.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer ${config.apiKey}")
        conn.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
        return conn
    }

    private fun httpError(conn: HttpURLConnection, code: Int): ByoHttpException {
        val detail = runCatching {
            (conn.errorStream ?: conn.inputStream)?.use { it.readBytes().toString(StandardCharsets.UTF_8) }.orEmpty()
        }.getOrDefault("")
        val message = runCatching { JSONObject(detail).optJSONObject("error")?.optString("message") }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: detail.take(300)
        return ByoHttpException(code, "Model endpoint returned HTTP $code${if (message.isNotBlank()) ": $message" else ""}")
    }

    companion object {
        internal const val SSE_DONE = "\u0000DONE"

        /** Returns the text delta for one SSE line, [SSE_DONE] for the terminator, or null for lines to skip. */
        internal fun parseSseLine(line: String): String? {
            val trimmed = line.trim()
            if (!trimmed.startsWith("data:")) return null
            val payload = trimmed.removePrefix("data:").trim()
            if (payload.isEmpty()) return null
            if (payload == "[DONE]") return SSE_DONE
            return try {
                val choices = JSONObject(payload).optJSONArray("choices") ?: return null
                val first = choices.optJSONObject(0) ?: return null
                val delta = first.optJSONObject("delta") ?: return null
                if (delta.isNull("content")) "" else delta.optString("content", "")
            } catch (_: Exception) {
                null
            }
        }

        internal fun extractMessageContent(rawJson: String): String {
            val root = JSONObject(rawJson)
            val choice = root.optJSONArray("choices")?.optJSONObject(0)
                ?: throw IOException("Model endpoint returned no choices")
            val message = choice.optJSONObject("message")
            val content = message?.opt("content")
            return when (content) {
                is String -> content
                is JSONArray -> (0 until content.length()).joinToString("") { i ->
                    content.optJSONObject(i)?.optString("text", "") ?: content.optString(i, "")
                }
                else -> choice.optString("text", "")
            }.trim()
        }

        /** Pulls the first balanced top-level JSON object out of model output (handles ``` fences and chatter). */
        fun extractJsonObject(text: String): String {
            val start = text.indexOf('{')
            if (start < 0) return text.trim()
            var depth = 0
            var inString = false
            var escaped = false
            for (i in start until text.length) {
                val c = text[i]
                if (inString) {
                    if (escaped) escaped = false
                    else if (c == '\\') escaped = true
                    else if (c == '"') inString = false
                    continue
                }
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return text.substring(start, i + 1)
                    }
                }
            }
            return text.substring(start).trim()
        }
    }
}

class ByoHttpException(val code: Int, message: String) : IOException(message)
