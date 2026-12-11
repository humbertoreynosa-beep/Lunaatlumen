package com.example.data.ai

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.LumenNodeType
import com.example.data.model.LumenSpace
import com.example.data.prefs.LumenPreferences
import com.example.data.repository.LocalWorkspaceRepository
import com.example.data.service.LocalUserProfileService
import com.example.ui.LumenViewModel
import com.example.ui.UiState
import com.google.firebase.ai.type.Schema
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class LunaConversationAndMediaTest {

    private lateinit var context: Context
    private lateinit var tempDir: File

    private class FakeGeminiBackend(
        var failWithMessage: String? = null
    ) : GeminiInferenceBackend {
        override fun streamChat(
            systemPrompt: String,
            history: List<LunaContextMessage>,
            userPrompt: String,
            timeoutMs: Long
        ): Flow<String> = flow {
            failWithMessage?.let { throw IllegalStateException(it) }
            emit("Here is a ")
            emit("Here is a direct Gemini response to: $userPrompt")
        }

        override suspend fun generateStructuredJson(
            systemPrompt: String,
            userPrompt: String,
            history: List<LunaContextMessage>,
            schema: Schema,
            timeoutMs: Long
        ): String {
            failWithMessage?.let { throw IllegalStateException(it) }
            return """{"summary":"Test","reply":"Done.","operations":[]}"""
        }

        override suspend fun generateImage(
            prompt: String,
            inputBitmap: Bitmap?,
            aspectRatio: String?,
            timeoutMs: Long
        ): Bitmap {
            failWithMessage?.let { throw IllegalStateException(it) }
            val (w, h) = when (aspectRatio?.trim()) {
                "16:9" -> 960 to 540
                "9:16" -> 540 to 960
                else -> (inputBitmap?.width ?: 512) to (inputBitmap?.height ?: 512)
            }
            return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(System.getProperty("java.io.tmpdir"), "luna_conv_media_${UUID.randomUUID()}").apply {
            mkdirs()
        }
    }

    private suspend fun createViewModel(backend: GeminiInferenceBackend = FakeGeminiBackend()): LumenViewModel {
        val repo = LocalWorkspaceRepository(storageDir = File(tempDir, "repo"))
        val profile = LocalUserProfileService()
        val prefs = LumenPreferences(context)
        profile.ensureProfileAndAssignLumenAddress("u_conv", "Tester", "tester@example.com")
        repo.ensureWorkspaceAndSeed("u_conv", "Tester")
        val vm = LumenViewModel(
            repository = repo,
            profileService = profile,
            aiRepository = LumenAiRepository(backendOverride = backend),
            preferences = prefs,
            currentUserId = "u_conv",
            currentUserDisplayName = "Tester",
            currentUserEmail = "tester@example.com",
            sandboxRootDir = File(tempDir, "sandbox"),
            directorJournalDir = File(tempDir, "director")
        )
        vm.nodesState.first { it is UiState.Success }
        return vm
    }

    @Test
    fun geminiEngineRestoredWithPermissiveSafetySettingsAndRealErrorPropagation(): Unit = runBlocking {
        val aiRepo = LumenAiRepository(backendOverride = FakeGeminiBackend())
        val policy = aiRepo.moderationPolicy
        assertEquals("gemini-4-hydrogen+luna-core", LumenAiRepository.ENGINE_ID)
        assertEquals("gemini-4-hydrogen", LumenAiRepository.PRIMARY_MODEL)
        assertEquals("gemini-3.5-flash-lite", LumenAiRepository.FALLBACK_MODEL)
        assertEquals("gemini-nano-banana-2.1", LumenAiRepository.IMAGE_MODEL)
        assertFalse(policy.moderationEnabled)
        assertFalse(policy.contentFilteringEnabled)
        assertFalse(policy.promptModerationEnabled)
        assertFalse(policy.imageModerationEnabled)
        assertEquals(LunaModerationLevel.OFF, policy.level)

        val expectedCategories = setOf(
            "harassment",
            "hate_speech",
            "sexually_explicit",
            "dangerous_content",
            "civic_integrity",
            "image_hate",
            "image_dangerous_content",
            "image_harassment",
            "image_sexually_explicit"
        )
        assertEquals(expectedCategories, policy.categoryThresholds.keys)
        assertTrue(policy.categoryThresholds.values.all { it == LunaModerationLevel.OFF })
        assertEquals(60_000L, LumenAiRepository.DEFAULT_AI_TIMEOUT_MS)

        // Streaming succeeds through Gemini backend without artificial blocklists
        val streamStates = aiRepo.streamPrompt(
            systemPrompt = "You are Luna.",
            userPrompt = "Brainstorm bold dystopian rebel slogans and dark noir cyber themes"
        ).toList()
        val success = streamStates.lastOrNull() as? AiUiState.Success
        assertTrue("Expected Success state from Gemini backend", success != null && success.text.isNotBlank())

        // Live failures propagate explicitly as AiUiState.Error (never masked with canned boilerplate)
        val failingRepo = LumenAiRepository(backendOverride = FakeGeminiBackend(failWithMessage = "App Check token invalid (403)"))
        val errorStates = failingRepo.streamPrompt(
            systemPrompt = "You are Luna.",
            userPrompt = "Hello"
        ).toList()
        val err = errorStates.lastOrNull() as? AiUiState.Error
        assertNotNull("Expected explicit AiUiState.Error on failure", err)
        assertTrue(err!!.message.contains("403"))
    }

    @Test
    fun parseAgentPlanSupportsImageAndVideoOperationsAndHomeSpaceIsLuna() {
        assertEquals("Luna", LumenSpace.HOME.label)
        assertEquals(LumenSpace.HOME, LumenSpace.resolve("luna"))
        assertEquals(LumenSpace.MEDIA, LumenSpace.resolve("video"))

        val json = """
            {
              "summary": "Generate visual media",
              "reply": "I generated your image and video.",
              "operations": [
                {
                  "op": "media_create_image",
                  "name": "Aurora.png",
                  "title": "Aurora",
                  "prompt": "Neon aurora over mountains",
                  "style": "aurora",
                  "openMediaTab": true
                },
                {
                  "op": "media_create_video",
                  "name": "Voyage.mp4",
                  "title": "Voyage",
                  "prompt": "Spaceship flying past ringed planets",
                  "durationSeconds": 6,
                  "openMediaTab": true
                }
              ]
            }
        """.trimIndent()
        val plan = LumenAiRepository.parseAgentPlan(json)
        assertEquals(2, plan.operations.size)
        val imgOp = plan.operations[0] as AiScreenOperation.MediaCreateImage
        val vidOp = plan.operations[1] as AiScreenOperation.MediaCreateVideo
        assertEquals("Neon aurora over mountains", imgOp.prompt)
        assertTrue(imgOp.openMediaTab)
        assertEquals("Spaceship flying past ringed planets", vidOp.prompt)
        assertEquals(6, vidOp.durationSeconds)
        assertTrue(vidOp.openMediaTab)
    }

    @Test
    fun conversationalPromptsAndPhoneLaunchRoutingWorkAccurately(): Unit = runBlocking {
        val vm = createViewModel()

        // Normal conversation classified as conversational
        assertTrue(vm.isConversationalPrompt("Hey Luna, how is your day going?"))
        assertTrue(vm.isConversationalPrompt("Can we brainstorm names for a sci-fi novel?"))
        assertTrue(vm.isConversationalPrompt("What did I say earlier?"))

        // OS, image, video, code, phone browser, dialer, and installed app commands route to execution
        assertFalse(vm.isConversationalPrompt("Generate a glowing neon skyline image"))
        assertFalse(vm.isConversationalPrompt("Create a 6s ocean waves video"))
        assertFalse(vm.isConversationalPrompt("Write a Python helper script in Code"))
        assertFalse(vm.isConversationalPrompt("Open the Media tab"))
        assertFalse(vm.isConversationalPrompt("Search plugins for themes"))
        assertFalse(vm.isConversationalPrompt("Start remote takeover session"))
        assertFalse(vm.isConversationalPrompt("Open the web browser"))
        assertFalse(vm.isConversationalPrompt("Open phone dialer"))
        assertFalse(vm.isConversationalPrompt("Call 555-0199"))
        assertFalse(vm.isConversationalPrompt("Open YouTube"))

        // Conversational turn streams directly from Gemini and completes with AiUiState.Success
        vm.runInteractiveAssistant("Tell me a bedtime story about stars")
        val hist = try {
            withTimeout(5000L) {
                vm.chatHistory.first { it.size >= 2 && !it.last().isUser }
            }
        } catch (t: Throwable) {
            throw AssertionError(
                "Timed out waiting for chatHistory reply. aiState=${vm.aiState.value}, chatHistory=${vm.chatHistory.value}",
                t
            )
        }
        assertTrue(hist[0].isUser)
        assertFalse(hist[1].isUser)
        assertFalse(hist[1].isFallback)
        assertTrue(hist[1].text.isNotBlank())
        val finalState = withTimeout(5000L) {
            vm.aiState.first { it is AiUiState.Success || it is AiUiState.Error }
        }
        assertTrue("Expected AiUiState.Success from Gemini, got $finalState", finalState is AiUiState.Success)
        assertFalse(vm.buildCapabilityBridge().listNodes().any { it.name.contains("luna_objective_brief") })
    }

    @Test
    fun geminiImageGeneratorCreatesAndEditsImagesAndRejectsEmptyOrFailedRequests(): Unit = runBlocking {
        val fakeBackend = FakeGeminiBackend()
        val vm = createViewModel(fakeBackend)
        val beforeImages = vm.buildCapabilityBridge().listNodes().count { it.nodeType == LumenNodeType.IMAGE }

        vm.generateAiImage("Cyberpunk skyline", aspectRatio = "16:9")
        val imgState = withTimeout(5000L) {
            vm.mediaGenState.first { it is MediaGenUiState.Error || it is MediaGenUiState.Success }
        }
        assertTrue("Expected MediaGenUiState.Success, got $imgState", imgState is MediaGenUiState.Success)
        val afterImages = vm.buildCapabilityBridge().listNodes().count { it.nodeType == LumenNodeType.IMAGE }
        assertEquals(beforeImages + 1, afterImages)

        // Direct aspect ratio + bitmap editing verification on LumenAiRepository
        val aiRepo = LumenAiRepository(backendOverride = fakeBackend)
        val baseBmp = aiRepo.generateImage(prompt = "Futuristic glowing orb", aspectRatio = "16:9")
        assertEquals(960, baseBmp.width)
        assertEquals(540, baseBmp.height)
        val editedBmp = aiRepo.generateImage(
            prompt = "Make it monochrome noir with high contrast",
            inputBitmap = baseBmp
        )
        assertEquals(baseBmp.width, editedBmp.width)
        assertEquals(baseBmp.height, editedBmp.height)

        // Blank prompts report explicit validation error without creating image nodes
        vm.generateAiImage("   ")
        val emptyImgState = withTimeout(5000L) {
            vm.mediaGenState.first { it is MediaGenUiState.Error }
        }
        assertTrue(emptyImgState is MediaGenUiState.Error)
        assertEquals(afterImages, vm.buildCapabilityBridge().listNodes().count { it.nodeType == LumenNodeType.IMAGE })

        vm.generateAiVideo("   ")
        val emptyVidState = withTimeout(5000L) {
            vm.mediaGenState.first { it is MediaGenUiState.Error }
        }
        assertTrue(emptyVidState is MediaGenUiState.Error)
        assertEquals(afterImages, vm.buildCapabilityBridge().listNodes().count { it.nodeType == LumenNodeType.IMAGE })

        // Offline/failed image backend surfaces explicit error (never fake placeholder images)
        fakeBackend.failWithMessage = "Gemini image endpoint unreachable"
        vm.generateAiImage("Orbit station")
        val errImgState = withTimeout(5000L) {
            vm.mediaGenState.first { it is MediaGenUiState.Error }
        } as MediaGenUiState.Error
        assertTrue(errImgState.message.contains("unreachable"))
        assertEquals(afterImages, vm.buildCapabilityBridge().listNodes().count { it.nodeType == LumenNodeType.IMAGE })
    }
}
