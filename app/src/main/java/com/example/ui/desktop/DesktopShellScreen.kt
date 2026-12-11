package com.example.ui.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Minimize
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.ViewColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.data.model.LumenNodeType
import com.example.data.model.LumenSpace
import com.example.domain.DesktopCursorState
import com.example.domain.DesktopModeState
import com.example.domain.DesktopWindow
import com.example.domain.DesktopWindowSnap
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import com.example.os.HardwareTelemetrySnapshot
import com.example.ui.components.GlassCard
import com.example.ui.components.LumenAuroraBackground
import com.example.ui.components.LunaInteractionOrb
import com.example.ui.components.spaceIcon
import com.example.ui.components.specularTopSheen
import com.example.ui.theme.GlassTier
import com.example.ui.theme.LocalLumenColors
import com.example.ui.theme.LumenCoral
import com.example.ui.theme.LumenCyan
import com.example.ui.theme.LumenMint
import com.example.ui.theme.LumenViolet
import com.example.ui.theme.MonoFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun DesktopShellScreen(
    desktopState: DesktopModeState,
    windowTitleForSpace: (LumenSpace) -> String,
    trayCount: Int,
    onOpenSpace: (LumenSpace) -> Unit,
    onCreateFile: (LumenNodeType) -> Unit,
    onFocusWindow: (String) -> Unit,
    onToggleTaskbarWindow: (String) -> Unit,
    onMoveWindow: (windowId: String, dxDp: Float, dyDp: Float, maxW: Float, maxH: Float) -> Unit,
    onResizeWindow: (windowId: String, dwDp: Float, dhDp: Float, maxW: Float, maxH: Float) -> Unit,
    onMinimizeWindow: (String) -> Unit,
    onToggleMaximizeWindow: (String) -> Unit,
    onSnapWindow: (String, DesktopWindowSnap) -> Unit,
    onCloseWindow: (String) -> Unit,
    onCascadeWindows: () -> Unit,
    onToggleLauncher: () -> Unit,
    onDismissOverlays: () -> Unit,
    onOpenPalette: () -> Unit,
    onOpenAssistant: () -> Unit,
    onToggleTheme: () -> Unit,
    onOpenSettings: () -> Unit,
    onExitPreview: () -> Unit,
    modifier: Modifier = Modifier,
    hardwareTelemetry: HardwareTelemetrySnapshot = HardwareTelemetrySnapshot(),
    healthyServicesCount: Int = 0,
    totalServicesCount: Int = 0,
    backgroundDaemonRunning: Boolean = false,
    lunaIsBusy: Boolean = false,
    lunaNeedsAttention: Boolean = false,
    activeTaskCount: Int = 0,
    runningProcessCount: Int = 0,
    onOpenOsStatus: (() -> Unit)? = null,
    renderSpaceContent: @Composable (LumenSpace) -> Unit
) {
    val ext = LocalLumenColors.current
    val density = LocalDensity.current.density
    var clockLabel by remember {
        mutableStateOf(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()))
    }
    LaunchedEffect(Unit) {
        while (isActive) {
            clockLabel = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            delay(15_000L)
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .testTag("desktop_shell_root")
    ) {
        val totalW = maxWidth.value
        val totalH = maxHeight.value
        val taskbarHeightDp = 52f
        val workspaceH = (totalH - taskbarHeightDp - 8f).coerceAtLeast(180f)

        // Aurora desktop wallpaper
        LumenAuroraBackground(
            spaceKey = desktopState.focusedWindow?.space ?: LumenSpace.HOME,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { onDismissOverlays() })
                }
        )

        // Left-side translucent Desktop Shortcuts rail
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 12.dp, top = 14.dp, bottom = (taskbarHeightDp + 12f).dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                LumenSpace.ACTIVITY,
                LumenSpace.FILES,
                LumenSpace.DOCS,
                LumenSpace.SHEETS,
                LumenSpace.SLIDES,
                LumenSpace.CODE,
                LumenSpace.MAIL,
                LumenSpace.MEDIA
            ).forEach { sp ->
                DesktopIconTile(
                    space = sp,
                    active = desktopState.focusedWindow?.space == sp,
                    onClick = { onOpenSpace(sp) }
                )
            }
        }

        // Ambient Persistent Luna Core Spatial Presence on Desktop Canvas (behind active windows)
        GlassCard(
            tier = GlassTier.STANDARD,
            accentColor = if (lunaNeedsAttention) LumenCoral else LumenCyan,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 14.dp, end = 14.dp)
                .zIndex(0.5f)
                .testTag("desktop_luna_presence_widget")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LunaInteractionOrb(
                    isBusy = lunaIsBusy,
                    needsAttention = lunaNeedsAttention,
                    size = 44.dp,
                    testTagName = "desktop_canvas_luna_orb",
                    onClick = onOpenAssistant
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Luna Core",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = when {
                            lunaNeedsAttention -> "Approval needed"
                            lunaIsBusy -> "Executing · $activeTaskCount tasks"
                            else -> "$activeTaskCount tasks · $runningProcessCount procs"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Open Non-Minimized Windows Layer
        val orderedWindows = remember(desktopState.windows) {
            desktopState.windows.filter { !it.minimized }.sortedBy { it.zOrder }
        }
        orderedWindows.forEach { win ->
            val isFocused = desktopState.focusedWindowId == win.id
            val computedBounds = remember(win, totalW, workspaceH) {
                resolveWindowBounds(win, totalW, workspaceH)
            }
            DesktopWindowFrame(
                window = win,
                subtitle = windowTitleForSpace(win.space),
                focused = isFocused,
                xDp = computedBounds.x,
                yDp = computedBounds.y,
                widthDp = computedBounds.w,
                heightDp = computedBounds.h,
                density = density,
                desktopWidthDp = totalW,
                desktopHeightDp = workspaceH,
                onFocus = { onFocusWindow(win.id) },
                onMove = { dx, dy -> onMoveWindow(win.id, dx, dy, totalW, workspaceH) },
                onResize = { dw, dh -> onResizeWindow(win.id, dw, dh, totalW, workspaceH) },
                onMinimize = { onMinimizeWindow(win.id) },
                onToggleMaximize = { onToggleMaximizeWindow(win.id) },
                onSnapLeft = { onSnapWindow(win.id, DesktopWindowSnap.LEFT_HALF) },
                onSnapRight = { onSnapWindow(win.id, DesktopWindowSnap.RIGHT_HALF) },
                onClose = { onCloseWindow(win.id) },
                modifier = Modifier.zIndex(win.zOrder.toFloat() + 1f)
            ) {
                renderSpaceContent(win.space)
            }
        }

        // Floating App Launcher Panel
        AnimatedVisibility(
            visible = desktopState.launcherOpen,
            enter = fadeIn() + scaleIn(initialScale = 0.94f),
            exit = fadeOut() + scaleOut(targetScale = 0.94f),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 12.dp, bottom = (taskbarHeightDp + 14f).dp)
                .zIndex(900f)
        ) {
            GlassCard(
                tier = GlassTier.ELEVATED,
                accentColor = LumenCyan,
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier
                    .width(340.dp)
                    .testTag("desktop_launcher_panel")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "LUNA.OSX DESKTOP",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.5.sp,
                            modifier = Modifier.weight(1f)
                        )
                        if (!desktopState.isPhysicalExternalDisplay && desktopState.previewEnabled) {
                            Surface(
                                onClick = onExitPreview,
                                shape = CircleShape,
                                color = LumenViolet.copy(alpha = 0.25f),
                                border = BorderStroke(1.dp, LumenViolet.copy(alpha = 0.55f))
                            ) {
                                Text(
                                    text = "Exit Preview",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    // Spaces launcher grid
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LumenSpace.navigable.chunked(4).forEach { rowSpaces ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                rowSpaces.forEach { sp ->
                                    Surface(
                                        onClick = { onOpenSpace(sp) },
                                        shape = RoundedCornerShape(12.dp),
                                        color = ext.glassSurfaceStrong,
                                        border = BorderStroke(1.dp, ext.glassRimBrush),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("desktop_launch_${sp.key}")
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp)
                                        ) {
                                            Icon(
                                                spaceIcon(sp),
                                                contentDescription = sp.label,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(Modifier.height(3.dp))
                                            Text(
                                                text = sp.label,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                                if (rowSpaces.size < 4) {
                                    repeat(4 - rowSpaces.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = ext.glassBorder.copy(alpha = 0.4f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LauncherQuickChip("+ Doc") { onCreateFile(LumenNodeType.DOC); onOpenSpace(LumenSpace.DOCS) }
                        LauncherQuickChip("+ Sheet") { onCreateFile(LumenNodeType.SHEET); onOpenSpace(LumenSpace.SHEETS) }
                        LauncherQuickChip("+ Code") { onCreateFile(LumenNodeType.CODE); onOpenSpace(LumenSpace.CODE) }
                        LauncherQuickChip("Cascade") { onCascadeWindows() }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LauncherQuickChip("Palette") { onDismissOverlays(); onOpenPalette() }
                        LauncherQuickChip("Core AI") { onDismissOverlays(); onOpenAssistant() }
                        LauncherQuickChip("Settings") { onDismissOverlays(); onOpenSettings() }
                    }
                }
            }
        }

        // Right-Click Desktop Context Menu
        desktopState.contextMenuNormPos?.let { (nx, ny) ->
            val menuX = (nx * totalW).coerceIn(12f, (totalW - 210f).coerceAtLeast(12f))
            val menuY = (ny * workspaceH).coerceIn(12f, (workspaceH - 220f).coerceAtLeast(12f))
            GlassCard(
                tier = GlassTier.ELEVATED,
                accentColor = LumenCyan,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .offset { IntOffset((menuX * density).roundToInt(), (menuY * density).roundToInt()) }
                    .width(200.dp)
                    .zIndex(920f)
                    .testTag("desktop_context_menu")
            ) {
                Column(modifier = Modifier.padding(6.dp)) {
                    ContextMenuAction("New Document") { onCreateFile(LumenNodeType.DOC); onOpenSpace(LumenSpace.DOCS) }
                    ContextMenuAction("New Spreadsheet") { onCreateFile(LumenNodeType.SHEET); onOpenSpace(LumenSpace.SHEETS) }
                    ContextMenuAction("Open Code Terminal") { onOpenSpace(LumenSpace.CODE) }
                    ContextMenuAction("Cascade Windows") { onCascadeWindows() }
                    ContextMenuAction("Toggle Dark / Light") { onToggleTheme(); onDismissOverlays() }
                    if (!desktopState.isPhysicalExternalDisplay && desktopState.previewEnabled) {
                        ContextMenuAction("Exit Desktop Preview") { onExitPreview() }
                    }
                }
            }
        }

        // Bottom Frosted Desktop Taskbar
        val taskbarBg = ext.glassChromeSurface
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = taskbarBg,
            contentColor = Color.White,
            border = BorderStroke(1.dp, ext.glassStrongRimBrush),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .height(44.dp)
                .zIndex(950f)
                .testTag("desktop_taskbar")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .specularTopSheen(accent = Color.White, tier = GlassTier.ELEVATED)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Start / Launcher Pill
                Surface(
                    onClick = onToggleLauncher,
                    shape = RoundedCornerShape(12.dp),
                    color = if (desktopState.launcherOpen) LumenCyan.copy(alpha = 0.34f) else Color.White.copy(alpha = 0.14f),
                    contentColor = Color.White,
                    border = BorderStroke(1.dp, if (desktopState.launcherOpen) LumenCyan else Color.White.copy(alpha = 0.28f)),
                    modifier = Modifier.testTag("desktop_launcher_btn")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(Icons.Rounded.Apps, contentDescription = "Launcher", tint = LumenCyan, modifier = Modifier.size(16.dp))
                        Text("Luna", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = Color.White)
                    }
                }

                // Active / Minimized Window Pills
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    desktopState.windows.sortedBy { it.id }.forEach { win ->
                        val active = desktopState.focusedWindowId == win.id && !win.minimized
                        Surface(
                            onClick = { onToggleTaskbarWindow(win.id) },
                            shape = RoundedCornerShape(10.dp),
                            color = when {
                                active -> LumenCyan.copy(alpha = 0.28f)
                                win.minimized -> Color.White.copy(alpha = 0.06f)
                                else -> Color.White.copy(alpha = 0.12f)
                            },
                            contentColor = Color.White,
                            border = BorderStroke(
                                1.dp,
                                if (active) LumenCyan.copy(alpha = 0.78f) else Color.White.copy(alpha = 0.22f)
                            ),
                            modifier = Modifier.testTag("desktop_task_${win.space.key}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(if (active) LumenMint else Color.White.copy(alpha = 0.45f))
                                )
                                Icon(spaceIcon(win.space), contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                Text(
                                    text = win.title,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (win.minimized) Color.White.copy(alpha = 0.65f) else Color.White,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // Quick System Actions + Clock
                Surface(
                    onClick = onOpenPalette,
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.12f),
                    modifier = Modifier.size(30.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Search, contentDescription = "Search", tint = Color.White, modifier = Modifier.size(15.dp))
                    }
                }
                LunaInteractionOrb(
                    isBusy = lunaIsBusy,
                    needsAttention = lunaNeedsAttention,
                    size = 34.dp,
                    testTagName = "desktop_luna_orb",
                    onClick = onOpenAssistant
                )
                Surface(
                    onClick = onToggleTheme,
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.12f),
                    modifier = Modifier.size(30.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Contrast, contentDescription = "Theme", tint = Color.White, modifier = Modifier.size(15.dp))
                    }
                }
                Surface(
                    onClick = { (onOpenOsStatus ?: onOpenSettings).invoke() },
                    shape = RoundedCornerShape(10.dp),
                    color = Color.White.copy(alpha = 0.11f),
                    border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.20f)),
                    modifier = Modifier.testTag("desktop_system_tray")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (hardwareTelemetry.hardwareKeyboardAttached) {
                            Icon(Icons.Rounded.Keyboard, contentDescription = "Hardware Keyboard", tint = LumenCyan, modifier = Modifier.size(13.dp))
                        }
                        Icon(
                            if (hardwareTelemetry.isNetworkOnline) Icons.Rounded.Wifi else Icons.Rounded.WifiOff,
                            contentDescription = "Network ${hardwareTelemetry.networkTransport}",
                            tint = if (hardwareTelemetry.isNetworkOnline) LumenMint else Color.White.copy(alpha = 0.55f),
                            modifier = Modifier.size(13.dp)
                        )
                        if (hardwareTelemetry.batteryLevelPct >= 0) {
                            Icon(
                                if (hardwareTelemetry.isCharging) Icons.Rounded.BatteryChargingFull else Icons.Rounded.BatteryStd,
                                contentDescription = "Battery",
                                tint = if (hardwareTelemetry.batteryLevelPct < 20 && !hardwareTelemetry.isCharging) LumenCoral else LumenMint,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "${hardwareTelemetry.batteryLevelPct}%",
                                fontFamily = MonoFontFamily,
                                fontSize = 10.sp,
                                color = Color.White,
                                maxLines = 1
                            )
                        }
                        if (totalServicesCount > 0) {
                            val svcTint = if (healthyServicesCount == totalServicesCount) LumenMint else LumenCoral
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (backgroundDaemonRunning) LumenCyan else svcTint)
                            )
                        }
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color.White.copy(alpha = 0.10f),
                    modifier = Modifier.testTag("desktop_display_badge")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(Icons.Rounded.DesktopWindows, contentDescription = null, tint = LumenMint, modifier = Modifier.size(13.dp))
                        Text(
                            text = if (trayCount > 0) "$clockLabel · Tray($trayCount)" else clockLabel,
                            fontFamily = MonoFontFamily,
                            fontSize = 11.sp,
                            color = Color.White,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // Virtual Pointer Cursor Layer (never consumes pointer events so real taps pass straight through)
        VirtualDesktopCursorOverlay(
            cursor = desktopState.cursor,
            modifier = Modifier
                .fillMaxSize()
                .zIndex(999f)
        )
    }
}

private data class WindowRect(val x: Float, val y: Float, val w: Float, val h: Float)

private fun resolveWindowBounds(win: DesktopWindow, totalW: Float, workspaceH: Float): WindowRect {
    val usableW = (totalW - 16f).coerceAtLeast(240f)
    val usableH = (workspaceH - 12f).coerceAtLeast(180f)
    return when (win.snap) {
        DesktopWindowSnap.MAXIMIZED -> WindowRect(8f, 6f, usableW, usableH)
        DesktopWindowSnap.LEFT_HALF -> WindowRect(8f, 6f, (usableW / 2f - 4f).coerceAtLeast(180f), usableH)
        DesktopWindowSnap.RIGHT_HALF -> {
            val half = (usableW / 2f - 4f).coerceAtLeast(180f)
            WindowRect(8f + half + 8f, 6f, half, usableH)
        }
        DesktopWindowSnap.NONE -> {
            val w = win.widthDp.coerceIn(240f.coerceAtMost(usableW), usableW)
            val h = win.heightDp.coerceIn(180f.coerceAtMost(usableH), usableH)
            val x = win.xDp.coerceIn(6f, (totalW - w - 6f).coerceAtLeast(6f))
            val y = win.yDp.coerceIn(6f, (workspaceH - h - 4f).coerceAtLeast(6f))
            WindowRect(x, y, w, h)
        }
    }
}

@Composable
private fun DesktopIconTile(
    space: LumenSpace,
    active: Boolean,
    onClick: () -> Unit
) {
    val ext = LocalLumenColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (active) LumenCyan.copy(alpha = if (ext.isDark) 0.20f else 0.34f) else ext.glassChromeSurface,
        contentColor = Color.White,
        border = BorderStroke(
            1.dp,
            if (active) ext.rimFor(GlassTier.ELEVATED, LumenCyan) else ext.glassStrongRimBrush
        ),
        modifier = Modifier
            .width(66.dp)
            .testTag("desktop_icon_${space.key}")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .specularTopSheen(accent = if (active) LumenCyan else Color.White, tier = GlassTier.STANDARD)
                .padding(vertical = 8.dp, horizontal = 4.dp)
        ) {
            Icon(spaceIcon(space), contentDescription = space.label, tint = Color.White, modifier = Modifier.size(20.dp))
            Spacer(Modifier.height(3.dp))
            Text(
                text = space.label,
                fontSize = 10.sp,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DesktopWindowFrame(
    window: DesktopWindow,
    subtitle: String,
    focused: Boolean,
    xDp: Float,
    yDp: Float,
    widthDp: Float,
    heightDp: Float,
    density: Float,
    desktopWidthDp: Float,
    desktopHeightDp: Float,
    onFocus: () -> Unit,
    onMove: (Float, Float) -> Unit,
    onResize: (Float, Float) -> Unit,
    onMinimize: () -> Unit,
    onToggleMaximize: () -> Unit,
    onSnapLeft: () -> Unit,
    onSnapRight: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val ext = LocalLumenColors.current
    val shape = RoundedCornerShape(18.dp)
    val frameTier = if (focused) GlassTier.ELEVATED else GlassTier.CANVAS
    val frameBg = ext.surfaceFor(frameTier)
    val titlebarBg = if (focused) {
        if (ext.isDark) Color(0xFF141E44).copy(alpha = 0.68f) else Color(0xFF151E3E).copy(alpha = 0.76f)
    } else {
        if (ext.isDark) Color(0xFF0F1634).copy(alpha = 0.52f) else Color(0xFF1B2446).copy(alpha = 0.62f)
    }

    Surface(
        shape = shape,
        color = frameBg,
        shadowElevation = if (focused) 12.dp else 3.dp,
        border = BorderStroke(
            if (focused) 1.4.dp else 1.dp,
            ext.rimFor(frameTier, accent = if (focused) LumenCyan else null)
        ),
        modifier = modifier
            .offset { IntOffset((xDp * density).roundToInt(), (yDp * density).roundToInt()) }
            .width(widthDp.dp)
            .height(heightDp.dp)
            .testTag("desktop_window_${window.space.key}")
            .pointerInput(window.id) {
                detectTapGestures(onPress = { onFocus() })
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ext.surfaceBrushFor(frameTier, accent = if (focused) LumenCyan else null))
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Draggable Glass Window Titlebar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(titlebarBg)
                        .specularTopSheen(accent = if (focused) LumenCyan else Color.White, tier = GlassTier.ELEVATED)
                        .pointerInput(window.id, desktopWidthDp, desktopHeightDp) {
                            detectDragGestures(
                                onDragStart = { onFocus() },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    onMove(dragAmount.x / density, dragAmount.y / density)
                                }
                            )
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (focused) LumenCyan else Color.White.copy(alpha = 0.4f))
                    )
                    Icon(spaceIcon(window.space), contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                    Text(
                        text = if (subtitle.isNotBlank() && subtitle != window.title) "${window.title} · $subtitle" else window.title,
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    WindowChromeButton("Snap Left", Icons.Rounded.ViewColumn, onClick = onSnapLeft)
                    WindowChromeButton("Snap Right", Icons.Rounded.ViewColumn, accent = LumenCyan, onClick = onSnapRight)
                    WindowChromeButton("Min", Icons.Rounded.Minimize, onClick = onMinimize)
                    WindowChromeButton(
                        "Max",
                        if (window.snap == DesktopWindowSnap.MAXIMIZED) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                        onClick = onToggleMaximize
                    )
                    WindowChromeButton("Close", Icons.Rounded.Close, accent = Color(0xFFFF6B81), onClick = onClose)
                }

                // Live App Workspace Content inside Window
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp))
                ) {
                    content()
                }
            }

            // Bottom-Right Resize Grip
            if (window.snap == DesktopWindowSnap.NONE) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(24.dp)
                        .pointerInput(window.id, desktopWidthDp, desktopHeightDp) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                onResize(dragAmount.x / density, dragAmount.y / density)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.OpenInFull,
                        contentDescription = "Resize window",
                        tint = Color.White.copy(alpha = 0.45f),
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun WindowChromeButton(
    desc: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: Color = Color.White,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = accent.copy(alpha = 0.16f),
        border = BorderStroke(0.75.dp, accent.copy(alpha = 0.35f)),
        modifier = Modifier.size(24.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = desc, tint = accent, modifier = Modifier.size(13.dp))
        }
    }
}

@Composable
private fun LauncherQuickChip(
    label: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = LumenCyan.copy(alpha = 0.18f),
        border = BorderStroke(1.dp, LumenCyan.copy(alpha = 0.40f))
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun ContextMenuAction(
    label: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = Color.Transparent,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun VirtualDesktopCursorOverlay(
    cursor: DesktopCursorState,
    modifier: Modifier = Modifier
) {
    val clickPulse = remember { Animatable(0f) }
    var isRightClickPulse by remember { mutableStateOf(false) }

    LaunchedEffect(cursor.lastClickMillis) {
        if (cursor.lastClickMillis > 0L) {
            isRightClickPulse = false
            clickPulse.snapTo(1f)
            clickPulse.animateTo(0f, tween(340))
        }
    }
    LaunchedEffect(cursor.lastRightClickMillis) {
        if (cursor.lastRightClickMillis > 0L) {
            isRightClickPulse = true
            clickPulse.snapTo(1f)
            clickPulse.animateTo(0f, tween(360))
        }
    }

    Canvas(modifier = modifier.testTag("desktop_virtual_cursor")) {
        val cx = cursor.normX.coerceIn(0f, 1f) * size.width
        val cy = cursor.normY.coerceIn(0f, 1f) * size.height

        // Click / Right-Click Pulse Halo
        val p = clickPulse.value
        if (p > 0.01f) {
            val haloColor = if (isRightClickPulse) Color(0xFFFFC857) else LumenCyan
            drawCircle(
                color = haloColor.copy(alpha = p * 0.65f),
                radius = (1f - p) * 28.dp.toPx() + 6.dp.toPx(),
                center = Offset(cx, cy),
                style = Stroke(width = 2.dp.toPx())
            )
        }

        if (cursor.pressing) {
            drawCircle(
                color = LumenMint.copy(alpha = 0.45f),
                radius = 12.dp.toPx(),
                center = Offset(cx, cy)
            )
        }

        // Crisp Mac/Desktop Arrow Cursor Polygon
        val s = 18.dp.toPx()
        val arrow = Path().apply {
            moveTo(cx, cy)
            lineTo(cx, cy + s)
            lineTo(cx + s * 0.30f, cy + s * 0.74f)
            lineTo(cx + s * 0.50f, cy + s * 1.12f)
            lineTo(cx + s * 0.68f, cy + s * 1.03f)
            lineTo(cx + s * 0.47f, cy + s * 0.66f)
            lineTo(cx + s * 0.80f, cy + s * 0.64f)
            close()
        }
        drawPath(
            path = arrow,
            color = Color(0xFF060A18),
            style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawPath(path = arrow, color = Color.White)
        drawPath(
            path = arrow,
            color = LumenCyan.copy(alpha = 0.8f),
            style = Stroke(width = 1.dp.toPx(), join = StrokeJoin.Round)
        )
    }
}
