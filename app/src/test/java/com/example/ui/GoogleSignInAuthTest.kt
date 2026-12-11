package com.example.ui

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.GoogleSignInHelper
import com.example.data.model.LumenSpace
import com.example.data.prefs.LumenUserPrefs
import com.example.ui.components.LumenTopHud
import com.example.ui.components.SettingsDialog
import com.example.ui.screens.AuthScreen
import com.example.ui.theme.LumenTheme
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class GoogleSignInAuthTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun resolveWebClientId_readsGeneratedGoogleServicesResource() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val clientId = GoogleSignInHelper.resolveWebClientId(context)
        assertNotNull(clientId)
        assertTrue(clientId!!.endsWith(".apps.googleusercontent.com"))
    }

    @Test
    fun authScreen_rendersSignInWithGoogleAndLocalFallback() {
        var enteredLocal = false
        composeTestRule.setContent {
            LumenTheme(darkTheme = true) {
                AuthScreen(onEnterLocalMode = { enteredLocal = true })
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("google_sign_in_button").assertIsDisplayed()
        composeTestRule.onNodeWithText("Sign in with Google").assertIsDisplayed()
        composeTestRule.onNodeWithTag("try_locally_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("try_locally_button").performClick()
        assertTrue(enteredLocal)
    }

    @Test
    fun settingsDialog_localModeOffersDirectGoogleSignInAndDisplaysAuthError() {
        var googleSignInClicked = false
        composeTestRule.setContent {
            LumenTheme(darkTheme = true) {
                SettingsDialog(
                    prefs = LumenUserPrefs(),
                    userEmail = "On-device sandbox",
                    userName = "Local Preview",
                    userLumenEmail = "local@lumen.com",
                    fileCount = 3,
                    isLocalMode = true,
                    authErrorMessage = "No Google account found on device.",
                    onDismiss = {},
                    onToggleTheme = {},
                    onToggleLite = {},
                    onImportDevice = {},
                    onGoogleSignIn = { googleSignInClicked = true },
                    onSignOut = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_auth_status_badge").assertIsDisplayed()
        composeTestRule.onNodeWithText("Local Session").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_auth_error").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_google_signin_btn").performClick()
        assertTrue(googleSignInClicked)
    }

    @Test
    fun topHud_reflectsSignedInGoogleAccountBadge() {
        composeTestRule.setContent {
            LumenTheme(darkTheme = false) {
                LumenTopHud(
                    currentSpace = LumenSpace.HOME,
                    mruSpaces = listOf(LumenSpace.HOME),
                    activeFileName = null,
                    trayCount = 0,
                    focusMode = false,
                    isLocalMode = false,
                    userDisplayName = "Aria Chen",
                    onSelectSpace = {},
                    onOpenPalette = {},
                    onOpenAssistant = {},
                    onOpenTray = {},
                    onToggleFocus = {},
                    onOpenSettings = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("hud_space_switcher").assertIsDisplayed()
        composeTestRule.onNodeWithTag("google_account_pill", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("A", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun settingsDialog_signedInShowsGoogleBadgeAndSignOutOnly() {
        composeTestRule.setContent {
            LumenTheme(darkTheme = false) {
                SettingsDialog(
                    prefs = LumenUserPrefs(darkTheme = false),
                    userEmail = "aria@gmail.com",
                    userName = "Aria Chen",
                    userLumenEmail = "aria@lumen.com",
                    fileCount = 8,
                    isLocalMode = false,
                    onDismiss = {},
                    onToggleTheme = {},
                    onToggleLite = {},
                    onImportDevice = {},
                    onSignOut = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Signed in with Google").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_signout_btn").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_google_signin_btn").assertDoesNotExist()
    }
}
