package com.example.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.example.data.model.LumenNode
import com.example.data.model.LumenSpace
import com.example.domain.TerminalOutputLine
import com.example.domain.TerminalSessionState
import com.example.ui.components.LumenTopHud
import com.example.ui.components.LunaInteractionOrb
import com.example.ui.screens.CodeScreen
import com.example.ui.screens.HomeScreen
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
class CodeTerminalAndHudComposeTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun topHudAndLunaOrbRenderMinimalControlsWithoutRedundancy() {
        var spacesOpened = false
        var orbTapped = false
        composeTestRule.setContent {
            LumenTheme(darkTheme = false) {
                LumenTopHud(
                    currentSpace = LumenSpace.CODE,
                    mruSpaces = listOf(LumenSpace.CODE, LumenSpace.HOME),
                    activeFileName = "app.js",
                    trayCount = 2,
                    focusMode = false,
                    isLocalMode = true,
                    saveState = WorkspaceSaveState.Saved("app.js", 1000L),
                    onSelectSpace = {},
                    onOpenSpaces = { spacesOpened = true },
                    onOpenPalette = {},
                    onOpenAssistant = {},
                    onOpenTray = {},
                    onToggleFocus = {},
                    onOpenSettings = {}
                )
                LunaInteractionOrb(
                    isBusy = false,
                    needsAttention = false,
                    onClick = { orbTapped = true }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Code").assertIsDisplayed()
        composeTestRule.onNodeWithTag("hud_space_switcher").performClick()
        assertTrue(spacesOpened)
        composeTestRule.onNodeWithTag("tray_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("palette_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("assistant_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("settings_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("luna_interaction_orb").assertIsDisplayed().performClick()
        assertTrue(orbTapped)
    }

    @Test
    fun homeScreenRendersMinimalOrbHeroWithoutChatbotChrome() {
        var openedLuna = false
        var openedSpaces = false
        var navigatedTo: LumenSpace? = null
        composeTestRule.setContent {
            LumenTheme(darkTheme = true) {
                HomeScreen(
                    nodesState = UiState.Success(emptyList()),
                    unreadMailCount = 1,
                    onOpenNode = {},
                    onCreateFile = {},
                    onNavigate = { navigatedTo = it },
                    onImportDevice = {},
                    onOpenLuna = { openedLuna = true },
                    onOpenSpaces = { openedSpaces = true },
                    onOpenLunaTools = { openedLuna = true }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_welcome_stage").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_spaces_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_menu_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_ask_luna_btn").assertIsDisplayed().performClick()
        assertTrue(openedLuna)

        composeTestRule.onNodeWithTag("home_spaces_pill").assertIsDisplayed().performClick()
        assertTrue(openedSpaces)

        composeTestRule.onNodeWithTag("home_activity_pill").assertIsDisplayed().performClick()
        assertEquals(LumenSpace.ACTIVITY, navigatedTo)

        // All chatbot-style feeds, starters, and home composers are removed
        composeTestRule.onNodeWithText("I'm ready when you are.").assertDoesNotExist()
        composeTestRule.onNodeWithText("01 CHAT").assertDoesNotExist()
        composeTestRule.onNodeWithTag("home_luna_input").assertDoesNotExist()
        composeTestRule.onNodeWithTag("home_luna_feed").assertDoesNotExist()
        composeTestRule.onNodeWithTag("home_luna_send_btn").assertDoesNotExist()
        composeTestRule.onNodeWithTag("home_new_doc").assertDoesNotExist()
        composeTestRule.onNodeWithTag("home_new_code").assertDoesNotExist()
    }

    @Test
    fun mediaStudioScreenRendersAiGeneratorAndVideoPlaybackControls() {
        val imagePrompts = mutableListOf<String>()
        val videoPrompts = mutableListOf<String>()
        var mp4Exported = false
        val videoNode = LumenNode(
            id = "v1",
            kind = "file",
            type = "image",
            name = "Aurora.mp4",
            parent = "root",
            content = mapOf(
                "mediaKind" to "video",
                "videoPath" to "",
                "sceneCaptions" to "Dawn aurora · Night ocean",
                "durationSeconds" to 6
            )
        )
        composeTestRule.setContent {
            LumenTheme(darkTheme = true) {
                com.example.ui.screens.MediaStudioScreen(
                    node = videoNode,
                    activeContent = videoNode.content,
                    onCreateSampleImage = {},
                    onCopyToTray = {},
                    onExportPng = { _, _ -> },
                    onExportLumen = {},
                    onShowToast = {},
                    mediaGenState = com.example.data.ai.MediaGenUiState.Error("Offline in test"),
                    onGenerateAiImage = { imagePrompts.add(it) },
                    onGenerateAiVideo = { videoPrompts.add(it) },
                    onExportMp4 = { mp4Exported = true }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("media_ai_prompt_input").performTextInput("Nebula city")
        composeTestRule.onNodeWithTag("media_ai_image_btn").performClick()
        composeTestRule.onNodeWithTag("media_ai_video_btn").performClick()
        assertEquals(listOf("Nebula city"), imagePrompts)
        assertEquals(listOf("Nebula city"), videoPrompts)
        composeTestRule.onNodeWithTag("media_gen_error").assertIsDisplayed()
        composeTestRule.onNodeWithTag("media_video_player_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("media_export_mp4_btn").performClick()
        assertTrue(mp4Exported)
    }

    @Test
    fun codeScreenTerminalRunsGitCommandAndSwitchesModes() {
        val sampleNode = LumenNode(
            id = "c1",
            kind = "file",
            type = "code",
            name = "app.js",
            parent = "root",
            content = mapOf("text" to "console.log('hi');", "lang" to "js")
        )
        val executedCommands = mutableListOf<String>()

        composeTestRule.setContent {
            LumenTheme(darkTheme = true) {
                CodeScreen(
                    node = sampleNode,
                    activeContent = sampleNode.content,
                    previewOpen = false,
                    terminalState = TerminalSessionState(
                        lines = listOf(TerminalOutputLine("1", "Luna.OsX Terminal ready"))
                    ),
                    allNodes = listOf(sampleNode),
                    onRunTerminalCommand = { executedCommands.add(it) },
                    onCreateCode = {},
                    onRenameNode = { _, _ -> },
                    onTogglePreview = {},
                    onSaveContent = { _, _, _ -> },
                    onCopyToTray = {},
                    onExportSource = { _, _ -> },
                    onExportLumen = {},
                    onOpenHistory = {},
                    onShowToast = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        // Switch to full Terminal tab
        composeTestRule.onNodeWithTag("code_tab_terminal").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("code_terminal_panel").assertIsDisplayed()

        composeTestRule.onNodeWithTag("code_terminal_input").performTextInput("git status")
        composeTestRule.onNodeWithTag("code_terminal_send").performClick()
        composeTestRule.waitForIdle()

        assertEquals(listOf("git status"), executedCommands)
    }
}
