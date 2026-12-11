package com.example.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.capabilities.CapabilityResult
import com.example.capabilities.McpCapabilityServer
import com.example.capabilities.SandboxLimitsSummary
import com.example.capabilities.SpawnedProcessRecord
import com.example.ui.components.CapabilitiesInspectorDialog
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
class CapabilitiesInspectorComposeTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun capabilitiesInspectorRendersSpecCliMcpAndLiveProcessTable() {
        var cliRan = false
        var mcpRan = false
        var cancelledPid: Int? = null
        val sampleProcesses = listOf(
            SpawnedProcessRecord(
                pid = 104,
                osPid = 8842L,
                runtime = "sandbox_posix",
                command = "sleep 5",
                cwd = "~",
                exitCode = -1,
                stdout = emptyList(),
                stderr = emptyList(),
                status = "running",
                durationMs = 120L,
                startedAtMs = 1_700_000_000_000L,
                snapshotId = "snap_0001_ab12cd34",
                resourceLimits = SandboxLimitsSummary(
                    timeoutMs = 5000,
                    maxStdoutBytes = 65536,
                    maxStderrBytes = 32768,
                    maxOutputLines = 500,
                    maxWorkspaceBytes = 2_097_152L,
                    maxWorkspaceFiles = 256,
                    maxConcurrentProcesses = 4
                )
            )
        )
        composeTestRule.setContent {
            LumenTheme(darkTheme = true) {
                CapabilitiesInspectorDialog(
                    spawnedProcesses = sampleProcesses,
                    onInvokeCapability = { cid, _, _ ->
                        CapabilityResult(
                            ok = true,
                            capabilityId = cid,
                            summary = "Invoked $cid",
                            data = mapOf("entries" to listOf("main.js"))
                        )
                    },
                    onRunCli = { cmd ->
                        cliRan = true
                        """{"ok": true, "command": "$cmd"}"""
                    },
                    onExecuteMcp = { req ->
                        mcpRan = true
                        if (req.contains("tools/list")) {
                            McpCapabilityServer.buildToolsListJsonRpc(1).toString(2)
                        } else {
                            """{"jsonrpc": "2.0", "id": 1, "result": {"isError": false}}"""
                        }
                    },
                    onRunInTerminal = {},
                    onCancelProcess = { pid -> cancelledPid = pid },
                    onDismiss = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("capabilities_inspector_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("caps_chip_fs.read_tree").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("caps_chip_proc.spawn").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("caps_chip_workspace.snapshot_create").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("caps_process_table").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("caps_cancel_proc_104").performScrollTo().assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        assertEquals(104, cancelledPid)

        // Switch to CLI tab and run
        composeTestRule.onNodeWithTag("caps_tab_cli").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("caps_cli_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("caps_run_cli_btn").performClick()
        composeTestRule.waitForIdle()
        assertTrue(cliRan)
        composeTestRule.onNodeWithTag("caps_live_output").assertIsDisplayed()

        // Switch to MCP tab and test tools/list
        composeTestRule.onNodeWithTag("caps_tab_mcp").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("caps_mcp_list_btn").performClick()
        composeTestRule.waitForIdle()
        assertTrue(mcpRan)
        composeTestRule.onNodeWithText("\"jsonrpc\"", substring = true).assertIsDisplayed()

        // Switch to OS tab and verify OS cards are interactive
        composeTestRule.onNodeWithTag("caps_tab_os").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("caps_os_hw_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("caps_os_services_list").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("caps_os_ipc_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("caps_os_diag_card").performScrollTo().assertIsDisplayed()
    }
}
