package com.example.ui

import android.view.KeyEvent
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.data.model.LumenSpace
import com.example.data.prefs.LumenUserPrefs
import com.example.domain.DesktopModeState
import com.example.domain.DesktopWindowReducer
import com.example.domain.ExternalDisplayInfo
import com.example.ui.components.SettingsDialog
import com.example.ui.desktop.DesktopKeyAction
import com.example.ui.desktop.DesktopShellScreen
import com.example.ui.desktop.PhoneControllerScreen
import com.example.ui.theme.LumenTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w1280dp-h720dp")
class DesktopModeComposeTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun desktopShellRendersWindowsTaskbarLauncherAndCursor() {
        var state = DesktopWindowReducer.ensureDefaultWindows(
            DesktopModeState(
                connectedDisplay = ExternalDisplayInfo(2, "HDMI Monitor", 1920, 1080, 160),
                previewEnabled = false
            ),
            LumenSpace.DOCS
        )
        var launcherToggled = false
        var openedSpace: LumenSpace? = null

        composeTestRule.setContent {
            LumenTheme(darkTheme = true) {
                DesktopShellScreen(
                    desktopState = state.copy(launcherOpen = true),
                    windowTitleForSpace = { "${it.label}.lumen" },
                    trayCount = 1,
                    onOpenSpace = { openedSpace = it },
                    onCreateFile = {},
                    onFocusWindow = {},
                    onToggleTaskbarWindow = {},
                    onMoveWindow = { _, _, _, _, _ -> },
                    onResizeWindow = { _, _, _, _, _ -> },
                    onMinimizeWindow = {},
                    onToggleMaximizeWindow = {},
                    onSnapWindow = { _, _ -> },
                    onCloseWindow = {},
                    onCascadeWindows = {},
                    onToggleLauncher = { launcherToggled = true },
                    onDismissOverlays = {},
                    onOpenPalette = {},
                    onOpenAssistant = {},
                    onToggleTheme = {},
                    onOpenSettings = {},
                    onExitPreview = {},
                    hardwareTelemetry = com.example.os.HardwareTelemetrySnapshot(
                        batteryLevelPct = 88,
                        isNetworkOnline = true,
                        networkTransport = "wifi",
                        hardwareKeyboardAttached = true
                    ),
                    healthyServicesCount = 6,
                    totalServicesCount = 7
                ) { sp ->
                    Text("Window Content ${sp.label}")
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("desktop_shell_root").assertIsDisplayed()
        composeTestRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("desktop_luna_orb").assertIsDisplayed()
        composeTestRule.onNodeWithTag("desktop_luna_presence_widget").assertIsDisplayed()
        composeTestRule.onNodeWithTag("desktop_icon_activity").assertIsDisplayed()
        composeTestRule.onNodeWithTag("desktop_system_tray").assertIsDisplayed()
        composeTestRule.onNodeWithTag("desktop_window_docs").assertIsDisplayed()
        composeTestRule.onNodeWithTag("desktop_window_code").assertIsDisplayed()
        composeTestRule.onNodeWithTag("desktop_launcher_panel").assertIsDisplayed()
        composeTestRule.onNodeWithTag("desktop_launch_activity").assertIsDisplayed()
        composeTestRule.onNodeWithTag("desktop_virtual_cursor").assertIsDisplayed()

        composeTestRule.onNodeWithTag("desktop_launcher_btn").performClick()
        assertTrue(launcherToggled)

        composeTestRule.onNodeWithTag("desktop_launch_mail").performClick()
        assertEquals(LumenSpace.MAIL, openedSpace)
    }

    @Test
    fun phoneControllerRendersTrackpadQwertyAndDispatchesKeysAndClicks() {
        val state = DesktopWindowReducer.ensureDefaultWindows(
            DesktopModeState(previewEnabled = true),
            LumenSpace.CODE
        )
        val pressedKeys = mutableListOf<DesktopKeyAction>()
        var leftClicked = false
        var rightClicked = false
        var symbolsToggled = false

        composeTestRule.setContent {
            LumenTheme(darkTheme = true) {
                PhoneControllerScreen(
                    desktopState = state,
                    onMoveCursor = { _, _ -> },
                    onTapCursor = { leftClicked = true },
                    onRightClickCursor = { rightClicked = true },
                    onTogglePressHold = {},
                    onScrollAtCursor = {},
                    onCycleSensitivity = {},
                    onKeyPress = { pressedKeys.add(it) },
                    onToggleShift = {},
                    onToggleCapsLock = {},
                    onToggleCtrl = {},
                    onToggleAlt = {},
                    onToggleSymbols = { symbolsToggled = true },
                    onToggleLauncher = {},
                    onCycleWindow = {},
                    onTogglePreviewSplit = {},
                    onExitPreview = {},
                    hardwareKeyboardAttached = true,
                    onSnapFocusedWindow = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("phone_controller_screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("controller_trackpad").assertIsDisplayed()
        composeTestRule.onNodeWithTag("controller_keyboard").assertIsDisplayed()
        composeTestRule.onNodeWithTag("controller_snap_left").assertIsDisplayed()
        composeTestRule.onNodeWithTag("controller_snap_right").assertIsDisplayed()

        composeTestRule.onNodeWithTag("controller_left_click").performClick()
        assertTrue(leftClicked)

        composeTestRule.onNodeWithTag("controller_right_click").performClick()
        assertTrue(rightClicked)

        composeTestRule.onNodeWithTag("key_q").performClick()
        composeTestRule.onNodeWithTag("key_enter").performClick()
        assertEquals(listOf(DesktopKeyAction.Text("q"), DesktopKeyAction.Special(KeyEvent.KEYCODE_ENTER, "Enter")), pressedKeys)

        composeTestRule.onNodeWithTag("key_symbols").performClick()
        assertTrue(symbolsToggled)
    }

    @Test
    fun settingsDialogDisplaysAndTogglesDesktopPreviewSwitch() {
        var toggled = false
        composeTestRule.setContent {
            LumenTheme(darkTheme = true) {
                SettingsDialog(
                    prefs = LumenUserPrefs(desktopPreviewEnabled = false),
                    userEmail = "alex@example.com",
                    userName = "Alex",
                    userLumenEmail = "alex@luna.osx",
                    fileCount = 5,
                    isLocalMode = true,
                    onDismiss = {},
                    onToggleTheme = {},
                    onToggleLite = {},
                    onToggleDesktopPreview = { toggled = true },
                    onImportDevice = {},
                    onSignOut = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Desktop Mode Preview").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_desktop_preview_switch").performClick()
        assertTrue(toggled)
    }
}
