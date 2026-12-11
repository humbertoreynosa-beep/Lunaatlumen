package com.example.domain

import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

enum class TextBlockStyle {
    PARAGRAPH,
    HEADING_1,
    HEADING_2,
    HEADING_3,
    BULLET_LIST,
    NUMBERED_LIST,
    CHECKLIST_TODO,
    CHECKLIST_DONE,
    BLOCKQUOTE,
    CODE_BLOCK;

    val isHeading: Boolean
        get() = this == HEADING_1 || this == HEADING_2 || this == HEADING_3

    val isListLike: Boolean
        get() = this == BULLET_LIST ||
            this == NUMBERED_LIST ||
            this == CHECKLIST_TODO ||
            this == CHECKLIST_DONE

    val isChecklist: Boolean
        get() = this == CHECKLIST_TODO || this == CHECKLIST_DONE
}

enum class TextAlignMode(val wire: String) {
    START("left"),
    CENTER("center"),
    END("right");

    companion object {
        fun fromWire(value: String?): TextAlignMode = when (value?.trim()?.lowercase()) {
            "center" -> CENTER
            "right", "end" -> END
            else -> START
        }
    }
}

enum class InlineMark {
    BOLD,
    ITALIC,
    UNDERLINE,
    STRIKETHROUGH,
    CODE,
    HIGHLIGHT
}

data class InlineSpan(
    val start: Int,
    val end: Int,
    val mark: InlineMark? = null,
    val linkUrl: String? = null
) {
    init {
        require(mark != null || !linkUrl.isNullOrBlank()) {
            "InlineSpan must specify either a mark or a linkUrl"
        }
    }
}

sealed interface DocBlock {
    val id: String

    data class TextBlock(
        override val id: String = RichTextDocument.newBlockId(),
        val style: TextBlockStyle = TextBlockStyle.PARAGRAPH,
        val align: TextAlignMode = TextAlignMode.START,
        val text: String = "",
        val spans: List<InlineSpan> = emptyList()
    ) : DocBlock

    data class DividerBlock(
        override val id: String = RichTextDocument.newBlockId()
    ) : DocBlock

    data class ImageBlock(
        override val id: String = RichTextDocument.newBlockId(),
        val src: String,
        val alt: String = "",
        val caption: String = ""
    ) : DocBlock

    data class TableBlock(
        override val id: String = RichTextDocument.newBlockId(),
        val rows: List<List<String>>,
        val hasHeader: Boolean = true
    ) : DocBlock
}

data class DocumentHeading(
    val blockIndex: Int,
    val level: Int,
    val title: String
)

data class DocumentStats(
    val wordCount: Int,
    val charCount: Int,
    val readingMinutes: Int,
    val headingCount: Int,
    val checklistDone: Int,
    val checklistTotal: Int
)

data class RichTextDocument(
    val blocks: List<DocBlock> = listOf(DocBlock.TextBlock())
) {
    fun normalized(): RichTextDocument {
        val cleaned = blocks.map { block ->
            when (block) {
                is DocBlock.TextBlock -> {
                    val cleanText = block.text.replace("\r", "").replace('\n', ' ')
                    block.copy(
                        text = cleanText,
                        spans = normalizeSpans(block.spans, cleanText.length)
                    )
                }
                is DocBlock.TableBlock -> {
                    val normalizedRows = if (block.rows.isEmpty()) {
                        listOf(listOf("", ""), listOf("", ""))
                    } else {
                        val cols = block.rows.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: 1
                        block.rows.map { row ->
                            List(cols) { idx -> row.getOrElse(idx) { "" } }
                        }
                    }
                    block.copy(rows = normalizedRows)
                }
                is DocBlock.ImageBlock -> block
                is DocBlock.DividerBlock -> block
            }
        }
        val ensured = if (cleaned.any { it is DocBlock.TextBlock }) {
            cleaned
        } else {
            cleaned + DocBlock.TextBlock()
        }
        return RichTextDocument(ensured)
    }

    fun headings(): List<DocumentHeading> = buildList {
        blocks.forEachIndexed { idx, block ->
            if (block is DocBlock.TextBlock && block.style.isHeading && block.text.isNotBlank()) {
                val lvl = when (block.style) {
                    TextBlockStyle.HEADING_1 -> 1
                    TextBlockStyle.HEADING_2 -> 2
                    else -> 3
                }
                add(DocumentHeading(blockIndex = idx, level = lvl, title = block.text.trim()))
            }
        }
    }

    fun stats(): DocumentStats {
        var chars = 0
        var words = 0
        var headingCount = 0
        var checklistDone = 0
        var checklistTotal = 0

        blocks.forEach { block ->
            when (block) {
                is DocBlock.TextBlock -> {
                    chars += block.text.length
                    if (block.text.isNotBlank()) {
                        words += block.text.trim().split(WHITESPACE_REGEX).size
                    }
                    if (block.style.isHeading && block.text.isNotBlank()) headingCount++
                    if (block.style == TextBlockStyle.CHECKLIST_DONE) {
                        checklistTotal++
                        checklistDone++
                    } else if (block.style == TextBlockStyle.CHECKLIST_TODO) {
                        checklistTotal++
                    }
                }
                is DocBlock.TableBlock -> {
                    block.rows.forEach { row ->
                        row.forEach { cell ->
                            chars += cell.length
                            if (cell.isNotBlank()) words += cell.trim().split(WHITESPACE_REGEX).size
                        }
                    }
                }
                is DocBlock.ImageBlock -> {
                    if (block.caption.isNotBlank()) {
                        chars += block.caption.length
                        words += block.caption.trim().split(WHITESPACE_REGEX).size
                    }
                }
                is DocBlock.DividerBlock -> Unit
            }
        }

        return DocumentStats(
            wordCount = words,
            charCount = chars,
            readingMinutes = max(1, (words / 200f).roundToInt()),
            headingCount = headingCount,
            checklistDone = checklistDone,
            checklistTotal = checklistTotal
        )
    }

    companion object {
        private val WHITESPACE_REGEX = Regex("""\s+""")

        fun newBlockId(): String = UUID.randomUUID().toString()

        fun normalizeSpans(spans: List<InlineSpan>, textLength: Int): List<InlineSpan> {
            if (textLength <= 0 || spans.isEmpty()) return emptyList()
            val clamped = spans.mapNotNull { s ->
                val st = s.start.coerceIn(0, textLength)
                val en = s.end.coerceIn(0, textLength)
                val cleanUrl = s.linkUrl?.trim()?.takeIf { it.isNotEmpty() }
                if (en <= st || (s.mark == null && cleanUrl == null)) {
                    null
                } else {
                    s.copy(start = st, end = en, linkUrl = cleanUrl)
                }
            }
            if (clamped.isEmpty()) return emptyList()

            val grouped = clamped.groupBy { it.mark to it.linkUrl }
            val merged = mutableListOf<InlineSpan>()
            for ((key, group) in grouped) {
                val sorted = group.sortedWith(compareBy<InlineSpan> { it.start }.thenBy { it.end })
                var curStart = sorted[0].start
                var curEnd = sorted[0].end
                for (i in 1 until sorted.size) {
                    val item = sorted[i]
                    if (item.start <= curEnd) {
                        curEnd = maxOf(curEnd, item.end)
                    } else {
                        merged += InlineSpan(curStart, curEnd, key.first, key.second)
                        curStart = item.start
                        curEnd = item.end
                    }
                }
                merged += InlineSpan(curStart, curEnd, key.first, key.second)
            }
            return merged.sortedWith(
                compareBy<InlineSpan> { it.start }
                    .thenBy { it.end }
                    .thenBy { it.mark?.ordinal ?: 99 }
                    .thenBy { it.linkUrl.orEmpty() }
            )
        }
    }
}
