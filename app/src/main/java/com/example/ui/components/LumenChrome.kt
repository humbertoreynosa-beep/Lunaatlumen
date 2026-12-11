package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.data.model.LumenNodeType
import com.example.data.model.LumenSpace
import com.example.ui.WorkspaceSaveState
import com.example.ui.theme.CodeGradEnd
import com.example.ui.theme.CodeGradStart
import com.example.ui.theme.DocGradEnd
import com.example.ui.theme.DocGradStart
import com.example.ui.theme.FolderGradEnd
import com.example.ui.theme.FolderGradStart
import com.example.ui.theme.GlassTier
import com.example.ui.theme.LocalLumenColors
import com.example.ui.theme.LumenCoral
import com.example.ui.theme.LumenCyan
import com.example.ui.theme.LumenMint
import com.example.ui.theme.LumenViolet
import com.example.ui.theme.MailGradEnd
import com.example.ui.theme.MailGradStart
import com.example.ui.theme.MediaGradEnd
import com.example.ui.theme.MediaGradStart
import com.example.ui.theme.SheetGradEnd
import com.example.ui.theme.SheetGradStart
import com.example.ui.theme.SlidesGradEnd
import com.example.ui.theme.SlidesGradStart
import com.example.ui.theme.TelemetryFontFamily
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

fun spaceIcon(space: LumenSpace): ImageVector = when (space) {
    LumenSpace.HOME -> Icons.Rounded.AutoAwesome
    LumenSpace.ACTIVITY -> Icons.Rounded.Memory
    LumenSpace.FILES -> Icons.Rounded.Folder
    LumenSpace.DOCS -> Icons.Rounded.Description
    LumenSpace.SHEETS -> Icons.Rounded.TableChart
    LumenSpace.SLIDES -> Icons.Rounded.Slideshow
    LumenSpace.MEDIA -> Icons.Rounded.Crop
    LumenSpace.MAIL -> Icons.Rounded.Mail
    LumenSpace.CODE -> Icons.Rounded.Code
}

fun typeBrush(type: LumenNodeType): Brush = when (type) {
    LumenNodeType.SHEET -> Brush.linearGradient(listOf(SheetGradStart, SheetGradEnd))
    LumenNodeType.DOC -> Brush.linearGradient(listOf(DocGradStart, DocGradEnd))
    LumenNodeType.SLIDES -> Brush.linearGradient(listOf(SlidesGradStart, SlidesGradEnd))
    LumenNodeType.IMAGE -> Brush.linearGradient(listOf(MediaGradStart, MediaGradEnd))
    LumenNodeType.CODE -> Brush.linearGradient(listOf(CodeGradStart, CodeGradEnd))
    LumenNodeType.FOLDER -> Brush.linearGradient(listOf(FolderGradStart, FolderGradEnd))
}

@Composable
fun LumenAuroraBackground(
    spaceKey: Any = Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalLumenColors.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember { mutableStateOf(true) }
    var resumePulse by remember { mutableIntStateOf(0) }
    val driftAnim = remember { Animatable(0f) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isResumed = true
                    resumePulse++
                }
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP -> {
                    isResumed = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(ext.isLite, isResumed, spaceKey, resumePulse) {
        if (!ext.isLite && isResumed) {
            val nextTarget = (driftAnim.value + (PI * 0.5f).toFloat()) % (2f * PI).toFloat()
            if (nextTarget > driftAnim.value) {
                driftAnim.animateTo(
                    targetValue = nextTarget,
                    animationSpec = tween(durationMillis = 2600, easing = FastOutSlowInEasing)
                )
            } else {
                driftAnim.animateTo(
                    targetValue = driftAnim.value + (PI * 0.5f).toFloat(),
                    animationSpec = tween(durationMillis = 2600, easing = FastOutSlowInEasing)
                )
                driftAnim.snapTo(driftAnim.value % (2f * PI).toFloat())
            }
        }
    }

    val drift = if (ext.isLite) 0f else driftAnim.value
    val isObsidianHome = spaceKey == LumenSpace.HOME && ext.isDark

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                if (isObsidianHome) {
                    Brush.verticalGradient(listOf(Color.Black, Color(0xFF020408)))
                } else {
                    Brush.linearGradient(listOf(ext.bgTop, ext.bgBottom))
                }
            )
    ) {
        if (!ext.isLite && !isObsidianHome) {
            Image(
                painter = painterResource(id = R.drawable.img_epoch_horizon_bg),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(if (ext.isDark) 0.16f else 0.06f)
            )
        }

        if (!isObsidianHome) {
            Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val orbAlpha = if (ext.isDark) 0.24f else 0.12f

            val ax = w * 0.16f + cos(drift) * w * 0.08f
            val ay = h * 0.10f + sin(drift) * h * 0.06f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(ext.ambientGlowA.copy(alpha = orbAlpha), Color.Transparent),
                    center = Offset(ax, ay),
                    radius = w * 0.65f
                ),
                radius = w * 0.65f,
                center = Offset(ax, ay)
            )

            val bx = w * 0.88f - sin(drift * 0.8f) * w * 0.09f
            val by = h * 0.34f + cos(drift * 0.7f) * h * 0.08f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(ext.ambientGlowB.copy(alpha = orbAlpha * 0.9f), Color.Transparent),
                    center = Offset(bx, by),
                    radius = w * 0.55f
                ),
                radius = w * 0.55f,
                center = Offset(bx, by)
            )

            val cx = w * 0.48f + sin(drift * 0.5f) * w * 0.10f
            val cy = h * 0.92f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(ext.ambientGlowC.copy(alpha = orbAlpha * 0.75f), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = w * 0.52f
                ),
                radius = w * 0.52f,
                center = Offset(cx, cy)
            )

            // Fine Chronosphere orbital coordinate arcs & horizon vector beam
            if (!ext.isLite) {
                val arcColor = if (ext.isDark) {
                    LumenCyan.copy(alpha = 0.08f)
                } else {
                    Color(0xFF007EE5).copy(alpha = 0.07f)
                }
                val r1 = w * 0.92f
                drawCircle(
                    color = arcColor,
                    radius = r1,
                    center = Offset(w * 0.5f, -h * 0.18f),
                    style = Stroke(width = 1.dp.toPx())
                )
                drawLine(
                    brush = Brush.horizontalGradient(
                        listOf(
                            Color.Transparent,
                            ext.ambientGlowB.copy(alpha = 0.30f),
                            ext.ambientGlowC.copy(alpha = 0.36f),
                            Color.Transparent
                        )
                    ),
                    start = Offset(0f, h - 2f),
                    end = Offset(w, h - 2f),
                    strokeWidth = 3f,
                    cap = StrokeCap.Round
                )
            }
        }
        }
    }
}

@Composable
fun LunaInteractionOrb(
    modifier: Modifier = Modifier,
    isBusy: Boolean = false,
    needsAttention: Boolean = false,
    size: Dp = 62.dp,
    pureSphere: Boolean = false,
    testTagName: String = "luna_interaction_orb",
    onClick: () -> Unit
) {
    val ext = LocalLumenColors.current
    val isMini = size < 44.dp
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    var tapPulseCount by remember { mutableIntStateOf(0) }
    val tapShockwave = remember { Animatable(0f) }

    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.93f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "orb_press_scale"
    )

    LaunchedEffect(tapPulseCount) {
        if (tapPulseCount > 0 && !ext.isLite) {
            tapShockwave.snapTo(0f)
            tapShockwave.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 680, easing = FastOutSlowInEasing)
            )
            tapShockwave.snapTo(0f)
        }
    }

    val motionTransition = rememberInfiniteTransition(label = "luna_quantum_orb")
    val orbitAngle by motionTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when {
                    isBusy -> 2600
                    needsAttention -> 3800
                    else -> 9600
                },
                easing = LinearEasing
            )
        ),
        label = "orb_orbit_angle"
    )
    val counterOrbitAngle by motionTransition.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when {
                    isBusy -> 4200
                    needsAttention -> 5400
                    else -> 14400
                },
                easing = LinearEasing
            )
        ),
        label = "orb_counter_orbit_angle"
    )
    val plasmaPhase by motionTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when {
                    isBusy -> 1750
                    needsAttention -> 2400
                    else -> 5200
                },
                easing = LinearEasing
            )
        ),
        label = "orb_plasma_phase"
    )
    val sonarProgress by motionTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when {
                    isBusy -> 1450
                    needsAttention -> 1800
                    else -> 3800
                },
                easing = LinearEasing
            )
        ),
        label = "orb_sonar_progress"
    )
    val breathe by motionTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (isBusy) 820 else 2400,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_breathe"
    )

    val primaryGlow = when {
        needsAttention -> LumenCoral
        isBusy -> Color(0xFF00F6FF)
        else -> Color(0xFF00E5FF)
    }
    val secondaryGlow = when {
        needsAttention -> Color(0xFFFFB020)
        isBusy -> Color(0xFF6B5CFF)
        else -> Color(0xFF0055FF)
    }
    val tertiaryGlow = when {
        needsAttention -> Color(0xFF00E5FF)
        isBusy -> Color(0xFF00FFB8)
        else -> Color(0xFF00F5B8)
    }

    val boxSize = when {
        pureSphere -> size + 64.dp
        isMini -> size + 10.dp
        else -> size + 24.dp
    }

    Box(
        modifier = modifier.size(boxSize),
        contentAlignment = Alignment.Center
    ) {
        // Volumetric quantum aura, expanding sonar waves, 3D holographic gyroscopes & telemetry reticle
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val liveBreathe = if (ext.isLite) 0f else breathe
                    val breathAmp = if (isBusy) 0.048f else 0.022f
                    val s = pressScale * (1f + (liveBreathe - 0.5f) * breathAmp)
                    scaleX = s
                    scaleY = s
                }
        ) {
            val w = this.size.width
            val h = this.size.height
            val c = Offset(w * 0.5f, h * 0.5f)
            val spherePx = size.toPx()
            val sphereRadius = spherePx * 0.5f
            val outerRadius = (w.coerceAtMost(h)) * 0.5f
            val liveOrbit = if (ext.isLite) 0f else orbitAngle
            val liveCounter = if (ext.isLite) 0f else counterOrbitAngle
            val liveSonar = if (ext.isLite) 0f else sonarProgress
            val liveBreathe = if (ext.isLite) 0.5f else breathe
            val liveShock = if (ext.isLite) 0f else tapShockwave.value

            // 1. Multi-spectrum atmospheric quantum bloom
            val auraRadius = (sphereRadius + (outerRadius - sphereRadius) * (0.78f + 0.14f * liveBreathe))
                .coerceAtLeast(sphereRadius + 2f)
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to primaryGlow.copy(alpha = if (isBusy || needsAttention) 0.42f else 0.28f),
                    0.54f to secondaryGlow.copy(alpha = if (isBusy) 0.26f else 0.16f),
                    0.82f to tertiaryGlow.copy(alpha = 0.08f),
                    1.0f to Color.Transparent,
                    center = c,
                    radius = auraRadius
                ),
                radius = auraRadius,
                center = c
            )

            // 2. Continuous subtle sonar pulse wave radiating from the glass horizon
            if (!ext.isLite && !isMini) {
                val waveRadius = sphereRadius + (outerRadius - sphereRadius) * (0.12f + 0.84f * liveSonar)
                val waveAlpha = (1f - liveSonar).pow(1.8f) * when {
                    needsAttention -> 0.58f
                    isBusy -> 0.52f
                    pureSphere -> 0.28f
                    else -> 0.34f
                }
                if (waveAlpha > 0.01f) {
                    drawCircle(
                        color = primaryGlow.copy(alpha = waveAlpha),
                        radius = waveRadius,
                        center = c,
                        style = Stroke(width = (1.4.dp.toPx() * (1f - 0.5f * liveSonar)).coerceAtLeast(0.6f))
                    )
                }
            }

            // Interactive tap shockwave burst
            if (liveShock > 0.01f) {
                val shockR = sphereRadius + (outerRadius - sphereRadius) * liveShock
                val shockAlpha = (1f - liveShock).pow(1.4f) * 0.85f
                drawCircle(
                    color = primaryGlow.copy(alpha = shockAlpha),
                    radius = shockR,
                    center = c,
                    style = Stroke(width = (2.4.dp.toPx() * (1f - 0.6f * liveShock)).coerceAtLeast(1f))
                )
            }

            // 3. Futuristic 3D tilted holographic gyroscope orbits & orbiting photon nodes
            if (!isMini && !ext.isLite) {
                val orbitRingR = sphereRadius + (outerRadius - sphereRadius) * if (pureSphere) 0.56f else 0.68f
                val orbitAlpha = when {
                    isBusy || needsAttention -> 0.56f
                    pureSphere -> 0.24f
                    else -> 0.36f
                }

                // Gyro Ring A: tilted -26 deg, slow precession
                withTransform({
                    rotate(degrees = -26f + liveOrbit * 0.15f, pivot = c)
                    scale(scaleX = 1.08f, scaleY = 0.34f, pivot = c)
                }) {
                    drawCircle(
                        brush = Brush.sweepGradient(
                            0.0f to primaryGlow.copy(alpha = orbitAlpha),
                            0.35f to Color.Transparent,
                            0.65f to secondaryGlow.copy(alpha = orbitAlpha * 0.85f),
                            1.0f to primaryGlow.copy(alpha = orbitAlpha),
                            center = c
                        ),
                        radius = orbitRingR,
                        center = c,
                        style = Stroke(width = 1.25.dp.toPx(), cap = StrokeCap.Round)
                    )
                }

                // Photon satellite moving along Gyro Ring A
                val radA = liveOrbit * (PI.toFloat() / 180f)
                val tiltA = (-26f + liveOrbit * 0.15f) * (PI.toFloat() / 180f)
                val localAx = (orbitRingR * 1.08f) * cos(radA)
                val localAy = (orbitRingR * 0.34f) * sin(radA)
                val nodeA = Offset(
                    x = c.x + localAx * cos(tiltA) - localAy * sin(tiltA),
                    y = c.y + localAx * sin(tiltA) + localAy * cos(tiltA)
                )
                drawCircle(
                    color = Color.White.copy(alpha = orbitAlpha * 1.35f),
                    radius = if (pureSphere) 2.5.dp.toPx() else 1.8.dp.toPx(),
                    center = nodeA
                )
                drawCircle(
                    color = primaryGlow.copy(alpha = orbitAlpha * 0.7f),
                    radius = if (pureSphere) 6.dp.toPx() else 3.8.dp.toPx(),
                    center = nodeA
                )

                // Gyro Ring B: counter-tilted +34 deg
                withTransform({
                    rotate(degrees = 34f + liveCounter * 0.12f, pivot = c)
                    scale(scaleX = 1.04f, scaleY = 0.28f, pivot = c)
                }) {
                    drawCircle(
                        brush = Brush.sweepGradient(
                            0.0f to tertiaryGlow.copy(alpha = orbitAlpha * 0.85f),
                            0.45f to Color.Transparent,
                            0.85f to primaryGlow.copy(alpha = orbitAlpha * 0.65f),
                            1.0f to tertiaryGlow.copy(alpha = orbitAlpha * 0.85f),
                            center = c
                        ),
                        radius = orbitRingR * 0.96f,
                        center = c,
                        style = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }

            // 4. Precision outer orbital telemetry reticle & degree ticks
            if (!isMini) {
                val inset = if (pureSphere) 11.dp.toPx() else 2.5.dp.toPx()
                val arcSize = Size((w - inset * 2).coerceAtLeast(4f), (h - inset * 2).coerceAtLeast(4f))
                val arcAlpha = when {
                    isBusy || needsAttention -> 0.86f
                    pureSphere -> 0.28f
                    else -> 0.48f
                }
                val strokePx = (if (pureSphere) 1.5.dp else 1.3.dp).toPx()

                // Hairline calibration tick marks on hero & workspace orbs
                if (!ext.isLite) {
                    val tickOuter = outerRadius - inset * 0.6f
                    val tickInner = tickOuter - if (pureSphere) 4.dp.toPx() else 2.5.dp.toPx()
                    val tickStep = if (pureSphere) 15 else 30
                    for (deg in 0 until 360 step tickStep) {
                        val a = (deg + liveOrbit * 0.2f) * (PI.toFloat() / 180f)
                        val isCardinal = deg % 90 == 0
                        drawLine(
                            color = primaryGlow.copy(alpha = if (isCardinal) arcAlpha * 0.85f else arcAlpha * 0.35f),
                            start = Offset(c.x + tickInner * cos(a), c.y + tickInner * sin(a)),
                            end = Offset(c.x + tickOuter * cos(a), c.y + tickOuter * sin(a)),
                            strokeWidth = if (isCardinal) 1.4.dp.toPx() else 0.8.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }

                drawArc(
                    color = primaryGlow.copy(alpha = arcAlpha),
                    startAngle = liveOrbit - 42f,
                    sweepAngle = 104f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
                drawArc(
                    color = secondaryGlow.copy(alpha = arcAlpha * 0.88f),
                    startAngle = liveCounter + 135f,
                    sweepAngle = 86f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }
        }

        val wavePathPrimary = remember { Path() }
        val wavePathSecondary = remember { Path() }

        // Core translucent sapphire-obsidian glass sphere
        Surface(
            onClick = {
                tapPulseCount++
                onClick()
            },
            interactionSource = interactionSource,
            shape = CircleShape,
            color = Color(0xFF010308),
            border = BorderStroke(
                width = if (pureSphere) 1.5.dp else 1.15.dp,
                brush = Brush.sweepGradient(
                    0.0f to primaryGlow.copy(alpha = 0.92f),
                    0.18f to secondaryGlow.copy(alpha = 0.86f),
                    0.42f to tertiaryGlow.copy(alpha = 0.82f),
                    0.65f to Color(0xFF8EF4FF).copy(alpha = 0.96f),
                    0.85f to Color(0xFF0040E0).copy(alpha = 0.78f),
                    1.0f to primaryGlow.copy(alpha = 0.92f)
                )
            ),
            shadowElevation = if (pureSphere) 0.dp else 10.dp,
            modifier = Modifier
                .size(size)
                .graphicsLayer {
                    val liveBreathe = if (ext.isLite) 0.5f else breathe
                    val breathAmp = if (isBusy) 0.042f else 0.018f
                    val s = pressScale * (1f + (liveBreathe - 0.5f) * breathAmp)
                    scaleX = s
                    scaleY = s
                }
                .minimumInteractiveComponentSize()
                .semantics { contentDescription = "Luna Core" }
                .testTag(testTagName)
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
            ) {
                val w = this.size.width
                val h = this.size.height
                val c = Offset(w * 0.5f, h * 0.5f)
                val r = w * 0.5f
                val liveOrbit = if (ext.isLite) 0f else orbitAngle
                val liveCounter = if (ext.isLite) 0f else counterOrbitAngle
                val phase = if (ext.isLite) 0f else plasmaPhase
                val liveBreathe = if (ext.isLite) 0.5f else breathe

                run {
                    // 1. Deep obsidian interior fading into electric cobalt & cyan horizon
                    drawCircle(
                        brush = Brush.radialGradient(
                            0.0f to Color(0xFF000207),
                            0.44f to Color(0xFF010A1F),
                            0.74f to Color(0xFF002EA6).copy(alpha = 0.84f),
                            0.91f to primaryGlow.copy(alpha = 0.88f),
                            1.0f to Color(0xFFA8FBFF).copy(alpha = 0.96f),
                            center = c,
                            radius = r
                        ),
                        radius = r,
                        center = c
                    )

                    // 2. Dynamically orbiting plasma caustic lenses inside the glass dome
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                secondaryGlow.copy(alpha = 0.78f),
                                Color(0xFF001C8A).copy(alpha = 0.36f),
                                Color.Transparent
                            ),
                            center = Offset(
                                w * (0.74f + 0.08f * cos(phase)),
                                h * (0.44f + 0.08f * sin(phase))
                            ),
                            radius = r * 0.88f
                        ),
                        radius = r,
                        center = c
                    )

                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                tertiaryGlow.copy(alpha = 0.62f),
                                Color(0xFF00B8D4).copy(alpha = 0.25f),
                                Color.Transparent
                            ),
                            center = Offset(
                                w * (0.18f + 0.07f * cos(phase + 2.1f)),
                                h * (0.56f + 0.07f * sin(phase + 2.1f))
                            ),
                            radius = r * 0.80f
                        ),
                        radius = r,
                        center = c
                    )

                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                primaryGlow.copy(alpha = if (isBusy) 0.92f else 0.82f),
                                secondaryGlow.copy(alpha = 0.34f),
                                Color.Transparent
                            ),
                            center = Offset(
                                w * (0.70f - 0.06f * sin(phase * 1.4f)),
                                h * (0.82f - 0.05f * cos(phase * 1.4f))
                            ),
                            radius = r * 0.72f
                        ),
                        radius = r,
                        center = c
                    )

                    // 3. Living quantum neural waveform oscillating across the core equator
                    if (!ext.isLite) {
                        val ampFactor = when {
                            isBusy -> 0.14f + 0.04f * liveBreathe
                            needsAttention -> 0.11f + 0.03f * liveBreathe
                            else -> 0.055f + 0.015f * liveBreathe
                        }
                        wavePathPrimary.reset()
                        wavePathSecondary.reset()
                        val steps = if (isMini) 14 else 28
                        for (i in 0..steps) {
                            val t = i.toFloat() / steps.toFloat()
                            val x = w * (0.06f + 0.88f * t)
                            val envelope = sin(PI.toFloat() * t).pow(1.7f)
                            val y1 = h * 0.5f + h * ampFactor * envelope * sin(t * 7.2f - phase * 2f)
                            val y2 = h * 0.5f + h * (ampFactor * 0.72f) * envelope * cos(t * 9.5f + phase * 1.5f)
                            if (i == 0) {
                                wavePathPrimary.moveTo(x, y1)
                                wavePathSecondary.moveTo(x, y2)
                            } else {
                                wavePathPrimary.lineTo(x, y1)
                                wavePathSecondary.lineTo(x, y2)
                            }
                        }
                        drawPath(
                            path = wavePathSecondary,
                            brush = Brush.horizontalGradient(
                                listOf(Color.Transparent, secondaryGlow.copy(alpha = 0.65f), Color.Transparent)
                            ),
                            style = Stroke(width = (w * 0.012f).coerceAtLeast(1.dp.toPx()), cap = StrokeCap.Round)
                        )
                        drawPath(
                            path = wavePathPrimary,
                            brush = Brush.horizontalGradient(
                                listOf(
                                    Color.Transparent,
                                    tertiaryGlow.copy(alpha = if (isBusy) 0.90f else 0.52f),
                                    Color.White.copy(alpha = if (isBusy) 0.85f else 0.42f),
                                    primaryGlow.copy(alpha = if (isBusy) 0.90f else 0.52f),
                                    Color.Transparent
                                )
                            ),
                            style = Stroke(width = (w * 0.016f).coerceAtLeast(1.2.dp.toPx()), cap = StrokeCap.Round)
                        )
                    }

                    // 4. Counter-rotating internal refractive glass caustic ribbons
                    drawArc(
                        color = Color(0xFF4BF3FF).copy(alpha = 0.56f),
                        startAngle = -52f + liveOrbit * 0.55f,
                        sweepAngle = 162f,
                        useCenter = false,
                        topLeft = Offset(-w * 0.14f, h * 0.08f),
                        size = Size(w * 1.12f, h * 1.06f),
                        style = Stroke(width = (w * 0.012f).coerceAtLeast(1.dp.toPx()), cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = tertiaryGlow.copy(alpha = 0.48f),
                        startAngle = 118f + liveCounter * 0.42f,
                        sweepAngle = 148f,
                        useCenter = false,
                        topLeft = Offset(w * 0.04f, -h * 0.08f),
                        size = Size(w * 1.08f, h * 1.08f),
                        style = Stroke(width = (w * 0.010f).coerceAtLeast(0.8.dp.toPx()), cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = secondaryGlow.copy(alpha = 0.52f),
                        startAngle = 212f + liveOrbit * 0.25f,
                        sweepAngle = 136f,
                        useCenter = false,
                        topLeft = Offset(w * 0.12f, h * 0.06f),
                        size = Size(w * 0.92f, h * 0.98f),
                        style = Stroke(width = (w * 0.010f).coerceAtLeast(0.8.dp.toPx()), cap = StrokeCap.Round)
                    )

                    // 5. Rotating Fresnel rim shimmer gliding around the glass edge
                    rotate(degrees = liveOrbit, pivot = c) {
                        drawCircle(
                            brush = Brush.sweepGradient(
                                0.0f to Color.White.copy(alpha = 0.72f),
                                0.15f to primaryGlow.copy(alpha = 0.55f),
                                0.45f to Color.Transparent,
                                0.75f to secondaryGlow.copy(alpha = 0.40f),
                                1.0f to Color.White.copy(alpha = 0.72f),
                                center = c
                            ),
                            radius = r - 1.dp.toPx(),
                            center = c,
                            style = Stroke(width = (w * 0.018f).coerceAtLeast(1.2.dp.toPx()))
                        )
                    }

                    // 6. Sculpted sapphire-crystal top-left specular crescent & crown reflection
                    drawArc(
                        brush = Brush.linearGradient(
                            listOf(
                                Color.White.copy(alpha = 0.94f),
                                Color(0xFF54F6FF).copy(alpha = 0.68f),
                                Color.Transparent
                            )
                        ),
                        startAngle = 198f,
                        sweepAngle = 92f,
                        useCenter = false,
                        topLeft = Offset(w * 0.055f, h * 0.055f),
                        size = Size(w * 0.89f, h * 0.89f),
                        style = Stroke(width = (w * 0.022f).coerceAtLeast(1.4.dp.toPx()), cap = StrokeCap.Round)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.88f),
                                Color(0xFF8FFBFF).copy(alpha = 0.28f),
                                Color.Transparent
                            ),
                            center = Offset(w * 0.46f, h * 0.10f),
                            radius = r * 0.24f
                        ),
                        radius = r * 0.22f,
                        center = Offset(w * 0.46f, h * 0.10f)
                    )
                }
            }
        }

        if (needsAttention) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = if (pureSphere) 26.dp else 6.dp, end = if (pureSphere) 26.dp else 6.dp)
                    .size(if (isMini) 8.dp else 11.dp)
                    .clip(CircleShape)
                    .background(LumenCoral)
            )
        }
    }
}

@Composable
fun LumenTopHud(
    currentSpace: LumenSpace,
    mruSpaces: List<LumenSpace>,
    activeFileName: String?,
    trayCount: Int,
    focusMode: Boolean,
    isLocalMode: Boolean = false,
    userDisplayName: String? = null,
    saveState: WorkspaceSaveState = WorkspaceSaveState.Idle,
    onSelectSpace: (LumenSpace) -> Unit,
    onOpenSpaces: () -> Unit = {},
    onOpenPalette: () -> Unit,
    onOpenAssistant: () -> Unit,
    onOpenTray: () -> Unit,
    onToggleFocus: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalLumenColors.current
    val topBarSurface = ext.glassChromeSurface.copy(alpha = if (ext.isDark) 0.62f else 0.78f)
    val topBarRim = Brush.verticalGradient(
        0f to Color.White.copy(alpha = if (ext.isDark) 0.56f else 0.76f),
        0.3f to LumenCyan.copy(alpha = 0.28f),
        1f to Color.White.copy(alpha = 0.10f)
    )

    if (focusMode) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(top = 6.dp),
            contentAlignment = Alignment.TopCenter
        ) {
            Surface(
                onClick = onToggleFocus,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("exit_focus_pill"),
                shape = CircleShape,
                color = topBarSurface,
                contentColor = Color.White,
                border = BorderStroke(1.dp, topBarRim)
            ) {
                Row(
                    modifier = Modifier
                        .specularTopSheen(accent = LumenCyan, tier = GlassTier.ELEVATED)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        Icons.Rounded.CenterFocusStrong,
                        contentDescription = null,
                        tint = LumenCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        "EXIT FOCUS",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = TelemetryFontFamily,
                        color = Color.White
                    )
                }
            }
        }
        return
    }

    val statusDotColor = when (saveState) {
        is WorkspaceSaveState.Saving -> LumenViolet
        is WorkspaceSaveState.Saved -> LumenMint
        is WorkspaceSaveState.Error -> LumenCoral
        WorkspaceSaveState.Idle -> LumenCyan
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Year 3056 Orbital Telemetry Capsule Switcher
        Surface(
            onClick = onOpenSpaces,
            shape = CircleShape,
            color = topBarSurface,
            contentColor = Color.White,
            border = BorderStroke(1.dp, topBarRim),
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("hud_space_switcher")
        ) {
            Row(
                modifier = Modifier
                    .specularTopSheen(accent = LumenCyan, tier = GlassTier.STANDARD)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(statusDotColor)
                )
                Text(
                    text = currentSpace.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1
                )
                if (!activeFileName.isNullOrBlank()) {
                    Text(
                        text = "// $activeFileName",
                        style = MaterialTheme.typography.labelSmall,
                        color = LumenCyan.copy(alpha = 0.90f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
                Icon(
                    Icons.Rounded.ExpandMore,
                    contentDescription = "Switch workspace",
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(16.dp)
                )
                if (!isLocalMode && !userDisplayName.isNullOrBlank()) {
                    val initial = userDisplayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "G"
                    Surface(
                        shape = CircleShape,
                        color = LumenMint.copy(alpha = 0.24f),
                        contentColor = Color.White,
                        border = BorderStroke(0.75.dp, LumenMint.copy(alpha = 0.65f)),
                        modifier = Modifier.testTag("google_account_pill")
                    ) {
                        Text(
                            text = initial,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }

        if (trayCount > 0) {
            Surface(
                onClick = onOpenTray,
                shape = CircleShape,
                color = topBarSurface,
                contentColor = Color.White,
                border = BorderStroke(1.dp, topBarRim),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("tray_button")
            ) {
                Row(
                    modifier = Modifier
                        .specularTopSheen(accent = Color.White)
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        Icons.Rounded.ContentPaste,
                        contentDescription = "Clipboard tray",
                        tint = LumenCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(trayCount.toString(), style = MaterialTheme.typography.labelMedium, color = Color.White)
                }
            }
        }

        GlassIconAction(
            icon = Icons.Rounded.Search,
            contentDescription = "Search & Commands",
            testTag = "palette_button",
            surfaceColor = topBarSurface,
            rimBrush = topBarRim,
            onClick = onOpenPalette
        )
        GlassIconAction(
            icon = Icons.Rounded.Settings,
            contentDescription = "Settings",
            testTag = "settings_button",
            surfaceColor = topBarSurface,
            rimBrush = topBarRim,
            onClick = onOpenSettings
        )
    }
}

@Composable
private fun GlassIconAction(
    icon: ImageVector,
    contentDescription: String,
    testTag: String,
    surfaceColor: Color,
    rimBrush: Brush,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = surfaceColor,
        contentColor = Color.White,
        border = BorderStroke(1.dp, rimBrush),
        modifier = Modifier
            .size(48.dp)
            .testTag(testTag)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .specularTopSheen(accent = LumenCyan, tier = GlassTier.STANDARD),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = contentDescription,
                tint = Color.White,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
fun LumenOverviewFanOverlay(
    currentSpace: LumenSpace,
    spaceFileSummary: (LumenSpace) -> String,
    onSelectSpace: (LumenSpace) -> Unit,
    onDismiss: () -> Unit
) {
    val ext = LocalLumenColors.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ext.glassModalScrim)
            .clickable(onClick = onDismiss)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = 32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "SYS.3056 // HOLO-DECK",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = TelemetryFontFamily,
                letterSpacing = 2.sp,
                color = LumenCyan
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "ALL SPACES",
                style = MaterialTheme.typography.headlineSmall,
                fontFamily = TelemetryFontFamily,
                letterSpacing = 3.sp,
                color = if (ext.isDark) Color.White else MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Select an active sector to switch environment",
                style = MaterialTheme.typography.bodySmall,
                color = if (ext.isDark) Color.White.copy(alpha = 0.72f) else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(24.dp))
            LazyRow(
                contentPadding = PaddingValues(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                itemsIndexed(LumenSpace.navigable) { idx, space ->
                    val isCurrent = space == currentSpace
                    Surface(
                        onClick = { onSelectSpace(space) },
                        shape = RoundedCornerShape(24.dp),
                        color = if (isCurrent) {
                            LumenCyan.copy(alpha = if (ext.isDark) 0.16f else 0.26f)
                        } else ext.glassSurfaceStrong,
                        border = BorderStroke(
                            if (isCurrent) 1.5.dp else 1.dp,
                            ext.rimFor(GlassTier.ELEVATED, accent = if (isCurrent) LumenCyan else null)
                        ),
                        modifier = Modifier
                            .width(206.dp)
                            .height(264.dp)
                            .testTag("fan_card_${space.key}")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .specularTopSheen(
                                    accent = if (isCurrent) LumenCyan else null,
                                    tier = GlassTier.ELEVATED,
                                    cornerBrackets = true
                                )
                                .padding(20.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isCurrent) LumenCyan.copy(alpha = 0.24f) else LumenViolet.copy(alpha = 0.24f),
                                    border = BorderStroke(1.dp, ext.glassRimBrush),
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = spaceIcon(space),
                                            contentDescription = null,
                                            tint = if (isCurrent) LumenCyan else Color.White,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "SEC 0${idx + 1}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = TelemetryFontFamily,
                                    color = if (isCurrent) LumenCyan else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Column {
                                Text(
                                    text = space.label,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = spaceFileSummary(space),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = if (isCurrent) "ACTIVE" else "ENGAGE",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = TelemetryFontFamily,
                                    color = if (isCurrent) LumenCyan else LumenMint
                                )
                                Icon(
                                    Icons.AutoMirrored.Rounded.ArrowForward,
                                    contentDescription = null,
                                    tint = if (isCurrent) LumenCyan else LumenMint,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(28.dp))
            Surface(
                onClick = onDismiss,
                shape = CircleShape,
                color = ext.glassSurfaceStrong,
                border = BorderStroke(1.dp, ext.glassStrongRimBrush),
                modifier = Modifier
                    .size(48.dp)
                    .testTag("fan_close")
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .specularTopSheen(tier = GlassTier.ELEVATED),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close overview")
                }
            }
        }
    }
}
