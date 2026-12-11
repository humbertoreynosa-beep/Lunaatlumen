package com.example.ui.screens

import android.net.Uri
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateLeft
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.ai.MediaGenUiState
import com.example.data.model.ClipboardTrayItem
import com.example.data.model.LumenNode
import com.example.domain.BitmapUtils
import com.example.domain.LumenDefaults
import com.example.ui.components.GlassCard
import com.example.ui.theme.GlassTier
import com.example.ui.theme.LumenCoral
import com.example.ui.theme.LumenCyan
import com.example.ui.theme.LumenMint
import java.io.File

private enum class CropAspect(val label: String, val ratio: Float?) {
    FREE("Free", null),
    SQUARE("1:1", 1f),
    FOUR_THREE("4:3", 4f / 3f),
    SIXTEEN_NINE("16:9", 16f / 9f),
    NINE_SIXTEEN("9:16", 9f / 16f),
    FOUR_FIVE("4:5", 4f / 5f)
}

@Composable
fun MediaStudioScreen(
    node: LumenNode?,
    activeContent: Map<String, Any?> = node?.content ?: emptyMap(),
    onCreateSampleImage: () -> Unit,
    onPickImageUri: (Uri, LumenNode?) -> Unit = { _, _ -> },
    onRotate: (LumenNode, Boolean) -> Unit = { _, _ -> },
    onFlipHorizontal: (LumenNode) -> Unit = {},
    onCropNormalized: (LumenNode, Float, Float, Float, Float) -> Unit = { _, _, _, _, _ -> },
    onRevertToOriginal: (LumenNode) -> Unit = {},
    onCopyToTray: (ClipboardTrayItem) -> Unit,
    onExportPng: (LumenNode, String) -> Unit,
    onExportLumen: (LumenNode) -> Unit,
    onShowToast: (String) -> Unit,
    mediaGenState: MediaGenUiState = MediaGenUiState.Idle,
    onGenerateAiImage: (String) -> Unit = {},
    onGenerateAiImageConfigured: ((prompt: String, aspectRatio: String?, editCurrent: Boolean) -> Unit)? = null,
    onGenerateAiVideo: (String) -> Unit = {},
    onExportMp4: (LumenNode) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val dataUrl = activeContent["dataUrl"] as? String ?: ""
    val mediaKind = activeContent["mediaKind"] as? String ?: ""
    val videoPath = activeContent["videoPath"] as? String ?: ""
    val isVideo = mediaKind.equals("video", ignoreCase = true) ||
        node?.name?.endsWith(".mp4", ignoreCase = true) == true

    val imgBitmap by produceState<ImageBitmap?>(initialValue = null, dataUrl) {
        value = if (dataUrl.isBlank()) null else BitmapUtils.decodeImageBitmap(dataUrl)
    }

    var aiPrompt by rememberSaveable { mutableStateOf("") }
    var selectedGenAspect by rememberSaveable { mutableStateOf<String?>(null) }
    var editActiveImage by rememberSaveable { mutableStateOf(false) }
    var cropLeft by remember(node?.id, dataUrl) { mutableFloatStateOf(0.1f) }
    var cropTop by remember(node?.id, dataUrl) { mutableFloatStateOf(0.1f) }
    var cropRight by remember(node?.id, dataUrl) { mutableFloatStateOf(0.9f) }
    var cropBottom by remember(node?.id, dataUrl) { mutableFloatStateOf(0.9f) }
    var aspect by remember { mutableStateOf(CropAspect.FREE) }

    val triggerImageGeneration: () -> Unit = {
        val useEdit = editActiveImage && imgBitmap != null && !isVideo
        val configured = onGenerateAiImageConfigured
        if (configured != null) {
            configured(aiPrompt, selectedGenAspect, useEdit)
        } else {
            onGenerateAiImage(aiPrompt)
        }
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            onPickImageUri(uri, node)
        }
    }

    fun applyAspect(targetAspect: CropAspect) {
        aspect = targetAspect
        val r = targetAspect.ratio ?: return
        val bmp = imgBitmap ?: return
        val imgRatio = bmp.width.toFloat() / bmp.height.toFloat()
        val normRatio = r / imgRatio
        var w = cropRight - cropLeft
        var h = w / normRatio
        if (h > 0.85f) {
            h = 0.85f
            w = h * normRatio
        }
        val cx = (cropLeft + cropRight) / 2f
        val cy = (cropTop + cropBottom) / 2f
        cropLeft = (cx - w / 2f).coerceIn(0f, 1f - w.coerceAtMost(1f))
        cropTop = (cy - h / 2f).coerceIn(0f, 1f - h.coerceAtMost(1f))
        cropRight = (cropLeft + w).coerceAtMost(1f)
        cropBottom = (cropTop + h).coerceAtMost(1f)
    }

    val isGenerating = mediaGenState is MediaGenUiState.Loading

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp)
            .padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // AI Image & Video Studio Prompt Bar
        GlassCard(
            tier = GlassTier.ELEVATED,
            accentColor = LumenCyan,
            cornerBrackets = true,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "SYNTHESIS ENGINE // 3056",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = com.example.ui.theme.TelemetryFontFamily,
                    color = LumenCyan
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = aiPrompt,
                        onValueChange = { aiPrompt = it },
                        placeholder = {
                            Text(
                                "Describe an image or video for me to generate…",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        singleLine = true,
                        enabled = !isGenerating,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("media_ai_prompt_input")
                    )
                    Button(
                        onClick = triggerImageGeneration,
                        enabled = !isGenerating,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("media_ai_image_btn")
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (editActiveImage && imgBitmap != null && !isVideo) "Edit" else "Image")
                    }
                    OutlinedButton(
                        onClick = { onGenerateAiVideo(aiPrompt) },
                        enabled = !isGenerating,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("media_ai_video_btn")
                    ) {
                        Icon(Icons.Rounded.Movie, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Video")
                    }
                }

                // Aspect ratio & image-to-image controls
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val ratios: List<Pair<String, String?>> = listOf(
                        "Auto" to null,
                        "1:1" to "1:1",
                        "16:9" to "16:9",
                        "9:16" to "9:16",
                        "4:3" to "4:3",
                        "3:4" to "3:4"
                    )
                    ratios.forEach { (label, value) ->
                        FilterChip(
                            selected = selectedGenAspect == value,
                            onClick = { selectedGenAspect = value },
                            enabled = !isGenerating,
                            label = { Text(label) },
                            modifier = Modifier.testTag("media_aspect_${label.lowercase().replace(':', '_')}")
                        )
                    }
                    if (imgBitmap != null && !isVideo) {
                        FilterChip(
                            selected = editActiveImage,
                            onClick = { editActiveImage = !editActiveImage },
                            enabled = !isGenerating,
                            label = { Text("Edit Current") },
                            modifier = Modifier.testTag("media_edit_current_toggle")
                        )
                    }
                }

                when (mediaGenState) {
                    is MediaGenUiState.Loading -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.testTag("media_gen_loading")
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = LumenCyan)
                            Text(
                                text = mediaGenState.status,
                                style = MaterialTheme.typography.bodySmall,
                                color = LumenCyan
                            )
                        }
                    }
                    is MediaGenUiState.Success -> {
                        Text(
                            text = mediaGenState.label,
                            style = MaterialTheme.typography.bodySmall,
                            color = LumenMint,
                            modifier = Modifier.testTag("media_gen_success")
                        )
                    }
                    is MediaGenUiState.Error -> {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = LumenCoral.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, LumenCoral.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth().testTag("media_gen_error")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = mediaGenState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedButton(
                                    onClick = triggerImageGeneration,
                                    enabled = !isGenerating && aiPrompt.isNotBlank(),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("media_gen_retry_btn")
                                ) {
                                    Text("Retry")
                                }
                            }
                        }
                    }
                    MediaGenUiState.Idle -> Unit
                }
            }
        }

        // Media Toolbar (photo picker, image transforms / video export)
        GlassCard(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("media_pick_btn")
                    ) {
                        Icon(Icons.Rounded.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Open image")
                    }
                    OutlinedButton(
                        onClick = onCreateSampleImage,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("media_sample_btn")
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Sample")
                    }

                    if (node != null && isVideo) {
                        Button(
                            onClick = { onExportMp4(node) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("media_export_mp4_btn")
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Export .mp4")
                        }
                        OutlinedButton(
                            onClick = { onExportLumen(node) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(".lumen")
                        }
                    } else if (node != null && dataUrl.isNotEmpty()) {
                        IconButton(
                            onClick = { onRotate(node, false) },
                            modifier = Modifier.size(48.dp).testTag("media_rot_left_btn")
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.RotateLeft, contentDescription = "Rotate left")
                        }
                        IconButton(
                            onClick = { onRotate(node, true) },
                            modifier = Modifier.size(48.dp).testTag("media_rot_right_btn")
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.RotateRight, contentDescription = "Rotate right")
                        }
                        IconButton(
                            onClick = { onFlipHorizontal(node) },
                            modifier = Modifier.size(48.dp).testTag("media_flip_h_btn")
                        ) {
                            Icon(Icons.Rounded.Flip, contentDescription = "Flip horizontal")
                        }
                        IconButton(
                            onClick = { onRevertToOriginal(node) },
                            modifier = Modifier.size(48.dp).testTag("media_revert_btn")
                        ) {
                            Icon(Icons.Rounded.Restore, contentDescription = "Revert to original")
                        }
                        IconButton(
                            onClick = {
                                onCopyToTray(ClipboardTrayItem.ImageItem(LumenDefaults.newUid(), "Media", System.currentTimeMillis(), dataUrl))
                                onShowToast("Copied image to Tray")
                            },
                            modifier = Modifier.size(48.dp).testTag("media_tray_btn")
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy to tray")
                        }
                        IconButton(
                            onClick = { onExportPng(node, dataUrl) },
                            modifier = Modifier.size(48.dp).testTag("media_export_png_btn")
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = "Download PNG")
                        }
                    }
                }

                if (!isVideo && imgBitmap != null && node != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CropAspect.entries.forEach { a ->
                            FilterChip(
                                selected = aspect == a,
                                onClick = { applyAspect(a) },
                                label = { Text(a.label) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                        Button(
                            onClick = {
                                onCropNormalized(
                                    node,
                                    cropLeft,
                                    cropTop,
                                    cropRight - cropLeft,
                                    cropBottom - cropTop
                                )
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("media_apply_crop_btn")
                        ) {
                            Icon(Icons.Rounded.Crop, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Crop")
                        }
                        OutlinedButton(
                            onClick = { onExportLumen(node) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(".lumen")
                        }
                    }
                }
            }
        }

        // Main Preview: AI Video Player OR Interactive Crop Canvas
        GlassCard(
            tier = GlassTier.CANVAS,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            if (isVideo) {
                VideoPlaybackSurface(
                    nodeName = node?.name ?: "Luna Video.mp4",
                    videoPath = videoPath,
                    sceneCaptions = activeContent["sceneCaptions"] as? String ?: "",
                    durationSeconds = (activeContent["durationSeconds"] as? Number)?.toInt() ?: 6,
                    posterBitmap = imgBitmap
                )
            } else {
                val bmp = imgBitmap
                if (bmp == null) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("Media Studio Ready", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Enter a prompt above to generate an AI image or MP4 video, or open a photo from your device to edit.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val imgAspect = bmp.width.toFloat() / bmp.height.toFloat()
                        val containerAspect = maxWidth / maxHeight
                        val dispW = if (containerAspect > imgAspect) maxHeight * imgAspect else maxWidth
                        val dispH = if (containerAspect > imgAspect) maxHeight else maxWidth / imgAspect

                        Box(modifier = Modifier.size(dispW, dispH)) {
                            Image(
                                bitmap = bmp,
                                contentDescription = node?.name ?: "Edited image",
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize()
                            )
                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(dataUrl) {
                                        var activeCorner = -1
                                        detectDragGestures(
                                            onDragStart = { start ->
                                                val fx = start.x / size.width
                                                val fy = start.y / size.height
                                                val tol = 0.09f
                                                activeCorner = when {
                                                    kotlin.math.abs(fx - cropLeft) < tol && kotlin.math.abs(fy - cropTop) < tol -> 0
                                                    kotlin.math.abs(fx - cropRight) < tol && kotlin.math.abs(fy - cropTop) < tol -> 1
                                                    kotlin.math.abs(fx - cropLeft) < tol && kotlin.math.abs(fy - cropBottom) < tol -> 2
                                                    kotlin.math.abs(fx - cropRight) < tol && kotlin.math.abs(fy - cropBottom) < tol -> 3
                                                    fx in cropLeft..cropRight && fy in cropTop..cropBottom -> 4
                                                    else -> 4
                                                }
                                            },
                                            onDrag = { change, drag ->
                                                change.consume()
                                                val dx = drag.x / size.width
                                                val dy = drag.y / size.height
                                                when (activeCorner) {
                                                    0 -> {
                                                        cropLeft = (cropLeft + dx).coerceIn(0f, cropRight - 0.1f)
                                                        cropTop = (cropTop + dy).coerceIn(0f, cropBottom - 0.1f)
                                                    }
                                                    1 -> {
                                                        cropRight = (cropRight + dx).coerceIn(cropLeft + 0.1f, 1f)
                                                        cropTop = (cropTop + dy).coerceIn(0f, cropBottom - 0.1f)
                                                    }
                                                    2 -> {
                                                        cropLeft = (cropLeft + dx).coerceIn(0f, cropRight - 0.1f)
                                                        cropBottom = (cropBottom + dy).coerceIn(cropTop + 0.1f, 1f)
                                                    }
                                                    3 -> {
                                                        cropRight = (cropRight + dx).coerceIn(cropLeft + 0.1f, 1f)
                                                        cropBottom = (cropBottom + dy).coerceIn(cropTop + 0.1f, 1f)
                                                    }
                                                    4 -> {
                                                        val w = cropRight - cropLeft
                                                        val h = cropBottom - cropTop
                                                        val nl = (cropLeft + dx).coerceIn(0f, 1f - w)
                                                        val nt = (cropTop + dy).coerceIn(0f, 1f - h)
                                                        cropLeft = nl
                                                        cropTop = nt
                                                        cropRight = nl + w
                                                        cropBottom = nt + h
                                                    }
                                                }
                                            }
                                        )
                                    }
                            ) {
                                val l = cropLeft * size.width
                                val t = cropTop * size.height
                                val r = cropRight * size.width
                                val b = cropBottom * size.height
                                drawRect(Color.Black.copy(alpha = 0.45f), Offset.Zero, Size(size.width, t))
                                drawRect(Color.Black.copy(alpha = 0.45f), Offset(0f, b), Size(size.width, size.height - b))
                                drawRect(Color.Black.copy(alpha = 0.45f), Offset(0f, t), Size(l, b - t))
                                drawRect(Color.Black.copy(alpha = 0.45f), Offset(r, t), Size(size.width - r, b - t))
                                drawRect(Color(0xFF3FB8FF), Offset(l, t), Size(r - l, b - t), style = Stroke(width = 3f))
                                listOf(Offset(l, t), Offset(r, t), Offset(l, b), Offset(r, b)).forEach { pt ->
                                    drawCircle(Color.White, radius = 10f, center = pt)
                                    drawCircle(Color(0xFF3FB8FF), radius = 6f, center = pt)
                                }
                            }
                        }
                    }
                }
            }
        }

        val currentBmp = imgBitmap
        Text(
            text = when {
                isVideo -> "${node?.name ?: "Luna Video.mp4"} · AI-synthesized storyboard & keyframe MP4 (~${activeContent["durationSeconds"] ?: 6}s)"
                currentBmp != null -> {
                    val cw = ((cropRight - cropLeft) * currentBmp.width).toInt()
                    val ch = ((cropBottom - cropTop) * currentBmp.height).toInt()
                    "${currentBmp.width} × ${currentBmp.height} px · Crop: $cw × $ch px"
                }
                else -> "Media Studio · AI images & MP4 synthesis + local photo crop"
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
}

@Composable
private fun VideoPlaybackSurface(
    nodeName: String,
    videoPath: String,
    sceneCaptions: String,
    durationSeconds: Int,
    posterBitmap: ImageBitmap?
) {
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    val fileExists = remember(videoPath) {
        videoPath.isNotBlank() && runCatching { File(videoPath).let { it.exists() && it.length() > 0L } }.getOrDefault(false)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp)
            .testTag("media_video_player_card"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = nodeName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "AI-synthesized storyboard MP4 (${durationSeconds}s H.264)",
                    style = MaterialTheme.typography.labelSmall,
                    color = LumenCyan
                )
            }
            if (fileExists) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    IconButton(
                        onClick = {
                            val vv = videoViewRef ?: return@IconButton
                            if (vv.isPlaying) {
                                vv.pause()
                                isPlaying = false
                            } else {
                                vv.start()
                                isPlaying = true
                            }
                        },
                        modifier = Modifier.size(48.dp).testTag("media_video_play_btn")
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (isPlaying) "Pause video" else "Play video"
                        )
                    }
                    IconButton(
                        onClick = {
                            val vv = videoViewRef ?: return@IconButton
                            vv.seekTo(0)
                            vv.start()
                            isPlaying = true
                        },
                        modifier = Modifier.size(48.dp).testTag("media_video_replay_btn")
                    ) {
                        Icon(Icons.Rounded.Replay, contentDescription = "Replay video")
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.Black.copy(alpha = 0.72f)),
            contentAlignment = Alignment.Center
        ) {
            if (fileExists) {
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            setVideoPath(videoPath)
                            setOnPreparedListener { mp ->
                                mp.isLooping = true
                                start()
                                isPlaying = true
                            }
                            setOnCompletionListener {
                                isPlaying = false
                            }
                            videoViewRef = this
                        }
                    },
                    update = { view ->
                        videoViewRef = view
                    },
                    modifier = Modifier.fillMaxSize()
                )
            } else if (posterBitmap != null) {
                Image(
                    bitmap = posterBitmap,
                    contentDescription = "$nodeName poster frame",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = "MP4 video file is stored locally when rendered on device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.8f),
                    modifier = Modifier.padding(16.dp)
                )
            }
        }

        if (sceneCaptions.isNotBlank()) {
            Text(
                text = "Scenes: $sceneCaptions",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
