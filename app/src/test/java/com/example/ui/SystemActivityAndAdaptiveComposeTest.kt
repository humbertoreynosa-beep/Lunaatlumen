package com.example.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.example.background.BackgroundRuntimeSnapshot
import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityInvocationEvent
import com.example.capabilities.SpawnedProcessRecord
import com.example.data.model.LumenSpace
import com.example.domain.AutonomousMissionState
import com.example.domain.AutonomyPhase
import com.example.domain.CoreOrchestrationState
import com.example.domain.CoreRiskLevel
import com.example.domain.CorePlannedStep
import com.example.data.ai.AiScreenOperation
import com.example.os.DiagnosticHealthReport
import com.example.os.HardwareTelemetrySnapshot
import com.example.os.IpcBusStatusSnapshot
import com.example.os.LumenOrderRecord
import com.example.os.ManagedServiceRecord
import com.example.os.OrderStatus
import com.example.os.ServiceLifecycleState
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SystemActivityScreen
import com.example.ui.theme.LumenTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class SystemActivityAndAdaptiveComposeTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun sampleProcesses() = listOf(
        SpawnedProcessRecord(
            pid = 42,
            command = "gradle :app:testDebugUnitTest",
            cwd = "/workspace",
            exitCode = -1,
            stdout = listOf("Running..."),
            stderr = emptyList(),
            status = "running",
            durationMs = 450L,
            startedAtMs = 1_000L
        )
    )

    private fun sampleEvents() = listOf(
        CapabilityInvocationEvent(
            id = "ev_1",
            timestampMs = 2_000L,
            capabilityId = "fs.read_tree",
            channel = CapabilityChannel.INTERNAL_HARNESS,
            ok = true,
            mutated = false,
            durationMs = 14L,
            summary = "Listed 12 workspace files"
        )
    )

    private fun sampleServices() = listOf(
        ManagedServiceRecord(
            id = "svc_daemon",
            title = "Background Daemon",
            category = "runtime",
            state = ServiceLifecycleState.RUNNING,
            lastHealthDetail = "Healthy · 0 failures"
        )
    )

    @Test
    fun systemActivityScreen_compactPhoneSwitchesTabsAndCancelsProcess() {
        var killedPid: Int? = null
        var openedLuna = false

        composeTestRule.setContent {
            LumenTheme(darkTheme = true) {
                SystemActivityScreen(
                    coreState = CoreOrchestrationState.Idle,
                    autonomousState = AutonomousMissionState(phase = AutonomyPhase.RUNNING, goal = "Verify project"),
                    unattendedOrders = listOf(
                        LumenOrderRecord(orderId = "ord_1", prompt = "Nightly verification", status = OrderStatus.QUEUED)
                    ),
                    spawnedProcesses = sampleProcesses(),
                    capabilityEvents = sampleEvents(),
                    backgroundState = BackgroundRuntimeSnapshot(),
                    systemServices = sampleServices(),
                    ipcStatus = IpcBusStatusSnapshot(totalEnvelopes = 5, deadLetterCount = 0),
                    hardwareTelemetry = HardwareTelemetrySnapshot(batteryLevelPct = 92, networkTransport = "wifi"),
                    diagnosticReport = DiagnosticHealthReport(overallHealthy = true, checkedAtMs = 3_000L),
                    onOpenLuna = { openedLuna = true },
                    onCancelProcess = { killedPid = it }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("activity_screen_root").assertIsDisplayed()
        composeTestRule.onNodeWithTag("activity_tab_all").assertIsDisplayed()
        composeTestRule.onNodeWithTag("activity_tab_tasks").assertIsDisplayed()
        composeTestRule.onNodeWithTag("activity_tab_processes").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("activity_section_processes").assertIsDisplayed()
        composeTestRule.onNodeWithTag("activity_section_tasks").assertDoesNotExist()
        composeTestRule.onNodeWithTag("activity_kill_proc_42").assertIsDisplayed().performClick()
        assertEquals(42, killedPid)

        composeTestRule.onNodeWithTag("activity_tab_events").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("activity_section_events").assertIsDisplayed()
        composeTestRule.onNodeWithText("fs.read_tree").assertIsDisplayed()

        composeTestRule.onNodeWithTag("activity_open_luna_btn").performClick()
        assertTrue(openedLuna)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w1024dp-h720dp")
    fun systemActivityScreen_wideExternalDisplayShowsAllThreeColumnsSimultaneously() {
        composeTestRule.setContent {
            LumenTheme(darkTheme = true) {
                SystemActivityScreen(
                    coreState = CoreOrchestrationState.AwaitingApproval(
                        intent = "Deploy artifact",
                        summary = "Build bundle and audit",
                        steps = listOf(
                            CorePlannedStep(
                                id = "s1",
                                operation = AiScreenOperation.CapabilityCall("proc.spawn"),
                                title = "Compile bundle",
                                detail = "gradle",
                                toolLabel = "Sandbox",
                                riskLevel = CoreRiskLevel.PERMISSION_REQUIRED
                            )
                        ),
                        requiresPermission = true
                    ),
                    autonomousState = AutonomousMissionState(),
                    unattendedOrders = emptyList(),
                    spawnedProcesses = sampleProcesses(),
                    capabilityEvents = sampleEvents(),
                    backgroundState = BackgroundRuntimeSnapshot(),
                    systemServices = sampleServices(),
                    ipcStatus = IpcBusStatusSnapshot(),
                    hardwareTelemetry = HardwareTelemetrySnapshot(batteryLevelPct = 85),
                    diagnosticReport = DiagnosticHealthReport(overallHealthy = true, checkedAtMs = 3_000L)
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("activity_section_tasks").assertIsDisplayed()
        composeTestRule.onNodeWithTag("activity_section_processes").assertIsDisplayed()
        composeTestRule.onNodeWithTag("activity_section_events").assertIsDisplayed()
        composeTestRule.onNodeWithTag("activity_tab_all").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w1024dp-h720dp")
    fun homeScreen_wideExternalDisplayAdaptsWithLunaPresenceAndSystemActivityPane() {
        var navigatedTo: LumenSpace? = null

        composeTestRule.setContent {
            LumenTheme(darkTheme = true) {
                HomeScreen(
                    nodesState = UiState.Success(emptyList()),
                    unreadMailCount = 2,
                    onOpenNode = {},
                    onCreateFile = {},
                    onNavigate = { navigatedTo = it },
                    onImportDevice = {},
                    spawnedProcesses = sampleProcesses(),
                    capabilityEvents = sampleEvents(),
                    systemServices = sampleServices()
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_ask_luna_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_luna_presence_chip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_activity_pane").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_luna_input").assertDoesNotExist()
        composeTestRule.onNodeWithTag("home_open_activity_space_btn").performClick()
        assertEquals(LumenSpace.ACTIVITY, navigatedTo)
    }

    @Test
    fun lunaInteractionOrb_rendersDynamicStatesAndRespondsToTap() {
        var idleClicked = false
        var busyClicked = false
        var attentionClicked = false

        composeTestRule.setContent {
            LumenTheme(darkTheme = true) {
                androidx.compose.foundation.layout.Column {
                    com.example.ui.components.LunaInteractionOrb(
                        isBusy = false,
                        needsAttention = false,
                        size = 180.dp,
                        pureSphere = true,
                        testTagName = "orb_idle",
                        onClick = { idleClicked = true }
                    )
                    com.example.ui.components.LunaInteractionOrb(
                        isBusy = true,
                        needsAttention = false,
                        size = 62.dp,
                        testTagName = "orb_busy",
                        onClick = { busyClicked = true }
                    )
                    com.example.ui.components.LunaInteractionOrb(
                        isBusy = false,
                        needsAttention = true,
                        size = 34.dp,
                        testTagName = "orb_attention_mini",
                        onClick = { attentionClicked = true }
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("orb_idle").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("orb_busy").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("orb_attention_mini").assertIsDisplayed().performClick()

        assertTrue(idleClicked)
        assertTrue(busyClicked)
        assertTrue(attentionClicked)
    }
}
