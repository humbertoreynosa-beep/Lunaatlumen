package com.example.data.ai.local

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.AiUiState
import com.example.data.ai.GeminiInferenceBackend
import com.example.data.ai.LumenAiRepository
import com.example.data.ai.LunaContextMessage
import com.example.data.ai.LunaConversationTurn
import com.example.data.ai.LunaTurnPart
import com.google.firebase.ai.type.Schema
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class LunaLocalLlmRuntimeTest {

    private lateinit var context: Context

    private class StubGeminiBackend(
        var failWith: Throwable? = null,
        var replyPrefix: String = "Gemini:"
    ) : GeminiInferenceBackend {
        override fun streamChat(
            systemPrompt: String,
            history: List<LunaContextMessage>,
            userPrompt: String,
            timeoutMs: Long
        ): Flow<String> = flow {
            failWith?.let { throw it }
            emit("$replyPrefix $userPrompt")
        }

        override suspend fun generateStructuredJson(
            systemPrompt: String,
            userPrompt: String,
            history: List<LunaContextMessage>,
            schema: Schema,
            timeoutMs: Long
        ): String {
            failWith?.let { throw it }
            return """{"summary":"Cloud","reply":"Done.","operations":[]}"""
        }

        override suspend fun generateImage(
            prompt: String,
            inputBitmap: Bitmap?,
            aspectRatio: String?,
            timeoutMs: Long
        ): Bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun assetBpeTokenizerLoadsAndRoundTripsSubwords() {
        val tokenizer = LunaBpeTokenizer.fromAssets(context)
        assertEquals(1024, tokenizer.vocabSize)
        assertTrue("Expected >900 BPE merge rules, got ${tokenizer.mergesCount}", tokenizer.mergesCount > 900)

        val sample = "Explain how quantized Kotlin transformer weights run offline."
        val ids = tokenizer.encode(sample, addBos = true, addEos = true)
        assertTrue(ids.size > 6)
        assertEquals(tokenizer.bosId, ids.first())
        assertEquals(tokenizer.eosId, ids.last())

        val decoded = tokenizer.decode(ids, skipSpecialTokens = true)
        assertEquals(sample, decoded)
        assertTrue(tokenizer.countTokens(sample) in 6..sample.length)
    }

    @Test
    fun embeddedTransformerWeightsLoadRunKvCachedInferenceAndRetrieveKnowledge() {
        val runtime = LunaEmbeddedLmRuntime.loadFromAssets(context)
        val cfg = runtime.config

        assertEquals("luna-embedded-transformer-1.0-q8", cfg.modelId)
        assertEquals("decoder-only-rope-swiglu-transformer", cfg.architecture)
        assertEquals("int8_per_row_symmetric", cfg.quantization)
        assertEquals(96, cfg.dModel)
        assertEquals(2, cfg.nLayers)
        assertEquals(4, cfg.nHeads)
        assertTrue("Expected quantized weights > 300KB, got ${cfg.weightsBytes}", cfg.weightsBytes > 300_000L)
        assertTrue("Expected >= 20 knowledge frames", runtime.knowledgeFrames.size >= 20)
        assertEquals(runtime.knowledgeFrames.size, runtime.knowledgeVectorRows)

        val forward = runtime.encodeAndInspect("How can I debug a NullPointerException in Android Compose?")
        assertEquals(96, forward.pooledEmbedding.size)
        assertEquals(cfg.vocabSize, forward.nextTokenLogits.size)
        assertTrue(forward.pooledEmbedding.all { it.isFinite() })
        assertTrue(forward.nextTokenLogits.all { it.isFinite() })
        assertTrue(forward.topIntentConfidence > 0f)

        val promptIds = runtime.tokenizer.encode("Debug Android NullPointerException step by step", addBos = true)
        val generated = runtime.generateAutoregressiveTokens(
            promptTokens = promptIds,
            maxNewTokens = 16,
            temperature = 0.7f,
            topK = 24,
            topP = 0.9f
        )
        assertTrue("Expected autoregressive token decoding to produce non-empty sequence", generated.isNotEmpty())
        assertTrue(generated.all { it in 0 until cfg.vocabSize })

        val matches = runtime.retrieveKnowledge(
            queryEmbedding = forward.pooledEmbedding,
            queryText = "debug NullPointerException Android Compose",
            topK = 3
        )
        assertTrue(matches.isNotEmpty())
        assertTrue(
            "Expected debugging/Kotlin/Compose frame near top, got ${matches.map { it.frame.id }}",
            matches.any { it.frame.domain in setOf("debugging", "kotlin", "android", "ai") }
        )
    }

    @Test
    fun offlineConversationalIntelligenceHandlesMathCodeMultiTurnAndWorkspaceContext() {
        val runtime = LunaEmbeddedLmRuntime.loadFromAssets(context)
        val engine = LunaLocalConversationalIntelligence(runtime)

        // 1. Math & unit conversions
        val mathTurn = engine.generateDialogueTurn(
            systemPrompt = "You are Luna.",
            userPrompt = "What is 15% of 240 plus 18?",
            historyContents = listOf(LunaContextMessage("user", listOf(LunaTurnPart("What is 15% of 240 plus 18?"))))
        )
        assertTrue("Expected 54 in math answer, got: ${mathTurn.reply}", mathTurn.reply.contains("54"))

        val unitTurn = engine.generateDialogueTurn(
            systemPrompt = "You are Luna.",
            userPrompt = "convert 72 F to C",
            historyContents = listOf(LunaContextMessage("user", listOf(LunaTurnPart("convert 72 F to C"))))
        )
        assertTrue("Expected 22.2 in unit answer, got: ${unitTurn.reply}", unitTurn.reply.contains("22.2"))

        // 2. Code synthesis
        val codeTurn = engine.generateDialogueTurn(
            systemPrompt = "You are Luna.",
            userPrompt = "Write a python function for binary search",
            historyContents = listOf(LunaContextMessage("user", listOf(LunaTurnPart("Write a python function for binary search"))))
        )
        assertTrue("Expected def binary_search in code reply, got: ${codeTurn.reply}", codeTurn.reply.contains("def binary_search"))

        // 3. Multi-turn follow-up comprehension without repetition
        val turn1Prompt = "Explain INT8 quantization for local LLMs"
        val turn1 = engine.generateDialogueTurn(
            systemPrompt = "You are Luna.",
            userPrompt = turn1Prompt,
            historyContents = listOf(LunaContextMessage("user", listOf(LunaTurnPart(turn1Prompt))))
        )
        assertTrue(turn1.reply.isNotBlank())

        val turn2 = engine.generateDialogueTurn(
            systemPrompt = "You are Luna.",
            userPrompt = "shorter",
            historyContents = listOf(
                LunaContextMessage("user", listOf(LunaTurnPart(turn1Prompt))),
                LunaContextMessage("model", listOf(LunaTurnPart(turn1.reply))),
                LunaContextMessage("user", listOf(LunaTurnPart("shorter")))
            )
        )
        assertNotEquals(turn1.reply, turn2.reply)
        assertTrue(turn2.reply.contains("TL;DR", ignoreCase = true) || turn2.reply.length < turn1.reply.length)

        val turn3 = engine.generateDialogueTurn(
            systemPrompt = "You are Luna.",
            userPrompt = "why?",
            historyContents = listOf(
                LunaContextMessage("user", listOf(LunaTurnPart(turn1Prompt))),
                LunaContextMessage("model", listOf(LunaTurnPart(turn1.reply))),
                LunaContextMessage("user", listOf(LunaTurnPart("why?")))
            )
        )
        assertNotEquals(turn1.reply, turn3.reply)
        assertNotEquals(turn2.reply, turn3.reply)
        assertTrue(turn3.reply.isNotBlank())

        // 4. Workspace/code inspection grounded in system prompt Code Content
        val sysWithBuggyCode = """
            Active Space: Code
            Active File: id="c1", name="broken.js", type="code"
            Code Content:
            function parseItem(raw) {
              if (raw == null { return null; }
              return JSON.parse(raw);
            }
        """.trimIndent()
        val debugTurn = engine.generateDialogueTurn(
            systemPrompt = sysWithBuggyCode,
            userPrompt = "Why is my code failing?",
            historyContents = listOf(LunaContextMessage("user", listOf(LunaTurnPart("Why is my code failing?"))))
        )
        assertTrue(
            "Expected workspace code diagnostic details, got: ${debugTurn.reply}",
            debugTurn.reply.contains("issue", ignoreCase = true) || debugTurn.reply.contains("Line", ignoreCase = true)
        )
    }

    @Test
    fun localLlmManagerWarmupStreamsAndUpdatesTelemetry(): Unit = runBlocking {
        val manager = LocalLlmManager(context)
        try {
            manager.warmupAndRefresh()
            val initial = manager.status.value
            assertEquals("com.google.mediapipe:tasks-genai:0.10.29", initial.mediaPipeDependency)
            assertEquals("luna-embedded-transformer-1.0-q8", initial.embeddedModelId)
            assertTrue(initial.tokenizerSummary.contains("1024"))
            assertTrue(initial.weightsSummary.contains("INT8"))
            assertTrue(initial.knowledgeFramesCount >= 20)

            val emissions = manager.streamLocalDialogue(
                systemPrompt = "You are Luna.",
                userPrompt = "Compare Jetpack Compose vs XML layouts",
                historyContents = listOf(
                    LunaContextMessage("user", listOf(LunaTurnPart("Compare Jetpack Compose vs XML layouts")))
                )
            ).toList()
            assertTrue(emissions.isNotEmpty())
            assertTrue(emissions.last().isNotBlank())

            val updated = manager.status.value
            assertTrue(updated.lastPromptTokens > 0)
            assertTrue(updated.lastGeneratedTokens > 0)
            assertTrue(updated.lastInferenceTimeMs >= 1L)
            assertTrue(updated.lastTokensPerSecond > 0f)
        } finally {
            manager.close()
        }
    }

    @Test
    fun repositoryRoutesBetweenLocalLlmAutoFailoverAndCloudAuthErrors(): Unit = runBlocking {
        val manager = LocalLlmManager(context)
        try {
            manager.warmupAndRefresh()

            // 1. Forced LOCAL_LLM bypasses cloud backend completely
            val localModeRepo = LumenAiRepository(
                backendOverride = StubGeminiBackend(failWith = IllegalStateException("Cloud disabled for test")),
                localLlmManager = manager,
                connectivityChecker = { true }
            )
            localModeRepo.setEngineMode(AiEngineMode.LOCAL_LLM)
            val localStates = localModeRepo.streamPrompt(
                systemPrompt = "You are Luna.",
                userPrompt = "What is 25 * 4 + 12?"
            ).toList()
            val localSuccess = localStates.lastOrNull() as? AiUiState.Success
            assertNotNull("Expected AiUiState.Success from LOCAL_LLM, got $localStates", localSuccess)
            assertTrue(localSuccess!!.text.contains("112"))

            // 2. AUTO mode while offline routes immediately to local LLM
            val offlineAutoRepo = LumenAiRepository(
                backendOverride = StubGeminiBackend(replyPrefix = "CloudShouldNotRun:"),
                localLlmManager = manager,
                connectivityChecker = { false }
            )
            val offlineStates = offlineAutoRepo.streamPrompt(
                systemPrompt = "You are Luna.",
                userPrompt = "Who are you and what model are you using?"
            ).toList()
            val offlineSuccess = offlineStates.lastOrNull() as? AiUiState.Success
            assertNotNull(offlineSuccess)
            assertFalse(offlineSuccess!!.text.startsWith("CloudShouldNotRun:"))
            assertTrue(offlineSuccess.text.contains("Luna", ignoreCase = true))

            // 3. AUTO mode fails over seamlessly on network-unreachable exception,
            //    but preserves explicit 403 / App Check auth rejections as AiUiState.Error
            val netFailRepo = LumenAiRepository(
                backendOverride = StubGeminiBackend(failWith = IllegalStateException("UnknownHostException: unable to resolve host")),
                localLlmManager = manager,
                connectivityChecker = { true }
            )
            val netFailStates = netFailRepo.streamPrompt(
                systemPrompt = "You are Luna.",
                userPrompt = "Convert 100 km to miles"
            ).toList()
            val netFailSuccess = netFailStates.lastOrNull() as? AiUiState.Success
            assertNotNull("Expected offline failover success, got $netFailStates", netFailSuccess)
            assertTrue(netFailSuccess!!.text.contains("62.1"))

            val authFailRepo = LumenAiRepository(
                backendOverride = StubGeminiBackend(failWith = IllegalStateException("App Check token invalid (403)")),
                localLlmManager = manager,
                connectivityChecker = { true }
            )
            val authStates = authFailRepo.streamPrompt(
                systemPrompt = "You are Luna.",
                userPrompt = "Hello"
            ).toList()
            val authErr = authStates.lastOrNull() as? AiUiState.Error
            assertNotNull("Expected 403 auth error to surface explicitly", authErr)
            assertTrue(authErr!!.message.contains("403"))
        } finally {
            manager.close()
        }
    }
}
