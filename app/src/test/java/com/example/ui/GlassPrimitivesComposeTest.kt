package com.example.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.example.data.ai.AiUiState
import com.example.data.model.LumenSpace
import com.example.domain.CoreOrchestrationState
import com.example.ui.components.GlassCard
import com.example.ui.components.LumenFloatingSpacesOverlay
import com.example.ui.components.LumenGlassDialog
import com.example.ui.components.lumenBackdropBlur
import com.example.ui.theme.GlassTier
import com.example.ui.theme.LumenCyan
import com.example.ui.theme.LumenTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GlassPrimitivesComposeTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun glassCard_rendersAllTiersInDarkAndLiteModes() {
        composeTestRule.setContent {
            LumenTheme(darkTheme = true, liteMode = false) {
                Column(modifier = Modifier.lumenBackdropBlur(active = false)) {
                    GlassCard(
                        tier = GlassTier.STANDARD,
                        modifier = Modifier.testTag("card_standard")
                    ) {
                        Text("Standard glass", modifier = Modifier.padding(12.dp))
                    }
                    GlassCard(
                        tier = GlassTier.CANVAS,
                        modifier = Modifier.testTag("card_canvas")
                    ) {
                        Text("Canvas glass", modifier = Modifier.padding(12.dp))
                    }
                    GlassCard(
                        tier = GlassTier.ELEVATED,
                        accentColor = LumenCyan,
                        modifier = Modifier.testTag("card_elevated")
                    ) {
                        Text("Elevated glass", modifier = Modifier.padding(12.dp))
                    }
                }
            }
        }

        composeTestRule.onNodeWithTag("card_standard").assertIsDisplayed()
        composeTestRule.onNodeWithText("Standard glass").assertIsDisplayed()
        composeTestRule.onNodeWithTag("card_canvas").assertIsDisplayed()
        composeTestRule.onNodeWithText("Canvas glass").assertIsDisplayed()
        composeTestRule.onNodeWithTag("card_elevated").assertIsDisplayed()
        composeTestRule.onNodeWithText("Elevated glass").assertIsDisplayed()
    }

    @Test
    fun glassCard_rendersInLightAndLiteThemeFallback() {
        composeTestRule.setContent {
            LumenTheme(darkTheme = false, liteMode = true) {
                GlassCard(
                    tier = GlassTier.CANVAS,
                    modifier = Modifier
                        .lumenBackdropBlur(active = true)
                        .testTag("card_light_lite")
                ) {
                    Text("Light Lite Canvas", modifier = Modifier.padding(12.dp))
                }
            }
        }

        composeTestRule.onNodeWithTag("card_light_lite").assertIsDisplayed()
        composeTestRule.onNodeWithText("Light Lite Canvas").assertIsDisplayed()
    }

    @Test
    fun lumenGlassDialog_triggersConfirmAndDismissCallbacks() {
        var confirmed = false
        var dismissed = false

        composeTestRule.setContent {
            LumenTheme(darkTheme = true) {
                LumenGlassDialog(
                    onDismissRequest = { dismissed = true },
                    title = { Text("Rename File") },
                    confirmButton = {
                        Button(
                            onClick = { confirmed = true },
                            modifier = Modifier.testTag("glass_dlg_confirm")
                        ) {
                            Text("Save")
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = { dismissed = true },
                            modifier = Modifier.testTag("glass_dlg_dismiss")
                        ) {
                            Text("Cancel")
                        }
                    }
                ) {
                    Text("Enter a clean workspace name.")
                }
            }
        }

        composeTestRule.onNodeWithText("Rename File").assertIsDisplayed()
        composeTestRule.onNodeWithText("Enter a clean workspace name.").assertIsDisplayed()
        composeTestRule.onNodeWithTag("glass_dlg_confirm").performClick()
        assertTrue(confirmed)
        composeTestRule.onNodeWithTag("glass_dlg_dismiss").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun floatingSpacesOverlay_rendersInLightMode() {
        composeTestRule.setContent {
            LumenTheme(darkTheme = false) {
                LumenFloatingSpacesOverlay(
                    mode = RingMode.SPACES,
                    currentSpace = LumenSpace.HOME,
                    spaceFileSummary = { "${it.label} ready" },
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

        composeTestRule.onNodeWithText("FLOATING SPACES").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ring_item_go_docs").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ring_item_go_mail").assertIsDisplayed()
    }
}
