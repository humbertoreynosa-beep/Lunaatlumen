package com.example.data.ai.provider

import com.example.data.ai.LumenAiRepository
import com.example.data.ai.LunaContextMessage
import com.example.data.ai.LunaTurnPart
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ByoModelProviderTest {

    private object ReverseCodec : ByoSecretCodec {
        override fun encrypt(plain: String) = if (plain.isBlank()) "" else "enc(" + plain.reversed() + ")"
        override fun decrypt(stored: String?) =
            stored?.removePrefix("enc(")?.removeSuffix(")")?.reversed().orEmpty()
    }

    private lateinit var server: HttpServer
    private var lastBody = ""
    private var lastAuth = ""
    private val baseUrl get() = "http://127.0.0.1:${server.address.port}"

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { ex ->
            lastBody = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            lastAuth = ex.requestHeaders.getFirst("Authorization").orEmpty()
            when {
                lastBody.contains("force401") -> {
                    val b = "{\"error\":{\"message\":\"bad key\"}}".toByteArray()
                    ex.sendResponseHeaders(401, b.size.toLong()); ex.responseBody.use { it.write(b) }
                }
                lastBody.contains("force400") && lastBody.contains("response_format") -> {
                    val b = "{\"error\":{\"message\":\"unsupported\"}}".toByteArray()
                    ex.sendResponseHeaders(400, b.size.toLong()); ex.responseBody.use { it.write(b) }
                }
                lastBody.contains("\"stream\":true") -> {
                    ex.responseHeaders.add("Content-Type", "text/event-stream")
                    ex.sendResponseHeaders(200, 0)
                    ex.responseBody.use { o ->
                        listOf("Hel", "lo", " world").forEach {
                            o.write("data: {\"choices\":[{\"delta\":{\"content\":\"$it\"}}]}\n\n".toByteArray()); o.flush()
                        }
                        o.write("data: [DONE]\n\n".toByteArray())
                    }
                }
                else -> {
                    val b = "{\"choices\":[{\"message\":{\"content\":\"ok:\\n```json\\n{\\\"reply\\\":\\\"hi\\\",\\\"operations\\\":[]}\\n```\"}}]}".toByteArray()
                    ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.stop(0)

    @Test
    fun urlNormalisationAndValidation() {
        assertEquals("https://api.openai.com/v1/chat/completions", ByoModelConfig("https://api.openai.com/v1", "m").chatCompletionsUrl())
        assertEquals("http://10.0.0.5:11434/v1/chat/completions", ByoModelConfig("http://10.0.0.5:11434/", "m").chatCompletionsUrl())
        assertNull(ByoModelConfig("ftp://h", "m").chatCompletionsUrl())
        assertFalse(ByoModelConfig("http://h", "").isUsable)
        assertFalse(ByoModelConfig("http://h:1/v1", "m", "secret").describe().contains("secret"))
    }

    @Test
    fun streamsCumulativeTextWithBearerAuth() {
        val client = OpenAiCompatibleClient(ByoModelConfig(baseUrl, "m", "sk-test"))
        val seen = mutableListOf<String>()
        val full = client.stream(listOf(ByoChatMessage("user", "hi"))) { seen += it }
        assertEquals("Hello world", full)
        assertEquals(listOf("Hel", "Hello", "Hello world"), seen)
        assertEquals("Bearer sk-test", lastAuth)
    }

    @Test
    fun retriesWithoutResponseFormatOn400AndSurfaces401() {
        val client = OpenAiCompatibleClient(ByoModelConfig(baseUrl, "m"))
        assertTrue(client.complete(listOf(ByoChatMessage("user", "force400")), jsonMode = true).contains("reply"))
        val err = runCatching { client.complete(listOf(ByoChatMessage("user", "force401"))) }.exceptionOrNull()
        assertTrue(err is ByoHttpException && (err as ByoHttpException).code == 401)
        assertTrue(err!!.message!!.contains("bad key"))
    }

    @Test
    fun backendMapsHistoryAndExtractsFencedJson() = runBlocking {
        val backend = ByoModelBackend(ByoModelConfig(baseUrl, "m"))
        val hist = listOf(
            LunaContextMessage("user", listOf(LunaTurnPart("earlier q"))),
            LunaContextMessage("model", listOf(LunaTurnPart("earlier a"))),
            LunaContextMessage("user", listOf(LunaTurnPart("now")))
        )
        assertEquals("Hello world", backend.streamChat("SYS", hist, "now", 10_000).toList().last())
        assertTrue(lastBody.contains("\"assistant\"") && lastBody.contains("\"system\""))
        val json = backend.generateStructuredJson("SYS", "go", emptyList(), LumenAiRepository.agentPlanSchema, 10_000)
        assertEquals("{\"reply\":\"hi\",\"operations\":[]}", json)
        assertTrue(lastBody.contains("code_update") && lastBody.contains("response_format"))
    }

    @Test
    fun routerSwitchesLiveBetweenDefaultAndCustomEndpoint() = runBlocking {
        val dir = File.createTempFile("byo", "d").also { it.delete(); it.mkdirs() }
        val store = ByoModelConfigStore(File(dir, "luna_models/provider.json"), ReverseCodec)
        val default = object : com.example.data.ai.GeminiInferenceBackend {
            override fun streamChat(systemPrompt: String, history: List<LunaContextMessage>, userPrompt: String, timeoutMs: Long) =
                kotlinx.coroutines.flow.flowOf("default")
            override suspend fun generateStructuredJson(systemPrompt: String, userPrompt: String, history: List<LunaContextMessage>, schema: com.google.firebase.ai.type.Schema, timeoutMs: Long) = "{}"
            override suspend fun generateImage(prompt: String, inputBitmap: android.graphics.Bitmap?, aspectRatio: String?, timeoutMs: Long): android.graphics.Bitmap =
                throw UnsupportedOperationException()
        }
        val router = RoutedInferenceBackend(store) { default }
        assertEquals("default", router.streamChat("s", emptyList(), "u", 1000).first())
        store.save(ByoModelConfig(baseUrl, "my-model", "sk-secret"))
        val onDisk = File(dir, "luna_models/provider.json").readText()
        assertFalse(onDisk.contains("sk-secret"))
        assertEquals("sk-secret", store.load()?.apiKey)
        assertEquals("Hel", router.streamChat("s", emptyList(), "u", 5000).first())
        store.clear()
        assertNull(store.load())
        assertEquals("default", router.streamChat("s", emptyList(), "u", 1000).first())
    }
}
