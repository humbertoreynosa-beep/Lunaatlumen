package com.example.domain

import java.util.Locale

object RichTextCodec {

    private val TOKEN_REGEX = Regex("""<\s*(/?)\s*([a-zA-Z0-9:-]+)([^>]*)>""")
    private val ATTR_REGEX = Regex(
        """([a-zA-Z_:][a-zA-Z0-9_.:-]*)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+)))?"""
    )
    private val NUMERIC_DEC_REGEX = Regex("""&#(\d+);""")
    private val NUMERIC_HEX_REGEX = Regex("""&#x([0-9a-fA-F]+);""")
    private val NEWLINE_RUN_REGEX = Regex("""[\r\n]+""")

    private enum class ListKind { UL, OL }

    private data class InlineFrame(
        val tag: String,
        val mark: InlineMark? = null,
        val linkUrl: String? = null,
        val startOffset: Int
    )

    private data class ActiveTagRange(
        val kind: InlineKind,
        val end: Int
    )

    private sealed interface InlineKind : Comparable<InlineKind> {
        val priority: Int

        data class Mark(val mark: InlineMark) : InlineKind {
            override val priority: Int get() = 10 + mark.ordinal
        }

        data class Link(val url: String) : InlineKind {
            override val priority: Int get() = 1
        }

        override fun compareTo(other: InlineKind): Int {
            val p = priority.compareTo(other.priority)
            if (p != 0) return p
            return toString().compareTo(other.toString())
        }
    }

    fun fromHtml(rawHtml: String): RichTextDocument {
        val safeHtml = HtmlSanitizer.sanitize(rawHtml)
        if (safeHtml.isBlank()) {
            return RichTextDocument(listOf(DocBlock.TextBlock()))
        }

        val blocks = mutableListOf<DocBlock>()
        val textBuf = StringBuilder()
        val spansBuf = mutableListOf<InlineSpan>()
        val inlineStack = ArrayDeque<InlineFrame>()

        var currentStyle = TextBlockStyle.PARAGRAPH
        var currentAlign = TextAlignMode.START
        var hasOpenTextBlock = false
        var lastEventWasBr = false
        var insidePre = false
        var insideFigure = false
        var figureImgSrc: String? = null
        var figureImgAlt = ""
        var insideFigcaption = false
        val captionBuf = StringBuilder()

        var insideTable = false
        var insideTableCell = false
        var tableHasHeader = false
        val tableRows = mutableListOf<MutableList<String>>()
        val cellBuf = StringBuilder()

        val listStack = ArrayDeque<ListKind>()

        fun closeOpenInlineFramesToEnd() {
            val end = textBuf.length
            inlineStack.forEach { frame ->
                if (end > frame.startOffset) {
                    spansBuf += InlineSpan(
                        start = frame.startOffset,
                        end = end,
                        mark = frame.mark,
                        linkUrl = frame.linkUrl
                    )
                }
            }
        }

        fun reopenInlineFramesFromZero() {
            val reopened = inlineStack.map { it.copy(startOffset = 0) }
            inlineStack.clear()
            reopened.forEach { inlineStack.addLast(it) }
        }

        fun flushTextBlock(forceEmitEmpty: Boolean = false) {
            closeOpenInlineFramesToEnd()
            val str = textBuf.toString()
            if (str.isNotEmpty() || forceEmitEmpty) {
                blocks += DocBlock.TextBlock(
                    style = currentStyle,
                    align = currentAlign,
                    text = str,
                    spans = RichTextDocument.normalizeSpans(spansBuf, str.length)
                )
            }
            textBuf.setLength(0)
            spansBuf.clear()
            reopenInlineFramesFromZero()
            hasOpenTextBlock = false
            lastEventWasBr = false
        }

        fun appendInlineText(decoded: String) {
            if (decoded.isEmpty()) return
            if (insideFigcaption) {
                captionBuf.append(decoded)
                return
            }
            if (insideTable) {
                if (insideTableCell) {
                    cellBuf.append(decoded.replace(NEWLINE_RUN_REGEX, " "))
                }
                return
            }
            if (insidePre) {
                lastEventWasBr = false
                val normalized = decoded.replace("\r\n", "\n").replace('\r', '\n')
                val parts = normalized.split('\n')
                parts.forEachIndexed { idx, part ->
                    if (idx > 0) {
                        currentStyle = TextBlockStyle.CODE_BLOCK
                        currentAlign = TextAlignMode.START
                        flushTextBlock(forceEmitEmpty = true)
                    }
                    textBuf.append(part)
                    hasOpenTextBlock = true
                }
                return
            }

            val normalized = decoded.replace(NEWLINE_RUN_REGEX, " ")
            if (!hasOpenTextBlock && textBuf.isEmpty() && normalized.isBlank()) {
                // Skip pure indentation/newlines between top-level HTML blocks
                return
            }
            if (lastEventWasBr && textBuf.isEmpty()) {
                flushTextBlock(forceEmitEmpty = true)
            } else {
                lastEventWasBr = false
            }
            textBuf.append(normalized)
            hasOpenTextBlock = true
        }

        var cursor = 0
        for (match in TOKEN_REGEX.findAll(safeHtml)) {
            if (match.range.first > cursor) {
                val rawText = safeHtml.substring(cursor, match.range.first)
                appendInlineText(decodeEntities(rawText))
            }
            cursor = match.range.last + 1

            val isClosing = match.groupValues[1] == "/"
            val tag = match.groupValues[2].lowercase(Locale.US)
            val attrs = if (!isClosing) parseAttrs(match.groupValues[3]) else emptyMap()

            if (!isClosing) {
                when (tag) {
                    "h1", "h2", "h3", "h4", "h5", "h6" -> {
                        if (hasOpenTextBlock || textBuf.isNotEmpty()) flushTextBlock(forceEmitEmpty = false)
                        currentStyle = when (tag) {
                            "h1" -> TextBlockStyle.HEADING_1
                            "h2" -> TextBlockStyle.HEADING_2
                            else -> TextBlockStyle.HEADING_3
                        }
                        currentAlign = TextAlignMode.fromWire(attrs["data-align"])
                        hasOpenTextBlock = true
                        lastEventWasBr = false
                    }
                    "p", "div" -> {
                        if (insideTable || insideFigure) continue
                        if (hasOpenTextBlock || textBuf.isNotEmpty()) flushTextBlock(forceEmitEmpty = false)
                        currentStyle = TextBlockStyle.PARAGRAPH
                        currentAlign = TextAlignMode.fromWire(attrs["data-align"])
                        hasOpenTextBlock = true
                        lastEventWasBr = false
                    }
                    "blockquote" -> {
                        if (hasOpenTextBlock || textBuf.isNotEmpty()) flushTextBlock(forceEmitEmpty = false)
                        currentStyle = TextBlockStyle.BLOCKQUOTE
                        currentAlign = TextAlignMode.fromWire(attrs["data-align"])
                        hasOpenTextBlock = true
                        lastEventWasBr = false
                    }
                    "pre" -> {
                        if (hasOpenTextBlock || textBuf.isNotEmpty()) flushTextBlock(forceEmitEmpty = false)
                        insidePre = true
                        currentStyle = TextBlockStyle.CODE_BLOCK
                        currentAlign = TextAlignMode.START
                        hasOpenTextBlock = true
                        lastEventWasBr = false
                    }
                    "ul" -> {
                        if (hasOpenTextBlock || textBuf.isNotEmpty()) flushTextBlock(forceEmitEmpty = false)
                        listStack.addLast(ListKind.UL)
                    }
                    "ol" -> {
                        if (hasOpenTextBlock || textBuf.isNotEmpty()) flushTextBlock(forceEmitEmpty = false)
                        listStack.addLast(ListKind.OL)
                    }
                    "li" -> {
                        if (hasOpenTextBlock || textBuf.isNotEmpty()) flushTextBlock(forceEmitEmpty = false)
                        val checkedAttr = attrs["data-checked"]?.trim()?.lowercase(Locale.US)
                        currentStyle = when {
                            checkedAttr == "true" -> TextBlockStyle.CHECKLIST_DONE
                            checkedAttr == "false" -> TextBlockStyle.CHECKLIST_TODO
                            listStack.lastOrNull() == ListKind.OL -> TextBlockStyle.NUMBERED_LIST
                            else -> TextBlockStyle.BULLET_LIST
                        }
                        currentAlign = TextAlignMode.START
                        hasOpenTextBlock = true
                        lastEventWasBr = false
                    }
                    "br" -> {
                        if (insideTable && insideTableCell) {
                            cellBuf.append(' ')
                        } else if (insideFigcaption) {
                            captionBuf.append(' ')
                        } else {
                            if (textBuf.isNotEmpty() || lastEventWasBr) {
                                flushTextBlock(forceEmitEmpty = true)
                                hasOpenTextBlock = true
                            }
                            lastEventWasBr = true
                        }
                    }
                    "hr" -> {
                        if (hasOpenTextBlock || textBuf.isNotEmpty()) flushTextBlock(forceEmitEmpty = false)
                        inlineStack.clear()
                        currentStyle = TextBlockStyle.PARAGRAPH
                        currentAlign = TextAlignMode.START
                        blocks += DocBlock.DividerBlock()
                    }
                    "figure" -> {
                        if (hasOpenTextBlock || textBuf.isNotEmpty()) flushTextBlock(forceEmitEmpty = false)
                        insideFigure = true
                        figureImgSrc = null
                        figureImgAlt = ""
                        captionBuf.setLength(0)
                    }
                    "figcaption" -> {
                        if (insideFigure) {
                            insideFigcaption = true
                            captionBuf.setLength(0)
                        }
                    }
                    "img" -> {
                        val safeSrc = attrs["src"]?.let { HtmlSanitizer.sanitizeImageSrc(it) } ?: continue
                        val alt = attrs["alt"]?.let { decodeEntities(it) }.orEmpty()
                        if (insideFigure) {
                            figureImgSrc = safeSrc
                            figureImgAlt = alt
                        } else {
                            if (hasOpenTextBlock || textBuf.isNotEmpty()) flushTextBlock(forceEmitEmpty = false)
                            blocks += DocBlock.ImageBlock(src = safeSrc, alt = alt, caption = "")
                            currentStyle = TextBlockStyle.PARAGRAPH
                            currentAlign = TextAlignMode.START
                        }
                    }
                    "table" -> {
                        if (hasOpenTextBlock || textBuf.isNotEmpty()) flushTextBlock(forceEmitEmpty = false)
                        insideTable = true
                        tableHasHeader = false
                        tableRows.clear()
                    }
                    "tr" -> {
                        if (insideTable) tableRows.add(mutableListOf())
                    }
                    "th", "td" -> {
                        if (insideTable) {
                            if (tag == "th" && tableRows.size <= 1) tableHasHeader = true
                            if (tableRows.isEmpty()) tableRows.add(mutableListOf())
                            insideTableCell = true
                            cellBuf.setLength(0)
                        }
                    }
                    "b", "strong" -> inlineStack.addLast(
                        InlineFrame(tag = tag, mark = InlineMark.BOLD, startOffset = textBuf.length)
                    )
                    "i", "em" -> inlineStack.addLast(
                        InlineFrame(tag = tag, mark = InlineMark.ITALIC, startOffset = textBuf.length)
                    )
                    "u", "ins" -> inlineStack.addLast(
                        InlineFrame(tag = tag, mark = InlineMark.UNDERLINE, startOffset = textBuf.length)
                    )
                    "s", "strike", "del" -> inlineStack.addLast(
                        InlineFrame(tag = tag, mark = InlineMark.STRIKETHROUGH, startOffset = textBuf.length)
                    )
                    "code" -> {
                        if (!insidePre) {
                            inlineStack.addLast(
                                InlineFrame(tag = tag, mark = InlineMark.CODE, startOffset = textBuf.length)
                            )
                        }
                    }
                    "mark" -> inlineStack.addLast(
                        InlineFrame(tag = tag, mark = InlineMark.HIGHLIGHT, startOffset = textBuf.length)
                    )
                    "a" -> {
                        val safeHref = attrs["href"]?.let { HtmlSanitizer.sanitizeLinkHref(it) }
                        if (safeHref != null) {
                            inlineStack.addLast(
                                InlineFrame(tag = tag, linkUrl = safeHref, startOffset = textBuf.length)
                            )
                        }
                    }
                }
            } else {
                when (tag) {
                    "h1", "h2", "h3", "h4", "h5", "h6", "blockquote" -> {
                        flushTextBlock(forceEmitEmpty = textBuf.isEmpty())
                        currentStyle = TextBlockStyle.PARAGRAPH
                        currentAlign = TextAlignMode.START
                    }
                    "p", "div" -> {
                        if (insideTable || insideFigure) continue
                        if (hasOpenTextBlock) {
                            flushTextBlock(forceEmitEmpty = true)
                            currentStyle = TextBlockStyle.PARAGRAPH
                            currentAlign = TextAlignMode.START
                        }
                    }
                    "pre" -> {
                        if (hasOpenTextBlock) {
                            flushTextBlock(forceEmitEmpty = true)
                        }
                        insidePre = false
                        currentStyle = TextBlockStyle.PARAGRAPH
                        currentAlign = TextAlignMode.START
                    }
                    "li" -> {
                        flushTextBlock(forceEmitEmpty = true)
                        currentStyle = TextBlockStyle.PARAGRAPH
                        currentAlign = TextAlignMode.START
                    }
                    "ul", "ol" -> {
                        if (hasOpenTextBlock || textBuf.isNotEmpty()) flushTextBlock(forceEmitEmpty = false)
                        if (listStack.isNotEmpty()) listStack.removeLast()
                        currentStyle = TextBlockStyle.PARAGRAPH
                        currentAlign = TextAlignMode.START
                    }
                    "figcaption" -> {
                        insideFigcaption = false
                    }
                    "figure" -> {
                        val src = figureImgSrc
                        if (src != null) {
                            blocks += DocBlock.ImageBlock(
                                src = src,
                                alt = figureImgAlt,
                                caption = captionBuf.toString().trim()
                            )
                        }
                        insideFigure = false
                        insideFigcaption = false
                        figureImgSrc = null
                        figureImgAlt = ""
                        captionBuf.setLength(0)
                    }
                    "th", "td" -> {
                        if (insideTable && insideTableCell) {
                            tableRows.lastOrNull()?.add(cellBuf.toString().trim())
                            insideTableCell = false
                            cellBuf.setLength(0)
                        }
                    }
                    "table" -> {
                        if (insideTable) {
                            val nonEmptyRows = tableRows.filter { row -> row.isNotEmpty() || tableRows.size == 1 }
                            if (nonEmptyRows.isNotEmpty()) {
                                blocks += DocBlock.TableBlock(
                                    rows = nonEmptyRows,
                                    hasHeader = tableHasHeader
                                )
                            }
                        }
                        insideTable = false
                        insideTableCell = false
                        tableRows.clear()
                    }
                    "b", "strong", "i", "em", "u", "ins", "s", "strike", "del", "code", "mark", "a" -> {
                        if (tag == "code" && insidePre) continue
                        val idx = inlineStack.indexOfLast { it.tag == tag || isAliasMatch(it.tag, tag) }
                        if (idx >= 0) {
                            val frame = inlineStack.removeAt(idx)
                            val end = textBuf.length
                            if (end > frame.startOffset) {
                                spansBuf += InlineSpan(
                                    start = frame.startOffset,
                                    end = end,
                                    mark = frame.mark,
                                    linkUrl = frame.linkUrl
                                )
                            }
                        }
                    }
                }
            }
        }

        if (cursor < safeHtml.length) {
            appendInlineText(decodeEntities(safeHtml.substring(cursor)))
        }
        if (hasOpenTextBlock || textBuf.isNotEmpty()) {
            flushTextBlock(forceEmitEmpty = textBuf.isNotEmpty())
        }
        if (blocks.isEmpty()) {
            blocks += DocBlock.TextBlock()
        }
        return RichTextDocument(blocks).normalized()
    }

    fun toHtml(document: RichTextDocument): String {
        val doc = document.normalized()
        if (doc.blocks.size == 1) {
            val single = doc.blocks[0]
            if (single is DocBlock.TextBlock &&
                single.text.isEmpty() &&
                single.style == TextBlockStyle.PARAGRAPH &&
                single.align == TextAlignMode.START
            ) {
                return ""
            }
        }

        val out = StringBuilder()
        var i = 0
        while (i < doc.blocks.size) {
            when (val block = doc.blocks[i]) {
                is DocBlock.DividerBlock -> {
                    out.append("<hr>")
                    i++
                }
                is DocBlock.ImageBlock -> {
                    val safeSrc = HtmlSanitizer.sanitizeImageSrc(block.src)
                    if (safeSrc != null) {
                        val altAttr = block.alt.takeIf { it.isNotBlank() }?.let {
                            " alt=\"${HtmlSanitizer.escapeAttribute(it.take(200))}\""
                        }.orEmpty()
                        val imgTag = "<img src=\"${HtmlSanitizer.escapeAttribute(safeSrc)}\"$altAttr />"
                        if (block.caption.isNotBlank()) {
                            out.append("<figure>")
                                .append(imgTag)
                                .append("<figcaption>")
                                .append(HtmlSanitizer.escapeHtml(block.caption))
                                .append("</figcaption></figure>")
                        } else {
                            out.append("<p>").append(imgTag).append("</p>")
                        }
                    }
                    i++
                }
                is DocBlock.TableBlock -> {
                    out.append("<table>")
                    val rows = block.rows
                    if (rows.isNotEmpty()) {
                        val startBody = if (block.hasHeader) {
                            out.append("<thead><tr>")
                            rows[0].forEach { cell ->
                                out.append("<th>").append(HtmlSanitizer.escapeHtml(cell)).append("</th>")
                            }
                            out.append("</tr></thead>")
                            1
                        } else {
                            0
                        }
                        if (startBody < rows.size) {
                            out.append("<tbody>")
                            for (r in startBody until rows.size) {
                                out.append("<tr>")
                                rows[r].forEach { cell ->
                                    out.append("<td>").append(HtmlSanitizer.escapeHtml(cell)).append("</td>")
                                }
                                out.append("</tr>")
                            }
                            out.append("</tbody>")
                        }
                    }
                    out.append("</table>")
                    i++
                }
                is DocBlock.TextBlock -> {
                    when (block.style) {
                        TextBlockStyle.BULLET_LIST,
                        TextBlockStyle.CHECKLIST_TODO,
                        TextBlockStyle.CHECKLIST_DONE -> {
                            out.append("<ul>")
                            while (i < doc.blocks.size) {
                                val cur = doc.blocks[i] as? DocBlock.TextBlock ?: break
                                if (cur.style != TextBlockStyle.BULLET_LIST &&
                                    cur.style != TextBlockStyle.CHECKLIST_TODO &&
                                    cur.style != TextBlockStyle.CHECKLIST_DONE
                                ) break
                                when (cur.style) {
                                    TextBlockStyle.CHECKLIST_DONE -> out.append("<li data-checked=\"true\">")
                                    TextBlockStyle.CHECKLIST_TODO -> out.append("<li data-checked=\"false\">")
                                    else -> out.append("<li>")
                                }
                                out.append(serializeInline(cur.text, cur.spans)).append("</li>")
                                i++
                            }
                            out.append("</ul>")
                        }
                        TextBlockStyle.NUMBERED_LIST -> {
                            out.append("<ol>")
                            while (i < doc.blocks.size) {
                                val cur = doc.blocks[i] as? DocBlock.TextBlock ?: break
                                if (cur.style != TextBlockStyle.NUMBERED_LIST) break
                                out.append("<li>").append(serializeInline(cur.text, cur.spans)).append("</li>")
                                i++
                            }
                            out.append("</ol>")
                        }
                        TextBlockStyle.CODE_BLOCK -> {
                            out.append("<pre><code>")
                            var firstLine = true
                            while (i < doc.blocks.size) {
                                val cur = doc.blocks[i] as? DocBlock.TextBlock ?: break
                                if (cur.style != TextBlockStyle.CODE_BLOCK) break
                                if (!firstLine) out.append('\n')
                                firstLine = false
                                out.append(HtmlSanitizer.escapeHtml(cur.text))
                                i++
                            }
                            out.append("</code></pre>")
                        }
                        else -> {
                            val tag = when (block.style) {
                                TextBlockStyle.HEADING_1 -> "h1"
                                TextBlockStyle.HEADING_2 -> "h2"
                                TextBlockStyle.HEADING_3 -> "h3"
                                TextBlockStyle.BLOCKQUOTE -> "blockquote"
                                else -> "p"
                            }
                            val alignAttr = if (block.align != TextAlignMode.START) {
                                " data-align=\"${block.align.wire}\""
                            } else ""
                            val inner = serializeInline(block.text, block.spans).ifEmpty {
                                if (tag == "p") "<br>" else ""
                            }
                            out.append('<').append(tag).append(alignAttr).append('>')
                                .append(inner)
                                .append("</").append(tag).append('>')
                            i++
                        }
                    }
                }
            }
        }
        return HtmlSanitizer.sanitize(out.toString())
    }

    internal fun serializeInline(text: String, spans: List<InlineSpan>): String {
        if (text.isEmpty()) return ""
        val normalized = RichTextDocument.normalizeSpans(spans, text.length)
        if (normalized.isEmpty()) return HtmlSanitizer.escapeHtml(text)

        val boundaries = sortedSetOf(0, text.length)
        normalized.forEach {
            boundaries += it.start
            boundaries += it.end
        }
        val pts = boundaries.toIntArray()
        val activeStack = mutableListOf<ActiveTagRange>()
        val out = StringBuilder(text.length + normalized.size * 12)

        for (segIdx in 0 until pts.size - 1) {
            val pos = pts[segIdx]
            val nextPos = pts[segIdx + 1]

            // Close any tags that ended at or before pos, preserving LIFO validity
            val earliestClosingIdx = activeStack.indexOfFirst { it.end <= pos }
            if (earliestClosingIdx >= 0) {
                val surviving = mutableListOf<ActiveTagRange>()
                for (idx in activeStack.lastIndex downTo earliestClosingIdx) {
                    val removed = activeStack.removeAt(idx)
                    out.append(closeTag(removed.kind))
                    if (removed.end > pos) {
                        surviving += removed
                    }
                }
                surviving.sortedWith(
                    compareBy<ActiveTagRange> { it.kind }.thenByDescending { it.end }
                ).forEach { item ->
                    out.append(openTag(item.kind))
                    activeStack.add(item)
                }
            }

            // Open any new spans starting at pos
            val starting = normalized
                .filter { it.start == pos }
                .mapNotNull { span ->
                    val kind: InlineKind? = when {
                        span.linkUrl != null -> HtmlSanitizer.sanitizeLinkHref(span.linkUrl)?.let { InlineKind.Link(it) }
                        span.mark != null -> InlineKind.Mark(span.mark)
                        else -> null
                    }
                    kind?.let { ActiveTagRange(it, span.end) }
                }
                .sortedWith(compareBy<ActiveTagRange> { it.kind }.thenByDescending { it.end })

            starting.forEach { item ->
                if (activeStack.none { it.kind == item.kind }) {
                    out.append(openTag(item.kind))
                    activeStack.add(item)
                }
            }

            out.append(HtmlSanitizer.escapeHtml(text.substring(pos, nextPos)))
        }

        for (idx in activeStack.lastIndex downTo 0) {
            out.append(closeTag(activeStack[idx].kind))
        }
        return out.toString()
    }

    private fun openTag(kind: InlineKind): String = when (kind) {
        is InlineKind.Mark -> when (kind.mark) {
            InlineMark.BOLD -> "<b>"
            InlineMark.ITALIC -> "<i>"
            InlineMark.UNDERLINE -> "<u>"
            InlineMark.STRIKETHROUGH -> "<s>"
            InlineMark.CODE -> "<code>"
            InlineMark.HIGHLIGHT -> "<mark>"
        }
        is InlineKind.Link -> "<a href=\"${HtmlSanitizer.escapeAttribute(kind.url)}\" rel=\"noopener noreferrer\">"
    }

    private fun closeTag(kind: InlineKind): String = when (kind) {
        is InlineKind.Mark -> when (kind.mark) {
            InlineMark.BOLD -> "</b>"
            InlineMark.ITALIC -> "</i>"
            InlineMark.UNDERLINE -> "</u>"
            InlineMark.STRIKETHROUGH -> "</s>"
            InlineMark.CODE -> "</code>"
            InlineMark.HIGHLIGHT -> "</mark>"
        }
        is InlineKind.Link -> "</a>"
    }

    private fun isAliasMatch(openTag: String, closeTag: String): Boolean = when (openTag) {
        "b", "strong" -> closeTag == "b" || closeTag == "strong"
        "i", "em" -> closeTag == "i" || closeTag == "em"
        "u", "ins" -> closeTag == "u" || closeTag == "ins"
        "s", "strike", "del" -> closeTag == "s" || closeTag == "strike" || closeTag == "del"
        else -> openTag == closeTag
    }

    private fun parseAttrs(rawAttrs: String): Map<String, String> {
        if (rawAttrs.isBlank()) return emptyMap()
        val out = linkedMapOf<String, String>()
        for (m in ATTR_REGEX.findAll(rawAttrs)) {
            val name = m.groupValues[1].lowercase(Locale.US)
            val valStr = m.groupValues[2].ifEmpty { m.groupValues[3].ifEmpty { m.groupValues[4] } }
            out[name] = valStr
        }
        return out
    }

    private fun decodeEntities(input: String): String {
        if (!input.contains('&')) return input
        var s = input
            .replace("&nbsp;", " ")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
        s = NUMERIC_DEC_REGEX.replace(s) { m ->
            m.groupValues[1].toIntOrNull()?.takeIf { it in 1..0x10FFFF }?.toChar()?.toString() ?: m.value
        }
        s = NUMERIC_HEX_REGEX.replace(s) { m ->
            m.groupValues[1].toIntOrNull(16)?.takeIf { it in 1..0x10FFFF }?.toChar()?.toString() ?: m.value
        }
        return s
    }
}
