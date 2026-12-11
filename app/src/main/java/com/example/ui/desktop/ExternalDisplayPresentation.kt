package com.example.ui.desktop

import android.app.Presentation
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.view.Display
import android.view.WindowManager
import androidx.activity.findViewTreeOnBackPressedDispatcherOwner
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.domain.ExternalDisplayInfo
import com.example.ui.theme.LumenTheme

data class DetectedDisplay(
    val display: Display,
    val info: ExternalDisplayInfo
)

fun findExternalPresentationDisplay(context: Context): DetectedDisplay? {
    val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return null
    val presentationDisplays = try {
        dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).toList()
    } catch (_: Exception) {
        emptyList()
    }
    val candidate = presentationDisplays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY && it.isValid }
        ?: dm.displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY && it.isValid }
        ?: return null

    val mode = candidate.mode
    val metrics = android.util.DisplayMetrics()
    @Suppress("DEPRECATION")
    candidate.getMetrics(metrics)
    val info = ExternalDisplayInfo(
        displayId = candidate.displayId,
        name = candidate.name?.takeIf { it.isNotBlank() } ?: "External Monitor",
        widthPx = mode?.physicalWidth ?: metrics.widthPixels,
        heightPx = mode?.physicalHeight ?: metrics.heightPixels,
        densityDpi = metrics.densityDpi
    )
    return DetectedDisplay(candidate, info)
}

@Composable
fun rememberConnectedExternalDisplay(): DetectedDisplay? {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var detected by remember { mutableStateOf(findExternalPresentationDisplay(context)) }

    DisposableEffect(context, lifecycleOwner) {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {
                detected = findExternalPresentationDisplay(context)
            }

            override fun onDisplayRemoved(displayId: Int) {
                detected = findExternalPresentationDisplay(context)
            }

            override fun onDisplayChanged(displayId: Int) {
                detected = findExternalPresentationDisplay(context)
            }
        }
        dm?.registerDisplayListener(listener, null)

        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                detected = findExternalPresentationDisplay(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            dm?.unregisterDisplayListener(listener)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    return detected
}

private class LunaComposePresentation(
    outerContext: Context,
    display: Display,
    private val hostView: android.view.View,
    private val content: @Composable () -> Unit
) : Presentation(outerContext, display) {

    private var composeView: ComposeView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val decor = window?.decorView
        if (decor != null) {
            hostView.findViewTreeLifecycleOwner()?.let { decor.setViewTreeLifecycleOwner(it) }
            hostView.findViewTreeViewModelStoreOwner()?.let { decor.setViewTreeViewModelStoreOwner(it) }
            hostView.findViewTreeSavedStateRegistryOwner()?.let { decor.setViewTreeSavedStateRegistryOwner(it) }
            hostView.findViewTreeOnBackPressedDispatcherOwner()?.let { decor.setViewTreeOnBackPressedDispatcherOwner(it) }
        }

        val cv = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent { content() }
        }
        composeView = cv
        setContentView(cv)
        DesktopInputBridge.attachDesktopView(decor ?: cv)
    }

    override fun onStop() {
        DesktopInputBridge.detachDesktopView(window?.decorView ?: composeView)
        super.onStop()
    }
}

@Composable
fun LunaExternalPresentationHost(
    detectedDisplay: DetectedDisplay?,
    darkTheme: Boolean,
    liteMode: Boolean,
    desktopContent: @Composable () -> Unit
) {
    val activityContext = LocalContext.current
    val hostView = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val display = detectedDisplay?.display

    DisposableEffect(display?.displayId, darkTheme, liteMode, lifecycleOwner) {
        if (display == null || !display.isValid) {
            return@DisposableEffect onDispose {}
        }

        var disposed = false
        var presentation: LunaComposePresentation? = null

        fun showPresentation() {
            if (disposed || !display.isValid) return
            hostView.post {
                if (disposed || !display.isValid || !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    return@post
                }
                if (presentation == null) {
                    presentation = LunaComposePresentation(
                        outerContext = activityContext,
                        display = display,
                        hostView = hostView
                    ) {
                        LumenTheme(darkTheme = darkTheme, liteMode = liteMode) {
                            desktopContent()
                        }
                    }
                }
                try {
                    if (presentation?.isShowing != true) {
                        presentation?.show()
                    }
                } catch (_: Exception) {
                    // Display may detach asynchronously during show
                }
            }
        }

        fun dismissPresentation() {
            val pres = presentation
            presentation = null
            if (pres != null) {
                DesktopInputBridge.detachDesktopView(pres.window?.decorView)
                try {
                    if (pres.isShowing) pres.dismiss()
                } catch (_: Exception) {
                }
            }
        }

        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            showPresentation()
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> showPresentation()
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> dismissPresentation()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            disposed = true
            lifecycleOwner.lifecycle.removeObserver(observer)
            dismissPresentation()
        }
    }
}
