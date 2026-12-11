package com.example.data.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Self-contained on-device visual synthesis and image-to-image editing engine for Luna Core.
 * Renders multi-layered procedural artwork and non-destructive bitmap transforms directly via
 * Android [Bitmap] and [Canvas] without any external cloud model or content-moderation blocklist.
 */
object LunaVisualSynthesizer {

    fun synthesize(
        prompt: String,
        inputBitmap: Bitmap? = null,
        aspectRatio: String? = null
    ): Bitmap {
        val cleanPrompt = prompt.trim()
        require(cleanPrompt.isNotEmpty()) { "Please enter an image prompt." }
        return if (inputBitmap != null && !inputBitmap.isRecycled) {
            editBitmap(cleanPrompt, inputBitmap, aspectRatio)
        } else {
            renderFromPrompt(cleanPrompt, aspectRatio)
        }
    }

    fun dimensionsForAspect(aspectRatio: String?): Pair<Int, Int> {
        return when (aspectRatio?.trim()?.lowercase()) {
            "1:1", "square" -> 768 to 768
            "16:9", "landscape" -> 960 to 540
            "9:16", "portrait" -> 540 to 960
            "4:3" -> 800 to 600
            "3:4" -> 600 to 800
            else -> 896 to 640
        }
    }

    private fun renderFromPrompt(prompt: String, aspectRatio: String?): Bitmap {
        val (w, h) = dimensionsForAspect(aspectRatio)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val q = prompt.lowercase()
        val seed = prompt.hashCode().toLong() * 2654435761L
        val rng = Random(seed)

        val palette = pickPalette(q, rng)

        // 1. Atmospheric Sky / Backdrop Gradient
        val skyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w * 0.15f, h.toFloat(),
                palette.skyStops,
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), skyPaint)

        // 2. Celestial / Radial Energy Core
        val coreX = w * (0.32f + rng.nextFloat() * 0.36f)
        val coreY = h * (0.24f + rng.nextFloat() * 0.24f)
        val coreRadius = min(w, h) * (0.32f + rng.nextFloat() * 0.14f)
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                coreX, coreY, coreRadius * 1.4f,
                intArrayOf(palette.glowInner, palette.glowMid, Color.TRANSPARENT),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(coreX, coreY, coreRadius * 1.4f, haloPaint)

        // 3. Starfield / Particle Mist (always adds subtle depth; amplified for space/night/cyber)
        val starCount = if (q.containsAny("star", "space", "galaxy", "nebula", "cosmos", "night", "sky")) 110 else 48
        val starPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(starCount) { idx ->
            val sx = rng.nextFloat() * w
            val sy = rng.nextFloat() * (h * 0.72f)
            val sr = 0.8f + rng.nextFloat() * (if (idx % 7 == 0) 2.6f else 1.4f)
            starPaint.color = Color.argb(90 + rng.nextInt(155), 235, 246, 255)
            canvas.drawCircle(sx, sy, sr, starPaint)
        }

        // 4. Aurora / Energy Ribbons
        if (q.containsAny("aurora", "wave", "glow", "energy", "neon", "synth", "luna", "orb", "humanoid", "magic", "dream") ||
            !q.containsAny("chart", "grid", "minimal")
        ) {
            drawAuroraRibbons(canvas, w, h, palette, rng)
        }

        // 5. Scene-Specific Foreground Geometry
        when {
            q.containsAny("city", "skyline", "cyberpunk", "urban", "building", "tower", "street", "metro") -> {
                drawCyberSkyline(canvas, w, h, palette, rng)
            }
            q.containsAny("ocean", "sea", "wave", "water", "reef", "bioluminescent", "beach", "lake") -> {
                drawOceanWaves(canvas, w, h, palette, rng)
            }
            q.containsAny("mountain", "forest", "landscape", "valley", "peak", "hill", "nature", "pine") -> {
                drawMountainLayers(canvas, w, h, palette, rng)
            }
            q.containsAny("orb", "core", "luna", "humanoid", "android", "ai", "cyber", "portal", "ring") -> {
                drawFuturisticCoreOrb(canvas, coreX, coreY, min(w, h) * 0.24f, palette, rng)
            }
            else -> {
                drawGeometricPrisms(canvas, w, h, palette, rng)
            }
        }

        // 6. Horizon & Soft Bokeh Finishing Pass
        val bokehPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(14) {
            val bx = rng.nextFloat() * w
            val by = rng.nextFloat() * h
            val br = 12f + rng.nextFloat() * 44f
            bokehPaint.color = Color.argb(18 + rng.nextInt(26), Color.red(palette.accent), Color.green(palette.accent), Color.blue(palette.accent))
            canvas.drawCircle(bx, by, br, bokehPaint)
        }

        return bmp
    }

    private fun editBitmap(prompt: String, source: Bitmap, aspectRatio: String?): Bitmap {
        val maxDim = 960
        val scale = min(1f, maxDim.toFloat() / max(source.width, source.height).toFloat())
        val baseW = max(64, (source.width * scale).roundToInt())
        val baseH = max(64, (source.height * scale).roundToInt())

        val (targetW, targetH) = if (!aspectRatio.isNullOrBlank()) {
            dimensionsForAspect(aspectRatio)
        } else {
            baseW to baseH
        }

        val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val q = prompt.lowercase()
        val rng = Random(prompt.hashCode().toLong())

        val cm = ColorMatrix()
        when {
            q.containsAny("bw", "black and white", "monochrome", "grayscale", "noir") -> {
                cm.setSaturation(0f)
                val contrast = ColorMatrix(
                    floatArrayOf(
                        1.25f, 0f, 0f, 0f, -24f,
                        0f, 1.25f, 0f, 0f, -24f,
                        0f, 0f, 1.25f, 0f, -24f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                cm.postConcat(contrast)
            }
            q.containsAny("warm", "sunset", "golden", "amber", "vintage", "sepia") -> {
                cm.setSaturation(1.18f)
                cm.postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.14f, 0.04f, 0f, 0f, 14f,
                            0f, 1.03f, 0f, 0f, 4f,
                            0f, 0f, 0.86f, 0f, -10f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }
            q.containsAny("neon", "cyber", "cyberpunk", "synth", "aurora", "violet", "cyan") -> {
                cm.setSaturation(1.38f)
                cm.postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.08f, 0f, 0.06f, 0f, -8f,
                            0f, 1.12f, 0.08f, 0f, -4f,
                            0.08f, 0.04f, 1.24f, 0f, 14f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }
            q.containsAny("cool", "ice", "blue", "arctic", "night", "moon") -> {
                cm.setSaturation(1.06f)
                cm.postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            0.88f, 0f, 0f, 0f, -8f,
                            0f, 0.98f, 0.04f, 0f, 0f,
                            0f, 0.04f, 1.22f, 0f, 16f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }
            q.containsAny("bright", "vibrant", "vivid", "pop", "enhance", "clean") -> {
                cm.setSaturation(1.26f)
                cm.postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.12f, 0f, 0f, 0f, 12f,
                            0f, 1.12f, 0f, 0f, 12f,
                            0f, 0f, 1.12f, 0f, 12f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }
            else -> {
                cm.setSaturation(1.12f)
            }
        }

        val srcRatio = source.width.toFloat() / max(1, source.height).toFloat()
        val dstRatio = targetW.toFloat() / max(1, targetH).toFloat()
        val drawRect = if (abs(srcRatio - dstRatio) < 0.02f) {
            RectF(0f, 0f, targetW.toFloat(), targetH.toFloat())
        } else if (srcRatio > dstRatio) {
            val drawW = targetH * srcRatio
            val dx = (targetW - drawW) / 2f
            RectF(dx, 0f, dx + drawW, targetH.toFloat())
        } else {
            val drawH = targetW / srcRatio
            val dy = (targetH - drawH) / 2f
            RectF(0f, dy, targetW.toFloat(), dy + drawH)
        }

        val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(cm)
        }
        canvas.drawBitmap(source, null, drawRect, imgPaint)

        if (q.containsAny("aurora", "glow", "neon", "dream")) {
            val palette = pickPalette(q, rng)
            drawAuroraRibbons(canvas, targetW, targetH, palette, rng, alphaScale = 0.45f)
        }
        if (q.containsAny("vignette", "dark", "moody", "cinematic", "noir")) {
            val vigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    targetW / 2f, targetH / 2f, max(targetW, targetH) * 0.72f,
                    intArrayOf(Color.TRANSPARENT, Color.argb(145, 4, 6, 14)),
                    floatArrayOf(0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, targetW.toFloat(), targetH.toFloat(), vigPaint)
        }

        return out
    }

    private data class ScenePalette(
        val skyStops: IntArray,
        val glowInner: Int,
        val glowMid: Int,
        val accent: Int,
        val secondary: Int,
        val silhouette: Int
    )

    private fun pickPalette(q: String, rng: Random): ScenePalette = when {
        q.containsAny("sunset", "sunrise", "warm", "fire", "lava", "desert", "gold") -> ScenePalette(
            skyStops = intArrayOf(Color.parseColor("#1D0B2E"), Color.parseColor("#8A1C4A"), Color.parseColor("#F59E0B")),
            glowInner = Color.argb(235, 255, 232, 168),
            glowMid = Color.argb(110, 255, 110, 64),
            accent = Color.parseColor("#FBBF24"),
            secondary = Color.parseColor("#FB7185"),
            silhouette = Color.parseColor("#14091F")
        )
        q.containsAny("cyber", "neon", "city", "synth", "violet", "purple", "magenta") -> ScenePalette(
            skyStops = intArrayOf(Color.parseColor("#08071A"), Color.parseColor("#1D1148"), Color.parseColor("#4C1D95")),
            glowInner = Color.argb(220, 120, 240, 255),
            glowMid = Color.argb(105, 192, 68, 255),
            accent = Color.parseColor("#22D3EE"),
            secondary = Color.parseColor("#EC4899"),
            silhouette = Color.parseColor("#070B19")
        )
        q.containsAny("ocean", "sea", "reef", "bioluminescent", "ice", "arctic", "water") -> ScenePalette(
            skyStops = intArrayOf(Color.parseColor("#041226"), Color.parseColor("#0B3B59"), Color.parseColor("#0F766E")),
            glowInner = Color.argb(220, 165, 243, 252),
            glowMid = Color.argb(95, 20, 184, 166),
            accent = Color.parseColor("#2DD4BF"),
            secondary = Color.parseColor("#38BDF8"),
            silhouette = Color.parseColor("#03101D")
        )
        q.containsAny("forest", "emerald", "mint", "jungle", "nature") -> ScenePalette(
            skyStops = intArrayOf(Color.parseColor("#071B18"), Color.parseColor("#11423B"), Color.parseColor("#15803D")),
            glowInner = Color.argb(215, 209, 250, 229),
            glowMid = Color.argb(95, 52, 211, 153),
            accent = Color.parseColor("#34D399"),
            secondary = Color.parseColor("#38BDF8"),
            silhouette = Color.parseColor("#051411")
        )
        else -> {
            val hueShift = rng.nextInt(3)
            when (hueShift) {
                0 -> ScenePalette(
                    skyStops = intArrayOf(Color.parseColor("#070A1F"), Color.parseColor("#16235A"), Color.parseColor("#0D5C75")),
                    glowInner = Color.argb(225, 165, 243, 252),
                    glowMid = Color.argb(105, 139, 92, 246),
                    accent = Color.parseColor("#38BDF8"),
                    secondary = Color.parseColor("#34D399"),
                    silhouette = Color.parseColor("#060A18")
                )
                1 -> ScenePalette(
                    skyStops = intArrayOf(Color.parseColor("#100720"), Color.parseColor("#2E1065"), Color.parseColor("#0E7490")),
                    glowInner = Color.argb(225, 216, 180, 254),
                    glowMid = Color.argb(105, 34, 211, 238),
                    accent = Color.parseColor("#A78BFA"),
                    secondary = Color.parseColor("#22D3EE"),
                    silhouette = Color.parseColor("#080716")
                )
                else -> ScenePalette(
                    skyStops = intArrayOf(Color.parseColor("#061325"), Color.parseColor("#1E3A8A"), Color.parseColor("#0F766E")),
                    glowInner = Color.argb(225, 191, 219, 254),
                    glowMid = Color.argb(105, 45, 212, 191),
                    accent = Color.parseColor("#2DD4BF"),
                    secondary = Color.parseColor("#818CF8"),
                    silhouette = Color.parseColor("#050D1C")
                )
            }
        }
    }

    private fun drawAuroraRibbons(
        canvas: Canvas,
        w: Int,
        h: Int,
        palette: ScenePalette,
        rng: Random,
        alphaScale: Float = 1f
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        repeat(3) { band ->
            val yBase = h * (0.22f + band * 0.13f + rng.nextFloat() * 0.06f)
            val amp = h * (0.07f + rng.nextFloat() * 0.06f)
            val path = Path()
            path.moveTo(0f, yBase)
            val steps = 6
            for (s in 1..steps) {
                val xPrev = (s - 1) * (w.toFloat() / steps)
                val xCur = s * (w.toFloat() / steps)
                val xMid = (xPrev + xCur) * 0.5f
                val waveY = yBase + sin((s + band) * 1.15f) * amp
                path.quadTo(xMid, waveY - amp * 0.55f, xCur, waveY)
            }
            path.lineTo(w.toFloat(), yBase + h * 0.22f)
            path.lineTo(0f, yBase + h * 0.22f)
            path.close()

            val bandColor = if (band % 2 == 0) palette.accent else palette.secondary
            val topAlpha = ((72 - band * 14) * alphaScale).roundToInt().coerceIn(12, 140)
            paint.shader = LinearGradient(
                0f, yBase - amp, 0f, yBase + h * 0.22f,
                intArrayOf(
                    Color.argb(topAlpha, Color.red(bandColor), Color.green(bandColor), Color.blue(bandColor)),
                    Color.TRANSPARENT
                ),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(path, paint)
        }
    }

    private fun drawCyberSkyline(
        canvas: Canvas,
        w: Int,
        h: Int,
        palette: ScenePalette,
        rng: Random
    ) {
        val buildingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.silhouette }
        val winPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val groundY = h * 0.80f

        var x = 0f
        while (x < w) {
            val bw = max(24f, w * (0.045f + rng.nextFloat() * 0.065f))
            val bh = h * (0.18f + rng.nextFloat() * 0.44f)
            val topY = groundY - bh
            canvas.drawRect(x, topY, x + bw - 3f, groundY, buildingPaint)

            // Lit neon windows & edge trim
            val edgeColor = if (rng.nextBoolean()) palette.accent else palette.secondary
            winPaint.color = Color.argb(140, Color.red(edgeColor), Color.green(edgeColor), Color.blue(edgeColor))
            canvas.drawRect(x, topY, x + bw - 3f, topY + 3f, winPaint)

            var wy = topY + 12f
            while (wy < groundY - 12f) {
                var wx = x + 6f
                while (wx < x + bw - 10f) {
                    if (rng.nextFloat() > 0.42f) {
                        winPaint.color = Color.argb(120 + rng.nextInt(110), Color.red(edgeColor), Color.green(edgeColor), Color.blue(edgeColor))
                        canvas.drawRect(wx, wy, wx + 4f, wy + 5f, winPaint)
                    }
                    wx += 10f
                }
                wy += 12f
            }
            x += bw
        }

        // Reflective perspective grid ground
        val floorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, groundY, 0f, h.toFloat(),
                intArrayOf(palette.silhouette, Color.argb(235, Color.red(palette.accent) / 4, Color.green(palette.accent) / 4, Color.blue(palette.accent) / 3)),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, groundY, w.toFloat(), h.toFloat(), floorPaint)

        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(125, Color.red(palette.accent), Color.green(palette.accent), Color.blue(palette.accent))
            strokeWidth = 1.6f
        }
        val vanishX = w * 0.5f
        for (i in -8..8) {
            val bx = vanishX + i * (w * 0.14f)
            canvas.drawLine(vanishX + i * 18f, groundY, bx, h.toFloat(), gridPaint)
        }
        for (row in 0..5) {
            val t = (row / 5f)
            val ry = groundY + t * t * (h - groundY)
            canvas.drawLine(0f, ry, w.toFloat(), ry, gridPaint)
        }
    }

    private fun drawOceanWaves(
        canvas: Canvas,
        w: Int,
        h: Int,
        palette: ScenePalette,
        rng: Random
    ) {
        val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (layer in 0..3) {
            val baseY = h * (0.52f + layer * 0.11f)
            val amp = h * (0.045f - layer * 0.006f)
            val path = Path().apply { moveTo(0f, h.toFloat()); lineTo(0f, baseY) }
            val segments = 8
            for (i in 1..segments) {
                val px = (i - 1) * (w.toFloat() / segments)
                val cx = i * (w.toFloat() / segments)
                val mx = (px + cx) * 0.5f
                val ctrlY = baseY + (if (i % 2 == 0) -amp else amp) + (rng.nextFloat() - 0.5f) * 8f
                val endY = baseY + sin(i * 0.9f + layer) * (amp * 0.5f)
                path.quadTo(mx, ctrlY, cx, endY)
            }
            path.lineTo(w.toFloat(), h.toFloat())
            path.close()
            wavePaint.shader = LinearGradient(
                0f, baseY - amp, 0f, h.toFloat(),
                intArrayOf(
                    if (layer % 2 == 0) palette.accent else palette.secondary,
                    palette.silhouette
                ),
                null,
                Shader.TileMode.CLAMP
            )
            wavePaint.alpha = 155 + layer * 24
            canvas.drawPath(path, wavePaint)
        }
    }

    private fun drawMountainLayers(
        canvas: Canvas,
        w: Int,
        h: Int,
        palette: ScenePalette,
        rng: Random
    ) {
        val mPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (layer in 0..2) {
            val baseY = h * (0.56f + layer * 0.13f)
            val path = Path().apply {
                moveTo(0f, h.toFloat())
                lineTo(0f, baseY)
            }
            val peaks = 5 + layer * 2
            for (p in 1..peaks) {
                val px = (p.toFloat() / peaks) * w
                val py = baseY - h * (0.06f + rng.nextFloat() * (0.16f - layer * 0.03f))
                path.lineTo(px, if (p % 2 == 1) py else baseY + rng.nextFloat() * 24f)
            }
            path.lineTo(w.toFloat(), h.toFloat())
            path.close()
            mPaint.color = Color.argb(
                185 + layer * 25,
                max(6, Color.red(palette.silhouette) + (2 - layer) * 14),
                max(8, Color.green(palette.silhouette) + (2 - layer) * 18),
                max(14, Color.blue(palette.silhouette) + (2 - layer) * 32)
            )
            canvas.drawPath(path, mPaint)
        }
    }

    private fun drawFuturisticCoreOrb(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        palette: ScenePalette,
        rng: Random
    ) {
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        repeat(3) { rIdx ->
            ringPaint.strokeWidth = 2.4f - rIdx * 0.5f
            val col = if (rIdx % 2 == 0) palette.accent else palette.secondary
            ringPaint.color = Color.argb(175 - rIdx * 35, Color.red(col), Color.green(col), Color.blue(col))
            val r = radius * (1.15f + rIdx * 0.28f)
            canvas.drawOval(RectF(cx - r, cy - r * 0.42f, cx + r, cy + r * 0.42f), ringPaint)
        }
        val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx - radius * 0.28f, cy - radius * 0.28f, radius * 1.15f,
                intArrayOf(Color.WHITE, palette.accent, palette.secondary, palette.silhouette),
                floatArrayOf(0f, 0.35f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, radius, orbPaint)

        val nodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        repeat(8) { nIdx ->
            val angle = (nIdx * (2 * PI / 8)) + rng.nextDouble() * 0.25
            val dist = radius * 1.35f
            canvas.drawCircle(
                (cx + cos(angle) * dist).toFloat(),
                (cy + sin(angle) * dist * 0.6f).toFloat(),
                4f,
                nodePaint
            )
        }
    }

    private fun drawGeometricPrisms(
        canvas: Canvas,
        w: Int,
        h: Int,
        palette: ScenePalette,
        rng: Random
    ) {
        val polyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(9) { idx ->
            val cx = w * (0.15f + rng.nextFloat() * 0.7f)
            val cy = h * (0.28f + rng.nextFloat() * 0.52f)
            val rad = min(w, h) * (0.08f + rng.nextFloat() * 0.14f)
            val path = Path()
            val sides = 3 + (idx % 4)
            for (s in 0 until sides) {
                val ang = s * (2 * PI / sides) + idx * 0.4
                val px = (cx + cos(ang) * rad).toFloat()
                val py = (cy + sin(ang) * rad).toFloat()
                if (s == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            path.close()
            val col = if (idx % 2 == 0) palette.accent else palette.secondary
            polyPaint.style = Paint.Style.FILL
            polyPaint.color = Color.argb(46 + rng.nextInt(44), Color.red(col), Color.green(col), Color.blue(col))
            canvas.drawPath(path, polyPaint)
            polyPaint.style = Paint.Style.STROKE
            polyPaint.strokeWidth = 1.8f
            polyPaint.color = Color.argb(120, Color.red(col), Color.green(col), Color.blue(col))
            canvas.drawPath(path, polyPaint)
        }
    }

    private fun String.containsAny(vararg needles: String): Boolean =
        needles.any { this.contains(it) }
}
