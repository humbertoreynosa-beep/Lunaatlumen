package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.util.Calendar

private val LumenDarkColorScheme = darkColorScheme(
    primary = LumenCyan,
    onPrimary = Color(0xFF021926),
    primaryContainer = Color(0xFF0E2C47),
    onPrimaryContainer = Color(0xFFD6F9FF),
    secondary = LumenViolet,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF241B58),
    onSecondaryContainer = Color(0xFFE7DFFF),
    tertiary = LumenMint,
    onTertiary = Color(0xFF02241B),
    tertiaryContainer = Color(0xFF0B3A32),
    onTertiaryContainer = Color(0xFFC8FFF0),
    background = LumenSpaceBg1,
    onBackground = LumenTextDark,
    surface = LumenSpaceSurface,
    onSurface = LumenTextDark,
    surfaceVariant = LumenSpaceSurfaceVar,
    onSurfaceVariant = LumenMutedDark,
    outline = Color(0xFF46F0FF).copy(alpha = 0.22f),
    outlineVariant = Color.White.copy(alpha = 0.10f),
    error = LumenCoral,
    onError = Color.White
)

private val LumenLightColorScheme = lightColorScheme(
    primary = LumenCyanLight,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD4ECFF),
    onPrimaryContainer = Color(0xFF06294D),
    secondary = LumenVioletLight,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE7E1FF),
    onSecondaryContainer = Color(0xFF211268),
    tertiary = LumenMintLight,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFCFF8EC),
    onTertiaryContainer = Color(0xFF04382B),
    background = LumenLightBg1,
    onBackground = LumenTextLight,
    surface = LumenLightSurface,
    onSurface = LumenTextLight,
    surfaceVariant = LumenLightSurfaceVar,
    onSurfaceVariant = LumenMutedLight,
    outline = Color(0xFF14213B).copy(alpha = 0.16f),
    outlineVariant = Color(0xFF14213B).copy(alpha = 0.08f),
    error = LumenCoralLight,
    onError = Color.White
)

val LumenShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

enum class GlassTier {
    STANDARD,
    CANVAS,
    ELEVATED
}

data class LumenExtendedColors(
    val isDark: Boolean,
    val isLite: Boolean,
    val bgTop: Color,
    val bgBottom: Color,
    val glassSurface: Color,
    val glassCanvasSurface: Color,
    val glassSurfaceStrong: Color,
    val glassSubtleFill: Color,
    val glassConsoleSurface: Color,
    val glassChromeSurface: Color,
    val glassBorder: Color,
    val glassHighlight: Color,
    val glassInnerSheenTop: Color,
    val glassInnerWashBottom: Color,
    val glassModalScrim: Color,
    val glassRimBrush: Brush,
    val glassCanvasRimBrush: Brush,
    val glassStrongRimBrush: Brush,
    val ambientGlowA: Color,
    val ambientGlowB: Color,
    val ambientGlowC: Color,
    val cellBackground: Color,
    val timePeriodLabel: String
) {
    fun surfaceFor(tier: GlassTier): Color = when (tier) {
        GlassTier.STANDARD -> glassSurface
        GlassTier.CANVAS -> glassCanvasSurface
        GlassTier.ELEVATED -> glassSurfaceStrong
    }

    fun surfaceBrushFor(tier: GlassTier, accent: Color? = null): Brush {
        val topTint = when {
            accent != null -> accent.copy(alpha = if (isDark) 0.11f else 0.13f)
            tier == GlassTier.ELEVATED -> if (isDark) LumenCyan.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.42f)
            tier == GlassTier.CANVAS -> if (isDark) Color.White.copy(alpha = 0.035f) else Color.White.copy(alpha = 0.28f)
            else -> if (isDark) Color.White.copy(alpha = 0.05f) else Color.White.copy(alpha = 0.34f)
        }
        return Brush.linearGradient(
            listOf(
                topTint,
                glassInnerWashBottom
            )
        )
    }

    fun rimFor(tier: GlassTier, accent: Color? = null): Brush = when {
        accent != null -> Brush.verticalGradient(
            0f to glassHighlight.copy(alpha = if (isDark) 0.85f else 0.98f),
            0.25f to accent.copy(alpha = if (isDark) 0.68f else 0.56f),
            1f to accent.copy(alpha = if (isDark) 0.20f else 0.16f)
        )
        tier == GlassTier.STANDARD -> glassRimBrush
        tier == GlassTier.CANVAS -> glassCanvasRimBrush
        else -> glassStrongRimBrush
    }
}

val LocalLumenColors = staticCompositionLocalOf {
    buildDarkExtendedColors(
        liteMode = false,
        periodLabel = "cycle-3056",
        glowA = Color(0xFF1D6DFF),
        glowB = Color(0xFF46F0FF),
        glowC = Color(0xFF2BFFCC)
    )
}

private fun buildDarkExtendedColors(
    liteMode: Boolean,
    periodLabel: String,
    glowA: Color,
    glowB: Color,
    glowC: Color
): LumenExtendedColors {
    val border = LumenCyan.copy(alpha = 0.18f)
    val highlight = Color(0xFFC8F7FF).copy(alpha = 0.52f)
    return LumenExtendedColors(
        isDark = true,
        isLite = liteMode,
        bgTop = LumenSpaceBg1,
        bgBottom = LumenSpaceBg2,
        glassSurface = Color(0xFF0A1222).copy(alpha = if (liteMode) 0.62f else 0.44f),
        glassCanvasSurface = Color(0xFF070D1B).copy(alpha = if (liteMode) 0.70f else 0.52f),
        glassSurfaceStrong = Color(0xFF0D172B).copy(alpha = if (liteMode) 0.84f else 0.72f),
        glassSubtleFill = LumenCyan.copy(alpha = if (liteMode) 0.10f else 0.07f),
        glassConsoleSurface = Color(0xFF040812).copy(alpha = if (liteMode) 0.86f else 0.74f),
        glassChromeSurface = Color(0xFF0C1529).copy(alpha = if (liteMode) 0.84f else 0.66f),
        glassBorder = border,
        glassHighlight = highlight,
        glassInnerSheenTop = LumenCyan.copy(alpha = if (liteMode) 0.06f else 0.09f),
        glassInnerWashBottom = Color(0xFF040914).copy(alpha = if (liteMode) 0.14f else 0.08f),
        glassModalScrim = Color(0xFF02040A).copy(alpha = 0.62f),
        glassRimBrush = Brush.verticalGradient(
            0f to highlight,
            0.26f to border,
            1f to Color.White.copy(alpha = 0.05f)
        ),
        glassCanvasRimBrush = Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.36f),
            0.22f to Color.White.copy(alpha = 0.12f),
            1f to Color.White.copy(alpha = 0.05f)
        ),
        glassStrongRimBrush = Brush.verticalGradient(
            0f to Color(0xFFE0FCFF).copy(alpha = 0.68f),
            0.28f to LumenCyan.copy(alpha = 0.34f),
            1f to LumenViolet.copy(alpha = 0.20f)
        ),
        ambientGlowA = glowA,
        ambientGlowB = glowB,
        ambientGlowC = glowC,
        cellBackground = Color(0xFF060C19).copy(alpha = if (liteMode) 0.36f else 0.24f),
        timePeriodLabel = periodLabel
    )
}

private fun buildLightExtendedColors(
    liteMode: Boolean,
    periodLabel: String,
    glowA: Color,
    glowB: Color,
    glowC: Color
): LumenExtendedColors {
    val border = Color(0xFF0F2140).copy(alpha = 0.14f)
    val highlight = Color.White.copy(alpha = 0.98f)
    return LumenExtendedColors(
        isDark = false,
        isLite = liteMode,
        bgTop = LumenLightBg1,
        bgBottom = LumenLightBg2,
        glassSurface = Color.White.copy(alpha = if (liteMode) 0.72f else 0.56f),
        glassCanvasSurface = Color.White.copy(alpha = if (liteMode) 0.80f else 0.66f),
        glassSurfaceStrong = Color(0xFFF7FBFF).copy(alpha = if (liteMode) 0.90f else 0.78f),
        glassSubtleFill = Color(0xFF007EE5).copy(alpha = if (liteMode) 0.12f else 0.08f),
        glassConsoleSurface = Color(0xFF081022).copy(alpha = if (liteMode) 0.86f else 0.76f),
        glassChromeSurface = Color(0xFF0F1933).copy(alpha = if (liteMode) 0.84f else 0.74f),
        glassBorder = border,
        glassHighlight = highlight,
        glassInnerSheenTop = Color.White.copy(alpha = if (liteMode) 0.24f else 0.36f),
        glassInnerWashBottom = Color(0xFFE2EEFC).copy(alpha = if (liteMode) 0.14f else 0.10f),
        glassModalScrim = Color(0xFF081020).copy(alpha = 0.34f),
        glassRimBrush = Brush.verticalGradient(
            0f to highlight,
            0.28f to Color.White.copy(alpha = 0.52f),
            1f to border
        ),
        glassCanvasRimBrush = Brush.verticalGradient(
            0f to highlight,
            0.24f to Color.White.copy(alpha = 0.56f),
            1f to border
        ),
        glassStrongRimBrush = Brush.verticalGradient(
            0f to highlight,
            0.28f to Color(0xFF007EE5).copy(alpha = 0.24f),
            1f to border.copy(alpha = 0.20f)
        ),
        ambientGlowA = glowA.copy(alpha = 0.36f),
        ambientGlowB = glowB.copy(alpha = 0.36f),
        ambientGlowC = glowC.copy(alpha = 0.36f),
        cellBackground = Color.White.copy(alpha = if (liteMode) 0.56f else 0.42f),
        timePeriodLabel = periodLabel
    )
}

@Composable
fun LumenTheme(
    darkTheme: Boolean = true,
    liteMode: Boolean = false,
    content: @Composable () -> Unit
) {
    val hour = androidx.compose.runtime.remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
    val (periodLabel, glowA, glowB, glowC) = when (hour) {
        in 5..8 -> Quad("solar dawn", Color(0xFF3E8BFF), Color(0xFF46F0FF), Color(0xFF2BFFCC))
        in 9..16 -> Quad("zenith orbit", Color(0xFF0F8BFF), Color(0xFF46F0FF), Color(0xFF2BFFCC))
        in 17..20 -> Quad("twilight nexus", Color(0xFF7D5CFF), Color(0xFF46F0FF), Color(0xFF2BFFCC))
        else -> Quad("deep nocturne", Color(0xFF2855FF), Color(0xFF46F0FF), Color(0xFF8D6CFF))
    }

    val ext = if (darkTheme) {
        buildDarkExtendedColors(liteMode, periodLabel, glowA, glowB, glowC)
    } else {
        buildLightExtendedColors(liteMode, periodLabel, glowA, glowB, glowC)
    }

    CompositionLocalProvider(LocalLumenColors provides ext) {
        MaterialTheme(
            colorScheme = if (darkTheme) LumenDarkColorScheme else LumenLightColorScheme,
            typography = Typography,
            shapes = LumenShapes
        ) {
            CompositionLocalProvider(
                LocalContentColor provides if (darkTheme) LumenTextDark else LumenTextLight,
                content = content
            )
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
