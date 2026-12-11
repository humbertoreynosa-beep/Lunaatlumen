package com.example.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.data.ai.AiScreenOperation
import com.example.data.ai.AiUiState
import com.example.data.model.LumenContact
import com.example.data.model.LumenSpace
import com.example.domain.AuthorizationCategory
import com.example.domain.AuthorizationStatus
import com.example.domain.AutonomousMissionState
import com.example.domain.AutonomyPhase
import com.example.domain.AutonomyPolicy
import com.example.domain.CoreOrchestrationState
import com.example.domain.CorePlannedStep
import com.example.domain.CoreRiskClassifier
import com.example.domain.CoreRiskLevel
import com.example.domain.CoreStepStatus
import com.example.ui.components.LumenFloatingSpacesOverlay
import com.example.ui.theme.LumenTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LumenCoreOverlayComposeTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun floatingSpacesGrid_displaysElevatedSpaceTilesAndModeTabs() {
        var switchedTo: RingMode? = null
        var navigatedTo: LumenSpace? = null

        composeTestRule.setContent {
            LumenTheme {
                LumenFloatingSpacesOverlay(
                    mode = RingMode.SPACES,
                    currentSpace = LumenSpace.DOCS,
                    spaceFileSummary = { sp -> "${sp.label} live" },
                    activeFileName = "Launch Brief",
                    activeCellRef = "A1",
                    coreState = CoreOrchestrationState.Idle,
                    aiState = AiUiState.Idle,
                    aiLastAction = null,
                    actionsTaken = emptyList(),
                    canUndoAi = false,
                    alwaysPreviewPlan = false,
                    shareResult = null,
                    contacts = emptyList(),
                    onDismiss = {},
                    onSwitchMode = { switchedTo = it },
                    onNavigate = { navigatedTo = it },
                    onCreateFile = {},
                    onImportDevice = {},
                    onComposeMail = {},
                    onOpenPalette = {},
                    onOpenFan = {},
                    onOpenSettings = {},
                    onRunAction = { _, _ -> },
                    onStopAi = {},
                    onApplyAiResult = {},
                    onUndoAi = {},
                    onToggleAlwaysPreview = {},
                    onToggleCoreStep = {},
                    onSelectCoreStepContact = { _, _ -> },
                    onQuickAddCoreContact = { _, _, _ -> },
                    onApproveCorePlan = {},
                    onCancelCorePlan = {},
                    onPickShareContact = { _, _ -> },
                    onQuickAddAndShare = { _, _, _ -> },
                    onShareViaDeviceApps = { _, _ -> },
                    onUpdateContactEmailAndRetry = { _, _, _ -> },
                    onClearShareResult = {},
                    onAddTray = {}
                )
            }
        }

        composeTestRule.onNodeWithText("FLOATING SPACES").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ring_item_go_home").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ring_item_go_docs").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ring_item_go_sheets").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ring_item_go_mail").assertIsDisplayed()

        composeTestRule.onNodeWithTag("ring_item_go_sheets").performClick()
        assertEquals(LumenSpace.SHEETS, navigatedTo)

        composeTestRule.onNodeWithTag("orb_mode_core").performClick()
        assertEquals(RingMode.CORE, switchedTo)
    }

    @Test
    fun coreMode_displaysPermissionGateAndTriggersApproveAndCancel() {
        val john = LumenContact(id = "c1", name = "John Miller", email = "john@lumen.com")
        val step = CoreRiskClassifier.classifyOperation(
            id = "step_0",
            op = AiScreenOperation.ShareWithContact("John", "Review draft"),
            activeSpace = LumenSpace.DOCS,
            activeNodeName = "Q4 Strategy",
            contacts = listOf(john)
        )
        var approved = false
        var toggledStepId: String? = null

        composeTestRule.setContent {
            LumenTheme {
                LumenFloatingSpacesOverlay(
                    mode = RingMode.CORE,
                    currentSpace = LumenSpace.DOCS,
                    spaceFileSummary = { "" },
                    activeFileName = "Q4 Strategy",
                    activeCellRef = "A1",
                    coreState = CoreOrchestrationState.AwaitingApproval(
                        intent = "share this with John",
                        summary = "Share Q4 Strategy with John",
                        steps = listOf(step),
                        requiresPermission = true,
                        approvalReason = "External transmission requires approval"
                    ),
                    aiState = AiUiState.Idle,
                    aiLastAction = null,
                    actionsTaken = emptyList(),
                    canUndoAi = false,
                    alwaysPreviewPlan = false,
                    shareResult = null,
                    contacts = listOf(john),
                    onDismiss = {},
                    onSwitchMode = {},
                    onNavigate = {},
                    onCreateFile = {},
                    onImportDevice = {},
                    onComposeMail = {},
                    onOpenPalette = {},
                    onOpenFan = {},
                    onOpenSettings = {},
                    onRunAction = { _, _ -> },
                    onStopAi = {},
                    onApplyAiResult = {},
                    onUndoAi = {},
                    onToggleAlwaysPreview = {},
                    onToggleCoreStep = { toggledStepId = it },
                    onSelectCoreStepContact = { _, _ -> },
                    onQuickAddCoreContact = { _, _, _ -> },
                    onApproveCorePlan = { approved = true },
                    onCancelCorePlan = {},
                    onPickShareContact = { _, _ -> },
                    onQuickAddAndShare = { _, _, _ -> },
                    onShareViaDeviceApps = { _, _ -> },
                    onUpdateContactEmailAndRetry = { _, _, _ -> },
                    onClearShareResult = {},
                    onAddTray = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("lumen_core_panel").assertIsDisplayed()
        composeTestRule.onNodeWithTag("core_approval_card").assertIsDisplayed()
        composeTestRule.onNodeWithText("Needs Permission").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("External Access").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("core_step_toggle_step_0").performScrollTo().performClick()
        assertEquals("step_0", toggledStepId)

        composeTestRule.onNodeWithTag("core_approve_run_btn").performScrollTo().performClick()
        assertTrue(approved)
    }

    @Test
    fun coreMode_displaysRecoveryCardAndTriggersResumeReplanRollbackAndDiscard() {
        var retried = false
        var replanned = false
        var skipped = false
        var rolledBack = false
        var discarded = false

        val doneStep = CorePlannedStep(
            id = "s1",
            operation = AiScreenOperation.CapabilityCall("fs.read_tree"),
            title = "Read workspace tree",
            detail = "path=/",
            toolLabel = "Files",
            status = CoreStepStatus.DONE
        )
        val failedStep = CorePlannedStep(
            id = "s2",
            operation = AiScreenOperation.CapabilityCall("proc.spawn", mapOf("command" to "cat missing.txt")),
            title = "Run sandbox command",
            detail = "cat missing.txt",
            toolLabel = "Sandbox",
            riskLevel = CoreRiskLevel.PERMISSION_REQUIRED,
            authCategory = AuthorizationCategory.SENSITIVE_ACTION,
            authStatus = AuthorizationStatus.GRANTED,
            status = CoreStepStatus.FAILED,
            lastError = "Process failed (code 1): No such file"
        )

        composeTestRule.setContent {
            LumenTheme {
                LumenFloatingSpacesOverlay(
                    mode = RingMode.CORE,
                    currentSpace = LumenSpace.CODE,
                    spaceFileSummary = { "" },
                    activeFileName = "main.js",
                    activeCellRef = "A1",
                    coreState = CoreOrchestrationState.RecoveryNeeded(
                        taskId = "task_rec_1",
                        intent = "Inspect and build",
                        summary = "Build verification pipeline",
                        reason = "Step #2 failed: Process failed (code 1): No such file",
                        steps = listOf(doneStep, failedStep),
                        failedStepIndex = 1,
                        cycle = 2,
                        baselineSnapshotId = "snap_baseline_1",
                        interruptedByRestart = false
                    ),
                    aiState = AiUiState.Idle,
                    aiLastAction = null,
                    actionsTaken = emptyList(),
                    canUndoAi = false,
                    alwaysPreviewPlan = false,
                    shareResult = null,
                    contacts = emptyList(),
                    onDismiss = {},
                    onSwitchMode = {},
                    onNavigate = {},
                    onCreateFile = {},
                    onImportDevice = {},
                    onComposeMail = {},
                    onOpenPalette = {},
                    onOpenFan = {},
                    onOpenSettings = {},
                    onRunAction = { _, _ -> },
                    onStopAi = {},
                    onApplyAiResult = {},
                    onUndoAi = {},
                    onToggleAlwaysPreview = {},
                    onToggleCoreStep = {},
                    onSelectCoreStepContact = { _, _ -> },
                    onQuickAddCoreContact = { _, _, _ -> },
                    onApproveCorePlan = {},
                    onCancelCorePlan = {},
                    onResumeCorePlan = { retried = true },
                    onReplanCorePlan = { replanned = true },
                    onSkipCoreStepAndResume = { skipped = true },
                    onRollbackCoreSnapshot = { rolledBack = true },
                    onDismissRecovery = { discarded = true },
                    onPickShareContact = { _, _ -> },
                    onQuickAddAndShare = { _, _, _ -> },
                    onShareViaDeviceApps = { _, _ -> },
                    onUpdateContactEmailAndRetry = { _, _, _ -> },
                    onClearShareResult = {},
                    onAddTray = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("core_recovery_card").assertIsDisplayed()
        composeTestRule.onNodeWithText("Recovery Needed · Cycle 2").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("core_recover_retry_btn").performScrollTo().performClick()
        assertTrue(retried)
        composeTestRule.onNodeWithTag("core_recover_replan_btn").performScrollTo().performClick()
        assertTrue(replanned)
        composeTestRule.onNodeWithTag("core_recover_skip_btn").performScrollTo().performClick()
        assertTrue(skipped)
        composeTestRule.onNodeWithTag("core_recover_rollback_btn").performScrollTo().performClick()
        assertTrue(rolledBack)
        composeTestRule.onNodeWithTag("core_recover_discard_btn").performScrollTo().performClick()
        assertTrue(discarded)
    }

    @Test
    fun coreMode_displaysAutonomyDockAndTriggersPolicyWatchersAndKillSwitch() {
        var selectedPolicy: AutonomyPolicy? = null
        var paused = false
        var killed = false
        var toggledWatcher: String? = null

        composeTestRule.setContent {
            LumenTheme {
                LumenFloatingSpacesOverlay(
                    mode = RingMode.CORE,
                    currentSpace = LumenSpace.CODE,
                    spaceFileSummary = { "" },
                    activeFileName = "main.js",
                    activeCellRef = "A1",
                    coreState = CoreOrchestrationState.Idle,
                    aiState = AiUiState.Idle,
                    aiLastAction = null,
                    actionsTaken = emptyList(),
                    canUndoAi = false,
                    alwaysPreviewPlan = false,
                    shareResult = null,
                    contacts = emptyList(),
                    onDismiss = {},
                    onSwitchMode = {},
                    onNavigate = {},
                    onCreateFile = {},
                    onImportDevice = {},
                    onComposeMail = {},
                    onOpenPalette = {},
                    onOpenFan = {},
                    onOpenSettings = {},
                    onRunAction = { _, _ -> },
                    onStopAi = {},
                    onApplyAiResult = {},
                    onUndoAi = {},
                    onToggleAlwaysPreview = {},
                    onToggleCoreStep = {},
                    onSelectCoreStepContact = { _, _ -> },
                    onQuickAddCoreContact = { _, _, _ -> },
                    onApproveCorePlan = {},
                    onCancelCorePlan = {},
                    onPickShareContact = { _, _ -> },
                    onQuickAddAndShare = { _, _, _ -> },
                    onShareViaDeviceApps = { _, _ -> },
                    onUpdateContactEmailAndRetry = { _, _, _ -> },
                    onClearShareResult = {},
                    onAddTray = {},
                    autonomousState = AutonomousMissionState(
                        missionId = "auto_ui_1",
                        goal = "Audit workspace health",
                        phase = AutonomyPhase.RUNNING,
                        policy = AutonomyPolicy.BOUNDED_WORKSPACE,
                        currentRound = 1,
                        operationsExecuted = 2
                    ),
                    onSetAutonomyPolicy = { selectedPolicy = it },
                    onStartAutonomousMission = {},
                    onPauseAutonomousMission = { paused = true },
                    onEmergencyKillAutonomous = { killed = true },
                    onToggleAutonomousWatcher = { toggledWatcher = it }
                )
            }
        }

        composeTestRule.onNodeWithTag("core_autonomy_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("autonomy_policy_safe_local_only").performScrollTo().performClick()
        assertEquals(AutonomyPolicy.SAFE_LOCAL_ONLY, selectedPolicy)

        composeTestRule.onNodeWithTag("autonomy_watcher_snapshot_guard").performScrollTo().performClick()
        assertEquals("snapshot_guard", toggledWatcher)

        composeTestRule.onNodeWithTag("autonomy_pause_resume_btn").performScrollTo().performClick()
        assertTrue(paused)

        composeTestRule.onNodeWithTag("autonomy_stop_btn").performScrollTo().performClick()
        assertTrue(killed)
    }

    @Test
    fun coreMode_displaysConversationHistoryAndClearsOnClick() {
        var cleared = false
        val history = listOf(
            LunaChatMessage(id = "m1", isUser = true, text = "Can you remember code alpha-7?"),
            LunaChatMessage(id = "m2", isUser = false, text = "Yes, noted alpha-7 locally.", isFallback = true)
        )

        composeTestRule.setContent {
            LumenTheme {
                LumenFloatingSpacesOverlay(
                    mode = RingMode.CORE,
                    currentSpace = LumenSpace.HOME,
                    spaceFileSummary = { "" },
                    activeFileName = null,
                    activeCellRef = "A1",
                    coreState = CoreOrchestrationState.Idle,
                    aiState = AiUiState.Idle,
                    aiLastAction = null,
                    actionsTaken = emptyList(),
                    canUndoAi = false,
                    alwaysPreviewPlan = false,
                    shareResult = null,
                    contacts = emptyList(),
                    onDismiss = {},
                    onSwitchMode = {},
                    onNavigate = {},
                    onCreateFile = {},
                    onImportDevice = {},
                    onComposeMail = {},
                    onOpenPalette = {},
                    onOpenFan = {},
                    onOpenSettings = {},
                    onRunAction = { _, _ -> },
                    onStopAi = {},
                    onApplyAiResult = {},
                    onUndoAi = {},
                    onToggleAlwaysPreview = {},
                    onToggleCoreStep = {},
                    onSelectCoreStepContact = { _, _ -> },
                    onQuickAddCoreContact = { _, _, _ -> },
                    onApproveCorePlan = {},
                    onCancelCorePlan = {},
                    onPickShareContact = { _, _ -> },
                    onQuickAddAndShare = { _, _, _ -> },
                    onShareViaDeviceApps = { _, _ -> },
                    onUpdateContactEmailAndRetry = { _, _, _ -> },
                    onClearShareResult = {},
                    onAddTray = {},
                    chatHistory = history,
                    onClearChatHistory = { cleared = true }
                )
            }
        }

        composeTestRule.onNodeWithTag("luna_chat_history").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Can you remember code alpha-7?").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Yes, noted alpha-7 locally.").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("luna_chat_clear_btn").performScrollTo().performClick()
        assertTrue(cleared)
    }

    @Test
    fun coreMode_defaultsToCalmStarterAndExpandsToolsOnTap() {
        composeTestRule.setContent {
            LumenTheme {
                LumenFloatingSpacesOverlay(
                    mode = RingMode.CORE,
                    currentSpace = LumenSpace.HOME,
                    spaceFileSummary = { "" },
                    activeFileName = null,
                    activeCellRef = "A1",
                    coreState = CoreOrchestrationState.Idle,
                    aiState = AiUiState.Idle,
                    aiLastAction = null,
                    actionsTaken = emptyList(),
                    canUndoAi = false,
                    alwaysPreviewPlan = false,
                    shareResult = null,
                    contacts = emptyList(),
                    onDismiss = {},
                    onSwitchMode = {},
                    onNavigate = {},
                    onCreateFile = {},
                    onImportDevice = {},
                    onComposeMail = {},
                    onOpenPalette = {},
                    onOpenFan = {},
                    onOpenSettings = {},
                    onRunAction = { _, _ -> },
                    onStopAi = {},
                    onApplyAiResult = {},
                    onUndoAi = {},
                    onToggleAlwaysPreview = {},
                    onToggleCoreStep = {},
                    onSelectCoreStepContact = { _, _ -> },
                    onQuickAddCoreContact = { _, _, _ -> },
                    onApproveCorePlan = {},
                    onCancelCorePlan = {},
                    onPickShareContact = { _, _ -> },
                    onQuickAddAndShare = { _, _, _ -> },
                    onShareViaDeviceApps = { _, _ -> },
                    onUpdateContactEmailAndRetry = { _, _, _ -> },
                    onClearShareResult = {},
                    onAddTray = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("luna_starter_card").assertIsDisplayed()
        composeTestRule.onNodeWithText("System Command & Dialogue").assertIsDisplayed()
        composeTestRule.onNodeWithTag("luna_open_activity_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("luna_tools_drawer").assertDoesNotExist()

        composeTestRule.onNodeWithTag("luna_tools_toggle_btn").performClick()
        composeTestRule.onNodeWithTag("luna_tools_drawer").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("luna_quick_browser_btn").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("luna_quick_dialer_btn").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("luna_quick_settings_btn").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("luna_squad_telemetry_card").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun coreMode_quickPhoneLaunchersTriggerBrowserAndDialerCommands() {
        val sentPrompts = mutableListOf<String>()

        composeTestRule.setContent {
            LumenTheme {
                LumenFloatingSpacesOverlay(
                    mode = RingMode.CORE,
                    currentSpace = LumenSpace.HOME,
                    spaceFileSummary = { "" },
                    activeFileName = null,
                    activeCellRef = "A1",
                    coreState = CoreOrchestrationState.Idle,
                    aiState = AiUiState.Idle,
                    aiLastAction = null,
                    actionsTaken = emptyList(),
                    canUndoAi = false,
                    alwaysPreviewPlan = false,
                    shareResult = null,
                    contacts = emptyList(),
                    onDismiss = {},
                    onSwitchMode = {},
                    onNavigate = {},
                    onCreateFile = {},
                    onImportDevice = {},
                    onComposeMail = {},
                    onOpenPalette = {},
                    onOpenFan = {},
                    onOpenSettings = {},
                    onRunAction = { _, prompt -> sentPrompts.add(prompt) },
                    onStopAi = {},
                    onApplyAiResult = {},
                    onUndoAi = {},
                    onToggleAlwaysPreview = {},
                    onToggleCoreStep = {},
                    onSelectCoreStepContact = { _, _ -> },
                    onQuickAddCoreContact = { _, _, _ -> },
                    onApproveCorePlan = {},
                    onCancelCorePlan = {},
                    onPickShareContact = { _, _ -> },
                    onQuickAddAndShare = { _, _, _ -> },
                    onShareViaDeviceApps = { _, _ -> },
                    onUpdateContactEmailAndRetry = { _, _, _ -> },
                    onClearShareResult = {},
                    onAddTray = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("luna_tools_toggle_btn").performClick()
        composeTestRule.onNodeWithTag("luna_quick_browser_btn").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("luna_quick_dialer_btn").performScrollTo().performClick()

        assertTrue(sentPrompts.contains("Open my web browser"))
        assertTrue(sentPrompts.contains("Open the phone dialer"))
    }

    @Test
    fun coreMode_toolsDrawerDisplaysLocalLlmEngineCardAndSwitchesMode() {
        var selectedMode: com.example.data.ai.local.AiEngineMode? = null
        var importClicked = false

        composeTestRule.setContent {
            LumenTheme {
                LumenFloatingSpacesOverlay(
                    mode = RingMode.CORE,
                    currentSpace = LumenSpace.HOME,
                    spaceFileSummary = { "" },
                    activeFileName = null,
                    activeCellRef = "A1",
                    coreState = CoreOrchestrationState.Idle,
                    aiState = AiUiState.Idle,
                    aiLastAction = null,
                    actionsTaken = emptyList(),
                    canUndoAi = false,
                    alwaysPreviewPlan = false,
                    shareResult = null,
                    contacts = emptyList(),
                    onDismiss = {},
                    onSwitchMode = {},
                    onNavigate = {},
                    onCreateFile = {},
                    onImportDevice = {},
                    onComposeMail = {},
                    onOpenPalette = {},
                    onOpenFan = {},
                    onOpenSettings = {},
                    onRunAction = { _, _ -> },
                    onStopAi = {},
                    onApplyAiResult = {},
                    onUndoAi = {},
                    onToggleAlwaysPreview = {},
                    onToggleCoreStep = {},
                    onSelectCoreStepContact = { _, _ -> },
                    onQuickAddCoreContact = { _, _, _ -> },
                    onApproveCorePlan = {},
                    onCancelCorePlan = {},
                    onPickShareContact = { _, _ -> },
                    onQuickAddAndShare = { _, _, _ -> },
                    onShareViaDeviceApps = { _, _ -> },
                    onUpdateContactEmailAndRetry = { _, _, _ -> },
                    onClearShareResult = {},
                    onAddTray = {},
                    aiEngineMode = com.example.data.ai.local.AiEngineMode.AUTO,
                    localInferenceStatus = com.example.data.ai.local.LocalInferenceStatus(),
                    onSetAiEngineMode = { selectedMode = it },
                    onImportLocalModel = { importClicked = true }
                )
            }
        }

        composeTestRule.onNodeWithTag("luna_tools_toggle_btn").performClick()
        composeTestRule.onNodeWithTag("luna_local_lm_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("ai_mode_local_llm").performScrollTo().performClick()
        assertEquals(com.example.data.ai.local.AiEngineMode.LOCAL_LLM, selectedMode)

        composeTestRule.onNodeWithTag("luna_import_local_model_btn").performScrollTo().performClick()
        assertTrue(importClicked)
    }

    @Test
    fun coreMode_toolsDrawerDisplaysPersistentMemoryCalibrationAndDeletesEntry() {
        var deletedKey: String? = null
        val memories = listOf(
            com.example.os.LocalMemoryEntry(
                key = "pref.concise_kotlin",
                value = "Prefer concise Kotlin snippets without boilerplate.",
                category = com.example.os.MemoryCategory.PREFERENCE.wire,
                pinned = true
            )
        )

        composeTestRule.setContent {
            LumenTheme {
                LumenFloatingSpacesOverlay(
                    mode = RingMode.CORE,
                    currentSpace = LumenSpace.CODE,
                    spaceFileSummary = { "" },
                    activeFileName = "main.js",
                    activeCellRef = "A1",
                    coreState = CoreOrchestrationState.Idle,
                    aiState = AiUiState.Idle,
                    aiLastAction = null,
                    actionsTaken = emptyList(),
                    canUndoAi = false,
                    alwaysPreviewPlan = false,
                    shareResult = null,
                    contacts = emptyList(),
                    onDismiss = {},
                    onSwitchMode = {},
                    onNavigate = {},
                    onCreateFile = {},
                    onImportDevice = {},
                    onComposeMail = {},
                    onOpenPalette = {},
                    onOpenFan = {},
                    onOpenSettings = {},
                    onRunAction = { _, _ -> },
                    onStopAi = {},
                    onApplyAiResult = {},
                    onUndoAi = {},
                    onToggleAlwaysPreview = {},
                    onToggleCoreStep = {},
                    onSelectCoreStepContact = { _, _ -> },
                    onQuickAddCoreContact = { _, _, _ -> },
                    onApproveCorePlan = {},
                    onCancelCorePlan = {},
                    onPickShareContact = { _, _ -> },
                    onQuickAddAndShare = { _, _, _ -> },
                    onShareViaDeviceApps = { _, _ -> },
                    onUpdateContactEmailAndRetry = { _, _, _ -> },
                    onClearShareResult = {},
                    onAddTray = {},
                    localInferenceStatus = com.example.data.ai.local.LocalInferenceStatus(
                        longTermMemoryCount = 1,
                        lastCertaintyTier = "verified",
                        lastVerificationSummary = "Verified in sandbox in 2 run(s)"
                    ),
                    longTermMemories = memories,
                    onDeleteLongTermMemory = { deletedKey = it }
                )
            }
        }

        composeTestRule.onNodeWithTag("luna_tools_toggle_btn").performClick()
        composeTestRule.onNodeWithTag("luna_long_term_memory_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Memory & Calibration: 1 persisted · certainty=verified").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("luna_forget_mem_pref.concise_kotlin").performScrollTo().performClick()
        assertEquals("pref.concise_kotlin", deletedKey)
    }

    @Test
    fun coreMode_plusButtonOpensUploadMenuStagesPreviewsAndRemovesAttachments() {
        var pickedImage = false
        var pickedFile = false
        var removedId: String? = null
        var sentCount = 0

        val bmp = android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888)
        val pending = listOf(
            com.example.data.ai.LunaChatAttachment(
                id = "att_img_1",
                displayName = "diagram.png",
                mimeType = "image/png",
                sizeBytes = 4096L,
                isImage = true,
                bitmap = bmp
            ),
            com.example.data.ai.LunaChatAttachment(
                id = "att_file_1",
                displayName = "notes.md",
                mimeType = "text/markdown",
                sizeBytes = 2048L,
                isImage = false,
                textPreview = "# Notes"
            )
        )
        val history = listOf(
            LunaChatMessage(
                id = "m_att_1",
                isUser = true,
                text = "Check this diagram",
                attachmentLabels = listOf("Image: diagram.png (4 KB)")
            )
        )

        composeTestRule.setContent {
            LumenTheme {
                LumenFloatingSpacesOverlay(
                    mode = RingMode.CORE,
                    currentSpace = LumenSpace.HOME,
                    spaceFileSummary = { "" },
                    activeFileName = null,
                    activeCellRef = "A1",
                    coreState = CoreOrchestrationState.Idle,
                    aiState = AiUiState.Idle,
                    aiLastAction = null,
                    actionsTaken = emptyList(),
                    canUndoAi = false,
                    alwaysPreviewPlan = false,
                    shareResult = null,
                    contacts = emptyList(),
                    onDismiss = {},
                    onSwitchMode = {},
                    onNavigate = {},
                    onCreateFile = {},
                    onImportDevice = {},
                    onComposeMail = {},
                    onOpenPalette = {},
                    onOpenFan = {},
                    onOpenSettings = {},
                    onRunAction = { _, _ -> sentCount++ },
                    onStopAi = {},
                    onApplyAiResult = {},
                    onUndoAi = {},
                    onToggleAlwaysPreview = {},
                    onToggleCoreStep = {},
                    onSelectCoreStepContact = { _, _ -> },
                    onQuickAddCoreContact = { _, _, _ -> },
                    onApproveCorePlan = {},
                    onCancelCorePlan = {},
                    onPickShareContact = { _, _ -> },
                    onQuickAddAndShare = { _, _, _ -> },
                    onShareViaDeviceApps = { _, _ -> },
                    onUpdateContactEmailAndRetry = { _, _, _ -> },
                    onClearShareResult = {},
                    onAddTray = {},
                    chatHistory = history,
                    pendingAttachments = pending,
                    onPickChatImage = { pickedImage = true },
                    onPickChatFile = { pickedFile = true },
                    onRemovePendingAttachment = { removedId = it }
                )
            }
        }

        // Verify staged preview chips render above composer
        composeTestRule.onNodeWithTag("luna_pending_attachments_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("luna_pending_attachment_att_img_1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("luna_pending_attachment_att_file_1").assertIsDisplayed()
        composeTestRule.onNodeWithText("diagram.png").assertIsDisplayed()
        composeTestRule.onNodeWithText("notes.md").assertIsDisplayed()

        // Verify attachment label badge renders inside sent message bubble
        composeTestRule.onNodeWithTag("luna_msg_attachments_m_att_1").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Image: diagram.png (4 KB)").performScrollTo().assertIsDisplayed()

        // Verify + button opens upload menu and invokes Upload Image & Upload File
        composeTestRule.onNodeWithTag("luna_chat_attach_btn").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("luna_attach_image_option").assertIsDisplayed().performClick()
        assertTrue(pickedImage)

        composeTestRule.onNodeWithTag("luna_chat_attach_btn").performClick()
        composeTestRule.onNodeWithTag("luna_attach_file_option").assertIsDisplayed().performClick()
        assertTrue(pickedFile)

        // Verify removing a staged attachment invokes removal callback
        composeTestRule.onNodeWithTag("luna_remove_attachment_att_file_1").performClick()
        assertEquals("att_file_1", removedId)

        // Verify send works with staged attachments even when prompt input is blank
        composeTestRule.onNodeWithTag("ai_run_button").performClick()
        assertEquals(1, sentCount)
    }
}
