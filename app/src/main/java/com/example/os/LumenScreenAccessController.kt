package com.example.os

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.Window
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

data class ScreenUiTarget(
    val tag: String,
    val label: String,
    val role: String = "button",
    val boundsInRoot: RectF? = null,
    val normX: Float = 0.5f,
    val normY: Float = 0.5f,
    val editable: Boolean = false,
    val onActivate: (() -> Unit)? = null,
    val onSetText: ((String) -> Unit)? = null,
    val onScroll: ((Float) -> Unit)? = null
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "tag" to tag,
        "label" to label,
        "role" to role,
        "norm_x" to normX,
        "norm_y" to normY,
        "editable" to editable,
        "supports_tap" to (onActivate != null || boundsInRoot != null),
        "supports_text" to (onSetText != null),
        "supports_scroll" to (onScroll != null)
    )
}

data class ScreenAccessState(
    val allowed: Boolean = false,
    val pendingConsentReason: String? = null,
    val activePulseLabel: String? = null,
    val lastCaptureTimestampMs: Long = 0L,
    val lastCaptureSummary: String = "",
    val lastInteractionSummary: String? = null,
    val targetCount: Int = 0
)

data class ScreenCaptureResult(
    val ok: Boolean,
    val bitmap: Bitmap? = null,
    val jpegBase64: String? = null,
    val widthPx: Int = 0,
    val heightPx: Int = 0,
    val activeSpace: String = "home",
    val browserOpen: Boolean = false,
    val browserUrl: String? = null,
    val browserDomText: String? = null,
    val targetsCount: Int = 0,
    val targets: List<Map<String, Any?>> = emptyList(),
    val summary: String = "",
    val errorCode: String? = null,
    val errorMessage: String? = null
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "ok" to ok,
        "frame_captured" to (ok && (bitmap != null || !jpegBase64.isNullOrBlank())),
        "jpeg_base64" to jpegBase64,
        "capture_width" to widthPx,
        "capture_height" to heightPx,
        "active_space" to activeSpace,
        "browser_open" to browserOpen,
        "browser_url" to browserUrl,
        "browser_dom_text" to browserDomText,
        "targets_count" to targetsCount,
        "targets" to targets,
        "summary" to summary,
        "error_code" to errorCode,
        "error_message" to errorMessage
    )
}

/**
 * Play Creator Program-compliant, strictly default-OFF in-app screen vision & interaction controller.
 * Operates exclusively inside Luna.OsX's Window, Compose target registry, and embedded WebView.
 */
class LumenScreenAccessController(
    private val browserController: LumenBrowserController? = null
) {
    private val _state = MutableStateFlow(ScreenAccessState(allowed = false))
    val state: StateFlow<ScreenAccessState> = _state.asStateFlow()

    private val targets = ConcurrentHashMap<String, ScreenUiTarget>()

    @Volatile
    private var windowRef: WeakReference<Window>? = null

    @Volatile
    private var rootViewRef: View? = null

    @Volatile
    private var activeSpaceProvider: (() -> String)? = null

    @Volatile
    private var onNavigateSpace: ((String) -> Boolean)? = null

    fun setConsentAllowed(allowed: Boolean) {
        _state.update { cur ->
            if (!allowed) {
                cur.copy(
                    allowed = false,
                    pendingConsentReason = null,
                    activePulseLabel = null,
                    lastCaptureSummary = "",
                    lastInteractionSummary = "Screen access disabled"
                )
            } else {
                cur.copy(
                    allowed = true,
                    pendingConsentReason = null,
                    activePulseLabel = "Luna Screen Vision Active"
                )
            }
        }
    }

    fun requestUserConsent(reason: String) {
        if (!_state.value.allowed) {
            _state.update { it.copy(pendingConsentReason = reason) }
        }
    }

    fun dismissConsentPrompt() {
        _state.update { it.copy(pendingConsentReason = null) }
    }

    fun clearPulse() {
        _state.update { it.copy(activePulseLabel = null) }
    }

    fun attachWindow(
        window: Window?,
        rootView: View?,
        activeSpaceProvider: (() -> String)? = null,
        onNavigateSpace: ((String) -> Boolean)? = null
    ) {
        windowRef = window?.let { WeakReference(it) }
        rootViewRef = rootView
        this.activeSpaceProvider = activeSpaceProvider
        this.onNavigateSpace = onNavigateSpace
    }

    fun registerTarget(target: ScreenUiTarget) {
        targets[target.tag] = target
        _state.update { it.copy(targetCount = targets.size) }
    }

    fun unregisterTarget(tag: String) {
        targets.remove(tag)
        _state.update { it.copy(targetCount = targets.size) }
    }

    fun listTargets(): List<ScreenUiTarget> =
        targets.values.sortedBy { it.tag }

    fun inspectScreen(): Map<String, Any?> {
        if (!_state.value.allowed) {
            return mapOf(
                "ok" to false,
                "error_code" to "SCREEN_ACCESS_DENIED",
                "error_message" to "Screen access is disabled. Enable 'Screen Vision & Control' first."
            )
        }
        val space = activeSpaceProvider?.invoke() ?: "home"
        val br = browserController?.state?.value
        val listed = listTargets()
        val root = rootViewRef
        val summary = buildString {
            append("Space=$space")
            if (br?.isOpen == true) append(" · Browser=${br.currentUrl}")
            append(" · Targets=${listed.size}")
        }
        _state.update {
            it.copy(
                activePulseLabel = "Luna inspected screen ($space)",
                lastCaptureSummary = summary
            )
        }
        return mapOf(
            "ok" to true,
            "allowed" to true,
            "active_space" to space,
            "viewport_width" to (root?.width ?: 0),
            "viewport_height" to (root?.height ?: 0),
            "browser_open" to (br?.isOpen == true),
            "browser_url" to br?.currentUrl,
            "browser_title" to br?.pageTitle,
            "browser_dom_text" to br?.lastDomText?.take(4_000),
            "targets_count" to listed.size,
            "targets" to listed.map { it.toMap() },
            "summary" to summary
        )
    }

    suspend fun captureScreenSnapshot(
        maxDimension: Int = 720,
        includeBitmap: Boolean = true
    ): ScreenCaptureResult {
        if (!_state.value.allowed) {
            return ScreenCaptureResult(
                ok = false,
                errorCode = "SCREEN_ACCESS_DENIED",
                errorMessage = "Screen access is disabled. Enable 'Screen Vision & Control' first."
            )
        }
        val rawBitmap = captureHostWindowOrViewBitmap()
        val scaled = rawBitmap?.let { scaleDownBitmap(it, maxDim = maxDimension.coerceIn(160, 1440)) }
        val encodedJpeg = if (scaled != null) {
            runCatching {
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
                Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            }.getOrNull()
        } else null

        val br = browserController?.state?.value
        if (br?.isOpen == true && br.lastDomText.isBlank()) {
            runCatching { browserController?.extractDom() }
        }
        val brUpdated = browserController?.state?.value
        val space = activeSpaceProvider?.invoke() ?: "home"
        val listed = listTargets()
        val w = scaled?.width ?: (rootViewRef?.width ?: 0)
        val h = scaled?.height ?: (rootViewRef?.height ?: 0)
        val now = System.currentTimeMillis()
        val summary = "Captured $space (${w}x$h, ${listed.size} targets${if (brUpdated?.isOpen == true) ", browser open" else ""})"

        _state.update {
            it.copy(
                activePulseLabel = "Luna captured screen frame",
                lastCaptureTimestampMs = now,
                lastCaptureSummary = summary
            )
        }

        return ScreenCaptureResult(
            ok = true,
            bitmap = if (includeBitmap) scaled else null,
            jpegBase64 = encodedJpeg,
            widthPx = w,
            heightPx = h,
            activeSpace = space,
            browserOpen = brUpdated?.isOpen == true,
            browserUrl = brUpdated?.currentUrl,
            browserDomText = brUpdated?.lastDomText?.take(4_000),
            targetsCount = listed.size,
            targets = listed.map { it.toMap() },
            summary = summary
        )
    }

    suspend fun interact(
        action: String,
        target: String? = null,
        text: String? = null,
        normX: Float? = null,
        normY: Float? = null,
        scrollDy: Float? = null
    ): Map<String, Any?> {
        if (!_state.value.allowed) {
            return mapOf(
                "ok" to false,
                "error_code" to "SCREEN_ACCESS_DENIED",
                "error_message" to "Screen access is disabled. Enable 'Screen Vision & Control' first."
            )
        }
        val cleanAction = action.trim().lowercase(Locale.ROOT)
        val br = browserController?.state?.value
        if (br?.isOpen == true && cleanAction in setOf("tap_target", "type_text", "scroll")) {
            when (cleanAction) {
                "tap_target" -> if (!target.isNullOrBlank()) {
                    val res = browserController.clickElement(target)
                    if (res["ok"] == true) {
                        _state.update { it.copy(activePulseLabel = res["summary"]?.toString(), lastInteractionSummary = res["summary"]?.toString()) }
                        return res
                    }
                }
                "type_text" -> if (!text.isNullOrBlank()) {
                    val res = browserController.fillInput(target.orEmpty(), text)
                    if (res["ok"] == true) {
                        _state.update { it.copy(activePulseLabel = res["summary"]?.toString(), lastInteractionSummary = res["summary"]?.toString()) }
                        return res
                    }
                }
                "scroll" -> {
                    val res = browserController.control("scroll", scrollY = (scrollDy ?: 420f).toInt())
                    if (res["ok"] == true) {
                        _state.update { it.copy(activePulseLabel = res["summary"]?.toString(), lastInteractionSummary = res["summary"]?.toString()) }
                        return res
                    }
                }
            }
        }

        val resultMsg: String = withContext(Dispatchers.Main.immediate) {
            when (cleanAction) {
                "tap_target" -> {
                    val needle = target?.trim().orEmpty()
                    val node = targets[needle] ?: targets.values.firstOrNull {
                        it.label.equals(needle, ignoreCase = true) ||
                            it.label.contains(needle, ignoreCase = true)
                    } ?: return@withContext ""
                    if (node.onActivate != null) {
                        node.onActivate.invoke()
                        "Tapped '${node.label}' (${node.tag})"
                    } else if (node.boundsInRoot != null && dispatchSyntheticTap(node.boundsInRoot.centerX(), node.boundsInRoot.centerY())) {
                        "Tapped '${node.label}' coordinates"
                    } else ""
                }
                "tap_xy" -> {
                    val root = rootViewRef
                    val nx = normX ?: return@withContext ""
                    val ny = normY ?: return@withContext ""
                    val px = if (nx in 0f..1f && root != null && root.width > 0) nx * root.width else nx
                    val py = if (ny in 0f..1f && root != null && root.height > 0) ny * root.height else ny
                    val hit = targets.values.firstOrNull { n ->
                        val b = n.boundsInRoot
                        if (b != null) {
                            px >= b.left && px <= b.right && py >= b.top && py <= b.bottom && n.onActivate != null
                        } else if (nx in 0f..1f && ny in 0f..1f && n.onActivate != null) {
                            val dx = n.normX - nx
                            val dy = n.normY - ny
                            (dx * dx + dy * dy) <= (0.08f * 0.08f)
                        } else {
                            false
                        }
                    }
                    if (hit != null) {
                        hit.onActivate?.invoke()
                        "Tapped '${hit.label}' at (${px.toInt()}, ${py.toInt()})"
                    } else if (dispatchSyntheticTap(px, py)) {
                        "Tapped screen at (${px.toInt()}, ${py.toInt()})"
                    } else ""
                }
                "type_text" -> {
                    val payload = text ?: return@withContext ""
                    val needle = target?.trim()
                    val node = if (!needle.isNullOrBlank()) {
                        targets[needle] ?: targets.values.firstOrNull { it.editable && it.label.contains(needle, ignoreCase = true) }
                    } else {
                        targets.values.firstOrNull { it.editable && it.onSetText != null }
                    }
                    if (node?.onSetText != null) {
                        node.onSetText.invoke(payload)
                        "Entered text into '${node.tag}'"
                    } else ""
                }
                "scroll" -> {
                    val dy = scrollDy ?: 360f
                    val needle = target?.trim()
                    val node = needle?.let { targets[it] } ?: targets.values.firstOrNull { it.onScroll != null }
                    if (node?.onScroll != null) {
                        node.onScroll.invoke(dy)
                        "Scrolled '${node.tag}' by ${dy.toInt()}px"
                    } else {
                        val root = rootViewRef
                        if (root != null) {
                            root.scrollBy(0, dy.toInt())
                            "Scrolled view by ${dy.toInt()}px"
                        } else ""
                    }
                }
                "navigate_space" -> {
                    val sp = target?.trim().orEmpty()
                    if (sp.isEmpty() || onNavigateSpace?.invoke(sp) != true) ""
                    else "Navigated screen to '$sp'"
                }
                else -> ""
            }
        }

        if (resultMsg.isBlank()) {
            return mapOf(
                "ok" to false,
                "error_code" to "INTERACT_FAILED",
                "error_message" to "Could not execute screen action '$cleanAction' for target '${target.orEmpty()}'."
            )
        }
        _state.update {
            it.copy(
                activePulseLabel = resultMsg,
                lastInteractionSummary = resultMsg
            )
        }
        return mapOf(
            "ok" to true,
            "action" to cleanAction,
            "target" to target,
            "summary" to resultMsg
        )
    }

    private suspend fun captureHostWindowOrViewBitmap(): Bitmap? = withContext(Dispatchers.Main.immediate) {
        val view = rootViewRef ?: return@withContext null
        val w = view.width
        val h = view.height
        if (w <= 0 || h <= 0) return@withContext null
        val window = windowRef?.get()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && window != null && view.isAttachedToWindow) {
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val copied = suspendCancellableCoroutine<Boolean> { cont ->
                runCatching {
                    PixelCopy.request(
                        window,
                        bitmap,
                        { copyResult ->
                            if (cont.isActive) cont.resume(copyResult == PixelCopy.SUCCESS)
                        },
                        Handler(Looper.getMainLooper())
                    )
                }.onFailure {
                    if (cont.isActive) cont.resume(false)
                }
            }
            if (copied) return@withContext bitmap
            bitmap.recycle()
        }
        return@withContext runCatching {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            view.draw(canvas)
            bmp
        }.getOrNull()
    }

    private fun dispatchSyntheticTap(x: Float, y: Float): Boolean {
        val view = rootViewRef ?: return false
        return runCatching {
            val downTime = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
            val up = MotionEvent.obtain(downTime, downTime + 45L, MotionEvent.ACTION_UP, x, y, 0)
            view.dispatchTouchEvent(down)
            view.dispatchTouchEvent(up)
            down.recycle()
            up.recycle()
            true
        }.getOrDefault(false)
    }

    private fun scaleDownBitmap(src: Bitmap, maxDim: Int): Bitmap {
        val largest = maxOf(src.width, src.height)
        if (largest <= maxDim || src.width <= 0 || src.height <= 0) return src
        val ratio = maxDim.toFloat() / largest.toFloat()
        val dstW = (src.width * ratio).toInt().coerceAtLeast(1)
        val dstH = (src.height * ratio).toInt().coerceAtLeast(1)
        return runCatching {
            val scaled = Bitmap.createScaledBitmap(src, dstW, dstH, true)
            if (scaled !== src) src.recycle()
            scaled
        }.getOrDefault(src)
    }
}
