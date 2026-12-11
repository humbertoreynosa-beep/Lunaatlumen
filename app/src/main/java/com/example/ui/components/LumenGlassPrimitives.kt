package com.example.ui.components

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ui.theme.GlassTier
import com.example.ui.theme.LocalLumenColors
import com.example.ui.theme.LumenCyan

/**
 * Hardware-accelerated backdrop blur on Android 12+ when not in Lite Mode.
 * Strict background-only usage so foreground text remains razor sharp.
 */
@Composable
fun Modifier.lumenBackdropBlur(
    active: Boolean,
    radius: Dp = 8.dp
): Modifier {
    val ext = LocalLumenColors.current
    return if (active && !ext.isLite && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        this.blur(radius = radius.coerceAtMost(8.dp), edgeTreatment = BlurredEdgeTreatment.Rectangle)
    } else {
        this
    }
}

/**
 * Year-3056 optical catchlight sheen + optional subtle micro-chamfer corner brackets.
 */
@Composable
fun Modifier.specularTopSheen(
    accent: Color? = null,
    tier: GlassTier = GlassTier.STANDARD,
    cornerBrackets: Boolean = false
): Modifier {
    val ext = LocalLumenColors.current
    val sheenTop = accent?.copy(alpha = if (ext.isDark) 0.14f else 0.11f) ?: ext.glassInnerSheenTop
    val catchlightAlpha = when (tier) {
        GlassTier.ELEVATED -> if (ext.isDark) 0.42f else 0.86f
        GlassTier.CANVAS -> if (ext.isDark) 0.24f else 0.68f
        GlassTier.STANDARD -> if (ext.isDark) 0.30f else 0.76f
    }
    val catchlightColor = (accent ?: if (ext.isDark) LumenCyan else Color.White).copy(alpha = catchlightAlpha)
    val bracketColor = (accent ?: LumenCyan).copy(alpha = if (ext.isDark) 0.42f else 0.30f)

    return this.drawWithContent {
        val sheenH = (size.height * 0.28f).coerceIn(18f, 110f)
        drawRect(
            brush = Brush.verticalGradient(
                0f to sheenTop,
                1f to Color.Transparent,
                startY = 0f,
                endY = sheenH
            ),
            size = Size(size.width, sheenH)
        )
        drawLine(
            brush = Brush.horizontalGradient(
                0f to Color.Transparent,
                0.18f to catchlightColor,
                0.5f to Color.White.copy(alpha = catchlightAlpha),
                0.82f to catchlightColor,
                1f to Color.Transparent
            ),
            start = Offset(0f, 1.dp.toPx()),
            end = Offset(size.width, 1.dp.toPx()),
            strokeWidth = 1.dp.toPx()
        )
        if (cornerBrackets && size.width > 40f && size.height > 40f) {
            val len = 10.dp.toPx()
            val inset = 5.dp.toPx()
            val sw = 1.1.dp.toPx()
            // Top-left & bottom-right optical precision reticles
            drawLine(bracketColor, Offset(inset, inset), Offset(inset + len, inset), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(bracketColor, Offset(inset, inset), Offset(inset, inset + len), strokeWidth = sw, cap = StrokeCap.Round)
            val rx = size.width - inset
            val by = size.height - inset
            drawLine(bracketColor, Offset(rx - len, by), Offset(rx, by), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(bracketColor, Offset(rx, by - len), Offset(rx, by), strokeWidth = sw, cap = StrokeCap.Round)
        }
        drawContent()
    }
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    strong: Boolean = false,
    tier: GlassTier = if (strong) GlassTier.ELEVATED else GlassTier.STANDARD,
    shape: Shape = RoundedCornerShape(18.dp),
    accentColor: Color? = null,
    borderWidth: Dp = 1.dp,
    cornerBrackets: Boolean = false,
    content: @Composable () -> Unit
) {
    val ext = LocalLumenColors.current
    Surface(
        modifier = modifier,
        shape = shape,
        color = ext.surfaceFor(tier),
        border = BorderStroke(borderWidth, ext.rimFor(tier, accentColor)),
        tonalElevation = 0.dp,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Box(
            modifier = Modifier
                .background(ext.surfaceBrushFor(tier, accentColor))
                .specularTopSheen(
                    accent = accentColor,
                    tier = tier,
                    cornerBrackets = cornerBrackets
                )
        ) {
            content()
        }
    }
}

@Composable
fun LumenGlassDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    maxWidth: Dp = 500.dp,
    title: (@Composable () -> Unit)? = null,
    dismissButton: (@Composable () -> Unit)? = null,
    confirmButton: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val ext = LocalLumenColors.current
    val backdropInteraction = remember { MutableInteractionSource() }

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ext.glassModalScrim),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = backdropInteraction,
                        indication = null,
                        onClick = onDismissRequest
                    )
            )
            GlassCard(
                tier = GlassTier.ELEVATED,
                cornerBrackets = true,
                shape = RoundedCornerShape(24.dp),
                modifier = modifier
                    .padding(horizontal = 18.dp, vertical = 24.dp)
                    .widthIn(max = maxWidth)
                    .fillMaxWidth()
                    .pointerInput(Unit) { detectTapGestures {} }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (title != null) {
                        ProvideTextStyle(MaterialTheme.typography.headlineSmall) {
                            title()
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        content = content
                    )

                    if (dismissButton != null || confirmButton != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (dismissButton != null) {
                                dismissButton()
                            }
                            if (dismissButton != null && confirmButton != null) {
                                Spacer(Modifier.width(8.dp))
                            }
                            if (confirmButton != null) {
                                confirmButton()
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LumenGlassBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    content: @Composable ColumnScope.() -> Unit
) {
    val ext = LocalLumenColors.current
    val sheetShape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        shape = sheetShape,
        containerColor = Color.Transparent,
        tonalElevation = 0.dp,
        scrimColor = ext.glassModalScrim,
        dragHandle = null,
        modifier = modifier
    ) {
        GlassCard(
            tier = GlassTier.ELEVATED,
            cornerBrackets = true,
            shape = sheetShape,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp, bottom = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(46.dp)
                            .height(3.5.dp)
                            .clip(CircleShape)
                            .background(LumenCyan.copy(alpha = if (ext.isDark) 0.55f else 0.72f))
                    )
                }
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    content = content
                )
            }
        }
    }
}

@Composable
fun LumenGlassDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val ext = LocalLumenColors.current
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        shape = RoundedCornerShape(16.dp),
        containerColor = ext.glassSurfaceStrong,
        tonalElevation = 0.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, ext.glassStrongRimBrush),
        modifier = modifier,
        content = content
    )
}
