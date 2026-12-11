package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileCopy
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.DeckContent
import com.example.data.model.LumenNode
import com.example.data.model.SlideElement
import com.example.data.model.SlideItem
import com.example.domain.BitmapUtils
import com.example.domain.LumenDefaults
import com.example.domain.LumenPackage
import com.example.ui.components.GlassCard
import com.example.ui.components.LumenGlassDialog
import com.example.ui.components.LumenGlassDropdownMenu
import com.example.ui.theme.GlassTier
import com.example.ui.theme.LocalLumenColors
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val SLIDE_THEMES = listOf("aurora", "glass", "sunset", "mint", "mono")

private fun slideThemeBrush(theme: String): Brush = when (theme) {
    "sunset" -> Brush.linearGradient(listOf(Color(0xFF3E163B), Color(0xFF9A2B5B), Color(0xFFF07843)))
    "mint" -> Brush.linearGradient(listOf(Color(0xFF0A2E38), Color(0xFF0E6868), Color(0xFF19B58C)))
    "mono" -> Brush.linearGradient(listOf(Color(0xFF11131A), Color(0xFF262A36)))
    "glass" -> Brush.linearGradient(listOf(Color(0xFF18224A), Color(0xFF273B7A)))
    else -> Brush.linearGradient(listOf(Color(0xFF1D1B4B), Color(0xFF421C88), Color(0xFF0D7A9D)))
}

@Composable
fun SlidesScreen(
    node: LumenNode?,
    activeContent: Map<String, Any?> = node?.content ?: emptyMap(),
    slideIdx: Int,
    selectedElId: String?,
    presentMode: Boolean,
    onCreateDeck: () -> Unit,
    onRenameNode: (LumenNode, String) -> Unit,
    onSelectSlide: (Int, Int) -> Unit,
    onSelectElement: (String?) -> Unit,
    onUpdateDeck: (LumenNode, (DeckContent) -> DeckContent) -> Unit,
    onSetPresentMode: (Boolean) -> Unit,
    onExportLumen: (LumenNode) -> Unit,
    onOpenHistory: (LumenNode) -> Unit,
    onShowToast: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (node == null) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Button(onClick = onCreateDeck, modifier = Modifier.testTag("slides_create_empty")) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("New Deck")
            }
        }
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val deck = remember(activeContent) { LumenDefaults.mapToDeck(activeContent) }
    val safeIdx = slideIdx.coerceIn(0, maxOf(0, deck.slides.lastIndex))
    val currentSlide = deck.slides.getOrNull(safeIdx)
    val selectedEl = currentSlide?.els?.firstOrNull { it.id == selectedElId }

    var titleText by remember(node.id, node.name) { mutableStateOf(node.name) }
    var themeMenuOpen by remember { mutableStateOf(false) }
    var moreMenuOpen by remember { mutableStateOf(false) }
    var editingEl by remember { mutableStateOf<SlideElement?>(null) }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val dataUrl = BitmapUtils.uriToDataUrl(context, uri, maxDim = 760)
                if (dataUrl != null) {
                    val newEl = SlideElement(
                        id = LumenDefaults.newUid(),
                        type = "img",
                        x = 24f, y = 20f, w = 52f, h = 58f,
                        src = dataUrl
                    )
                    onUpdateDeck(node) { d ->
                        val list = d.slides.toMutableList()
                        val cur = list[safeIdx]
                        list[safeIdx] = cur.copy(els = cur.els + newEl)
                        d.copy(slides = list)
                    }
                    onSelectElement(newEl.id)
                    onShowToast("Image added to slide")
                } else {
                    onShowToast("Could not decode image")
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp)
            .padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Header & Actions
        GlassCard(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = titleText,
                        onValueChange = { titleText = it },
                        singleLine = true,
                        label = { Text("Deck title") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("slides_title_input")
                    )
                    if (titleText.trim() != node.name && titleText.trim().isNotEmpty()) {
                        Button(onClick = { onRenameNode(node, titleText) }) { Text("Save") }
                    }
                    Button(
                        onClick = { onSetPresentMode(true) },
                        modifier = Modifier.testTag("slides_present_btn")
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Present")
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        OutlinedButton(
                            onClick = { themeMenuOpen = true },
                            modifier = Modifier.testTag("slides_theme_btn")
                        ) {
                            Text("Theme: ${deck.theme}")
                        }
                        LumenGlassDropdownMenu(expanded = themeMenuOpen, onDismissRequest = { themeMenuOpen = false }) {
                            SLIDE_THEMES.forEach { t ->
                                DropdownMenuItem(
                                    text = { Text(t.replaceFirstChar { it.uppercase() }) },
                                    onClick = {
                                        themeMenuOpen = false
                                        onUpdateDeck(node) { it.copy(theme = t) }
                                    }
                                )
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            val newEl = SlideElement(
                                id = LumenDefaults.newUid(),
                                type = "text",
                                x = 12f, y = 26f, w = 76f, h = 24f,
                                size = 32,
                                html = "New text block"
                            )
                            onUpdateDeck(node) { d ->
                                val list = d.slides.toMutableList()
                                val cur = list[safeIdx]
                                list[safeIdx] = cur.copy(els = cur.els + newEl)
                                d.copy(slides = list)
                            }
                            onSelectElement(newEl.id)
                        },
                        modifier = Modifier.testTag("slides_add_text_btn")
                    ) {
                        Icon(Icons.Rounded.TextFields, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Text")
                    }

                    OutlinedButton(
                        onClick = {
                            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        modifier = Modifier.testTag("slides_add_img_btn")
                    ) {
                        Icon(Icons.Rounded.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Image")
                    }

                    if (selectedEl != null) {
                        if (selectedEl.type == "text") {
                            IconButton(onClick = { editingEl = selectedEl }, modifier = Modifier.testTag("slides_edit_el_btn")) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Edit text")
                            }
                            TextButton(onClick = {
                                onUpdateDeck(node) { d ->
                                    val list = d.slides.toMutableList()
                                    val cur = list[safeIdx]
                                    list[safeIdx] = cur.copy(els = cur.els.map {
                                        if (it.id == selectedEl.id) it.copy(size = (it.size + 4).coerceAtMost(72)) else it
                                    })
                                    d.copy(slides = list)
                                }
                            }) { Text("A+") }
                            TextButton(onClick = {
                                onUpdateDeck(node) { d ->
                                    val list = d.slides.toMutableList()
                                    val cur = list[safeIdx]
                                    list[safeIdx] = cur.copy(els = cur.els.map {
                                        if (it.id == selectedEl.id) it.copy(size = (it.size - 4).coerceAtLeast(14)) else it
                                    })
                                    d.copy(slides = list)
                                }
                            }) { Text("A-") }
                        }
                        IconButton(onClick = {
                            onUpdateDeck(node) { d ->
                                val list = d.slides.toMutableList()
                                val cur = list[safeIdx]
                                list[safeIdx] = cur.copy(els = cur.els.filterNot { it.id == selectedEl.id })
                                d.copy(slides = list)
                            }
                            onSelectElement(null)
                        }, modifier = Modifier.testTag("slides_del_el_btn")) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Delete element")
                        }
                    }

                    Box {
                        IconButton(
                            onClick = { moreMenuOpen = true },
                            modifier = Modifier.testTag("slides_more_btn")
                        ) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = "More presentation actions")
                        }
                        LumenGlassDropdownMenu(expanded = moreMenuOpen, onDismissRequest = { moreMenuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Version History") },
                                leadingIcon = { Icon(Icons.Rounded.History, contentDescription = null) },
                                onClick = {
                                    moreMenuOpen = false
                                    onOpenHistory(node)
                                },
                                modifier = Modifier.testTag("slides_history_btn")
                            )
                            DropdownMenuItem(
                                text = { Text("Export .lumen") },
                                leadingIcon = { Icon(Icons.Rounded.Download, contentDescription = null) },
                                onClick = {
                                    moreMenuOpen = false
                                    onExportLumen(node)
                                },
                                modifier = Modifier.testTag("slides_export_lumen_btn")
                            )
                        }
                    }
                }
            }
        }

        // Slide Canvas 16:9 Stage framed inside translucent specular glass
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            if (currentSlide != null) {
                GlassCard(
                    tier = GlassTier.CANVAS,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SlideStageCanvas(
                        slide = currentSlide,
                        theme = deck.theme,
                        selectedElId = selectedElId,
                        interactive = true,
                        onSelectElement = onSelectElement,
                        onDoubleTapEdit = { editingEl = it },
                        onMoveElement = { elId, nx, ny ->
                            onUpdateDeck(node) { d ->
                                val list = d.slides.toMutableList()
                                val cur = list[safeIdx]
                                list[safeIdx] = cur.copy(els = cur.els.map {
                                    if (it.id == elId) it.copy(x = nx, y = ny) else it
                                })
                                d.copy(slides = list)
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(6.dp)
                            .aspectRatio(16f / 9f)
                    )
                }
            }
        }

        // Slide Thumbnails & Controls
        val ext = LocalLumenColors.current
        GlassCard(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    itemsIndexed(deck.slides, key = { _, s -> s.id }) { idx, s ->
                        val active = idx == safeIdx
                        Surface(
                            onClick = { onSelectSlide(idx, deck.slides.size) },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                width = if (active) 2.dp else 1.dp,
                                brush = if (active) ext.rimFor(GlassTier.ELEVATED, MaterialTheme.colorScheme.secondary) else ext.glassRimBrush
                            ),
                            modifier = Modifier
                                .width(106.dp)
                                .height(62.dp)
                                .testTag("slide_thumb_$idx")
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(slideThemeBrush(deck.theme))
                                    .padding(6.dp)
                            ) {
                                Text(
                                    text = "${idx + 1}. ${LumenPackage.htmlStripToPlain(s.els.firstOrNull { it.type == "text" }?.html ?: "Slide")}",
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    item {
                        IconButton(
                            onClick = {
                                val added = SlideItem(
                                    id = LumenDefaults.newUid(),
                                    els = listOf(
                                        SlideElement(
                                            id = LumenDefaults.newUid(),
                                            type = "text",
                                            x = 8f, y = 14f, w = 84f, h = 18f, size = 44,
                                            html = "<b>Slide title</b>"
                                        ),
                                        SlideElement(
                                            id = LumenDefaults.newUid(),
                                            type = "text",
                                            x = 8f, y = 38f, w = 84f, h = 44f, size = 24,
                                            html = "Key points"
                                        )
                                    )
                                )
                                onUpdateDeck(node) { it.copy(slides = it.slides + added) }
                                onSelectSlide(deck.slides.size, deck.slides.size + 1)
                            },
                            modifier = Modifier.testTag("slide_add_btn")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Add slide")
                        }
                    }
                    item {
                        IconButton(
                            onClick = {
                                val src = deck.slides[safeIdx]
                                val dup = src.copy(
                                    id = LumenDefaults.newUid(),
                                    els = src.els.map { it.copy(id = LumenDefaults.newUid()) }
                                )
                                onUpdateDeck(node) { d ->
                                    val mutable = d.slides.toMutableList()
                                    mutable.add(safeIdx + 1, dup)
                                    d.copy(slides = mutable)
                                }
                                onSelectSlide(safeIdx + 1, deck.slides.size + 1)
                            },
                            modifier = Modifier.testTag("slide_dup_btn")
                        ) {
                            Icon(Icons.Rounded.FileCopy, contentDescription = "Duplicate slide")
                        }
                    }
                    if (deck.slides.size > 1) {
                        item {
                            IconButton(
                                onClick = {
                                    onUpdateDeck(node) { d ->
                                        val mutable = d.slides.toMutableList()
                                        mutable.removeAt(safeIdx)
                                        d.copy(slides = mutable)
                                    }
                                    onSelectSlide((safeIdx - 1).coerceAtLeast(0), deck.slides.size - 1)
                                },
                                modifier = Modifier.testTag("slide_delete_btn")
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete slide")
                            }
                        }
                    }
                }
            }
        }
    }

    editingEl?.let { el ->
        var textVal by remember(el.id) { mutableStateOf(LumenPackage.htmlStripToPlain(el.html)) }
        LumenGlassDialog(
            onDismissRequest = { editingEl = null },
            title = { Text("Edit slide text") },
            confirmButton = {
                Button(onClick = {
                    val cleanHtml = textVal.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br>")
                    onUpdateDeck(node) { d ->
                        val list = d.slides.toMutableList()
                        val cur = list[safeIdx]
                        list[safeIdx] = cur.copy(els = cur.els.map {
                            if (it.id == el.id) it.copy(html = cleanHtml) else it
                        })
                        d.copy(slides = list)
                    }
                    editingEl = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editingEl = null }) { Text("Cancel") }
            }
        ) {
            OutlinedTextField(
                value = textVal,
                onValueChange = { textVal = it },
                minLines = 3,
                maxLines = 8,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("slide_el_edit_input")
            )
        }
    }

    if (presentMode && currentSlide != null) {
        Dialog(
            onDismissRequest = { onSetPresentMode(false) },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            BackHandler { onSetPresentMode(false) }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                SlideStageCanvas(
                    slide = currentSlide,
                    theme = deck.theme,
                    selectedElId = null,
                    interactive = false,
                    onSelectElement = {},
                    onDoubleTapEdit = {},
                    onMoveElement = { _, _, _ -> },
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clickable {
                            if (safeIdx < deck.slides.lastIndex) onSelectSlide(safeIdx + 1, deck.slides.size)
                            else onSetPresentMode(false)
                        }
                )
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(24.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { onSelectSlide((safeIdx - 1).coerceAtLeast(0), deck.slides.size) },
                        enabled = safeIdx > 0
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Previous slide", tint = Color.White)
                    }
                    Text("${safeIdx + 1} / ${deck.slides.size}", color = Color.White)
                    IconButton(
                        onClick = { onSelectSlide((safeIdx + 1).coerceAtMost(deck.slides.lastIndex), deck.slides.size) },
                        enabled = safeIdx < deck.slides.lastIndex
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Next slide", tint = Color.White)
                    }
                    IconButton(
                        onClick = { onSetPresentMode(false) },
                        modifier = Modifier.testTag("slides_exit_present_btn")
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Exit presentation", tint = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun SlideStageCanvas(
    slide: SlideItem,
    theme: String,
    selectedElId: String?,
    interactive: Boolean,
    onSelectElement: (String?) -> Unit,
    onDoubleTapEdit: (SlideElement) -> Unit,
    onMoveElement: (String, Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    BoxWithConstraints(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(slideThemeBrush(theme))
            .clickable(enabled = interactive) { onSelectElement(null) }
    ) {
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        val scale = (maxWidth.value / 720f).coerceAtLeast(0.45f)

        slide.els.forEach { el ->
            val leftPx = (el.x / 100f * wPx).roundToInt()
            val topPx = (el.y / 100f * hPx).roundToInt()
            val wDp = maxWidth * (el.w / 100f)
            val hDp = maxHeight * (el.h / 100f)
            val isSelected = interactive && el.id == selectedElId

            Box(
                modifier = Modifier
                    .offset { IntOffset(leftPx, topPx) }
                    .width(wDp)
                    .height(hDp)
                    .then(
                        if (isSelected) Modifier.border(2.dp, Color(0xFF3FB8FF), RoundedCornerShape(8.dp))
                        else Modifier
                    )
                    .then(
                        if (interactive) {
                            Modifier
                                .clickable {
                                    if (isSelected && el.type == "text") onDoubleTapEdit(el)
                                    else onSelectElement(el.id)
                                }
                                .pointerInput(el.id, slide.id) {
                                    var curX = el.x
                                    var curY = el.y
                                    detectDragGestures(
                                        onDragStart = { onSelectElement(el.id) },
                                        onDrag = { change, drag ->
                                            change.consume()
                                            curX = (curX + drag.x / wPx * 100f).coerceIn(0f, 100f - el.w)
                                            curY = (curY + drag.y / hPx * 100f).coerceIn(0f, 100f - el.h)
                                        },
                                        onDragEnd = {
                                            onMoveElement(el.id, curX, curY)
                                        }
                                    )
                                }
                        } else Modifier
                    )
                    .padding(4.dp)
            ) {
                if (el.type == "img") {
                    val bmp by produceState<ImageBitmap?>(initialValue = null, el.src) {
                        value = if (el.src.isBlank()) null else BitmapUtils.decodeImageBitmap(el.src)
                    }
                    if (bmp != null) {
                        Image(
                            bitmap = bmp!!,
                            contentDescription = "Slide image",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                } else {
                    val plain = LumenPackage.htmlStripToPlain(el.html)
                    val isBold = el.html.contains("<b>", ignoreCase = true)
                    Text(
                        text = plain,
                        color = Color.White,
                        fontSize = (el.size * scale).coerceIn(11f, 38f).sp,
                        lineHeight = (el.size * scale * 1.25f).coerceIn(14f, 46f).sp,
                        fontWeight = if (isBold) FontWeight.Bold else FontWeight.Normal,
                        textAlign = when (el.align) {
                            "center" -> TextAlign.Center
                            "right" -> TextAlign.End
                            else -> TextAlign.Start
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}
