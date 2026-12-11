package com.example.domain

import com.example.data.model.LumenSpace

data class ExternalDisplayInfo(
    val displayId: Int,
    val name: String,
    val widthPx: Int,
    val heightPx: Int,
    val densityDpi: Int
)

enum class DesktopWindowSnap {
    NONE,
    LEFT_HALF,
    RIGHT_HALF,
    MAXIMIZED
}

data class DesktopWindow(
    val id: String,
    val space: LumenSpace,
    val title: String,
    val xDp: Float,
    val yDp: Float,
    val widthDp: Float,
    val heightDp: Float,
    val minimized: Boolean = false,
    val snap: DesktopWindowSnap = DesktopWindowSnap.NONE,
    val zOrder: Int = 1
)

data class DesktopCursorState(
    val normX: Float = 0.50f,
    val normY: Float = 0.45f,
    val pressing: Boolean = false,
    val lastClickMillis: Long = 0L,
    val lastRightClickMillis: Long = 0L,
    val sensitivity: Float = 1.4f
)

data class DesktopKeyboardModifiers(
    val shift: Boolean = false,
    val capsLock: Boolean = false,
    val ctrl: Boolean = false,
    val alt: Boolean = false,
    val symbolsLayer: Boolean = false
)

data class DesktopModeState(
    val connectedDisplay: ExternalDisplayInfo? = null,
    val previewEnabled: Boolean = false,
    val previewExpandedMonitor: Boolean = false,
    val previewControllerOnly: Boolean = false,
    val windows: List<DesktopWindow> = emptyList(),
    val focusedWindowId: String? = null,
    val launcherOpen: Boolean = false,
    val contextMenuNormPos: Pair<Float, Float>? = null,
    val cursor: DesktopCursorState = DesktopCursorState(),
    val modifiers: DesktopKeyboardModifiers = DesktopKeyboardModifiers(),
    val lastInputSummary: String = "Trackpad & keyboard ready"
) {
    val isPhysicalExternalDisplay: Boolean get() = connectedDisplay != null
    val isDesktopActive: Boolean get() = connectedDisplay != null || previewEnabled
    val focusedWindow: DesktopWindow?
        get() = windows.firstOrNull { it.id == focusedWindowId && !it.minimized }
            ?: windows.filter { !it.minimized }.maxByOrNull { it.zOrder }
}

object DesktopWindowReducer {

    fun ensureDefaultWindows(state: DesktopModeState, activeSpace: LumenSpace): DesktopModeState {
        if (state.windows.isNotEmpty()) return state
        val primarySpace = if (activeSpace == LumenSpace.HOME) LumenSpace.DOCS else activeSpace
        val secondarySpace = if (primarySpace == LumenSpace.CODE) LumenSpace.FILES else LumenSpace.CODE
        val first = DesktopWindow(
            id = "win_${primarySpace.key}",
            space = primarySpace,
            title = primarySpace.label,
            xDp = 96f,
            yDp = 36f,
            widthDp = 560f,
            heightDp = 420f,
            zOrder = 2
        )
        val second = DesktopWindow(
            id = "win_${secondarySpace.key}",
            space = secondarySpace,
            title = secondarySpace.label,
            xDp = 220f,
            yDp = 86f,
            widthDp = 540f,
            heightDp = 400f,
            zOrder = 1
        )
        return state.copy(
            windows = listOf(second, first),
            focusedWindowId = first.id
        )
    }

    fun openOrFocusSpace(state: DesktopModeState, space: LumenSpace): DesktopModeState {
        val existing = state.windows.firstOrNull { it.space == space }
        val maxZ = (state.windows.maxOfOrNull { it.zOrder } ?: 0) + 1
        if (existing != null) {
            val updated = state.windows.map { win ->
                if (win.id == existing.id) win.copy(minimized = false, zOrder = maxZ) else win
            }
            return state.copy(
                windows = updated,
                focusedWindowId = existing.id,
                launcherOpen = false,
                contextMenuNormPos = null
            )
        }
        val stagger = (state.windows.size % 5) * 32f
        val created = DesktopWindow(
            id = "win_${space.key}",
            space = space,
            title = space.label,
            xDp = 110f + stagger,
            yDp = 34f + stagger * 0.7f,
            widthDp = 580f,
            heightDp = 430f,
            zOrder = maxZ
        )
        return state.copy(
            windows = state.windows + created,
            focusedWindowId = created.id,
            launcherOpen = false,
            contextMenuNormPos = null
        )
    }

    fun focusWindow(state: DesktopModeState, windowId: String): DesktopModeState {
        val target = state.windows.firstOrNull { it.id == windowId } ?: return state
        val maxZ = (state.windows.maxOfOrNull { it.zOrder } ?: 0) + 1
        val updated = state.windows.map { win ->
            if (win.id == target.id) win.copy(minimized = false, zOrder = maxZ) else win
        }
        return state.copy(
            windows = updated,
            focusedWindowId = target.id,
            launcherOpen = false,
            contextMenuNormPos = null
        )
    }

    fun toggleTaskbarWindow(state: DesktopModeState, windowId: String): DesktopModeState {
        val target = state.windows.firstOrNull { it.id == windowId } ?: return state
        return if (state.focusedWindowId == windowId && !target.minimized) {
            minimizeWindow(state, windowId)
        } else {
            focusWindow(state, windowId)
        }
    }

    fun moveWindow(
        state: DesktopModeState,
        windowId: String,
        dxDp: Float,
        dyDp: Float,
        desktopWidthDp: Float,
        desktopHeightDp: Float
    ): DesktopModeState {
        val maxZ = (state.windows.maxOfOrNull { it.zOrder } ?: 0) + 1
        val updated = state.windows.map { win ->
            if (win.id != windowId) win
            else {
                val maxX = (desktopWidthDp - 160f).coerceAtLeast(40f)
                val maxY = (desktopHeightDp - 110f).coerceAtLeast(24f)
                val nextX = (win.xDp + dxDp).coerceIn(0f, maxX)
                val nextY = (win.yDp + dyDp).coerceIn(0f, maxY)
                win.copy(
                    xDp = nextX,
                    yDp = nextY,
                    snap = DesktopWindowSnap.NONE,
                    zOrder = maxZ
                )
            }
        }
        return state.copy(windows = updated, focusedWindowId = windowId)
    }

    fun resizeWindow(
        state: DesktopModeState,
        windowId: String,
        dWidthDp: Float,
        dHeightDp: Float,
        desktopWidthDp: Float,
        desktopHeightDp: Float
    ): DesktopModeState {
        val updated = state.windows.map { win ->
            if (win.id != windowId) win
            else {
                val maxW = (desktopWidthDp - win.xDp).coerceAtLeast(280f)
                val maxH = (desktopHeightDp - win.yDp - 52f).coerceAtLeast(220f)
                win.copy(
                    widthDp = (win.widthDp + dWidthDp).coerceIn(280f, maxW),
                    heightDp = (win.heightDp + dHeightDp).coerceIn(220f, maxH),
                    snap = DesktopWindowSnap.NONE
                )
            }
        }
        return state.copy(windows = updated)
    }

    fun minimizeWindow(state: DesktopModeState, windowId: String): DesktopModeState {
        val updated = state.windows.map { win ->
            if (win.id == windowId) win.copy(minimized = true) else win
        }
        val nextFocus = updated.filter { !it.minimized }.maxByOrNull { it.zOrder }?.id
        return state.copy(windows = updated, focusedWindowId = nextFocus)
    }

    fun toggleMaximize(state: DesktopModeState, windowId: String): DesktopModeState {
        val maxZ = (state.windows.maxOfOrNull { it.zOrder } ?: 0) + 1
        val updated = state.windows.map { win ->
            if (win.id != windowId) win
            else {
                val nextSnap = if (win.snap == DesktopWindowSnap.MAXIMIZED) {
                    DesktopWindowSnap.NONE
                } else {
                    DesktopWindowSnap.MAXIMIZED
                }
                win.copy(snap = nextSnap, minimized = false, zOrder = maxZ)
            }
        }
        return state.copy(windows = updated, focusedWindowId = windowId)
    }

    fun snapWindow(state: DesktopModeState, windowId: String, snap: DesktopWindowSnap): DesktopModeState {
        val maxZ = (state.windows.maxOfOrNull { it.zOrder } ?: 0) + 1
        val updated = state.windows.map { win ->
            if (win.id == windowId) {
                val nextSnap = if (win.snap == snap) DesktopWindowSnap.NONE else snap
                win.copy(snap = nextSnap, minimized = false, zOrder = maxZ)
            } else win
        }
        return state.copy(windows = updated, focusedWindowId = windowId)
    }

    fun closeWindow(state: DesktopModeState, windowId: String): DesktopModeState {
        val remaining = state.windows.filterNot { it.id == windowId }
        val nextFocus = remaining.filter { !it.minimized }.maxByOrNull { it.zOrder }?.id
        return state.copy(windows = remaining, focusedWindowId = nextFocus)
    }

    fun cascadeWindows(state: DesktopModeState): DesktopModeState {
        if (state.windows.isEmpty()) return state
        val sorted = state.windows.sortedBy { it.zOrder }
        val updated = sorted.mapIndexed { idx, win ->
            val offset = (idx % 5) * 32f
            win.copy(
                xDp = 96f + offset,
                yDp = 28f + offset * 0.7f,
                widthDp = 560f,
                heightDp = 420f,
                minimized = false,
                snap = DesktopWindowSnap.NONE,
                zOrder = idx + 1
            )
        }
        return state.copy(
            windows = updated,
            focusedWindowId = updated.lastOrNull()?.id,
            contextMenuNormPos = null
        )
    }

    fun cycleFocusedWindow(state: DesktopModeState): DesktopModeState {
        if (state.windows.isEmpty()) return state
        val ordered = state.windows.sortedBy { it.id }
        val curIdx = ordered.indexOfFirst { it.id == state.focusedWindowId }
        val next = ordered[(curIdx + 1) % ordered.size]
        return focusWindow(state, next.id)
    }

    fun moveCursor(state: DesktopModeState, normDx: Float, normDy: Float): DesktopModeState {
        val nextX = (state.cursor.normX + normDx).coerceIn(0f, 1f)
        val nextY = (state.cursor.normY + normDy).coerceIn(0f, 1f)
        return state.copy(
            cursor = state.cursor.copy(normX = nextX, normY = nextY)
        )
    }
}
