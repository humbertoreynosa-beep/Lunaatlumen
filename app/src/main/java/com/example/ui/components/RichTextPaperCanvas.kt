package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.BitmapUtils
import com.example.domain.DocBlock
import com.example.domain.DocumentSegment
import com.example.domain.EditorSearchMatch
import com.example.domain.InlineMark
import com.example.domain.RichEditorSnapshot
import com.example.domain.TextAlignMode
import com.example.domain.TextBlockStyle
import com.example.ui.theme.GlassTier
import com.example.ui.theme.LocalLumenColors
import com.example.ui.theme.MonoFontFamily

@Composable
fun RichTextPaperCanvas(
    snapshot: RichEditorSnapshot,
    searchMatches: List<EditorSearchMatch>,
    activeSearchMatchIndex: Int,
    onSectionValueChange: (firstBlockIndex: Int, newText: String, selection: TextRange) -> Unit,
    onSectionFocus: (firstBlockIndex: Int) -> Unit,
    onToggleChecklist: (blockIndex: Int) -> Unit,
    onUpdateTableCell: (blockIndex: Int, row: Int, col: Int, value: String) -> Unit,
    onMutateTable: (blockIndex: Int, (DocBlock.TableBlock) -> DocBlock.TableBlock) -> Unit,
    onUpdateImageCaption: (blockIndex: Int, caption: String) -> Unit,
    onCopyImageToTray: (String) -> Unit,
    onRemoveBlock: (blockIndex: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val scrollState = rememberScrollState()
    val focusRequesters = remember { mutableMapOf<Int, FocusRequester>() }

    LaunchedEffect(snapshot.selection.sectionFirstBlockIndex) {
        focusRequesters[snapshot.selection.sectionFirstBlockIndex]?.let { req ->
            try {
                req.requestFocus()
            } catch (_: IllegalStateException) {
            }
        }
    }

    Column(
        modifier = modifier
            .widthIn(max = 760.dp)
            .fillMaxWidth()
            .verticalScroll(scrollState)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val isEmptySingleDoc = snapshot.segments.size == 1 &&
            (snapshot.segments.firstOrNull() as? DocumentSegment.TextSection)?.text.isNullOrEmpty() &&
            ((snapshot.segments.firstOrNull() as? DocumentSegment.TextSection)?.blocks?.firstOrNull()?.style == TextBlockStyle.PARAGRAPH)

        snapshot.segments.forEachIndexed { segIdx, segment ->
            when (segment) {
                is DocumentSegment.TextSection -> {
                    val requester = focusRequesters.getOrPut(segment.firstBlockIndex) { FocusRequester() }
                    val isActiveSection = snapshot.selection.sectionFirstBlockIndex == segment.firstBlockIndex
                    val sectionSelection = if (isActiveSection) {
                        TextRange(
                            snapshot.selection.start.coerceIn(0, segment.text.length),
                            snapshot.selection.end.coerceIn(0, segment.text.length)
                        )
                    } else {
                        TextRange(0)
                    }

                    RichTextSectionField(
                        section = segment,
                        selection = sectionSelection,
                        isFocusedSection = isActiveSection,
                        showPlaceholder = isEmptySingleDoc && segIdx == 0,
                        searchMatches = searchMatches,
                        activeSearchMatch = searchMatches.getOrNull(activeSearchMatchIndex),
                        focusRequester = requester,
                        onFocus = { onSectionFocus(segment.firstBlockIndex) },
                        onValueChange = { text, range ->
                            onSectionValueChange(segment.firstBlockIndex, text, range)
                        },
                        onToggleChecklist = onToggleChecklist,
                        modifier = Modifier.testTag(
                            if (segIdx == 0) "doc_plain_editor" else "doc_text_section_${segment.firstBlockIndex}"
                        )
                    )
                }

                is DocumentSegment.DividerSegment -> {
                    DividerBlockCard(
                        onDelete = { onRemoveBlock(segment.blockIndex) },
                        modifier = Modifier.testTag("doc_divider_${segment.blockIndex}")
                    )
                }

                is DocumentSegment.ImageSegment -> {
                    ImageBlockCard(
                        block = segment.block,
                        onCaptionChange = { onUpdateImageCaption(segment.blockIndex, it) },
                        onCopyToTray = { onCopyImageToTray(segment.block.src) },
                        onDelete = { onRemoveBlock(segment.blockIndex) },
                        modifier = Modifier.testTag("doc_image_${segment.blockIndex}")
                    )
                }

                is DocumentSegment.TableSegment -> {
                    TableBlockCard(
                        block = segment.block,
                        onCellChange = { r, c, v -> onUpdateTableCell(segment.blockIndex, r, c, v) },
                        onMutate = { transform -> onMutateTable(segment.blockIndex, transform) },
                        onDelete = { onRemoveBlock(segment.blockIndex) },
                        modifier = Modifier.testTag("doc_table_${segment.blockIndex}")
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun RichTextSectionField(
    section: DocumentSegment.TextSection,
    selection: TextRange,
    isFocusedSection: Boolean,
    showPlaceholder: Boolean,
    searchMatches: List<EditorSearchMatch>,
    activeSearchMatch: EditorSearchMatch?,
    focusRequester: FocusRequester,
    onFocus: () -> Unit,
    onValueChange: (String, TextRange) -> Unit,
    onToggleChecklist: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()

    val ext = LocalLumenColors.current
    val onSurface = colorScheme.onSurface
    val mutedColor = colorScheme.onSurfaceVariant
    val primaryColor = colorScheme.primary
    val linkColor = colorScheme.secondary
    val codeBg = colorScheme.surfaceVariant.copy(alpha = if (ext.isDark) 0.42f else 0.48f)
    val quoteBg = colorScheme.surfaceVariant.copy(alpha = if (ext.isDark) 0.24f else 0.30f)
    val highlightBg = Color(0xFFFDE047).copy(alpha = 0.42f)
    val searchBg = Color(0xFFFACC15).copy(alpha = 0.42f)
    val activeSearchBg = colorScheme.tertiary
    val activeSearchFg = colorScheme.onTertiary

    val annotated = remember(
        section,
        searchMatches,
        activeSearchMatch,
        onSurface,
        mutedColor,
        linkColor,
        codeBg,
        highlightBg,
        searchBg,
        activeSearchBg,
        activeSearchFg
    ) {
        buildSectionAnnotatedString(
            section = section,
            searchMatches = searchMatches,
            activeSearchMatch = activeSearchMatch,
            onSurface = onSurface,
            mutedColor = mutedColor,
            linkColor = linkColor,
            codeBg = codeBg,
            highlightBg = highlightBg,
            searchBg = searchBg,
            activeSearchBg = activeSearchBg,
            activeSearchFg = activeSearchFg
        )
    }

    var compositionRange by remember(section.key) { mutableStateOf<TextRange?>(null) }
    val validComp = compositionRange?.takeIf {
        isFocusedSection && it.min >= 0 && it.max <= annotated.text.length
    }
    val tfv = TextFieldValue(
        annotatedString = annotated,
        selection = TextRange(
            selection.start.coerceIn(0, annotated.text.length),
            selection.end.coerceIn(0, annotated.text.length)
        ),
        composition = validComp
    )

    var layoutResult by remember(section.key) { mutableStateOf<TextLayoutResult?>(null) }
    val gutterHitWidthPx = with(density) { 28.dp.toPx() }
    val numberTextStyle = MaterialTheme.typography.bodyMedium.copy(
        color = mutedColor,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum"
    )

    BasicTextField(
        value = tfv,
        onValueChange = { next ->
            compositionRange = next.composition
            onValueChange(next.text, next.selection)
        },
        textStyle = MaterialTheme.typography.bodyLarge.copy(
            color = onSurface,
            lineHeight = 25.sp
        ),
        cursorBrush = SolidColor(primaryColor),
        onTextLayout = { layoutResult = it },
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .onFocusChanged { if (it.isFocused) onFocus() }
            .pointerInput(section.key, section.blocks, section.blockRanges, gutterHitWidthPx) {
                detectTapGestures { tapOffset ->
                    val lr = layoutResult ?: return@detectTapGestures
                    if (tapOffset.x <= gutterHitWidthPx) {
                        val tappedBlockLocal = findChecklistBlockAtY(
                            lr = lr,
                            section = section,
                            tapY = tapOffset.y
                        )
                        if (tappedBlockLocal >= 0) {
                            onToggleChecklist(section.firstBlockIndex + tappedBlockLocal)
                        }
                    }
                }
            },
        decorationBox = { innerTextField ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        val lr = layoutResult ?: return@drawBehind
                        drawSectionDecorations(
                            lr = lr,
                            section = section,
                            textMeasurer = textMeasurer,
                            numberStyle = numberTextStyle,
                            accentColor = primaryColor,
                            bulletColor = onSurface.copy(alpha = 0.78f),
                            checkboxBorderColor = mutedColor,
                            quoteBgColor = quoteBg,
                            codeBlockBgColor = codeBg,
                            checkmarkColor = colorScheme.onPrimary
                        )
                    }
            ) {
                if (showPlaceholder) {
                    Text(
                        text = "Start writing… select text to format or use # headings, lists, checklists, tables, and images",
                        style = MaterialTheme.typography.bodyLarge,
                        color = mutedColor.copy(alpha = 0.72f)
                    )
                }
                innerTextField()
            }
        }
    )
}

private fun findChecklistBlockAtY(
    lr: TextLayoutResult,
    section: DocumentSegment.TextSection,
    tapY: Float
): Int {
    val maxOffset = lr.layoutInput.text.length
    for (localIdx in section.blocks.indices) {
        val block = section.blocks[localIdx]
        if (!block.style.isChecklist) continue
        val offset = section.blockRanges[localIdx].first.coerceIn(0, maxOffset)
        val line = lr.getLineForOffset(offset)
        val top = lr.getLineTop(line)
        val bottom = lr.getLineBottom(line)
        if (tapY in top..bottom) return localIdx
    }
    return -1
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSectionDecorations(
    lr: TextLayoutResult,
    section: DocumentSegment.TextSection,
    textMeasurer: TextMeasurer,
    numberStyle: TextStyle,
    accentColor: Color,
    bulletColor: Color,
    checkboxBorderColor: Color,
    quoteBgColor: Color,
    codeBlockBgColor: Color,
    checkmarkColor: Color
) {
    val maxOffset = lr.layoutInput.text.length
    var idx = 0
    while (idx < section.blocks.size) {
        val block = section.blocks[idx]
        val range = section.blockRanges[idx]
        val startOffset = range.first.coerceIn(0, maxOffset)
        val endOffset = (range.last + 1).coerceIn(startOffset, maxOffset)
        val firstLine = lr.getLineForOffset(startOffset)
        val lastLine = lr.getLineForOffset(endOffset)
        val top = lr.getLineTop(firstLine)
        val bottom = lr.getLineBottom(lastLine)
        val firstBottom = lr.getLineBottom(firstLine)
        val firstMidY = (top + firstBottom) / 2f

        when (block.style) {
            TextBlockStyle.BULLET_LIST -> {
                drawCircle(
                    color = bulletColor,
                    radius = 3.dp.toPx(),
                    center = Offset(12.dp.toPx(), firstMidY)
                )
                idx++
            }
            TextBlockStyle.NUMBERED_LIST -> {
                val num = section.listNumbers.getOrElse(idx) { 1 }
                val label = "$num."
                val measured = textMeasurer.measure(label, style = numberStyle)
                val x = (22.dp.toPx() - measured.size.width).coerceAtLeast(0f)
                val y = (firstMidY - measured.size.height / 2f).coerceAtLeast(top)
                drawText(measured, topLeft = Offset(x, y))
                idx++
            }
            TextBlockStyle.CHECKLIST_TODO, TextBlockStyle.CHECKLIST_DONE -> {
                val boxSize = 15.dp.toPx()
                val left = 4.dp.toPx()
                val boxTop = firstMidY - boxSize / 2f
                val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                if (block.style == TextBlockStyle.CHECKLIST_DONE) {
                    drawRoundRect(
                        color = accentColor,
                        topLeft = Offset(left, boxTop),
                        size = Size(boxSize, boxSize),
                        cornerRadius = corner
                    )
                    val path = Path().apply {
                        moveTo(left + boxSize * 0.22f, boxTop + boxSize * 0.52f)
                        lineTo(left + boxSize * 0.43f, boxTop + boxSize * 0.74f)
                        lineTo(left + boxSize * 0.80f, boxTop + boxSize * 0.28f)
                    }
                    drawPath(
                        path = path,
                        color = checkmarkColor,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                } else {
                    drawRoundRect(
                        color = checkboxBorderColor,
                        topLeft = Offset(left, boxTop),
                        size = Size(boxSize, boxSize),
                        cornerRadius = corner,
                        style = Stroke(width = 1.6.dp.toPx())
                    )
                }
                idx++
            }
            TextBlockStyle.BLOCKQUOTE -> {
                drawRoundRect(
                    color = quoteBgColor,
                    topLeft = Offset(0f, top + 1.dp.toPx()),
                    size = Size(size.width, (bottom - top - 2.dp.toPx()).coerceAtLeast(4f)),
                    cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx())
                )
                drawRoundRect(
                    color = accentColor,
                    topLeft = Offset(2.dp.toPx(), top + 3.dp.toPx()),
                    size = Size(3.5.dp.toPx(), (bottom - top - 6.dp.toPx()).coerceAtLeast(4f)),
                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                )
                idx++
            }
            TextBlockStyle.CODE_BLOCK -> {
                var runEndIdx = idx
                while (runEndIdx + 1 < section.blocks.size &&
                    section.blocks[runEndIdx + 1].style == TextBlockStyle.CODE_BLOCK
                ) {
                    runEndIdx++
                }
                val endRange = section.blockRanges[runEndIdx]
                val blockEndOff = (endRange.last + 1).coerceIn(startOffset, maxOffset)
                val blockBottom = lr.getLineBottom(lr.getLineForOffset(blockEndOff))
                drawRoundRect(
                    color = codeBlockBgColor,
                    topLeft = Offset(0f, top),
                    size = Size(size.width, (blockBottom - top).coerceAtLeast(8f)),
                    cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx())
                )
                idx = runEndIdx + 1
            }
            else -> idx++
        }
    }
}

private fun buildSectionAnnotatedString(
    section: DocumentSegment.TextSection,
    searchMatches: List<EditorSearchMatch>,
    activeSearchMatch: EditorSearchMatch?,
    onSurface: Color,
    mutedColor: Color,
    linkColor: Color,
    codeBg: Color,
    highlightBg: Color,
    searchBg: Color,
    activeSearchBg: Color,
    activeSearchFg: Color
): AnnotatedString = buildAnnotatedString {
    append(section.text)
    val matchesByBlock = searchMatches.groupBy { it.blockIndex }

    section.blocks.forEachIndexed { localIdx, block ->
        val range = section.blockRanges[localIdx]
        val globalBlockIndex = section.firstBlockIndex + localIdx
        val paraStart = range.first
        // Include up to newline boundary (or text end) for ParagraphStyle coverage
        val paraEnd = (range.last + 1).let { end ->
            if (end < section.text.length && section.text[end] == '\n') end + 1 else end
        }.coerceAtLeast(paraStart)

        val align = when (block.align) {
            TextAlignMode.START -> TextAlign.Start
            TextAlignMode.CENTER -> TextAlign.Center
            TextAlignMode.END -> TextAlign.End
        }
        val indent = when {
            block.style.isListLike -> TextIndent(firstLine = 28.sp, restLine = 28.sp)
            block.style == TextBlockStyle.BLOCKQUOTE -> TextIndent(firstLine = 16.sp, restLine = 16.sp)
            block.style == TextBlockStyle.CODE_BLOCK -> TextIndent(firstLine = 10.sp, restLine = 10.sp)
            else -> TextIndent.None
        }
        val lineHeight = when (block.style) {
            TextBlockStyle.HEADING_1 -> 32.sp
            TextBlockStyle.HEADING_2 -> 27.sp
            TextBlockStyle.HEADING_3 -> 23.sp
            TextBlockStyle.CODE_BLOCK -> 21.sp
            else -> 25.sp
        }
        if (paraEnd > paraStart) {
            addStyle(ParagraphStyle(textAlign = align, textIndent = indent, lineHeight = lineHeight), paraStart, paraEnd)
        } else if (section.text.isEmpty()) {
            addStyle(ParagraphStyle(textAlign = align, textIndent = indent, lineHeight = lineHeight), 0, 0)
        }

        val spanStart = range.first
        val spanEnd = (range.last + 1).coerceAtLeast(spanStart)
        if (spanEnd > spanStart) {
            when (block.style) {
                TextBlockStyle.HEADING_1 -> addStyle(
                    SpanStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, color = onSurface),
                    spanStart, spanEnd
                )
                TextBlockStyle.HEADING_2 -> addStyle(
                    SpanStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = onSurface),
                    spanStart, spanEnd
                )
                TextBlockStyle.HEADING_3 -> addStyle(
                    SpanStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = onSurface),
                    spanStart, spanEnd
                )
                TextBlockStyle.BLOCKQUOTE -> addStyle(
                    SpanStyle(color = mutedColor, fontStyle = FontStyle.Italic),
                    spanStart, spanEnd
                )
                TextBlockStyle.CODE_BLOCK -> addStyle(
                    SpanStyle(fontFamily = MonoFontFamily, fontSize = 13.5.sp, color = onSurface),
                    spanStart, spanEnd
                )
                TextBlockStyle.CHECKLIST_DONE -> addStyle(
                    SpanStyle(color = mutedColor, textDecoration = TextDecoration.LineThrough),
                    spanStart, spanEnd
                )
                else -> Unit
            }

            block.spans.forEach { sp ->
                val absStart = (spanStart + sp.start).coerceIn(spanStart, spanEnd)
                val absEnd = (spanStart + sp.end).coerceIn(spanStart, spanEnd)
                if (absEnd > absStart) {
                    val style = when (sp.mark) {
                        InlineMark.BOLD -> SpanStyle(fontWeight = FontWeight.Bold)
                        InlineMark.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
                        InlineMark.UNDERLINE, InlineMark.STRIKETHROUGH -> null
                        InlineMark.CODE -> SpanStyle(fontFamily = MonoFontFamily, background = codeBg)
                        InlineMark.HIGHLIGHT -> SpanStyle(background = highlightBg)
                        null -> SpanStyle(color = linkColor)
                    }
                    if (style != null) addStyle(style, absStart, absEnd)
                }
            }

            // Combine underline & strikethrough across overlapping spans cleanly so Compose doesn't clobber one with the other
            val blockLen = spanEnd - spanStart
            val hasUnderline = BooleanArray(blockLen) { pos ->
                block.spans.any {
                    pos in it.start until it.end &&
                        (it.mark == InlineMark.UNDERLINE || !it.linkUrl.isNullOrEmpty())
                }
            }
            val hasStrike = BooleanArray(blockLen) { pos ->
                block.style == TextBlockStyle.CHECKLIST_DONE ||
                    block.spans.any { pos in it.start until it.end && it.mark == InlineMark.STRIKETHROUGH }
            }
            var runStart = 0
            while (runStart < blockLen) {
                val u = hasUnderline[runStart]
                val s = hasStrike[runStart]
                var runEnd = runStart + 1
                while (runEnd < blockLen && hasUnderline[runEnd] == u && hasStrike[runEnd] == s) {
                    runEnd++
                }
                if (u || s) {
                    val deco = when {
                        u && s -> TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
                        u -> TextDecoration.Underline
                        else -> TextDecoration.LineThrough
                    }
                    addStyle(SpanStyle(textDecoration = deco), spanStart + runStart, spanStart + runEnd)
                }
                runStart = runEnd
            }

            matchesByBlock[globalBlockIndex]?.forEach { m ->
                val ms = (spanStart + m.startInBlock).coerceIn(spanStart, spanEnd)
                val me = (spanStart + m.endInBlock).coerceIn(spanStart, spanEnd)
                if (me > ms) {
                    val isCurrent = m == activeSearchMatch
                    addStyle(
                        SpanStyle(
                            background = if (isCurrent) activeSearchBg else searchBg,
                            color = if (isCurrent) activeSearchFg else Color.Unspecified
                        ),
                        ms, me
                    )
                }
            }
        }
    }
}

@Composable
private fun DividerBlockCard(
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            thickness = 1.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant
        )
        IconButton(
            onClick = onDelete,
            modifier = Modifier.testTag("doc_divider_delete_btn")
        ) {
            Icon(
                Icons.Rounded.DeleteOutline,
                contentDescription = "Remove divider",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun ImageBlockCard(
    block: DocBlock.ImageBlock,
    onCaptionChange: (String) -> Unit,
    onCopyToTray: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, block.src) {
        value = BitmapUtils.decodeImageBitmap(block.src)
    }

    GlassCard(tier = GlassTier.CANVAS, shape = RoundedCornerShape(14.dp), modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap!!,
                    contentDescription = block.alt.ifBlank { "Document image" },
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
            } else {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            block.alt.ifBlank { "Embedded image" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = block.caption,
                    onValueChange = onCaptionChange,
                    placeholder = { Text("Add image caption…") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onCopyToTray) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy image to tray")
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = "Remove image",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun TableBlockCard(
    block: DocBlock.TableBlock,
    onCellChange: (row: Int, col: Int, value: String) -> Unit,
    onMutate: ((DocBlock.TableBlock) -> DocBlock.TableBlock) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor = MaterialTheme.colorScheme.outlineVariant
    val headerBg = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)

    GlassCard(tier = GlassTier.CANVAS, shape = RoundedCornerShape(14.dp), modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .border(BorderStroke(1.dp, borderColor), RoundedCornerShape(8.dp))
            ) {
                block.rows.forEachIndexed { rIdx, row ->
                    val isHeader = block.hasHeader && rIdx == 0
                    Row(
                        modifier = Modifier
                            .height(IntrinsicSize.Min)
                            .background(if (isHeader) headerBg else Color.Transparent)
                    ) {
                        row.forEachIndexed { cIdx, cellValue ->
                            BasicTextField(
                                value = cellValue,
                                onValueChange = { onCellChange(rIdx, cIdx, it) },
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = if (isHeader) FontWeight.SemiBold else FontWeight.Normal,
                                    fontFamily = FontFamily.SansSerif
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier
                                    .width(120.dp)
                                    .border(0.5.dp, borderColor)
                                    .padding(horizontal = 10.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = {
                        onMutate { t ->
                            val cols = t.rows.firstOrNull()?.size ?: 2
                            t.copy(rows = t.rows + listOf(List(cols) { "" }))
                        }
                    }
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("Row")
                }
                TextButton(
                    enabled = block.rows.size > 1,
                    onClick = {
                        onMutate { t ->
                            if (t.rows.size <= 1) t else t.copy(rows = t.rows.dropLast(1))
                        }
                    }
                ) {
                    Icon(Icons.Rounded.Remove, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("Row")
                }
                TextButton(
                    enabled = (block.rows.firstOrNull()?.size ?: 0) < 8,
                    onClick = {
                        onMutate { t ->
                            t.copy(rows = t.rows.map { it + "" })
                        }
                    }
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("Col")
                }
                TextButton(
                    enabled = (block.rows.firstOrNull()?.size ?: 0) > 1,
                    onClick = {
                        onMutate { t ->
                            if ((t.rows.firstOrNull()?.size ?: 0) <= 1) t
                            else t.copy(rows = t.rows.map { it.dropLast(1) })
                        }
                    }
                ) {
                    Icon(Icons.Rounded.Remove, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("Col")
                }
                FilterChip(
                    selected = block.hasHeader,
                    onClick = { onMutate { it.copy(hasHeader = !it.hasHeader) } },
                    label = { Text("Header") }
                )
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = "Delete table",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}
