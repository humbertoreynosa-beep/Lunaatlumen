package com.example.ui.desktop

import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.automirrored.rounded.KeyboardTab
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.KeyboardCapslock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.SpaceBar
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.DesktopModeState
import com.example.ui.components.specularTopSheen
import com.example.ui.theme.GlassTier
import com.example.ui.theme.LocalLumenColors
import com.example.ui.theme.LumenCyan
import com.example.ui.theme.LumenMint
import com.example.ui.theme.LumenViolet
import com.example.ui.theme.MonoFontFamily
import kotlin.math.abs

sealed interface DesktopKeyAction {
    data class Text(val text: String) : DesktopKeyAction
    data class Special(val keyCode: Int, val label: String) : DesktopKeyAction
    data class Shortcut(val keyCode: Int, val charHint: Char?, val label: String) : DesktopKeyAction
}

@Composable
fun PhoneControllerScreen(
    desktopState: DesktopModeState,
    onMoveCursor: (normDx: Float, normDy: Float) -> Unit,
    onTapCursor: () -> Unit,
    onRightClickCursor: () -> Unit,
    onTogglePressHold: (Boolean) -> Unit,
    onScrollAtCursor: (deltaYPx: Float) -> Unit,
    onCycleSensitivity: () -> Unit,
    onKeyPress: (DesktopKeyAction) -> Unit,
    onToggleShift: () -> Unit,
    onToggleCapsLock: () -> Unit,
    onToggleCtrl: () -> Unit,
    onToggleAlt: () -> Unit,
    onToggleSymbols: () -> Unit,
    onToggleLauncher: () -> Unit,
    onCycleWindow: () -> Unit,
    onTogglePreviewSplit: (() -> Unit)? = null,
    onExitPreview: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    hardwareKeyboardAttached: Boolean = false,
    onSnapFocusedWindow: ((com.example.domain.DesktopWindowSnap) -> Unit)? = null,
    onHardwareHaptic: (() -> Unit)? = null,
    onOpenLunaOnDisplay: (() -> Unit)? = null,
    onOpenActivityOnDisplay: (() -> Unit)? = null
) {
    val ext = LocalLumenColors.current
    val haptics = LocalHapticFeedback.current
    var padSize by remember { mutableStateOf(IntSize(1, 1)) }
    var activeTouchNorm by remember { mutableStateOf<Offset?>(null) }

    val focusedTitle = desktopState.focusedWindow?.title ?: "Desktop"
    val mods = desktopState.modifiers
    val isUppercase = mods.shift || mods.capsLock

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag("phone_controller_screen"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Slim Frosted Glass Status & Display Link Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = ext.glassChromeSurface,
                contentColor = Color.White,
                border = BorderStroke(1.dp, ext.rimFor(GlassTier.STANDARD, LumenMint)),
                modifier = Modifier.weight(1f)
            ) {
                Row(
                    modifier = Modifier
                        .specularTopSheen(accent = LumenMint, tier = GlassTier.STANDARD)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(LumenMint)
                    )
                    Icon(Icons.Rounded.DesktopWindows, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                    Text(
                        text = desktopState.connectedDisplay?.name ?: "Desktop Preview · $focusedTitle",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (hardwareKeyboardAttached) {
                        Text(
                            text = "HW KB",
                            fontFamily = MonoFontFamily,
                            fontSize = 9.sp,
                            color = LumenCyan
                        )
                    }
                }
            }

            if (onOpenActivityOnDisplay != null) {
                Surface(
                    onClick = onOpenActivityOnDisplay,
                    shape = CircleShape,
                    color = ext.glassChromeSurface,
                    border = BorderStroke(1.dp, ext.glassStrongRimBrush),
                    modifier = Modifier.testTag("controller_activity_btn")
                ) {
                    Box(modifier = Modifier.padding(6.dp)) {
                        Icon(
                            Icons.Rounded.Memory,
                            contentDescription = "Open Activity window",
                            tint = LumenMint,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            if (onOpenLunaOnDisplay != null) {
                Surface(
                    onClick = onOpenLunaOnDisplay,
                    shape = CircleShape,
                    color = LumenCyan.copy(alpha = 0.22f),
                    border = BorderStroke(1.dp, LumenCyan.copy(alpha = 0.65f)),
                    modifier = Modifier.testTag("controller_luna_btn")
                ) {
                    Box(modifier = Modifier.padding(6.dp)) {
                        Icon(
                            Icons.Rounded.AutoAwesome,
                            contentDescription = "Open Luna Core",
                            tint = LumenCyan,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            Surface(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onCycleSensitivity()
                },
                shape = CircleShape,
                color = ext.glassChromeSurface,
                contentColor = Color.White,
                border = BorderStroke(1.dp, ext.glassStrongRimBrush),
                modifier = Modifier.testTag("controller_sensitivity_btn")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Rounded.Speed, contentDescription = "Sensitivity", tint = LumenCyan, modifier = Modifier.size(14.dp))
                    Text(
                        text = "${desktopState.cursor.sensitivity}x",
                        fontFamily = MonoFontFamily,
                        fontSize = 11.sp,
                        color = Color.White
                    )
                }
            }

            if (onTogglePreviewSplit != null) {
                Surface(
                    onClick = onTogglePreviewSplit,
                    shape = CircleShape,
                    color = ext.glassChromeSurface,
                    border = BorderStroke(1.dp, ext.glassStrongRimBrush),
                    modifier = Modifier.testTag("controller_toggle_monitor_btn")
                ) {
                    Box(modifier = Modifier.padding(6.dp)) {
                        Icon(
                            if (desktopState.previewControllerOnly) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                            contentDescription = "Toggle monitor preview",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            if (onExitPreview != null) {
                Surface(
                    onClick = onExitPreview,
                    shape = CircleShape,
                    color = Color(0xFFFF6B81).copy(alpha = 0.28f),
                    border = BorderStroke(1.dp, Color(0xFFFF6B81).copy(alpha = 0.62f)),
                    modifier = Modifier.testTag("controller_exit_preview_btn")
                ) {
                    Box(modifier = Modifier.padding(6.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Exit Desktop Preview", tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        // Upper Portion: Precision Multi-Touch Frosted Glass Trackpad
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = ext.glassConsoleSurface,
            contentColor = Color.White,
            border = BorderStroke(1.25.dp, ext.rimFor(GlassTier.ELEVATED, LumenCyan)),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .onSizeChanged { padSize = it }
                .testTag("controller_trackpad")
                .pointerInput(desktopState.cursor.sensitivity) {
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        val startTime = System.currentTimeMillis()
                        var maxPointers = 1
                        var movedDistancePx = 0f
                        activeTouchNorm = Offset(
                            (firstDown.position.x / padSize.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                            (firstDown.position.y / padSize.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                        )

                        do {
                            val event = awaitPointerEvent()
                            val activeChanges = event.changes.filter { it.pressed }
                            if (activeChanges.size > maxPointers) {
                                maxPointers = activeChanges.size
                            }
                            if (activeChanges.size == 1) {
                                val change = activeChanges.first()
                                val delta = change.positionChange()
                                if (delta != Offset.Zero) {
                                    movedDistancePx += delta.getDistance()
                                    val w = padSize.width.coerceAtLeast(1).toFloat()
                                    val h = padSize.height.coerceAtLeast(1).toFloat()
                                    val sens = desktopState.cursor.sensitivity
                                    onMoveCursor((delta.x / w) * sens, (delta.y / h) * sens)
                                    activeTouchNorm = Offset(
                                        (change.position.x / w).coerceIn(0f, 1f),
                                        (change.position.y / h).coerceIn(0f, 1f)
                                    )
                                    change.consume()
                                }
                            } else if (activeChanges.size >= 2) {
                                val avgDy = activeChanges.map { it.positionChange().y }.average().toFloat()
                                val avgDx = activeChanges.map { it.positionChange().x }.average().toFloat()
                                movedDistancePx += (abs(avgDy) + abs(avgDx))
                                if (abs(avgDy) > 1.5f) {
                                    onScrollAtCursor(avgDy * 2.2f)
                                    activeChanges.forEach { it.consume() }
                                }
                            }
                        } while (event.changes.any { it.pressed })

                        activeTouchNorm = null
                        val elapsed = System.currentTimeMillis() - startTime
                        if (movedDistancePx < 18f && elapsed < 280L) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (maxPointers >= 2) {
                                onRightClickCursor()
                            } else {
                                onTapCursor()
                            }
                        }
                    }
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ext.surfaceBrushFor(GlassTier.CANVAS, LumenCyan))
                    .specularTopSheen(accent = LumenCyan, tier = GlassTier.ELEVATED)
            ) {
                // Subtle capacitive grid & active touch spotlight
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val step = 28.dp.toPx()
                    var x = step
                    while (x < size.width) {
                        var y = step
                        while (y < size.height) {
                            drawCircle(
                                color = Color.White.copy(alpha = 0.06f),
                                radius = 1.2.dp.toPx(),
                                center = Offset(x, y)
                            )
                            y += step
                        }
                        x += step
                    }
                    activeTouchNorm?.let { n ->
                        val px = n.x * size.width
                        val py = n.y * size.height
                        drawCircle(
                            brush = Brush.radialGradient(
                                listOf(LumenCyan.copy(alpha = 0.34f), Color.Transparent),
                                center = Offset(px, py),
                                radius = 56.dp.toPx()
                            ),
                            radius = 56.dp.toPx(),
                            center = Offset(px, py)
                        )
                    }
                }

                // Trackpad HUD overlay
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.Mouse, contentDescription = null, tint = LumenCyan, modifier = Modifier.size(14.dp))
                    Text(
                        text = "TOUCHPAD · ${desktopState.lastInputSummary}",
                        fontFamily = MonoFontFamily,
                        fontSize = 10.sp,
                        color = Color.White.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Text(
                    text = "Glide to move cursor · Tap to click · Two-finger scroll or right-click",
                    fontSize = 10.sp,
                    color = Color.White.copy(alpha = 0.40f),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp)
                )
            }
        }

        // Tactile Frosted Glass Left / Scroll / Snap / Right Click Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onHardwareHaptic?.invoke()
                    onTapCursor()
                },
                shape = RoundedCornerShape(12.dp),
                color = if (desktopState.cursor.pressing) LumenMint.copy(alpha = 0.30f) else ext.glassChromeSurface,
                border = if (desktopState.cursor.pressing) BorderStroke(1.dp, LumenMint) else BorderStroke(1.dp, ext.glassStrongRimBrush),
                modifier = Modifier
                    .weight(1.3f)
                    .height(38.dp)
                    .testTag("controller_left_click")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("Left Click", style = MaterialTheme.typography.labelMedium, color = Color.White)
                }
            }

            if (onSnapFocusedWindow != null) {
                Surface(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSnapFocusedWindow(com.example.domain.DesktopWindowSnap.LEFT_HALF)
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = ext.glassChromeSurface,
                    border = BorderStroke(1.dp, ext.glassStrongRimBrush),
                    modifier = Modifier
                        .height(38.dp)
                        .testTag("controller_snap_left")
                ) {
                    Box(modifier = Modifier.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                        Text("L", fontFamily = MonoFontFamily, fontSize = 11.sp, color = LumenCyan)
                    }
                }
                Surface(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSnapFocusedWindow(com.example.domain.DesktopWindowSnap.RIGHT_HALF)
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = ext.glassChromeSurface,
                    border = BorderStroke(1.dp, ext.glassStrongRimBrush),
                    modifier = Modifier
                        .height(38.dp)
                        .testTag("controller_snap_right")
                ) {
                    Box(modifier = Modifier.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                        Text("R", fontFamily = MonoFontFamily, fontSize = 11.sp, color = LumenCyan)
                    }
                }
            }

            Surface(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onHardwareHaptic?.invoke()
                    onTogglePressHold(!desktopState.cursor.pressing)
                },
                shape = RoundedCornerShape(12.dp),
                color = if (desktopState.cursor.pressing) LumenCyan.copy(alpha = 0.32f) else ext.glassChromeSurface,
                border = if (desktopState.cursor.pressing) BorderStroke(1.dp, LumenCyan) else BorderStroke(1.dp, ext.glassStrongRimBrush),
                modifier = Modifier
                    .height(38.dp)
                    .testTag("controller_drag_lock")
            ) {
                Box(modifier = Modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                    Text(if (desktopState.cursor.pressing) "Drag: ON" else "Drag", style = MaterialTheme.typography.labelSmall, color = Color.White)
                }
            }

            Surface(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onScrollAtCursor(160f)
                },
                shape = RoundedCornerShape(12.dp),
                color = ext.glassChromeSurface,
                border = BorderStroke(1.dp, ext.glassStrongRimBrush),
                modifier = Modifier
                    .size(38.dp)
                    .testTag("controller_scroll_up")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Scroll up", tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }

            Surface(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onScrollAtCursor(-160f)
                },
                shape = RoundedCornerShape(12.dp),
                color = ext.glassChromeSurface,
                border = BorderStroke(1.dp, ext.glassStrongRimBrush),
                modifier = Modifier
                    .size(38.dp)
                    .testTag("controller_scroll_down")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Scroll down", tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }

            Surface(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onRightClickCursor()
                },
                shape = RoundedCornerShape(12.dp),
                color = ext.glassChromeSurface,
                border = BorderStroke(1.dp, ext.glassStrongRimBrush),
                modifier = Modifier
                    .weight(1.2f)
                    .height(38.dp)
                    .testTag("controller_right_click")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("Right Click", style = MaterialTheme.typography.labelMedium, color = Color.White)
                }
            }
        }

        // Lower Portion: Compact Backlit Frosted Glass QWERTY Keyboard
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = ext.glassConsoleSurface,
            contentColor = Color.White,
            border = BorderStroke(1.dp, ext.glassStrongRimBrush),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("controller_keyboard")
        ) {
            Column(
                modifier = Modifier
                    .specularTopSheen(tier = GlassTier.ELEVATED)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                // Function & Navigation Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FnKeyChip("Esc") {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onKeyPress(DesktopKeyAction.Special(KeyEvent.KEYCODE_ESCAPE, "Esc"))
                    }
                    FnKeyChip("Tab", icon = Icons.AutoMirrored.Rounded.KeyboardTab) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onKeyPress(DesktopKeyAction.Special(KeyEvent.KEYCODE_TAB, "Tab"))
                    }
                    FnKeyChip("Launcher") {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleLauncher()
                    }
                    FnKeyChip("Alt+Tab") {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onCycleWindow()
                    }
                    FnKeyChip("Ctrl+S") {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onKeyPress(DesktopKeyAction.Shortcut(KeyEvent.KEYCODE_S, 's', "Ctrl+S"))
                    }
                    FnKeyChip("Ctrl+K") {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onKeyPress(DesktopKeyAction.Shortcut(KeyEvent.KEYCODE_K, 'k', "Ctrl+K"))
                    }
                    FnArrowChip("Left", Icons.AutoMirrored.Rounded.KeyboardArrowLeft) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onKeyPress(DesktopKeyAction.Special(KeyEvent.KEYCODE_DPAD_LEFT, "Left"))
                    }
                    FnArrowChip("Up", Icons.Rounded.KeyboardArrowUp) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onKeyPress(DesktopKeyAction.Special(KeyEvent.KEYCODE_DPAD_UP, "Up"))
                    }
                    FnArrowChip("Down", Icons.Rounded.KeyboardArrowDown) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onKeyPress(DesktopKeyAction.Special(KeyEvent.KEYCODE_DPAD_DOWN, "Down"))
                    }
                    FnArrowChip("Right", Icons.AutoMirrored.Rounded.KeyboardArrowRight) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onKeyPress(DesktopKeyAction.Special(KeyEvent.KEYCODE_DPAD_RIGHT, "Right"))
                    }
                }

                if (!mods.symbolsLayer) {
                    // Row 1: q w e r t y u i o p
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p").forEach { ch ->
                            val out = if (isUppercase) ch.uppercase() else ch
                            CharKey(out) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onKeyPress(DesktopKeyAction.Text(out))
                            }
                        }
                    }

                    // Row 2: a s d f g h j k l
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l").forEach { ch ->
                            val out = if (isUppercase) ch.uppercase() else ch
                            CharKey(out) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onKeyPress(DesktopKeyAction.Text(out))
                            }
                        }
                    }

                    // Row 3: Shift + z..m + Backspace
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ModifierKey(
                            label = if (mods.capsLock) "CAPS" else "⇧",
                            active = isUppercase,
                            weight = 1.4f,
                            tag = "key_shift",
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (mods.shift) onToggleCapsLock() else onToggleShift()
                            }
                        )
                        listOf("z", "x", "c", "v", "b", "n", "m").forEach { ch ->
                            val out = if (isUppercase) ch.uppercase() else ch
                            CharKey(out) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onKeyPress(DesktopKeyAction.Text(out))
                            }
                        }
                        ActionKey(
                            icon = Icons.AutoMirrored.Rounded.Backspace,
                            desc = "Backspace",
                            weight = 1.4f,
                            tag = "key_backspace"
                        ) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onKeyPress(DesktopKeyAction.Special(KeyEvent.KEYCODE_DEL, "Backspace"))
                        }
                    }
                } else {
                    // Symbol / Numbers Row 1
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").forEach { ch ->
                            CharKey(ch) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onKeyPress(DesktopKeyAction.Text(ch))
                            }
                        }
                    }
                    // Symbol Row 2
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("@", "#", "$", "_", "&", "-", "+", "(", ")", "/").forEach { ch ->
                            CharKey(ch) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onKeyPress(DesktopKeyAction.Text(ch))
                            }
                        }
                    }
                    // Symbol Row 3
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("{", "}", "[", "]", "=", "\"", "'", ":", ";", "!").forEach { ch ->
                            CharKey(ch) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onKeyPress(DesktopKeyAction.Text(ch))
                            }
                        }
                        ActionKey(
                            icon = Icons.AutoMirrored.Rounded.Backspace,
                            desc = "Backspace",
                            weight = 1.2f,
                            tag = "key_backspace"
                        ) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onKeyPress(DesktopKeyAction.Special(KeyEvent.KEYCODE_DEL, "Backspace"))
                        }
                    }
                }

                // Bottom Control Row: 123/ABC, Ctrl, Alt, Space, Dot, Enter
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ModifierKey(
                        label = if (mods.symbolsLayer) "ABC" else "123",
                        active = mods.symbolsLayer,
                        weight = 1.25f,
                        tag = "key_symbols",
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleSymbols()
                        }
                    )
                    ModifierKey(
                        label = "Ctrl",
                        active = mods.ctrl,
                        weight = 1.15f,
                        tag = "key_ctrl",
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleCtrl()
                        }
                    )
                    ModifierKey(
                        label = "Alt",
                        active = mods.alt,
                        weight = 1.05f,
                        tag = "key_alt",
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleAlt()
                        }
                    )
                    Surface(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onKeyPress(DesktopKeyAction.Text(" "))
                        },
                        shape = RoundedCornerShape(9.dp),
                        color = Color.White.copy(alpha = 0.13f),
                        border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.22f)),
                        modifier = Modifier
                            .weight(3.2f)
                            .height(38.dp)
                            .testTag("key_space")
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.SpaceBar, contentDescription = "Space", tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = focusedTitle,
                                fontSize = 11.sp,
                                color = Color.White.copy(alpha = 0.68f),
                                maxLines = 1
                            )
                        }
                    }
                    CharKey(".", weight = 0.9f) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onKeyPress(DesktopKeyAction.Text("."))
                    }
                    ActionKey(
                        icon = Icons.AutoMirrored.Rounded.KeyboardReturn,
                        desc = "Enter",
                        weight = 1.45f,
                        accent = LumenCyan,
                        tag = "key_enter"
                    ) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onKeyPress(DesktopKeyAction.Special(KeyEvent.KEYCODE_ENTER, "Enter"))
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.CharKey(
    label: String,
    weight: Float = 1f,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(9.dp),
        color = Color.White.copy(alpha = 0.12f),
        border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.20f)),
        modifier = Modifier
            .weight(weight)
            .height(38.dp)
            .testTag("key_${label}")
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                fontFamily = MonoFontFamily,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White
            )
        }
    }
}

@Composable
private fun RowScope.ModifierKey(
    label: String,
    active: Boolean,
    weight: Float,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(9.dp),
        color = if (active) LumenCyan.copy(alpha = 0.32f) else Color.White.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, if (active) LumenCyan else Color.White.copy(alpha = 0.24f)),
        modifier = Modifier
            .weight(weight)
            .height(38.dp)
            .testTag(tag)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White
            )
        }
    }
}

@Composable
private fun RowScope.ActionKey(
    icon: ImageVector,
    desc: String,
    weight: Float,
    accent: Color = Color.White,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(9.dp),
        color = if (accent == LumenCyan) LumenCyan.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.36f)),
        modifier = Modifier
            .weight(weight)
            .height(38.dp)
            .testTag(tag)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = desc, tint = Color.White, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun FnKeyChip(
    label: String,
    icon: ImageVector? = null,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = Color.White.copy(alpha = 0.10f),
        border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.20f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = LumenCyan, modifier = Modifier.size(13.dp))
            }
            Text(label, fontFamily = MonoFontFamily, fontSize = 11.sp, color = Color.White)
        }
    }
}

@Composable
private fun FnArrowChip(
    desc: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = Color.White.copy(alpha = 0.10f),
        border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.20f))
    ) {
        Box(modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = desc, tint = Color.White, modifier = Modifier.size(15.dp))
        }
    }
}
