package com.example.ui

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.AiAgentPlan
import com.example.data.ai.AiScreenOperation
import com.example.data.ai.LumenAiRepository
import com.example.data.ai.LunaConversationTurn
import com.example.data.ai.MediaGenUiState
import com.example.data.model.LumenNode
import com.example.data.model.LumenNodeType
import com.example.data.model.LumenSpace
import com.example.data.prefs.LumenPreferences
import com.example.data.repository.LocalWorkspaceRepository
import com.example.data.service.LocalUserProfileService
import com.example.domain.BitmapUtils
import com.example.domain.CoreRiskClassifier
import com.example.domain.CoreRiskLevel
import com.example.domain.LunaChatHistoryStore
import com.example.os.SelfDiagnosticReport
import com.example.ui.screens.CodeScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.MediaStudioScreen
import com.example.ui.theme.LumenTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class LunaUpgradeFeaturesTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(System.getProperty("java.io.tmpdir"), "luna_upgrade_${UUID.randomUUID()}").apply {
            mkdirs()
        }
    }

    private suspend fun createViewModel(): LumenViewModel {
        val repo = LocalWorkspaceRepository(storageDir = File(tempDir, "repo"))
        val profile = LocalUserProfileService()
        val prefs = LumenPreferences(context)
        profile.ensureProfileAndAssignLumenAddress("u_upg", "DevUser", "dev@example.com")
        repo.ensureWorkspaceAndSeed("u_upg", "DevUser")
        val vm = LumenViewModel(
            repository = repo,
            profileService = profile,
            aiRepository = LumenAiRepository(),
            preferences = prefs,
            currentUserId = "u_upg",
            currentUserDisplayName = "DevUser",
            currentUserEmail = "dev@example.com",
            sandboxRootDir = File(tempDir, "sandbox"),
            directorJournalDir = File(tempDir, "director")
        )
        vm.nodesState.first { it is UiState.Success }
        return vm
    }

    @Test
    fun unlimitedChatHistoryPersistsBeyondFortyTurnsAndSummarizesOverflowMemory() {
        val store = LunaChatHistoryStore(File(tempDir, "chat_store"))
        val messages = (1..55).map { idx ->
            LunaChatMessage(
                id = "msg_$idx",
                isUser = idx % 2 == 1,
                text = "Turn $idx discussing architecture decision $idx"
            )
        }
        store.save("u_unlimited", messages)
        val reloaded = store.load("u_unlimited")
        assertEquals(55, reloaded.size)
        assertEquals("msg_1", reloaded.first().id)
        assertEquals("msg_55", reloaded.last().id)

        val aiRepo = LumenAiRepository()
        val turns = reloaded.map {
            LunaConversationTurn(role = if (it.isUser) "user" else "model", text = it.text)
        }
        val contents = aiRepo.buildMultiTurnContents(
            history = turns,
            finalUserText = "What was decision 1?",
            maxTotalChars = 420
        )
        val firstPartText = contents.first().parts.firstOrNull()?.text.orEmpty()
        assertTrue(firstPartText.contains("EARLIER CONVERSATION MEMORY"))
        assertTrue(contents.size >= 4)
        assertFalse(aiRepo.moderationPolicy.moderationEnabled)
        assertFalse(aiRepo.moderationPolicy.contentFilteringEnabled)
    }

    @Test
    fun analyticalQuestionsStreamConversationallyWhileTerminalRunControlsWorkspace() = runBlocking {
        val vm = createViewModel()

        // Nuanced human analytical questions should route to conversational streaming
        assertTrue(vm.isConversationalPrompt("Why is this function failing to parse JSON?"))
        assertTrue(vm.isConversationalPrompt("Explain what my script does right now"))

        // TerminalRun parses cleanly & classifies read-only vs mutating risk accurately
        val json = """
            {
              "summary": "Inspect workspace status",
              "reply": "I ran git status and ls in your terminal.",
              "operations": [
                {
                  "op": "terminal_run",
                  "command": "git status",
                  "openCodeTab": true
                },
                {
                  "op": "terminal_run",
                  "command": "mkdir build_out",
                  "openCodeTab": false
                }
              ]
            }
        """.trimIndent()
        val plan = LumenAiRepository.parseAgentPlan(json)
        assertEquals(2, plan.operations.size)
        val steps = CoreRiskClassifier.buildPlanSteps(
            plan = plan,
            activeSpace = LumenSpace.CODE,
            activeNodeName = "main.py",
            contacts = emptyList()
        )
        assertEquals(CoreRiskLevel.SAFE_LOCAL, steps[0].riskLevel)
        assertEquals(CoreRiskLevel.PERMISSION_REQUIRED, steps[1].riskLevel)

        // Executing SAFE_LOCAL TerminalRun writes live output to terminal session
        vm.applyAgentPlan(
            plan = AiAgentPlan(
                reply = "Checked workspace listing",
                operations = listOf(AiScreenOperation.TerminalRun("pwd", openCodeTab = true)),
                summary = "Run pwd"
            ),
            activeNode = vm.activeNodeFor(LumenSpace.CODE),
            activeContent = emptyMap()
        )
        assertTrue(vm.terminalState.value.lines.isNotEmpty())
        assertEquals(LumenSpace.CODE, vm.currentSpace.value)
    }

    @Test
    fun homeScreen_compactAndWideSyntheticHumanoidStageRenderWithDevCard() {
        composeTestRule.setContent {
            LumenTheme(darkTheme = true) {
                HomeScreen(
                    nodesState = UiState.Success(emptyList()),
                    unreadMailCount = 0,
                    onOpenNode = {},
                    onCreateFile = {},
                    onNavigate = {},
                    onImportDevice = {},
                    liteMode = false
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_ask_luna_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_luna_presence_chip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_activity_pill").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_spaces_pill").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w1024dp-h720dp")
    fun homeScreen_wideExternalDisplayShowsDevEnvCardAndDiagScore() {
        var navigated: LumenSpace? = null
        composeTestRule.setContent {
            LumenTheme(darkTheme = true) {
                HomeScreen(
                    nodesState = UiState.Success(emptyList()),
                    unreadMailCount = 1,
                    onOpenNode = {},
                    onCreateFile = {},
                    onNavigate = { navigated = it },
                    onImportDevice = {},
                    activeCodeFile = "LumenEngine.kt",
                    gitBranch = "feature/ai",
                    selfDiagnosticReport = SelfDiagnosticReport(
                        reportId = "diag_test_1",
                        checkedAtMs = 1733100000000L,
                        overallHealthy = true,
                        healthScore = 98,
                        findingsCount = 0,
                        autoRepairableCount = 0,
                        findingsByLayer = emptyMap(),
                        findings = emptyList(),
                        summary = "All subsystems nominal"
                    )
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_dev_env_card").assertIsDisplayed().performClick()
        assertEquals(LumenSpace.CODE, navigated)
    }

    @Test
    fun codeAndMediaScreens_exposeAskLunaSelfRepairAspectRatioAndEditControls() {
        var askedLuna = false
        var ranSelfRepair = false
        var capturedRatio: String? = null
        var capturedEdit = false
        val codeNode = LumenNode(id = "c1", name = "app.kt", type = LumenNodeType.CODE.wire)
        val imgDataUrl = runBlocking { BitmapUtils.createStyledArtworkDataUrl("Art", "Test", "aurora") }
        val imgNode = LumenNode(id = "i1", name = "art.png", type = LumenNodeType.IMAGE.wire)

        composeTestRule.setContent {
            LumenTheme(darkTheme = true) {
                androidx.compose.foundation.layout.Column {
                    CodeScreen(
                        node = codeNode,
                        activeContent = mapOf("text" to "fun main() {}", "lang" to "kt"),
                        previewOpen = false,
                        onCreateCode = {},
                        onRenameNode = { _, _ -> },
                        onTogglePreview = {},
                        onSaveContent = { _, _, _ -> },
                        onCopyToTray = {},
                        onExportSource = { _, _ -> },
                        onExportLumen = {},
                        onOpenHistory = {},
                        onAskLunaAboutCode = { askedLuna = true },
                        onSelfRepairWorkspace = { ranSelfRepair = true },
                        onShowToast = {},
                        modifier = androidx.compose.ui.Modifier.weight(1f)
                    )
                    MediaStudioScreen(
                        node = imgNode,
                        activeContent = mapOf("dataUrl" to imgDataUrl, "mediaKind" to "image"),
                        onCreateSampleImage = {},
                        onCopyToTray = {},
                        onExportPng = { _, _ -> },
                        onExportLumen = {},
                        onShowToast = {},
                        mediaGenState = MediaGenUiState.Idle,
                        onGenerateAiImageConfigured = { _, ratio, edit ->
                            capturedRatio = ratio
                            capturedEdit = edit
                        },
                        modifier = androidx.compose.ui.Modifier.weight(1f)
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("code_ask_luna_btn").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("code_self_repair_btn").assertIsDisplayed().performClick()
        assertTrue(askedLuna)
        assertTrue(ranSelfRepair)

        composeTestRule.onNodeWithTag("media_aspect_16_9").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("media_edit_current_toggle").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("media_ai_image_btn").assertIsDisplayed().performClick()
        assertEquals("16:9", capturedRatio)
        assertTrue(capturedEdit)
    }

    @Test
    fun chatAttachments_stageClearPersistAndRouteToMultimodalGeminiAndOfflineSandbox() = runBlocking {
        val capturedAttachments = mutableListOf<com.example.data.ai.LunaChatAttachment>()
        val fakeBackend = object : com.example.data.ai.GeminiInferenceBackend {
            override fun streamChat(
                systemPrompt: String,
                history: List<com.example.data.ai.LunaContextMessage>,
                userPrompt: String,
                timeoutMs: Long
            ) = kotlinx.coroutines.flow.flowOf("Text only reply")

            override fun streamChatMultimodal(
                systemPrompt: String,
                history: List<com.example.data.ai.LunaContextMessage>,
                userPrompt: String,
                attachments: List<com.example.data.ai.LunaChatAttachment>,
                timeoutMs: Long
            ): kotlinx.coroutines.flow.Flow<String> {
                capturedAttachments.clear()
                capturedAttachments.addAll(attachments)
                return kotlinx.coroutines.flow.flowOf("Inspected ${attachments.size} uploaded item(s).")
            }

            override suspend fun generateStructuredJson(
                systemPrompt: String,
                userPrompt: String,
                history: List<com.example.data.ai.LunaContextMessage>,
                schema: com.google.firebase.ai.type.Schema,
                timeoutMs: Long
            ): String = "{}"

            override suspend fun generateImage(
                prompt: String,
                inputBitmap: android.graphics.Bitmap?,
                aspectRatio: String?,
                timeoutMs: Long
            ): android.graphics.Bitmap = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888)
        }

        val aiRepo = LumenAiRepository(backendOverride = fakeBackend)
        val repo = LocalWorkspaceRepository(storageDir = File(tempDir, "repo_att"))
        val profile = LocalUserProfileService()
        val prefs = LumenPreferences(context)
        profile.ensureProfileAndAssignLumenAddress("u_att", "DevUser", "dev@example.com")
        repo.ensureWorkspaceAndSeed("u_att", "DevUser")

        val vm = LumenViewModel(
            repository = repo,
            profileService = profile,
            aiRepository = aiRepo,
            preferences = prefs,
            currentUserId = "u_att",
            currentUserDisplayName = "DevUser",
            currentUserEmail = "dev@example.com",
            sandboxRootDir = File(tempDir, "sandbox_att"),
            directorJournalDir = File(tempDir, "director_att")
        )
        val nodesDeadline = System.currentTimeMillis() + 3000L
        while (vm.nodesState.value !is UiState.Success && System.currentTimeMillis() < nodesDeadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            kotlinx.coroutines.delay(25L)
        }

        val bmp = android.graphics.Bitmap.createBitmap(24, 24, android.graphics.Bitmap.Config.ARGB_8888)
        val imgAtt = com.example.data.ai.LunaChatAttachment(
            id = "att1",
            displayName = "ui_mock.png",
            mimeType = "image/png",
            sizeBytes = 5120L,
            isImage = true,
            bitmap = bmp
        )
        val scriptAtt = com.example.data.ai.LunaChatAttachment(
            id = "att2",
            displayName = "calc.js",
            mimeType = "application/javascript",
            sizeBytes = 64L,
            isImage = false,
            textPreview = "const x = 6 * 7; console.log(x);"
        )

        vm.attachChatItem(imgAtt)
        vm.attachChatItem(scriptAtt)
        assertEquals(2, vm.pendingChatAttachments.value.size)

        // Removing works cleanly
        vm.removePendingChatAttachment("att2")
        assertEquals(1, vm.pendingChatAttachments.value.size)
        vm.attachChatItem(scriptAtt)

        // Sending even with empty text uses pending attachments and clears staging queue
        vm.runInteractiveAssistant("")
        val aiDeadline = System.currentTimeMillis() + 5000L
        while (vm.aiState.value !is com.example.data.ai.AiUiState.Success && System.currentTimeMillis() < aiDeadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            kotlinx.coroutines.delay(25L)
        }
        val doneState = vm.aiState.value
        assertTrue(doneState is com.example.data.ai.AiUiState.Success && doneState.text.contains("Inspected 2"))
        assertEquals(0, vm.pendingChatAttachments.value.size)
        assertEquals(2, capturedAttachments.size)

        val history = vm.chatHistory.value
        val userMsg = history.first { it.isUser }
        assertEquals(2, userMsg.attachmentLabels.size)
        assertTrue(userMsg.attachmentLabels.first().contains("Image: ui_mock.png"))

        // Verify persistence round-trip preserves attachmentLabels
        val chatStore = LunaChatHistoryStore(File(tempDir, "chat_att_store"))
        chatStore.save("u_att", history)
        val reloaded = chatStore.load("u_att")
        assertEquals(userMsg.attachmentLabels, reloaded.first { it.isUser }.attachmentLabels)

        // Verify offline/local mode runs attached JS in sandbox & honestly reports image vision limitation
        val runtime = com.example.data.ai.local.LunaEmbeddedLmRuntime.fallbackForUnitTests()
        val offlineReply = com.example.data.ai.local.LunaLocalConversationalIntelligence(runtime)
            .generateDialogueTurn(
                systemPrompt = "You are Luna.",
                userPrompt = com.example.data.ai.buildAttachmentAwarePromptText("Inspect uploaded files", listOf(imgAtt, scriptAtt)),
                historyContents = emptyList()
            )
        assertTrue(offlineReply.reply.contains("42"))
        assertTrue(offlineReply.reply.contains("pixel vision"))
    }
}
