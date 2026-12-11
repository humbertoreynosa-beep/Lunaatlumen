package com.example.domain

import android.graphics.RectF
import com.example.data.model.LumenSpace
import com.example.ui.desktop.DesktopInputBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DesktopModeTest {

    @Test
    fun ensureDefaultWindowsSeedsPrimaryAndSecondaryWindows() {
        val initial = DesktopModeState(previewEnabled = true)
        val seeded = DesktopWindowReducer.ensureDefaultWindows(initial, LumenSpace.HOME)
        assertEquals(2, seeded.windows.size)
        assertEquals("win_docs", seeded.focusedWindowId)
        assertTrue(seeded.windows.any { it.space == LumenSpace.CODE })
        assertTrue(seeded.isDesktopActive)
        assertFalse(seeded.isPhysicalExternalDisplay)
    }

    @Test
    fun openMinimizeMaximizeSnapAndCloseWindowLifecycle() {
        var state = DesktopWindowReducer.ensureDefaultWindows(DesktopModeState(), LumenSpace.DOCS)
        state = DesktopWindowReducer.openOrFocusSpace(state, LumenSpace.SHEETS)
        assertEquals("win_sheets", state.focusedWindowId)
        assertEquals(3, state.windows.size)

        state = DesktopWindowReducer.toggleMaximize(state, "win_sheets")
        assertEquals(DesktopWindowSnap.MAXIMIZED, state.focusedWindow?.snap)

        state = DesktopWindowReducer.snapWindow(state, "win_sheets", DesktopWindowSnap.LEFT_HALF)
        assertEquals(DesktopWindowSnap.LEFT_HALF, state.focusedWindow?.snap)

        state = DesktopWindowReducer.toggleTaskbarWindow(state, "win_sheets")
        assertTrue(state.windows.first { it.id == "win_sheets" }.minimized)

        state = DesktopWindowReducer.toggleTaskbarWindow(state, "win_sheets")
        assertFalse(state.windows.first { it.id == "win_sheets" }.minimized)
        assertEquals("win_sheets", state.focusedWindowId)

        state = DesktopWindowReducer.closeWindow(state, "win_sheets")
        assertFalse(state.windows.any { it.id == "win_sheets" })
        assertNotNull(state.focusedWindowId)
    }

    @Test
    fun moveResizeCascadeCycleAndCursorBounds() {
        var state = DesktopWindowReducer.ensureDefaultWindows(DesktopModeState(), LumenSpace.DOCS)
        val focusedId = state.focusedWindowId!!
        state = DesktopWindowReducer.moveWindow(state, focusedId, dxDp = 25f, dyDp = 15f, desktopWidthDp = 1280f, desktopHeightDp = 720f)
        val moved = state.focusedWindow!!
        assertEquals(121f, moved.xDp, 0.01f)
        assertEquals(51f, moved.yDp, 0.01f)
        assertEquals(DesktopWindowSnap.NONE, moved.snap)

        state = DesktopWindowReducer.resizeWindow(state, focusedId, dWidthDp = 60f, dHeightDp = -40f, desktopWidthDp = 1280f, desktopHeightDp = 720f)
        val resized = state.focusedWindow!!
        assertEquals(620f, resized.widthDp, 0.01f)
        assertEquals(380f, resized.heightDp, 0.01f)

        val beforeCycle = state.focusedWindowId
        state = DesktopWindowReducer.cycleFocusedWindow(state)
        assertTrue(state.focusedWindowId != beforeCycle)

        state = DesktopWindowReducer.cascadeWindows(state)
        assertTrue(state.windows.all { !it.minimized && it.snap == DesktopWindowSnap.NONE })

        state = DesktopWindowReducer.moveCursor(state, 2.0f, -2.0f)
        assertEquals(1.0f, state.cursor.normX, 0.001f)
        assertEquals(0.0f, state.cursor.normY, 0.001f)
    }

    @Test
    fun inputBridgeMapsNormalizedCoordinatesToFullAndSubBounds() {
        val full = DesktopInputBridge.mapNormalizedToTarget(
            normX = 0.5f,
            normY = 0.5f,
            viewWidth = 1001,
            viewHeight = 501,
            bounds = null
        )
        assertEquals(500f, full.first, 0.01f)
        assertEquals(250f, full.second, 0.01f)

        val sub = DesktopInputBridge.mapNormalizedToTarget(
            normX = 0.5f,
            normY = 1.0f,
            viewWidth = 1080,
            viewHeight = 2400,
            bounds = RectF(100f, 200f, 901f, 801f)
        )
        assertEquals(500f, sub.first, 0.01f)
        assertEquals(800f, sub.second, 0.01f)
    }

    @Test
    fun closingLastWindowLeavesNullFocus() {
        var state = DesktopWindowReducer.openOrFocusSpace(DesktopModeState(), LumenSpace.MAIL)
        state = DesktopWindowReducer.closeWindow(state, "win_mail")
        assertNull(state.focusedWindowId)
        assertTrue(state.windows.isEmpty())
    }
}
