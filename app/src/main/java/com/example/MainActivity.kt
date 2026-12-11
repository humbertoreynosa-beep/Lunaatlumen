package com.example

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.background.BackgroundOperationManager
import com.example.data.auth.authStateFlow
import com.example.data.prefs.LumenPreferences
import com.example.data.prefs.LumenUserPrefs
import com.example.security.configureAppCheck
import com.example.ui.LumenWorkspaceRoot
import com.example.ui.screens.AuthScreen
import com.example.ui.theme.LumenTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Initialize App Check right after super.onCreate before any Firebase/Compose calls
        configureAppCheck(this, intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        // Pre-warm OS & workspace singletons asynchronously off the UI thread so frame 1 renders without stall
        val appContext = applicationContext
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { BackgroundOperationManager.getInstance(appContext) }
        }

        setContent {
            val appCtx = LocalContext.current.applicationContext
            val scope = rememberCoroutineScope()
            val prefsStore = remember { LumenPreferences(appCtx) }
            val userPrefs by prefsStore.prefsFlow.collectAsStateWithLifecycle(initialValue = LumenUserPrefs())
            val authStateFlow = remember { Firebase.auth.authStateFlow() }
            val currentUser by authStateFlow.collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)
            var isLocalMode by rememberSaveable { mutableStateOf(false) }

            var systemAutoLite by remember { mutableStateOf(false) }
            LaunchedEffect(appCtx) {
                systemAutoLite = withContext(Dispatchers.Default) {
                    LumenPreferences.detectSystemLiteMode(appCtx)
                }
            }
            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(appCtx, lifecycleOwner) {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        scope.launch(Dispatchers.Default) {
                            systemAutoLite = LumenPreferences.detectSystemLiteMode(appCtx)
                        }
                    }
                }
                ContextCompat.registerReceiver(
                    appCtx,
                    receiver,
                    IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        scope.launch(Dispatchers.Default) {
                            systemAutoLite = LumenPreferences.detectSystemLiteMode(appCtx)
                        }
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    try {
                        appCtx.unregisterReceiver(receiver)
                    } catch (_: Exception) {
                    }
                    lifecycleOwner.lifecycle.removeObserver(observer)
                }
            }

            val effectiveLiteMode = userPrefs.liteModeOverride ?: systemAutoLite

            LumenTheme(
                darkTheme = userPrefs.darkTheme,
                liteMode = effectiveLiteMode
            ) {
                val user = currentUser
                when {
                    user != null -> {
                        key(user.uid) {
                            LumenWorkspaceRoot(
                                userId = user.uid,
                                userDisplayName = user.displayName ?: user.email,
                                userEmail = user.email,
                                isLocalMode = false,
                                preferences = prefsStore,
                                systemAutoLite = systemAutoLite
                            )
                        }
                    }
                    isLocalMode -> {
                        key("local_preview") {
                            LumenWorkspaceRoot(
                                userId = "local-preview",
                                userDisplayName = "Local Preview",
                                userEmail = "On-device sandbox (no cloud sync)",
                                isLocalMode = true,
                                preferences = prefsStore,
                                systemAutoLite = systemAutoLite,
                                onExitLocalMode = { isLocalMode = false }
                            )
                        }
                    }
                    else -> {
                        AuthScreen(
                            onEnterLocalMode = { isLocalMode = true }
                        )
                    }
                }
            }
        }
    }
}
