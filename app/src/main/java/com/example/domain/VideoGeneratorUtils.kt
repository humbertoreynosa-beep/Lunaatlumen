package com.example.domain

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Synthesizes real playable H.264 (.mp4) video files from AI-generated keyframe Bitmaps
 * using Android's native [MediaCodec] surface encoder and [MediaMuxer].
 */
object VideoGeneratorUtils {

    private const val MIME_TYPE = MediaFormat.MIMETYPE_VIDEO_AVC
    private const val WIDTH = 640
    private const val HEIGHT = 360
    private const val FPS = 24
    private const val BIT_RATE = 1_800_000
    private const val I_FRAME_INTERVAL = 1
    private const val TIMEOUT_USEC = 10_000L

    suspend fun synthesizeMp4FromKeyframes(
        keyframes: List<Bitmap>,
        captions: List<String> = emptyList(),
        outputFile: File,
        secondsPerScene: Float = 2.0f
    ): File = withContext(Dispatchers.Default) {
        require(keyframes.isNotEmpty()) { "At least one keyframe bitmap is required to encode video." }
        outputFile.parentFile?.mkdirs()
        if (outputFile.exists()) outputFile.delete()

        val format = MediaFormat.createVideoFormat(MIME_TYPE, WIDTH, HEIGHT).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL)
        }

        val encoder = MediaCodec.createEncoderByType(MIME_TYPE)
        var inputSurface: android.view.Surface? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var trackIndex = -1

        val bufferInfo = MediaCodec.BufferInfo()

        fun drainEncoder(endOfStream: Boolean) {
            if (endOfStream) {
                encoder.signalEndOfInputStream()
            }
            while (true) {
                val outIndex = encoder.dequeueOutputBuffer(bufferInfo, TIMEOUT_USEC)
                when {
                    outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!endOfStream) break
                    }
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (muxerStarted) {
                            throw IllegalStateException("Video output format changed twice.")
                        }
                        val newFormat = encoder.outputFormat
                        trackIndex = muxer!!.addTrack(newFormat)
                        muxer!!.start()
                        muxerStarted = true
                    }
                    outIndex >= 0 -> {
                        val encodedData = encoder.getOutputBuffer(outIndex)
                            ?: throw IllegalStateException("Encoder returned null output buffer $outIndex")
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            bufferInfo.size = 0
                        }
                        if (bufferInfo.size != 0 && muxerStarted) {
                            encodedData.position(bufferInfo.offset)
                            encodedData.limit(bufferInfo.offset + bufferInfo.size)
                            muxer!!.writeSampleData(trackIndex, encodedData, bufferInfo)
                        }
                        encoder.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            break
                        }
                    }
                }
            }
        }

        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = encoder.createInputSurface()
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            encoder.start()

            val framesPerScene = max(12, (FPS * secondsPerScene).roundToInt())
            val totalFrames = framesPerScene * keyframes.size
            val crossfadeFrames = min(10, framesPerScene / 4)

            val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, HEIGHT * 0.68f, 0f, HEIGHT.toFloat(),
                    intArrayOf(Color.TRANSPARENT, Color.argb(185, 8, 12, 24)),
                    null,
                    Shader.TileMode.CLAMP
                )
            }
            val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 18f
                isFakeBoldText = true
                textAlign = Paint.Align.CENTER
                setShadowLayer(4f, 0f, 1.5f, Color.argb(200, 0, 0, 0))
            }

            val scaledFrames = keyframes.map { src ->
                scaleToCoverBitmap(src, WIDTH, HEIGHT)
            }

            try {
                for (frameIdx in 0 until totalFrames) {
                    val sceneIdx = min(scaledFrames.lastIndex, frameIdx / framesPerScene)
                    val sceneLocalFrame = frameIdx % framesPerScene
                    val progress = sceneLocalFrame.toFloat() / framesPerScene.toFloat()

                    val canvas: Canvas = inputSurface.lockCanvas(null)
                    try {
                        canvas.drawColor(Color.BLACK)
                        val primary = scaledFrames[sceneIdx]
                        drawZoomedFrame(canvas, primary, progress, zoomDirection = if (sceneIdx % 2 == 0) 1 else -1, alpha = 255, paint = bitmapPaint)

                        if (sceneIdx + 1 < scaledFrames.size && sceneLocalFrame >= framesPerScene - crossfadeFrames) {
                            val blend = (sceneLocalFrame - (framesPerScene - crossfadeFrames)).toFloat() / crossfadeFrames.toFloat()
                            val blendAlpha = (blend.coerceIn(0f, 1f) * 255f).roundToInt()
                            drawZoomedFrame(
                                canvas,
                                scaledFrames[sceneIdx + 1],
                                progress = 0f,
                                zoomDirection = if ((sceneIdx + 1) % 2 == 0) 1 else -1,
                                alpha = blendAlpha,
                                paint = bitmapPaint
                            )
                        }

                        val cap = captions.getOrNull(sceneIdx)?.trim().orEmpty()
                        if (cap.isNotEmpty()) {
                            canvas.drawRect(0f, HEIGHT * 0.68f, WIDTH.toFloat(), HEIGHT.toFloat(), scrimPaint)
                            canvas.drawText(cap.take(64), WIDTH / 2f, HEIGHT - 20f, captionPaint)
                        }
                    } finally {
                        inputSurface.unlockCanvasAndPost(canvas)
                    }
                    drainEncoder(endOfStream = false)
                }

                drainEncoder(endOfStream = true)
            } finally {
                scaledFrames.forEachIndexed { idx, bmp ->
                    if (bmp !== keyframes[idx]) bmp.recycle()
                }
            }
        } finally {
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            runCatching { inputSurface?.release() }
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
        }

        if (!outputFile.exists() || outputFile.length() == 0L) {
            throw IllegalStateException("Video synthesis produced an empty MP4 file.")
        }
        outputFile
    }

    private fun scaleToCoverBitmap(src: Bitmap, targetW: Int, targetH: Int): Bitmap {
        val scale = max(targetW.toFloat() / max(1, src.width), targetH.toFloat() / max(1, src.height))
        val scaledW = max(targetW, (src.width * scale * 1.12f).roundToInt())
        val scaledH = max(targetH, (src.height * scale * 1.12f).roundToInt())
        return Bitmap.createScaledBitmap(src, scaledW, scaledH, true)
    }

    private fun drawZoomedFrame(
        canvas: Canvas,
        bmp: Bitmap,
        progress: Float,
        zoomDirection: Int,
        alpha: Int,
        paint: Paint
    ) {
        paint.alpha = alpha
        val zoom = if (zoomDirection >= 0) {
            1.0f + 0.08f * progress
        } else {
            1.08f - 0.08f * progress
        }
        val cropW = (WIDTH / zoom).coerceAtMost(bmp.width.toFloat())
        val cropH = (HEIGHT / zoom).coerceAtMost(bmp.height.toFloat())
        val maxPanX = max(0f, bmp.width - cropW)
        val panX = if (zoomDirection >= 0) maxPanX * 0.5f * progress else maxPanX * (1f - 0.5f * progress)
        val left = ((bmp.width - cropW) * 0.5f + (panX - maxPanX * 0.25f)).coerceIn(0f, max(0f, bmp.width - cropW))
        val top = ((bmp.height - cropH) * 0.5f).coerceIn(0f, max(0f, bmp.height - cropH))
        val srcRect = Rect(
            left.roundToInt(),
            top.roundToInt(),
            (left + cropW).roundToInt(),
            (top + cropH).roundToInt()
        )
        val dstRect = RectF(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat())
        canvas.drawBitmap(bmp, srcRect, dstRect, paint)
        paint.alpha = 255
    }
}
