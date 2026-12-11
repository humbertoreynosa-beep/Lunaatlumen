package com.example.domain

import androidx.compose.ui.text.TextRange

data class RichEditorSelection(
    val sectionFirstBlockIndex: Int = 0,
    val start: Int = 0,
    val end: Int = 0
) {
    val min: Int get() = minOf(start, end)
    val max: Int get() = maxOf(start, end)
    val collapsed: Boolean get() = start == end
}

data class EditorSearchMatch(
    val blockIndex: Int,
    val startInBlock: Int,
    val endInBlock: Int
)

sealed interface DocumentSegment {
    data class TextSection(
        val key: String,
        val firstBlockIndex: Int,
        val blocks: List<DocBlock.TextBlock>,
        val text: String,
        val blockRanges: List<IntRange>,
        val listNumbers: List<Int>
    ) : DocumentSegment

    data class DividerSegment(val blockIndex: Int, val block: DocBlock.DividerBlock) : DocumentSegment
    data class ImageSegment(val blockIndex: Int, val block: DocBlock.ImageBlock) : DocumentSegment
    data class TableSegment(val blockIndex: Int, val block: DocBlock.TableBlock) : DocumentSegment
}

data class RichEditorSnapshot(
    val document: RichTextDocument,
    val selection: RichEditorSelection,
    val segments: List<DocumentSegment>,
    val activeMarks: Set<InlineMark>,
    val activeBlockStyle: TextBlockStyle,
    val activeAlign: TextAlignMode,
    val activeLinkUrl: String?,
    val canUndo: Boolean,
    val canRedo: Boolean,
    val stats: DocumentStats,
    val headings: List<DocumentHeading>,
    val html: String
)

class RichTextEditorController(initialHtml: String = "") {

    private data class HistoryEntry(
        val document: RichTextDocument,
        val selection: RichEditorSelection
    )

    private var document: RichTextDocument = RichTextCodec.fromHtml(initialHtml)
    private var selection: RichEditorSelection = RichEditorSelection(0, 0, 0)
    private var typingMarks: Set<InlineMark> = emptySet()

    private val undoStack = ArrayDeque<HistoryEntry>()
    private val redoStack = ArrayDeque<HistoryEntry>()
    private var lastUndoPushMs: Long = 0L
    private var lastEditWasTypingBurst: Boolean = false

    private var cachedHtmlDoc: RichTextDocument? = null
    private var cachedHtml: String = ""

    fun snapshot(): RichEditorSnapshot {
        val segs = computeSegments(document)
        normalizeSelectionToSegments(segs)
        val activeSection = segs.filterIsInstance<DocumentSegment.TextSection>()
            .firstOrNull { it.firstBlockIndex == selection.sectionFirstBlockIndex }
            ?: segs.filterIsInstance<DocumentSegment.TextSection>().first()

        val touchedIndices = touchedBlockIndices(activeSection, selection)
        val firstTouched = activeSection.blocks.getOrNull(touchedIndices.firstOrNull() ?: 0)
        val activeStyle = firstTouched?.style ?: TextBlockStyle.PARAGRAPH
        val activeAlign = firstTouched?.align ?: TextAlignMode.START

        val marks = if (selection.collapsed) {
            typingMarks
        } else {
            marksCoveringRange(activeSection, selection.min, selection.max)
        }
        val activeLink = linkCoveringSelection(activeSection, selection)

        return RichEditorSnapshot(
            document = document,
            selection = selection,
            segments = segs,
            activeMarks = marks,
            activeBlockStyle = activeStyle,
            activeAlign = activeAlign,
            activeLinkUrl = activeLink,
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            stats = document.stats(),
            headings = document.headings(),
            html = currentHtml()
        )
    }

    fun currentHtml(): String {
        if (cachedHtmlDoc !== document) {
            cachedHtml = RichTextCodec.toHtml(document)
            cachedHtmlDoc = document
        }
        return cachedHtml
    }

    fun resetFromHtml(rawHtml: String, recordUndo: Boolean = false) {
        val parsed = RichTextCodec.fromHtml(rawHtml)
        if (parsed == document) return
        if (recordUndo) {
            pushUndo(coalesceTyping = false)
        } else {
            undoStack.clear()
            redoStack.clear()
        }
        document = parsed
        cachedHtmlDoc = null
        val firstTextIdx = document.blocks.indexOfFirst { it is DocBlock.TextBlock }.coerceAtLeast(0)
        selection = RichEditorSelection(firstTextIdx, 0, 0)
        typingMarks = emptySet()
    }

    fun setSectionSelection(sectionFirstBlockIndex: Int, range: TextRange): RichEditorSnapshot {
        selection = RichEditorSelection(sectionFirstBlockIndex, range.start, range.end)
        val seg = findTextSection(sectionFirstBlockIndex)
        if (seg != null) {
            typingMarks = if (selection.collapsed) {
                marksAtCursor(seg, selection.start)
            } else {
                marksCoveringRange(seg, selection.min, selection.max)
            }
        }
        return snapshot()
    }

    /**
     * Applies a raw text + selection change coming from a continuous TextSection field.
     * Returns true if document content mutated (meaning persistence should be triggered),
     * false if only cursor/selection moved.
     */
    fun onSectionTextChange(
        sectionFirstBlockIndex: Int,
        newTextRaw: String,
        newSelection: TextRange
    ): Pair<RichEditorSnapshot, Boolean> {
        val seg = findTextSection(sectionFirstBlockIndex)
            ?: return snapshot() to false
        val newText = newTextRaw.replace("\r\n", "\n").replace('\r', '\n')
        val clampedSel = TextRange(
            newSelection.start.coerceIn(0, newText.length),
            newSelection.end.coerceIn(0, newText.length)
        )

        if (newText == seg.text) {
            selection = RichEditorSelection(sectionFirstBlockIndex, clampedSel.start, clampedSel.end)
            typingMarks = if (selection.collapsed) {
                marksAtCursor(seg, selection.start)
            } else {
                marksCoveringRange(seg, selection.min, selection.max)
            }
            return snapshot() to false
        }

        val oldText = seg.text
        val diff = computeDiff(oldText, newText, clampedSel)
        val isSmallTypingBurst = diff.deletedLen <= 1 && diff.insertedLen <= 1 &&
            (diff.insertedLen == 0 || !newText.substring(diff.prefixLen, diff.prefixLen + diff.insertedLen).contains('\n'))

        pushUndo(coalesceTyping = isSmallTypingBurst)

        val oldSectionMarks = Array(oldText.length) { emptySet<InlineMark>() }
        val oldSectionLinks = arrayOfNulls<String>(oldText.length)
        seg.blocks.forEachIndexed { bIdx, block ->
            val baseOffset = seg.blockRanges[bIdx].first
            block.spans.forEach { span ->
                val absStart = (baseOffset + span.start).coerceIn(0, oldText.length)
                val absEnd = (baseOffset + span.end).coerceIn(0, oldText.length)
                for (k in absStart until absEnd) {
                    if (span.mark != null) oldSectionMarks[k] = oldSectionMarks[k] + span.mark
                    if (span.linkUrl != null) oldSectionLinks[k] = span.linkUrl
                }
            }
        }

        val inheritedLink = if (diff.prefixLen in 1 until oldText.length) {
            val leftUrl = oldSectionLinks[diff.prefixLen - 1]
            val rightUrl = oldSectionLinks.getOrNull(diff.oldSuffixStart)
            if (leftUrl != null && leftUrl == rightUrl) leftUrl else null
        } else null

        val newMarks = Array(newText.length) { emptySet<InlineMark>() }
        val newLinks = arrayOfNulls<String>(newText.length)
        for (i in 0 until diff.prefixLen) {
            newMarks[i] = oldSectionMarks[i]
            newLinks[i] = oldSectionLinks[i]
        }
        for (i in diff.prefixLen until diff.newSuffixStart) {
            newMarks[i] = typingMarks
            newLinks[i] = inheritedLink
        }
        val delta = newText.length - oldText.length
        for (oldIdx in diff.oldSuffixStart until oldText.length) {
            val newIdx = oldIdx + delta
            if (newIdx in 0 until newText.length) {
                newMarks[newIdx] = oldSectionMarks[oldIdx]
                newLinks[newIdx] = oldSectionLinks[oldIdx]
            }
        }

        val rebuiltBlocks = rebuildSectionBlocks(
            oldBlocks = seg.blocks,
            oldBlockRanges = seg.blockRanges,
            oldText = oldText,
            newText = newText,
            diff = diff,
            newMarks = newMarks,
            newLinks = newLinks
        )

        val mutableDoc = document.blocks.toMutableList()
        val endIdxExclusive = sectionFirstBlockIndex + seg.blocks.size
        mutableDoc.subList(sectionFirstBlockIndex, endIdxExclusive).clear()
        mutableDoc.addAll(sectionFirstBlockIndex, rebuiltBlocks)

        document = RichTextDocument(mutableDoc).normalized()
        cachedHtmlDoc = null
        selection = RichEditorSelection(sectionFirstBlockIndex, clampedSel.start, clampedSel.end)
        val updatedSeg = findTextSection(sectionFirstBlockIndex)
        if (updatedSeg != null && !selection.collapsed) {
            typingMarks = marksCoveringRange(updatedSeg, selection.min, selection.max)
        }
        return snapshot() to true
    }

    fun toggleInlineMark(mark: InlineMark): Pair<RichEditorSnapshot, Boolean> {
        val seg = findTextSection(selection.sectionFirstBlockIndex)
            ?: return snapshot() to false
        if (selection.collapsed) {
            typingMarks = if (mark in typingMarks) typingMarks - mark else typingMarks + mark
            return snapshot() to false
        }

        pushUndo(coalesceTyping = false)
        val selMin = selection.min
        val selMax = selection.max
        val currentlyAllActive = mark in marksCoveringRange(seg, selMin, selMax)
        val mutableDoc = document.blocks.toMutableList()

        seg.blocks.forEachIndexed { localIdx, block ->
            val range = seg.blockRanges[localIdx]
            val overlapStart = maxOf(selMin, range.first)
            val overlapEnd = minOf(selMax, range.last + 1)
            if (overlapEnd > overlapStart && block.text.isNotEmpty()) {
                val localStart = (overlapStart - range.first).coerceIn(0, block.text.length)
                val localEnd = (overlapEnd - range.first).coerceIn(0, block.text.length)
                if (localEnd > localStart) {
                    val updatedSpans = if (currentlyAllActive) {
                        subtractMark(block.spans, localStart, localEnd, mark)
                    } else {
                        block.spans + InlineSpan(localStart, localEnd, mark = mark)
                    }
                    mutableDoc[seg.firstBlockIndex + localIdx] = block.copy(
                        spans = RichTextDocument.normalizeSpans(updatedSpans, block.text.length)
                    )
                }
            }
        }

        document = RichTextDocument(mutableDoc).normalized()
        cachedHtmlDoc = null
        typingMarks = if (currentlyAllActive) typingMarks - mark else typingMarks + mark
        return snapshot() to true
    }

    fun applyLink(rawUrl: String, linkTextIfCollapsed: String? = null): Pair<RichEditorSnapshot, Boolean> {
        val safeUrl = HtmlSanitizer.sanitizeLinkHref(rawUrl) ?: return snapshot() to false
        val seg = findTextSection(selection.sectionFirstBlockIndex) ?: return snapshot() to false
        pushUndo(coalesceTyping = false)
        val mutableDoc = document.blocks.toMutableList()

        if (!selection.collapsed) {
            val selMin = selection.min
            val selMax = selection.max
            seg.blocks.forEachIndexed { localIdx, block ->
                val range = seg.blockRanges[localIdx]
                val overlapStart = maxOf(selMin, range.first)
                val overlapEnd = minOf(selMax, range.last + 1)
                if (overlapEnd > overlapStart && block.text.isNotEmpty()) {
                    val ls = (overlapStart - range.first).coerceIn(0, block.text.length)
                    val le = (overlapEnd - range.first).coerceIn(0, block.text.length)
                    val cleared = subtractLink(block.spans, ls, le)
                    mutableDoc[seg.firstBlockIndex + localIdx] = block.copy(
                        spans = RichTextDocument.normalizeSpans(
                            cleared + InlineSpan(ls, le, linkUrl = safeUrl),
                            block.text.length
                        )
                    )
                }
            }
        } else {
            val label = linkTextIfCollapsed?.trim()?.takeIf { it.isNotEmpty() } ?: safeUrl
            val localIdx = localBlockIndexAtOffset(seg, selection.start)
            val block = seg.blocks[localIdx]
            val offsetInBlock = (selection.start - seg.blockRanges[localIdx].first).coerceIn(0, block.text.length)
            val newBlockText = block.text.substring(0, offsetInBlock) + label + block.text.substring(offsetInBlock)
            val shifted = shiftSpansForInsertion(block.spans, offsetInBlock, label.length)
            val newSpans = RichTextDocument.normalizeSpans(
                shifted + InlineSpan(offsetInBlock, offsetInBlock + label.length, linkUrl = safeUrl),
                newBlockText.length
            )
            mutableDoc[seg.firstBlockIndex + localIdx] = block.copy(text = newBlockText, spans = newSpans)
            val newCursor = selection.start + label.length
            selection = selection.copy(start = newCursor, end = newCursor)
        }

        document = RichTextDocument(mutableDoc).normalized()
        cachedHtmlDoc = null
        return snapshot() to true
    }

    fun removeLink(): Pair<RichEditorSnapshot, Boolean> {
        val seg = findTextSection(selection.sectionFirstBlockIndex) ?: return snapshot() to false
        val mutableDoc = document.blocks.toMutableList()
        var changed = false

        if (selection.collapsed) {
            val localIdx = localBlockIndexAtOffset(seg, selection.start)
            val block = seg.blocks[localIdx]
            val off = (selection.start - seg.blockRanges[localIdx].first).coerceIn(0, block.text.length)
            val filtered = block.spans.filterNot { span ->
                span.linkUrl != null && off in span.start..span.end
            }
            if (filtered.size != block.spans.size) {
                pushUndo(coalesceTyping = false)
                mutableDoc[seg.firstBlockIndex + localIdx] = block.copy(spans = filtered)
                changed = true
            }
        } else {
            val selMin = selection.min
            val selMax = selection.max
            seg.blocks.forEachIndexed { localIdx, block ->
                val range = seg.blockRanges[localIdx]
                val overlapStart = maxOf(selMin, range.first)
                val overlapEnd = minOf(selMax, range.last + 1)
                if (overlapEnd > overlapStart) {
                    val ls = (overlapStart - range.first).coerceIn(0, block.text.length)
                    val le = (overlapEnd - range.first).coerceIn(0, block.text.length)
                    val nextSpans = subtractLink(block.spans, ls, le)
                    if (nextSpans != block.spans) {
                        if (!changed) pushUndo(coalesceTyping = false)
                        mutableDoc[seg.firstBlockIndex + localIdx] = block.copy(
                            spans = RichTextDocument.normalizeSpans(nextSpans, block.text.length)
                        )
                        changed = true
                    }
                }
            }
        }

        if (changed) {
            document = RichTextDocument(mutableDoc).normalized()
            cachedHtmlDoc = null
        }
        return snapshot() to changed
    }

    fun clearInlineFormatting(): Pair<RichEditorSnapshot, Boolean> {
        val seg = findTextSection(selection.sectionFirstBlockIndex) ?: return snapshot() to false
        if (selection.collapsed) {
            typingMarks = emptySet()
            return snapshot() to false
        }
        val selMin = selection.min
        val selMax = selection.max
        val mutableDoc = document.blocks.toMutableList()
        var changed = false

        seg.blocks.forEachIndexed { localIdx, block ->
            val range = seg.blockRanges[localIdx]
            val overlapStart = maxOf(selMin, range.first)
            val overlapEnd = minOf(selMax, range.last + 1)
            if (overlapEnd > overlapStart) {
                val ls = (overlapStart - range.first).coerceIn(0, block.text.length)
                val le = (overlapEnd - range.first).coerceIn(0, block.text.length)
                val next = subtractAllSpans(block.spans, ls, le)
                if (next != block.spans) {
                    if (!changed) pushUndo(coalesceTyping = false)
                    mutableDoc[seg.firstBlockIndex + localIdx] = block.copy(
                        spans = RichTextDocument.normalizeSpans(next, block.text.length)
                    )
                    changed = true
                }
            }
        }
        typingMarks = emptySet()
        if (changed) {
            document = RichTextDocument(mutableDoc).normalized()
            cachedHtmlDoc = null
        }
        return snapshot() to changed
    }

    fun toggleBlockStyle(targetStyle: TextBlockStyle): Pair<RichEditorSnapshot, Boolean> {
        val seg = findTextSection(selection.sectionFirstBlockIndex) ?: return snapshot() to false
        val indices = touchedBlockIndices(seg, selection)
        if (indices.isEmpty()) return snapshot() to false

        val allAlreadyTarget = indices.all { idx ->
            val cur = seg.blocks[idx].style
            if (targetStyle.isChecklist) cur.isChecklist else cur == targetStyle
        }
        val nextStyle = if (allAlreadyTarget) TextBlockStyle.PARAGRAPH else targetStyle

        pushUndo(coalesceTyping = false)
        val mutableDoc = document.blocks.toMutableList()
        indices.forEach { localIdx ->
            val block = seg.blocks[localIdx]
            mutableDoc[seg.firstBlockIndex + localIdx] = block.copy(style = nextStyle)
        }
        document = RichTextDocument(mutableDoc).normalized()
        cachedHtmlDoc = null
        return snapshot() to true
    }

    fun setAlignment(align: TextAlignMode): Pair<RichEditorSnapshot, Boolean> {
        val seg = findTextSection(selection.sectionFirstBlockIndex) ?: return snapshot() to false
        val indices = touchedBlockIndices(seg, selection)
        if (indices.isEmpty()) return snapshot() to false
        if (indices.all { seg.blocks[it].align == align }) return snapshot() to false

        pushUndo(coalesceTyping = false)
        val mutableDoc = document.blocks.toMutableList()
        indices.forEach { localIdx ->
            mutableDoc[seg.firstBlockIndex + localIdx] = seg.blocks[localIdx].copy(align = align)
        }
        document = RichTextDocument(mutableDoc).normalized()
        cachedHtmlDoc = null
        return snapshot() to true
    }

    fun toggleChecklistBlock(blockIndex: Int): Pair<RichEditorSnapshot, Boolean> {
        val block = document.blocks.getOrNull(blockIndex) as? DocBlock.TextBlock
            ?: return snapshot() to false
        val nextStyle = when (block.style) {
            TextBlockStyle.CHECKLIST_TODO -> TextBlockStyle.CHECKLIST_DONE
            TextBlockStyle.CHECKLIST_DONE -> TextBlockStyle.CHECKLIST_TODO
            else -> return snapshot() to false
        }
        pushUndo(coalesceTyping = false)
        val mutableDoc = document.blocks.toMutableList()
        mutableDoc[blockIndex] = block.copy(style = nextStyle)
        document = RichTextDocument(mutableDoc).normalized()
        cachedHtmlDoc = null
        return snapshot() to true
    }

    fun toggleActiveChecklistItem(): Pair<RichEditorSnapshot, Boolean> {
        val seg = findTextSection(selection.sectionFirstBlockIndex) ?: return snapshot() to false
        val localIdx = localBlockIndexAtOffset(seg, selection.start)
        return toggleChecklistBlock(seg.firstBlockIndex + localIdx)
    }

    fun insertBlockAfterCursor(newBlock: DocBlock): RichEditorSnapshot {
        pushUndo(coalesceTyping = false)
        val mutableDoc = document.blocks.toMutableList()
        val seg = findTextSection(selection.sectionFirstBlockIndex)

        if (seg == null) {
            mutableDoc.add(newBlock)
            mutableDoc.add(DocBlock.TextBlock())
            document = RichTextDocument(mutableDoc).normalized()
            cachedHtmlDoc = null
            selection = RichEditorSelection(document.blocks.lastIndex, 0, 0)
            return snapshot()
        }

        val localIdx = localBlockIndexAtOffset(seg, selection.start)
        val globalIdx = seg.firstBlockIndex + localIdx
        val target = seg.blocks[localIdx]
        val offsetInBlock = (selection.start - seg.blockRanges[localIdx].first).coerceIn(0, target.text.length)

        val afterTextBlockIndex: Int
        when {
            target.text.isEmpty() -> {
                mutableDoc.add(globalIdx, newBlock)
                afterTextBlockIndex = globalIdx + 1
            }
            offsetInBlock <= 0 -> {
                mutableDoc.add(globalIdx, newBlock)
                afterTextBlockIndex = globalIdx + 1
            }
            offsetInBlock >= target.text.length -> {
                mutableDoc.add(globalIdx + 1, newBlock)
                val nextIsText = mutableDoc.getOrNull(globalIdx + 2) is DocBlock.TextBlock
                if (!nextIsText) {
                    mutableDoc.add(globalIdx + 2, DocBlock.TextBlock())
                }
                afterTextBlockIndex = globalIdx + 2
            }
            else -> {
                val leftText = target.text.substring(0, offsetInBlock)
                val rightText = target.text.substring(offsetInBlock)
                val leftSpans = RichTextDocument.normalizeSpans(target.spans, leftText.length)
                val rightSpans = target.spans.mapNotNull { s ->
                    val ns = s.start - offsetInBlock
                    val ne = s.end - offsetInBlock
                    if (ne <= 0) null else s.copy(start = maxOf(0, ns), end = ne)
                }
                mutableDoc[globalIdx] = target.copy(text = leftText, spans = leftSpans)
                mutableDoc.add(globalIdx + 1, newBlock)
                mutableDoc.add(
                    globalIdx + 2,
                    DocBlock.TextBlock(
                        style = target.style,
                        align = target.align,
                        text = rightText,
                        spans = RichTextDocument.normalizeSpans(rightSpans, rightText.length)
                    )
                )
                afterTextBlockIndex = globalIdx + 2
            }
        }

        document = RichTextDocument(mutableDoc).normalized()
        cachedHtmlDoc = null
        val segsAfter = computeSegments(document)
        val afterSeg = segsAfter.filterIsInstance<DocumentSegment.TextSection>()
            .firstOrNull { afterTextBlockIndex in it.firstBlockIndex until (it.firstBlockIndex + it.blocks.size) }
        selection = if (afterSeg != null) {
            val localAfter = afterTextBlockIndex - afterSeg.firstBlockIndex
            RichEditorSelection(afterSeg.firstBlockIndex, afterSeg.blockRanges[localAfter].first, afterSeg.blockRanges[localAfter].first)
        } else {
            RichEditorSelection(0, 0, 0)
        }
        return snapshot()
    }

    fun updateTableCell(blockIndex: Int, row: Int, col: Int, value: String): RichEditorSnapshot {
        val table = document.blocks.getOrNull(blockIndex) as? DocBlock.TableBlock ?: return snapshot()
        if (table.rows.getOrNull(row)?.getOrNull(col) == value) return snapshot()
        pushUndo(coalesceTyping = true)
        val nextRows = table.rows.mapIndexed { rIdx, r ->
            if (rIdx != row) r else r.mapIndexed { cIdx, c -> if (cIdx != col) c else value }
        }
        val mutableDoc = document.blocks.toMutableList()
        mutableDoc[blockIndex] = table.copy(rows = nextRows)
        document = RichTextDocument(mutableDoc).normalized()
        cachedHtmlDoc = null
        return snapshot()
    }

    fun mutateTable(blockIndex: Int, transform: (DocBlock.TableBlock) -> DocBlock.TableBlock): RichEditorSnapshot {
        val table = document.blocks.getOrNull(blockIndex) as? DocBlock.TableBlock ?: return snapshot()
        val next = transform(table)
        if (next == table) return snapshot()
        pushUndo(coalesceTyping = false)
        val mutableDoc = document.blocks.toMutableList()
        mutableDoc[blockIndex] = next
        document = RichTextDocument(mutableDoc).normalized()
        cachedHtmlDoc = null
        return snapshot()
    }

    fun updateImageCaption(blockIndex: Int, caption: String): RichEditorSnapshot {
        val img = document.blocks.getOrNull(blockIndex) as? DocBlock.ImageBlock ?: return snapshot()
        if (img.caption == caption) return snapshot()
        pushUndo(coalesceTyping = true)
        val mutableDoc = document.blocks.toMutableList()
        mutableDoc[blockIndex] = img.copy(caption = caption)
        document = RichTextDocument(mutableDoc).normalized()
        cachedHtmlDoc = null
        return snapshot()
    }

    fun removeBlock(blockIndex: Int): RichEditorSnapshot {
        if (blockIndex !in document.blocks.indices) return snapshot()
        pushUndo(coalesceTyping = false)
        val mutableDoc = document.blocks.toMutableList()
        mutableDoc.removeAt(blockIndex)
        document = RichTextDocument(mutableDoc).normalized()
        cachedHtmlDoc = null
        return snapshot()
    }

    fun undo(): RichEditorSnapshot {
        val prev = undoStack.removeLastOrNull() ?: return snapshot()
        redoStack.addLast(HistoryEntry(document, selection))
        document = prev.document
        selection = prev.selection
        cachedHtmlDoc = null
        lastEditWasTypingBurst = false
        return snapshot()
    }

    fun redo(): RichEditorSnapshot {
        val next = redoStack.removeLastOrNull() ?: return snapshot()
        undoStack.addLast(HistoryEntry(document, selection))
        document = next.document
        selection = next.selection
        cachedHtmlDoc = null
        lastEditWasTypingBurst = false
        return snapshot()
    }

    fun findMatches(query: String, caseSensitive: Boolean = false): List<EditorSearchMatch> {
        if (query.isEmpty()) return emptyList()
        val matches = mutableListOf<EditorSearchMatch>()
        document.blocks.forEachIndexed { bIdx, block ->
            if (block is DocBlock.TextBlock && block.text.isNotEmpty()) {
                var idx = 0
                while (idx < block.text.length) {
                    val found = block.text.indexOf(query, startIndex = idx, ignoreCase = !caseSensitive)
                    if (found < 0) break
                    matches += EditorSearchMatch(bIdx, found, found + query.length)
                    idx = found + query.length.coerceAtLeast(1)
                }
            }
        }
        return matches
    }

    fun selectMatch(match: EditorSearchMatch): RichEditorSnapshot {
        val segs = computeSegments(document)
        val seg = segs.filterIsInstance<DocumentSegment.TextSection>()
            .firstOrNull { match.blockIndex in it.firstBlockIndex until (it.firstBlockIndex + it.blocks.size) }
            ?: return snapshot()
        val localIdx = match.blockIndex - seg.firstBlockIndex
        val base = seg.blockRanges[localIdx].first
        selection = RichEditorSelection(
            seg.firstBlockIndex,
            base + match.startInBlock,
            base + match.endInBlock
        )
        return snapshot()
    }

    fun replaceMatch(match: EditorSearchMatch, replacement: String): Pair<RichEditorSnapshot, Boolean> {
        val block = document.blocks.getOrNull(match.blockIndex) as? DocBlock.TextBlock
            ?: return snapshot() to false
        if (match.startInBlock < 0 || match.endInBlock > block.text.length || match.endInBlock <= match.startInBlock) {
            return snapshot() to false
        }
        pushUndo(coalesceTyping = false)
        val updated = replaceSpanSafe(block, match.startInBlock, match.endInBlock, replacement)
        val mutableDoc = document.blocks.toMutableList()
        mutableDoc[match.blockIndex] = updated
        document = RichTextDocument(mutableDoc).normalized()
        cachedHtmlDoc = null

        val seg = computeSegments(document).filterIsInstance<DocumentSegment.TextSection>()
            .firstOrNull { match.blockIndex in it.firstBlockIndex until (it.firstBlockIndex + it.blocks.size) }
        if (seg != null) {
            val base = seg.blockRanges[match.blockIndex - seg.firstBlockIndex].first
            selection = RichEditorSelection(
                seg.firstBlockIndex,
                base + match.startInBlock,
                base + match.startInBlock + replacement.length
            )
        }
        return snapshot() to true
    }

    fun replaceAll(query: String, replacement: String, caseSensitive: Boolean = false): Pair<RichEditorSnapshot, Int> {
        if (query.isEmpty()) return snapshot() to 0
        var count = 0
        val mutableDoc = document.blocks.toMutableList()
        for (bIdx in mutableDoc.indices) {
            val block = mutableDoc[bIdx]
            if (block is DocBlock.TextBlock && block.text.isNotEmpty()) {
                var curBlock: DocBlock.TextBlock = block
                var searchFrom = 0
                while (searchFrom < curBlock.text.length) {
                    val found = curBlock.text.indexOf(query, startIndex = searchFrom, ignoreCase = !caseSensitive)
                    if (found < 0) break
                    if (count == 0) pushUndo(coalesceTyping = false)
                    curBlock = replaceSpanSafe(curBlock, found, found + query.length, replacement)
                    count++
                    searchFrom = found + replacement.length
                }
                mutableDoc[bIdx] = curBlock
            } else if (block is DocBlock.TableBlock) {
                var tableChanged = false
                val nextRows = block.rows.map { row ->
                    row.map { cell ->
                        if (cell.contains(query, ignoreCase = !caseSensitive)) {
                            if (count == 0) pushUndo(coalesceTyping = false)
                            tableChanged = true
                            val parts = cell.split(query, ignoreCase = !caseSensitive)
                            count += (parts.size - 1)
                            parts.joinToString(replacement)
                        } else cell
                    }
                }
                if (tableChanged) mutableDoc[bIdx] = block.copy(rows = nextRows)
            }
        }
        if (count > 0) {
            document = RichTextDocument(mutableDoc).normalized()
            cachedHtmlDoc = null
        }
        return snapshot() to count
    }

    fun jumpToBlock(blockIndex: Int): RichEditorSnapshot {
        val seg = computeSegments(document).filterIsInstance<DocumentSegment.TextSection>()
            .firstOrNull { blockIndex in it.firstBlockIndex until (it.firstBlockIndex + it.blocks.size) }
            ?: return snapshot()
        val localIdx = blockIndex - seg.firstBlockIndex
        val offset = seg.blockRanges[localIdx].first
        selection = RichEditorSelection(seg.firstBlockIndex, offset, offset)
        return snapshot()
    }

    private fun pushUndo(coalesceTyping: Boolean) {
        val now = System.currentTimeMillis()
        val canCoalesce = coalesceTyping && lastEditWasTypingBurst &&
            undoStack.isNotEmpty() && (now - lastUndoPushMs) < 1200L
        if (!canCoalesce) {
            undoStack.addLast(HistoryEntry(document, selection))
            while (undoStack.size > MAX_UNDO) undoStack.removeFirst()
        }
        redoStack.clear()
        lastUndoPushMs = now
        lastEditWasTypingBurst = coalesceTyping
    }

    private fun findTextSection(firstBlockIndex: Int): DocumentSegment.TextSection? =
        computeSegments(document).filterIsInstance<DocumentSegment.TextSection>()
            .firstOrNull { it.firstBlockIndex == firstBlockIndex }

    private fun normalizeSelectionToSegments(segs: List<DocumentSegment>) {
        val sections = segs.filterIsInstance<DocumentSegment.TextSection>()
        val target = sections.firstOrNull { it.firstBlockIndex == selection.sectionFirstBlockIndex }
            ?: sections.first()
        selection = RichEditorSelection(
            sectionFirstBlockIndex = target.firstBlockIndex,
            start = selection.start.coerceIn(0, target.text.length),
            end = selection.end.coerceIn(0, target.text.length)
        )
    }

    companion object {
        private const val MAX_UNDO = 50

        fun computeSegments(doc: RichTextDocument): List<DocumentSegment> {
            val out = mutableListOf<DocumentSegment>()
            var i = 0
            while (i < doc.blocks.size) {
                val block = doc.blocks[i]
                when (block) {
                    is DocBlock.DividerBlock -> {
                        out += DocumentSegment.DividerSegment(i, block)
                        i++
                    }
                    is DocBlock.ImageBlock -> {
                        out += DocumentSegment.ImageSegment(i, block)
                        i++
                    }
                    is DocBlock.TableBlock -> {
                        out += DocumentSegment.TableSegment(i, block)
                        i++
                    }
                    is DocBlock.TextBlock -> {
                        val firstIdx = i
                        val group = mutableListOf<DocBlock.TextBlock>()
                        val ranges = mutableListOf<IntRange>()
                        val numbers = mutableListOf<Int>()
                        val textBuf = StringBuilder()
                        var listOrdinal = 0
                        while (i < doc.blocks.size && doc.blocks[i] is DocBlock.TextBlock) {
                            val tb = doc.blocks[i] as DocBlock.TextBlock
                            if (group.isNotEmpty()) textBuf.append('\n')
                            val start = textBuf.length
                            textBuf.append(tb.text)
                            val end = textBuf.length
                            group += tb
                            ranges += (start until end)
                            if (tb.style == TextBlockStyle.NUMBERED_LIST) {
                                listOrdinal++
                                numbers += listOrdinal
                            } else {
                                listOrdinal = 0
                                numbers += 0
                            }
                            i++
                        }
                        out += DocumentSegment.TextSection(
                            key = group.first().id,
                            firstBlockIndex = firstIdx,
                            blocks = group,
                            text = textBuf.toString(),
                            blockRanges = ranges,
                            listNumbers = numbers
                        )
                    }
                }
            }
            return out
        }

        private data class EditDiff(
            val prefixLen: Int,
            val oldSuffixStart: Int,
            val newSuffixStart: Int,
            val deletedLen: Int,
            val insertedLen: Int
        )

        private fun computeDiff(oldText: String, newText: String, newSel: TextRange): EditDiff {
            val minLen = minOf(oldText.length, newText.length)
            var prefix = 0
            val maxPrefixHint = if (newText.length > oldText.length) {
                minOf(minLen, newSel.min)
            } else minLen
            while (prefix < maxPrefixHint && oldText[prefix] == newText[prefix]) {
                prefix++
            }
            var oldEnd = oldText.length
            var newEnd = newText.length
            while (oldEnd > prefix && newEnd > prefix && oldText[oldEnd - 1] == newText[newEnd - 1]) {
                oldEnd--
                newEnd--
            }
            return EditDiff(
                prefixLen = prefix,
                oldSuffixStart = oldEnd,
                newSuffixStart = newEnd,
                deletedLen = oldEnd - prefix,
                insertedLen = newEnd - prefix
            )
        }

        private fun rebuildSectionBlocks(
            oldBlocks: List<DocBlock.TextBlock>,
            oldBlockRanges: List<IntRange>,
            oldText: String,
            newText: String,
            diff: EditDiff,
            newMarks: Array<Set<InlineMark>>,
            newLinks: Array<String?>
        ): List<DocBlock.TextBlock> {
            val newLines = newText.split('\n')
            val newLineRanges = mutableListOf<IntRange>()
            var pos = 0
            newLines.forEach { line ->
                newLineRanges += (pos until (pos + line.length))
                pos += line.length + 1
            }

            fun oldBlockAtOffset(offset: Int): Int {
                for (b in oldBlockRanges.indices) {
                    val r = oldBlockRanges[b]
                    if (offset <= r.last + 1 || b == oldBlockRanges.lastIndex) return b
                }
                return 0
            }

            val firstTouchedOldIdx = oldBlockAtOffset(diff.prefixLen)
            val firstUntouchedOldTrailingIdx = ((firstTouchedOldIdx + 1) until oldBlocks.size)
                .firstOrNull { oldIdx -> oldBlockRanges[oldIdx].first >= diff.oldSuffixStart }
                ?: oldBlocks.size
            val untouchedTrailingCount = oldBlocks.size - firstUntouchedOldTrailingIdx
            val firstUntouchedNewTrailingIdx = (newLines.size - untouchedTrailingCount)
                .coerceAtLeast(firstTouchedOldIdx + 1)

            val insertedText = newText.substring(diff.prefixLen, diff.newSuffixStart)
            val insertedHasNewline = insertedText.contains('\n')

            val result = mutableListOf<DocBlock.TextBlock>()
            for (newIdx in newLines.indices) {
                val nRange = newLineRanges[newIdx]
                val lineText = newLines[newIdx]

                val (id, style, align) = when {
                    newIdx < firstTouchedOldIdx -> {
                        val b = oldBlocks[newIdx]
                        Triple(b.id, b.style, b.align)
                    }
                    newIdx >= firstUntouchedNewTrailingIdx -> {
                        val oldIdx = oldBlocks.size - (newLines.size - newIdx)
                        val b = oldBlocks[oldIdx]
                        Triple(b.id, b.style, b.align)
                    }
                    newIdx == firstTouchedOldIdx -> {
                        val src = oldBlocks[firstTouchedOldIdx]
                        val wasEmptyListEnter = insertedHasNewline && src.text.isEmpty() && src.style.isListLike
                        val prependedNewlineAtStart = insertedHasNewline &&
                            diff.prefixLen == oldBlockRanges[firstTouchedOldIdx].first &&
                            lineText.isEmpty() &&
                            src.text.isNotEmpty() &&
                            src.style.isHeading
                        val nextStyle = if (wasEmptyListEnter || prependedNewlineAtStart) {
                            TextBlockStyle.PARAGRAPH
                        } else {
                            src.style
                        }
                        Triple(src.id, nextStyle, src.align)
                    }
                    else -> {
                        val prevOld = oldBlocks[firstTouchedOldIdx]
                        val shiftedHeadingLine = insertedHasNewline &&
                            diff.prefixLen == oldBlockRanges[firstTouchedOldIdx].first &&
                            prevOld.style.isHeading &&
                            newIdx == firstTouchedOldIdx + 1 &&
                            lineText.isNotEmpty()
                        val inheritedStyle = when {
                            shiftedHeadingLine -> prevOld.style
                            prevOld.style.isHeading -> TextBlockStyle.PARAGRAPH
                            prevOld.style == TextBlockStyle.CHECKLIST_DONE -> TextBlockStyle.CHECKLIST_TODO
                            prevOld.style.isListLike || prevOld.style == TextBlockStyle.BLOCKQUOTE ->
                                if (prevOld.text.isEmpty()) TextBlockStyle.PARAGRAPH else prevOld.style
                            prevOld.style == TextBlockStyle.CODE_BLOCK -> TextBlockStyle.CODE_BLOCK
                            else -> TextBlockStyle.PARAGRAPH
                        }
                        Triple(RichTextDocument.newBlockId(), inheritedStyle, prevOld.align)
                    }
                }

                val blockSpans = extractSpansFromSlice(
                    sliceStart = nRange.first,
                    sliceLen = lineText.length,
                    sectionMarks = newMarks,
                    sectionLinks = newLinks
                )
                result += DocBlock.TextBlock(
                    id = id,
                    style = style,
                    align = align,
                    text = lineText,
                    spans = blockSpans
                )
            }
            return result
        }

        private fun extractSpansFromSlice(
            sliceStart: Int,
            sliceLen: Int,
            sectionMarks: Array<Set<InlineMark>>,
            sectionLinks: Array<String?>
        ): List<InlineSpan> {
            if (sliceLen <= 0) return emptyList()
            val spans = mutableListOf<InlineSpan>()
            for (mark in InlineMark.entries) {
                var runStart = -1
                for (i in 0 until sliceLen) {
                    val active = mark in sectionMarks[sliceStart + i]
                    if (active && runStart < 0) runStart = i
                    else if (!active && runStart >= 0) {
                        spans += InlineSpan(runStart, i, mark = mark)
                        runStart = -1
                    }
                }
                if (runStart >= 0) spans += InlineSpan(runStart, sliceLen, mark = mark)
            }
            var curUrl: String? = null
            var urlStart = -1
            for (i in 0 until sliceLen) {
                val u = sectionLinks[sliceStart + i]
                if (u != curUrl) {
                    if (curUrl != null && urlStart >= 0) {
                        spans += InlineSpan(urlStart, i, linkUrl = curUrl)
                    }
                    curUrl = u
                    urlStart = if (u != null) i else -1
                }
            }
            if (curUrl != null && urlStart >= 0) {
                spans += InlineSpan(urlStart, sliceLen, linkUrl = curUrl)
            }
            return RichTextDocument.normalizeSpans(spans, sliceLen)
        }

        private fun localBlockIndexAtOffset(seg: DocumentSegment.TextSection, offset: Int): Int {
            for (i in seg.blockRanges.indices) {
                val r = seg.blockRanges[i]
                if (offset <= r.last + 1 || i == seg.blockRanges.lastIndex) return i
            }
            return 0
        }

        private fun touchedBlockIndices(
            seg: DocumentSegment.TextSection,
            sel: RichEditorSelection
        ): List<Int> {
            if (sel.collapsed) return listOf(localBlockIndexAtOffset(seg, sel.start))
            val out = mutableListOf<Int>()
            seg.blockRanges.forEachIndexed { idx, r ->
                val overlaps = sel.min <= r.last + 1 && sel.max >= r.first
                if (overlaps && (sel.max > r.first || sel.min == r.first)) {
                    out += idx
                }
            }
            return out.ifEmpty { listOf(localBlockIndexAtOffset(seg, sel.min)) }
        }

        private fun marksAtCursor(seg: DocumentSegment.TextSection, cursor: Int): Set<InlineMark> {
            val localIdx = localBlockIndexAtOffset(seg, cursor)
            val block = seg.blocks[localIdx]
            if (block.text.isEmpty()) return emptySet()
            val posInBlock = (cursor - seg.blockRanges[localIdx].first).coerceIn(0, block.text.length)
            val samplePos = if (posInBlock > 0) posInBlock - 1 else 0
            return block.spans.mapNotNull { s ->
                if (s.mark != null && samplePos >= s.start && samplePos < s.end) s.mark else null
            }.toSet()
        }

        private fun marksCoveringRange(
            seg: DocumentSegment.TextSection,
            selMin: Int,
            selMax: Int
        ): Set<InlineMark> {
            var intersection: Set<InlineMark>? = null
            seg.blocks.forEachIndexed { localIdx, block ->
                val range = seg.blockRanges[localIdx]
                val s = maxOf(selMin, range.first)
                val e = minOf(selMax, range.last + 1)
                if (e > s && block.text.isNotEmpty()) {
                    val ls = (s - range.first).coerceIn(0, block.text.length)
                    val le = (e - range.first).coerceIn(0, block.text.length)
                    for (pos in ls until le) {
                        val atPos = block.spans.mapNotNull { sp ->
                            if (sp.mark != null && pos >= sp.start && pos < sp.end) sp.mark else null
                        }.toSet()
                        intersection = if (intersection == null) atPos else intersection!!.intersect(atPos)
                        if (intersection!!.isEmpty()) return emptySet()
                    }
                }
            }
            return intersection ?: emptySet()
        }

        private fun linkCoveringSelection(
            seg: DocumentSegment.TextSection,
            sel: RichEditorSelection
        ): String? {
            val localIdx = localBlockIndexAtOffset(seg, sel.min)
            val block = seg.blocks[localIdx]
            val pos = (sel.min - seg.blockRanges[localIdx].first).coerceIn(0, block.text.length)
            val sample = if (sel.collapsed && pos > 0) pos - 1 else pos
            return block.spans.firstOrNull { sp ->
                sp.linkUrl != null && sample >= sp.start && sample < sp.end
            }?.linkUrl
        }

        private fun subtractMark(spans: List<InlineSpan>, rs: Int, re: Int, mark: InlineMark): List<InlineSpan> =
            spans.flatMap { sp ->
                if (sp.mark != mark || sp.end <= rs || sp.start >= re) listOf(sp)
                else buildList {
                    if (sp.start < rs) add(sp.copy(end = rs))
                    if (sp.end > re) add(sp.copy(start = re))
                }
            }

        private fun subtractLink(spans: List<InlineSpan>, rs: Int, re: Int): List<InlineSpan> =
            spans.flatMap { sp ->
                if (sp.linkUrl == null || sp.end <= rs || sp.start >= re) listOf(sp)
                else buildList {
                    if (sp.start < rs) add(sp.copy(end = rs))
                    if (sp.end > re) add(sp.copy(start = re))
                }
            }

        private fun subtractAllSpans(spans: List<InlineSpan>, rs: Int, re: Int): List<InlineSpan> =
            spans.flatMap { sp ->
                if (sp.end <= rs || sp.start >= re) listOf(sp)
                else buildList {
                    if (sp.start < rs) add(sp.copy(end = rs))
                    if (sp.end > re) add(sp.copy(start = re))
                }
            }

        private fun shiftSpansForInsertion(spans: List<InlineSpan>, at: Int, len: Int): List<InlineSpan> =
            spans.map { sp ->
                when {
                    sp.end <= at -> sp
                    sp.start >= at -> sp.copy(start = sp.start + len, end = sp.end + len)
                    else -> sp.copy(end = sp.end + len)
                }
            }

        private fun replaceSpanSafe(
            block: DocBlock.TextBlock,
            start: Int,
            end: Int,
            replacement: String
        ): DocBlock.TextBlock {
            val newText = block.text.substring(0, start) + replacement + block.text.substring(end)
            val delta = replacement.length - (end - start)
            val newSpans = block.spans.mapNotNull { sp ->
                when {
                    sp.end <= start -> sp
                    sp.start >= end -> sp.copy(start = sp.start + delta, end = sp.end + delta)
                    sp.start <= start && sp.end >= end -> {
                        val ne = sp.end + delta
                        if (ne > sp.start) sp.copy(end = ne) else null
                    }
                    sp.start < start && sp.end < end -> sp.copy(end = start)
                    sp.start > start && sp.end > end -> {
                        val ns = start + replacement.length
                        val ne = sp.end + delta
                        if (ne > ns) sp.copy(start = ns, end = ne) else null
                    }
                    else -> null
                }
            }
            return block.copy(
                text = newText,
                spans = RichTextDocument.normalizeSpans(newSpans, newText.length)
            )
        }
    }
}
