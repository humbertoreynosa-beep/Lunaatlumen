package com.example.data.ai.local

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import com.google.mediapipe.tasks.genai.llminference.ProgressListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors

private const val TAG = "MediaPipeLlmRuntime"

data class InstalledLocalModel(
    val id: String,
    val displayName: String,
    val filePath: String,
    val sizeBytes: Long,
    val format: String,
    val isLoaded: Boolean = false
)

/**
 * Tier-1 heavyweight local LLM runtime powered by Google MediaPipe Tasks GenAI
 * (`com.google.mediapipe:tasks-genai`).
 *
 * Loads external open-weight `.task` or `.bin` models imported into app-private storage
 * (`filesDir/luna_models/`) via zero-permission Android SAF (`OpenDocument`), runs GPU-accelerated
 * inference with automatic CPU fallback on a dedicated worker executor, and streams tokens
 * back cleanly while enforcing thread-safe single-close lifecycle semantics.
 */
class MediaPipeLlmRuntime(
    private val context: Context
) : Closeable {

    private val appContext: Context = context.applicationContext
    private val modelsDir: File = File(appContext.filesDir, MODELS_DIR_NAME).apply { mkdirs() }
    private val inferenceMutex = Mutex()
    private val workerExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "LunaMediaPipeLlmWorker").apply { isDaemon = true }
    }

    @Volatile
    private var llmInference: LlmInference? = null

    @Volatile
    var loadedModelPath: String? = null
        private set

    @Volatile
    var activeBackendName: String = "Standby (no external .task/.bin imported)"
        private set

    @Volatile
    private var closed = false

    val isReady: Boolean
        get() = !closed && llmInference != null

    fun listInstalledModels(): List<InstalledLocalModel> {
        val loaded = loadedModelPath
        val files = modelsDir.listFiles()?.filter { f ->
            f.isFile && isSupportedModelFile(f.name) && f.length() > 0L
        }.orEmpty()
        return files.sortedByDescending { it.lastModified() }.map { f ->
            val ext = f.extension.lowercase()
            InstalledLocalModel(
                id = f.name,
                displayName = f.name,
                filePath = f.absolutePath,
                sizeBytes = f.length(),
                format = when (ext) {
                    "task" -> "MediaPipe LLM (.task)"
                    "litertlm" -> "LiteRT-LM (.litertlm)"
                    else -> "TFLite / Binary (.bin)"
                },
                isLoaded = f.absolutePath == loaded
            )
        }
    }

    suspend fun importModelFromUri(uri: Uri, preferredName: String? = null): InstalledLocalModel =
        withContext(Dispatchers.IO) {
            val resolved = resolveDisplayName(uri) ?: preferredName ?: "local_llm.task"
            val sanitizedBase = resolved
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .ifBlank { "local_llm.task" }
            val finalName = if (isSupportedModelFile(sanitizedBase)) {
                sanitizedBase
            } else {
                "$sanitizedBase.task"
            }
            val dest = File(modelsDir, finalName)
            val tmp = File(modelsDir, "$finalName.importing")
            try {
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    tmp.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                        }
                        output.flush()
                    }
                } ?: throw IllegalStateException("Unable to read selected model file.")
                if (tmp.length() < 1024L) {
                    throw IllegalArgumentException("Selected file is too small (${tmp.length()} bytes) to be a valid LLM weights bundle.")
                }
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
            } catch (e: Exception) {
                tmp.delete()
                throw e
            }
            InstalledLocalModel(
                id = dest.name,
                displayName = dest.name,
                filePath = dest.absolutePath,
                sizeBytes = dest.length(),
                format = if (dest.extension.equals("task", ignoreCase = true)) "MediaPipe LLM (.task)" else "TFLite / Binary (.bin)",
                isLoaded = dest.absolutePath == loadedModelPath
            )
        }

    suspend fun loadModel(
        modelPath: String,
        maxTokens: Int = DEFAULT_MAX_TOKENS,
        maxTopK: Int = DEFAULT_MAX_TOP_K
    ): Result<String> = inferenceMutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                check(!closed) { "MediaPipe LLM runtime is closed." }
                val targetFile = File(modelPath)
                require(targetFile.exists() && targetFile.isFile && targetFile.length() > 0L) {
                    "Model file does not exist or is empty: $modelPath"
                }

                releaseInferenceLocked()

                var backendUsed = LlmInference.Backend.GPU
                val instance = try {
                    val gpuOptions = LlmInference.LlmInferenceOptions.builder()
                        .setModelPath(targetFile.absolutePath)
                        .setMaxTokens(maxTokens.coerceIn(128, 4096))
                        .setMaxTopK(maxTopK.coerceIn(1, 128))
                        .setPreferredBackend(LlmInference.Backend.GPU)
                        .build()
                    LlmInference.createFromOptions(appContext, gpuOptions)
                } catch (gpuErr: Throwable) {
                    Log.w(TAG, "GPU backend unavailable for ${targetFile.name}, falling back to CPU", gpuErr)
                    backendUsed = LlmInference.Backend.CPU
                    val cpuOptions = LlmInference.LlmInferenceOptions.builder()
                        .setModelPath(targetFile.absolutePath)
                        .setMaxTokens(maxTokens.coerceIn(128, 4096))
                        .setMaxTopK(maxTopK.coerceIn(1, 128))
                        .setPreferredBackend(LlmInference.Backend.CPU)
                        .build()
                    LlmInference.createFromOptions(appContext, cpuOptions)
                }

                llmInference = instance
                loadedModelPath = targetFile.absolutePath
                activeBackendName = "MediaPipe GenAI (${backendUsed.name})"
                "${targetFile.name} [${backendUsed.name}]"
            }.onFailure { err ->
                Log.e(TAG, "Failed to load MediaPipe model at $modelPath", err)
            }
        }
    }

    suspend fun unloadModel() {
        inferenceMutex.withLock {
            withContext(Dispatchers.IO) {
                releaseInferenceLocked()
            }
        }
    }

    suspend fun deleteModel(modelPath: String): Boolean = inferenceMutex.withLock {
        withContext(Dispatchers.IO) {
            if (loadedModelPath == modelPath) {
                releaseInferenceLocked()
            }
            val file = File(modelPath)
            if (file.exists() && file.parentFile?.canonicalPath == modelsDir.canonicalPath) {
                file.delete()
            } else {
                false
            }
        }
    }

    fun streamResponse(
        formattedPrompt: String,
        temperature: Float = 0.7f,
        topK: Int = 40,
        topP: Float = 0.92f
    ): Flow<String> = callbackFlow {
        val inference = llmInference
            ?: throw IllegalStateException("No MediaPipe .task/.bin model loaded.")

        inferenceMutex.lock()
        var session: LlmInferenceSession? = null
        try {
            val sessionOpts = LlmInferenceSession.LlmInferenceSessionOptions.builder()
                .setTopK(topK.coerceIn(1, DEFAULT_MAX_TOP_K))
                .setTopP(topP.coerceIn(0.05f, 1.0f))
                .setTemperature(temperature.coerceIn(0.0f, 1.5f))
                .build()
            val activeSession = LlmInferenceSession.createFromOptions(inference, sessionOpts)
            session = activeSession
            activeSession.addQueryChunk(formattedPrompt)

            val accumulated = StringBuilder()
            val future = activeSession.generateResponseAsync(
                ProgressListener<String> { partialResult, done ->
                    if (!partialResult.isNullOrEmpty()) {
                        accumulated.append(partialResult)
                        trySend(accumulated.toString())
                    }
                    if (done) {
                        close()
                    }
                }
            )
            future.addListener(
                {
                    try {
                        val finalOut = future.get()
                        if (!finalOut.isNullOrBlank() && accumulated.isEmpty()) {
                            trySend(finalOut)
                        }
                        close()
                    } catch (err: Throwable) {
                        close(err)
                    }
                },
                workerExecutor
            )
        } catch (err: Throwable) {
            close(err)
        }

        awaitClose {
            try {
                session?.cancelGenerateResponseAsync()
            } catch (_: Throwable) {
            }
            try {
                session?.close()
            } catch (_: Throwable) {
            }
            if (inferenceMutex.isLocked) {
                runCatching { inferenceMutex.unlock() }
            }
        }
    }.flowOn(Dispatchers.IO)

    fun estimateTokenCount(text: String): Int? {
        val engine = llmInference ?: return null
        return runCatching { engine.sizeInTokens(text) }.getOrNull()
    }

    private fun releaseInferenceLocked() {
        runCatching { llmInference?.close() }
        llmInference = null
        loadedModelPath = null
        activeBackendName = "Standby (no external .task/.bin imported)"
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { releaseInferenceLocked() }
        runCatching { workerExecutor.shutdown() }
    }

    companion object {
        const val MODELS_DIR_NAME = "luna_models"
        const val DEFAULT_MAX_TOKENS = 1024
        const val DEFAULT_MAX_TOP_K = 64
        private val SUPPORTED_EXTENSIONS = setOf("task", "bin", "litertlm")

        fun isSupportedModelFile(fileName: String): Boolean {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            return ext in SUPPORTED_EXTENSIONS
        }
    }
}
