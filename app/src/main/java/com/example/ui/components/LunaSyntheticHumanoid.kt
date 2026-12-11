package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.LumenCoral
import com.example.ui.theme.LumenCyan
import com.example.ui.theme.LumenMint
import com.example.ui.theme.LumenViolet

/**
 * Ultra-futuristic synthetic humanoid core stage for Luna's welcome presence.
 * Blends the obsidian synthetic humanoid bust seamlessly into dark space with
 * counter-rotating telemetry arcs and optical visor resonance.
 */
@Composable
fun LunaSyntheticHumanoidStage(
    isBusy: Boolean,
    needsAttention: Boolean = false,
    liteMode: Boolean = false,
    size: Dp = 264.dp,
    testTagName: String = "home_ask_luna_btn",
    onClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val primaryColor = when {
        needsAttention -> LumenCoral
        isBusy -> LumenCyan
        else -> LumenCyan
    }
    val secondaryColor = when {
        needsAttention -> LumenCoral.copy(alpha = 0.72f)
        isBusy -> LumenMint
        else -> LumenViolet
    }

    val orbitDeg: Float
    val scanFrac: Float
    val pulseFrac: Float
    if (liteMode) {
        orbitDeg = 28f
        scanFrac = 0.42f
        pulseFrac = 0.5f
    } else {
        val transition = rememberInfiniteTransition(label = "luna_humanoid_stage")
        val animOrbit by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (isBusy) 6500 else 15000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "orbit"
        )
        val animScan by transition.animateFloat(
            initialValue = 0.2f,
            targetValue = 0.78f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (isBusy) 2200 else 4400, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "scan"
        )
        val animPulse by transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 0.85f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (isBusy) 1100 else 2400, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "pulse"
        )
        orbitDeg = animOrbit
        scanFrac = animScan
        pulseFrac = animPulse
    }

    val edgeFadeBrush = remember {
        Brush.radialGradient(
            0.0f to Color.Transparent,
            0.64f to Color.Transparent,
            0.88f to Color.Black.copy(alpha = 0.76f),
            1.0f to Color.Black
        )
    }

    val statusDesc = when {
        needsAttention -> "Luna Core synthetic humanoid, approval needed. Tap to open console."
        isBusy -> "Luna Core synthetic humanoid active. Tap to inspect or converse."
        else -> "Luna Core synthetic humanoid online. Tap to speak with Luna."
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .background(Color.Black)
            .clickable(
                role = Role.Button,
                onClick = onClick
            )
            .semantics { contentDescription = statusDesc }
            .testTag(testTagName)
    ) {
        // 1. Pre-bundled synthetic humanoid bust artwork seamlessly masked into black space
        if (!liteMode) {
            Image(
                painter = painterResource(id = R.drawable.img_luna_humanoid_core),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize(0.86f)
                    .clip(CircleShape)
            )
            // Soft radial vignette to dissolve artwork perimeter cleanly into pitch obsidian
            Box(
                modifier = Modifier
                    .fillMaxSize(0.88f)
                    .clip(CircleShape)
                    .background(edgeFadeBrush)
            )
        }

        // 2. Holographic optical rings, cranial resonance halo & precision calibration reticles
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val cx = w / 2f
            val cy = h / 2f
            val radius = minOf(w, h) / 2f

            // Ambient neural crown halo behind/around head
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryColor.copy(alpha = 0.18f * pulseFrac),
                        secondaryColor.copy(alpha = 0.08f * pulseFrac),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy * 0.74f),
                    radius = radius * 0.72f
                ),
                radius = radius * 0.72f,
                center = Offset(cx, cy * 0.74f)
            )

            // Lite-mode clean vector synthetic silhouette fallback
            if (liteMode) {
                val headRadius = radius * 0.22f
                val headCenter = Offset(cx, cy * 0.76f)
                drawCircle(
                    color = primaryColor.copy(alpha = 0.45f),
                    radius = headRadius,
                    center = headCenter,
                    style = Stroke(width = 2.4f)
                )
                drawArc(
                    color = secondaryColor.copy(alpha = 0.55f),
                    startAngle = 195f,
                    sweepAngle = 150f,
                    useCenter = false,
                    topLeft = Offset(cx - radius * 0.42f, cy * 0.94f),
                    size = Size(radius * 0.84f, radius * 0.56f),
                    style = Stroke(width = 2.4f, cap = StrokeCap.Round)
                )
            }

            // Outer rotating primary telemetry ring
            val outerInset = radius * 0.07f
            val outerSize = Size(w - outerInset * 2f, h - outerInset * 2f)
            val outerTopLeft = Offset(outerInset, outerInset)

            drawCircle(
                color = primaryColor.copy(alpha = 0.14f),
                radius = radius - outerInset,
                center = Offset(cx, cy),
                style = Stroke(width = 1.2f)
            )

            rotate(degrees = orbitDeg, pivot = Offset(cx, cy)) {
                drawArc(
                    brush = Brush.sweepGradient(
                        0.0f to primaryColor.copy(alpha = 0.88f),
                        0.30f to secondaryColor.copy(alpha = 0.52f),
                        0.55f to Color.Transparent,
                        1.0f to primaryColor.copy(alpha = 0.88f)
                    ),
                    startAngle = -20f,
                    sweepAngle = 135f,
                    useCenter = false,
                    topLeft = outerTopLeft,
                    size = outerSize,
                    style = Stroke(width = 2.8f, cap = StrokeCap.Round)
                )
                drawArc(
                    color = secondaryColor.copy(alpha = 0.65f),
                    startAngle = 175f,
                    sweepAngle = 72f,
                    useCenter = false,
                    topLeft = outerTopLeft,
                    size = outerSize,
                    style = Stroke(width = 2.0f, cap = StrokeCap.Round)
                )
            }

            // Inner counter-rotating harmonic collar ring
            val innerInset = radius * 0.14f
            val innerSize = Size(w - innerInset * 2f, h - innerInset * 2f)
            val innerTopLeft = Offset(innerInset, innerInset)
            rotate(degrees = -orbitDeg * 1.4f, pivot = Offset(cx, cy)) {
                drawArc(
                    color = primaryColor.copy(alpha = 0.34f + 0.25f * pulseFrac),
                    startAngle = 25f,
                    sweepAngle = 60f,
                    useCenter = false,
                    topLeft = innerTopLeft,
                    size = innerSize,
                    style = Stroke(width = 1.6f, cap = StrokeCap.Round)
                )
                drawArc(
                    color = secondaryColor.copy(alpha = 0.34f + 0.20f * pulseFrac),
                    startAngle = 205f,
                    sweepAngle = 60f,
                    useCenter = false,
                    topLeft = innerTopLeft,
                    size = innerSize,
                    style = Stroke(width = 1.6f, cap = StrokeCap.Round)
                )
            }

            // Subtle optical biometric scanline across visor region when active or ambient
            val scanY = h * scanFrac
            val halfChord = radius * 0.54f
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color.Transparent,
                        primaryColor.copy(alpha = if (isBusy) 0.52f else 0.22f),
                        Color.Transparent
                    ),
                    startX = cx - halfChord,
                    endX = cx + halfChord
                ),
                start = Offset(cx - halfChord, scanY),
                end = Offset(cx + halfChord, scanY),
                strokeWidth = if (isBusy) 2.2f else 1.2f
            )

            // Cardinal calibration ticks on outer bezel
            val tickInner = radius - outerInset - 5f
            val tickOuter = radius - outerInset + 4f
            for (angle in listOf(0.0, 90.0, 180.0, 270.0)) {
                val rad = Math.toRadians(angle)
                val cosA = kotlin.math.cos(rad).toFloat()
                val sinA = kotlin.math.sin(rad).toFloat()
                drawLine(
                    color = primaryColor.copy(alpha = 0.55f),
                    start = Offset(cx + tickInner * cosA, cy + tickInner * sinA),
                    end = Offset(cx + tickOuter * cosA, cy + tickOuter * sinA),
                    strokeWidth = 1.8f,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}
