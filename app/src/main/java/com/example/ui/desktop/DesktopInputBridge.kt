package com.example.ui.desktop

import android.graphics.RectF
import android.os.SystemClock
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import java.lang.ref.WeakReference

/**
 * In-process input bridge routing Touchpad pointer motions, clicks, scrolls,
 * and Compact Keyboard keystrokes directly into the attached External Display
 * Presentation (or in-app Preview Desktop container). Uses zero privileged
 * Android permissions.
 */
object DesktopInputBridge {

    private var targetViewRef: WeakReference<View>? = null
    private var targetBoundsInView: RectF? = null
    private var dragDownTimeMs: Long = 0L
    private var keyCharMap: KeyCharacterMap? = null

    fun attachDesktopView(view: View?, boundsInView: RectF? = null) {
        targetViewRef = if (view != null) WeakReference(view) else null
        targetBoundsInView = boundsInView?.let { RectF(it) }
    }

    fun updateTargetBounds(boundsInView: RectF?) {
        targetBoundsInView = boundsInView?.let { RectF(it) }
    }

    fun detachDesktopView(view: View?) {
        if (view == null || targetViewRef?.get() === view) {
            targetViewRef = null
            targetBoundsInView = null
        }
    }

    private fun activeView(): View? =
        targetViewRef?.get()?.takeIf { it.isAttachedToWindow && it.width > 0 && it.height > 0 }

    internal fun mapNormalizedToTarget(
        normX: Float,
        normY: Float,
        viewWidth: Int,
        viewHeight: Int,
        bounds: RectF?
    ): Pair<Float, Float> {
        val nx = normX.coerceIn(0f, 1f)
        val ny = normY.coerceIn(0f, 1f)
        if (bounds != null && bounds.width() > 1f && bounds.height() > 1f) {
            val px = bounds.left + nx * (bounds.width() - 1f)
            val py = bounds.top + ny * (bounds.height() - 1f)
            return px to py
        }
        val px = nx * (viewWidth - 1).coerceAtLeast(1)
        val py = ny * (viewHeight - 1).coerceAtLeast(1)
        return px to py
    }

    private fun toViewCoords(view: View, normX: Float, normY: Float): Pair<Float, Float> =
        mapNormalizedToTarget(normX, normY, view.width, view.height, targetBoundsInView)

    fun dispatchTap(normX: Float, normY: Float): Boolean {
        val view = activeView() ?: return false
        val (x, y) = toViewCoords(view, normX, normY)
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(downTime, downTime + 25L, MotionEvent.ACTION_UP, x, y, 0)
        return try {
            val handledDown = view.dispatchTouchEvent(down)
            val handledUp = view.dispatchTouchEvent(up)
            handledDown || handledUp
        } finally {
            down.recycle()
            up.recycle()
        }
    }

    fun dispatchPointerDragAction(action: Int, normX: Float, normY: Float): Boolean {
        val view = activeView() ?: return false
        val (x, y) = toViewCoords(view, normX, normY)
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN || dragDownTimeMs == 0L) {
            dragDownTimeMs = now
        }
        val ev = MotionEvent.obtain(dragDownTimeMs, now, action, x, y, 0)
        return try {
            view.dispatchTouchEvent(ev)
        } finally {
            ev.recycle()
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                dragDownTimeMs = 0L
            }
        }
    }

    fun dispatchScroll(normX: Float, normY: Float, verticalDeltaPx: Float): Boolean {
        val view = activeView() ?: return false
        val (x, y) = toViewCoords(view, normX, normY)
        val minY = targetBoundsInView?.top ?: 0f
        val maxY = (targetBoundsInView?.bottom ?: view.height.toFloat()) - 1f
        val t0 = SystemClock.uptimeMillis()
        val steps = 4
        val stepDy = verticalDeltaPx / steps
        var anyHandled = false
        val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, x, y, 0)
        try {
            anyHandled = view.dispatchTouchEvent(down)
            for (i in 1..steps) {
                val move = MotionEvent.obtain(
                    t0,
                    t0 + (i * 8L),
                    MotionEvent.ACTION_MOVE,
                    x,
                    (y + stepDy * i).coerceIn(minY, maxY.coerceAtLeast(minY)),
                    0
                )
                try {
                    if (view.dispatchTouchEvent(move)) anyHandled = true
                } finally {
                    move.recycle()
                }
            }
            val up = MotionEvent.obtain(
                t0,
                t0 + ((steps + 1) * 8L),
                MotionEvent.ACTION_UP,
                x,
                (y + verticalDeltaPx).coerceIn(minY, maxY.coerceAtLeast(minY)),
                0
            )
            try {
                if (view.dispatchTouchEvent(up)) anyHandled = true
            } finally {
                up.recycle()
            }
        } finally {
            down.recycle()
        }
        return anyHandled
    }

    fun dispatchKeyCode(keyCode: Int, metaState: Int = 0): Boolean {
        val view = activeView() ?: return false
        val now = SystemClock.uptimeMillis()
        val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, metaState)
        val up = KeyEvent(now, now + 15L, KeyEvent.ACTION_UP, keyCode, 0, metaState)
        val d1 = view.dispatchKeyEvent(down)
        val d2 = view.dispatchKeyEvent(up)
        return d1 || d2
    }

    fun dispatchText(text: String, metaState: Int = 0): Boolean {
        val view = activeView() ?: return false
        if (text.isEmpty()) return false
        val kcm = keyCharMap ?: KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).also { keyCharMap = it }
        val chars = text.toCharArray()
        val events = kcm.getEvents(chars)
        if (events != null && events.isNotEmpty() && metaState == 0) {
            var ok = false
            for (ev in events) {
                if (view.dispatchKeyEvent(ev)) ok = true
            }
            return ok
        }

        // Fallback if KeyCharacterMap cannot synthesize a symbol or modifiers are active
        var anyHandled = false
        for (ch in chars) {
            val single = kcm.getEvents(charArrayOf(ch))
            if (single != null && single.isNotEmpty()) {
                for (ev in single) {
                    val modified = KeyEvent(
                        ev.downTime,
                        ev.eventTime,
                        ev.action,
                        ev.keyCode,
                        ev.repeatCount,
                        ev.metaState or metaState
                    )
                    if (view.dispatchKeyEvent(modified)) anyHandled = true
                }
            } else {
                val now = SystemClock.uptimeMillis()
                @Suppress("DEPRECATION")
                val multi = KeyEvent(now, ch.toString(), KeyCharacterMap.VIRTUAL_KEYBOARD, 0)
                if (view.dispatchKeyEvent(multi)) anyHandled = true
            }
        }
        return anyHandled
    }
}
