package com.example.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.util.Base64
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object BitmapUtils {
    // Keep Base64 data URLs comfortably under Firestore's 1 MiB document ceiling (~250 KB raw binary max).
    private const val MAX_DATA_URL_CHARS = 340_000
    private const val MAX_PNG_INLINE_BYTES = 120_000

    suspend fun uriToDataUrl(context: Context, uri: Uri, maxDim: Int = 960): String? =
        withContext(Dispatchers.IO) {
            try {
                val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return@withContext null
                bytesToDataUrl(rawBytes, maxDim)
            } catch (_: Exception) {
                null
            }
        }

    suspend fun bytesToDataUrl(rawBytes: ByteArray, maxDim: Int = 960): String? =
        withContext(Dispatchers.Default) {
            try {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
                val largest = max(opts.outWidth, opts.outHeight)
                if (largest <= 0) return@withContext null
                var sample = 1
                while (largest / sample > maxDim * 2) sample *= 2
                val decOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decOpts)
                    ?: return@withContext null
                val scaled = scaleDown(decoded, maxDim)
                val result = bitmapToDataUrlSync(scaled, useJpegIfLarge = true, maxDataUrlChars = MAX_DATA_URL_CHARS)
                if (scaled !== decoded) decoded.recycle()
                scaled.recycle()
                result
            } catch (_: Exception) {
                null
            }
        }

    suspend fun createThumbnailDataUrl(dataUrl: String?, maxDim: Int = 180): String? =
        withContext(Dispatchers.Default) {
            val src = dataUrlToBitmapSync(dataUrl) ?: return@withContext null
            try {
                val scaled = scaleDown(src, maxDim)
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 72, out)
                if (scaled !== src) scaled.recycle()
                "data:image/jpeg;base64,${Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)}"
            } finally {
                src.recycle()
            }
        }

    fun scaleDown(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        val scale = min(1f, maxDim.toFloat() / max(w, h).toFloat())
        if (scale >= 1f) return src
        val nw = max(1, (w * scale).roundToInt())
        val nh = max(1, (h * scale).roundToInt())
        return Bitmap.createScaledBitmap(src, nw, nh, true)
    }

    fun bitmapToDataUrlSync(
        bitmap: Bitmap,
        useJpegIfLarge: Boolean = false,
        maxDataUrlChars: Int = MAX_DATA_URL_CHARS
    ): String {
        var working = scaleDown(bitmap, 960)
        try {
            val pngOut = ByteArrayOutputStream()
            working.compress(Bitmap.CompressFormat.PNG, 100, pngOut)
            val pngBytes = pngOut.toByteArray()
            if (!useJpegIfLarge || pngBytes.size <= MAX_PNG_INLINE_BYTES) {
                val pngUrl = "data:image/png;base64,${Base64.encodeToString(pngBytes, Base64.NO_WRAP)}"
                if (pngUrl.length <= maxDataUrlChars) return pngUrl
            }

            // Adaptive JPEG quality & dimension budget so even high-detail photos stay safely within limits.
            val qualities = intArrayOf(86, 76, 66, 54, 42)
            var currentDim = max(working.width, working.height)
            repeat(3) { pass ->
                if (pass > 0) {
                    val nextDim = max(320, (currentDim * 0.72f).roundToInt())
                    val resized = scaleDown(working, nextDim)
                    if (working !== bitmap && working !== resized) working.recycle()
                    working = resized
                    currentDim = max(working.width, working.height)
                }
                for (q in qualities) {
                    val jpgOut = ByteArrayOutputStream()
                    working.compress(Bitmap.CompressFormat.JPEG, q, jpgOut)
                    val jpgUrl = "data:image/jpeg;base64,${Base64.encodeToString(jpgOut.toByteArray(), Base64.NO_WRAP)}"
                    if (jpgUrl.length <= maxDataUrlChars) return jpgUrl
                }
            }
            val finalOut = ByteArrayOutputStream()
            working.compress(Bitmap.CompressFormat.JPEG, 38, finalOut)
            return "data:image/jpeg;base64,${Base64.encodeToString(finalOut.toByteArray(), Base64.NO_WRAP)}"
        } finally {
            if (working !== bitmap) working.recycle()
        }
    }

    fun dataUrlToBitmapSync(dataUrl: String?): Bitmap? {
        if (dataUrl.isNullOrBlank()) return null
        val commaIdx = dataUrl.indexOf(',')
        if (commaIdx < 0) return null
        return try {
            val bytes = Base64.decode(dataUrl.substring(commaIdx + 1), Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) {
            null
        }
    }

    suspend fun decodeImageBitmap(dataUrl: String?): ImageBitmap? =
        withContext(Dispatchers.Default) {
            dataUrlToBitmapSync(dataUrl)?.asImageBitmap()
        }

    suspend fun dataUrlToPngBytes(dataUrl: String): ByteArray? =
        withContext(Dispatchers.Default) {
            val bmp = dataUrlToBitmapSync(dataUrl) ?: return@withContext null
            try {
                val out = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.toByteArray()
            } finally {
                bmp.recycle()
            }
        }

    suspend fun rotate90(dataUrl: String, clockwise: Boolean): String? =
        withContext(Dispatchers.Default) {
            val src = dataUrlToBitmapSync(dataUrl) ?: return@withContext null
            val matrix = Matrix().apply { postRotate(if (clockwise) 90f else -90f) }
            val dst = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
            try {
                bitmapToDataUrlSync(dst, useJpegIfLarge = true)
            } finally {
                src.recycle()
                if (dst !== src) dst.recycle()
            }
        }

    suspend fun flip(dataUrl: String, horizontal: Boolean): String? =
        withContext(Dispatchers.Default) {
            val src = dataUrlToBitmapSync(dataUrl) ?: return@withContext null
            val matrix = Matrix().apply {
                if (horizontal) postScale(-1f, 1f, src.width / 2f, src.height / 2f)
                else postScale(1f, -1f, src.width / 2f, src.height / 2f)
            }
            val dst = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
            try {
                bitmapToDataUrlSync(dst, useJpegIfLarge = true)
            } finally {
                src.recycle()
                if (dst !== src) dst.recycle()
            }
        }

    suspend fun cropNormalized(
        dataUrl: String,
        leftFraction: Float,
        topFraction: Float,
        widthFraction: Float,
        heightFraction: Float
    ): String? = withContext(Dispatchers.Default) {
        val src = dataUrlToBitmapSync(dataUrl) ?: return@withContext null
        val x = (leftFraction * src.width).roundToInt().coerceIn(0, max(0, src.width - 2))
        val y = (topFraction * src.height).roundToInt().coerceIn(0, max(0, src.height - 2))
        val w = (widthFraction * src.width).roundToInt().coerceIn(2, src.width - x)
        val h = (heightFraction * src.height).roundToInt().coerceIn(2, src.height - y)
        val dst = Bitmap.createBitmap(src, x, y, w, h)
        try {
            bitmapToDataUrlSync(dst, useJpegIfLarge = true)
        } finally {
            src.recycle()
            if (dst !== src) dst.recycle()
        }
    }

    suspend fun createSampleDataUrl(): String = withContext(Dispatchers.Default) {
        createSampleDataUrlSync()
    }

    fun createSampleDataUrlSync(): String {
        val w = 960
        val h = 600
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(
                    Color.parseColor("#2A1B6E"),
                    Color.parseColor("#1C6FD1"),
                    Color.parseColor("#13C9A0")
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), gradPaint)

        val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 24) {
            val hue = (200f + i * 7f) % 360f
            circlePaint.color = Color.HSVToColor(44, floatArrayOf(hue, 0.85f, 0.9f))
            val cx = ((i * 197 + 80) % w).toFloat()
            val cy = ((i * 131 + 60) % h).toFloat()
            val rad = 28f + ((i * 37) % 95)
            canvas.drawCircle(cx, cy, rad, circlePaint)
        }

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 96f
            isFakeBoldText = true
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("Lumen", w / 2f, h / 2f + 16f, titlePaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(190, 255, 255, 255)
            textSize = 28f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("sample image — drag corners to crop", w / 2f, h / 2f + 70f, subPaint)

        val url = bitmapToDataUrlSync(bmp, useJpegIfLarge = false)
        bmp.recycle()
        return url
    }

    suspend fun createStyledArtworkDataUrl(
        title: String,
        prompt: String = "",
        style: String = "aurora",
        width: Int = 960,
        height: Int = 600
    ): String = withContext(Dispatchers.Default) {
        createStyledArtworkDataUrlSync(title, prompt, style, width, height)
    }

    fun createStyledArtworkDataUrlSync(
        title: String,
        prompt: String = "",
        style: String = "aurora",
        width: Int = 960,
        height: Int = 600
    ): String {
        val w = width.coerceIn(256, 1280)
        val h = height.coerceIn(256, 1280)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val normStyle = style.trim().lowercase()
        val colors = when (normStyle) {
            "sunset" -> intArrayOf(Color.parseColor("#3B0D45"), Color.parseColor("#D1345B"), Color.parseColor("#F59E0B"))
            "geometric" -> intArrayOf(Color.parseColor("#0F172A"), Color.parseColor("#1D4ED8"), Color.parseColor("#06B6D4"))
            "chart" -> intArrayOf(Color.parseColor("#091E2C"), Color.parseColor("#0D4759"), Color.parseColor("#10B981"))
            "grid" -> intArrayOf(Color.parseColor("#1E1B4B"), Color.parseColor("#4C1D95"), Color.parseColor("#EC4899"))
            else -> intArrayOf(Color.parseColor("#2A1B6E"), Color.parseColor("#1C6FD1"), Color.parseColor("#13C9A0"))
        }
        val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                colors,
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), gradPaint)

        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val seed = (title + "|" + prompt).hashCode().let { kotlin.math.abs(it) }
        when (normStyle) {
            "chart" -> {
                val bars = 6
                val barW = w / (bars * 2.2f)
                val baseY = h * 0.78f
                for (i in 0 until bars) {
                    val left = w * 0.14f + i * (barW * 1.65f)
                    val ratio = 0.25f + (((seed + i * 37) % 60) / 100f)
                    val top = baseY - (h * 0.42f * ratio)
                    accentPaint.color = Color.argb(175, 16, 229, 175)
                    canvas.drawRoundRect(left, top, left + barW, baseY, 12f, 12f, accentPaint)
                }
            }
            "geometric", "grid" -> {
                accentPaint.style = Paint.Style.STROKE
                accentPaint.strokeWidth = 3f
                accentPaint.color = Color.argb(85, 255, 255, 255)
                val step = w / 8f
                var x = step
                while (x < w) {
                    canvas.drawLine(x, 0f, x, h.toFloat(), accentPaint)
                    x += step
                }
                accentPaint.style = Paint.Style.FILL
                for (i in 0 until 8) {
                    accentPaint.color = Color.argb(72, 255, 255, 255)
                    val cx = ((seed + i * 193) % w).toFloat()
                    val cy = ((seed + i * 137) % h).toFloat()
                    canvas.drawCircle(cx, cy, 42f + (i * 12), accentPaint)
                }
            }
            else -> {
                for (i in 0 until 18) {
                    val hue = ((seed % 180) + i * 14f) % 360f
                    accentPaint.color = Color.HSVToColor(58, floatArrayOf(hue, 0.8f, 0.95f))
                    val cx = ((seed + i * 197) % w).toFloat()
                    val cy = ((seed + i * 131) % h).toFloat()
                    val rad = 36f + ((i * 29) % 110)
                    canvas.drawCircle(cx, cy, rad, accentPaint)
                }
            }
        }

        val cleanTitle = title.trim().ifBlank { "Luna Artwork" }.take(28)
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = if (cleanTitle.length > 16) 56f else 76f
            isFakeBoldText = true
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(cleanTitle, w / 2f, h * 0.48f, titlePaint)

        val subtitle = prompt.trim().ifBlank { "$normStyle · Luna Media Studio" }.take(54)
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 240, 248, 255)
            textSize = 24f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(subtitle, w / 2f, h * 0.58f, subPaint)

        val url = bitmapToDataUrlSync(bmp, useJpegIfLarge = false)
        bmp.recycle()
        return url
    }
}
