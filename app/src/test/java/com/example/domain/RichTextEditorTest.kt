package com.example.domain

import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RichTextEditorTest {

    @Test
    fun htmlSanitizer_stripsExecutableScriptsEventHandlersAndJavascriptUrls() {
        val dirty = """
            <h1>Quarterly Notes</h1>
            <scr<script>ipt>alert(1)</script>
            <img src="javascript:alert(2)" onerror="steal()" />
            <svg onload="evil()"><circle r="10"/></svg>
            <a href="JaVaScRiPt:alert(3)" onclick="hack()">Bad Link</a>
            <a href="https://lumen.com/docs" onclick="hack()">Good Link</a>
            <p data-align="center" style="color:red"><strong>Clean</strong> text</p>
        """.trimIndent()

        val cleaned = HtmlSanitizer.sanitize(dirty)
        assertTrue(cleaned.contains("<h1>Quarterly Notes</h1>"))
        assertTrue(cleaned.contains("Clean"))
        assertTrue(cleaned.contains("href=\"https://lumen.com/docs\""))
        assertTrue(cleaned.contains("data-align=\"center\""))

        assertFalse(cleaned.contains("<script", ignoreCase = true))
        assertFalse(cleaned.contains("onerror", ignoreCase = true))
        assertFalse(cleaned.contains("onclick", ignoreCase = true))
        assertFalse(cleaned.contains("<svg", ignoreCase = true))
        assertFalse(cleaned.contains("javascript:", ignoreCase = true))
        assertFalse(cleaned.contains("style=", ignoreCase = true))
    }

    @Test
    fun richTextCodec_roundTripsHeadingsInlineMarksChecklistsTablesAndLinks() {
        val rawHtml = """
            <h1>Launch Plan</h1>
            <p data-align="center">Prepare <b>bold</b> and <i>italic</i> notes with <a href="https://lumen.com">Lumen</a>.</p>
            <ul data-type="taskList">
              <li data-checked="true">Finalize schema</li>
              <li data-checked="false">Share deck</li>
            </ul>
            <table><tr><th>Owner</th><th>Status</th></tr><tr><td>Ava</td><td>Ready</td></tr></table>
        """.trimIndent()

        val doc = RichTextCodec.fromHtml(rawHtml)
        assertTrue(doc.blocks.any { it is DocBlock.TextBlock && it.style == TextBlockStyle.HEADING_1 && it.text == "Launch Plan" })
        assertTrue(doc.blocks.any { it is DocBlock.TextBlock && it.style == TextBlockStyle.CHECKLIST_DONE && it.text == "Finalize schema" })
        assertTrue(doc.blocks.any { it is DocBlock.TextBlock && it.style == TextBlockStyle.CHECKLIST_TODO && it.text == "Share deck" })
        assertTrue(doc.blocks.any { it is DocBlock.TableBlock && it.rows.size == 2 && it.rows[1][0] == "Ava" })

        val reserialized = RichTextCodec.toHtml(doc)
        val reparsed = RichTextCodec.fromHtml(reserialized)
        assertEquals(doc.headings().map { it.title }, reparsed.headings().map { it.title })
        assertEquals(doc.stats().checklistDone, reparsed.stats().checklistDone)
        assertEquals(doc.stats().checklistTotal, reparsed.stats().checklistTotal)
    }

    @Test
    fun controller_supportsFormattingChecklistUndoRedoAndFindReplace() {
        val controller = RichTextEditorController("<p>Hello world</p>")
        val firstSectionIdx = controller.snapshot().segments
            .filterIsInstance<DocumentSegment.TextSection>()
            .first()
            .firstBlockIndex

        // Toggle bold on "world"
        controller.setSectionSelection(firstSectionIdx, TextRange(6, 11))
        val (boldSnap, changedBold) = controller.toggleInlineMark(InlineMark.BOLD)
        assertTrue(changedBold)
        assertTrue(InlineMark.BOLD in boldSnap.activeMarks)
        assertTrue(boldSnap.html.contains("<b>world</b>") || boldSnap.html.contains("<strong>world</strong>"))

        // Toggle heading style
        val (h1Snap, changedStyle) = controller.toggleBlockStyle(TextBlockStyle.HEADING_1)
        assertTrue(changedStyle)
        assertEquals(TextBlockStyle.HEADING_1, h1Snap.activeBlockStyle)
        assertTrue(h1Snap.html.contains("<h1>"))

        // Undo & Redo
        assertTrue(h1Snap.canUndo)
        val afterUndo = controller.undo()
        assertEquals(TextBlockStyle.PARAGRAPH, afterUndo.activeBlockStyle)
        assertTrue(afterUndo.canRedo)
        val afterRedo = controller.redo()
        assertEquals(TextBlockStyle.HEADING_1, afterRedo.activeBlockStyle)

        // Add checklist block and toggle checked state
        val afterChecklist = controller.insertBlockAfterCursor(
            DocBlock.TextBlock(style = TextBlockStyle.CHECKLIST_TODO, text = "Review with John")
        )
        val checkBlockIdx = afterChecklist.document.blocks.indexOfFirst {
            it is DocBlock.TextBlock && it.text == "Review with John"
        }
        assertTrue(checkBlockIdx >= 0)
        val (toggledSnap, toggledChanged) = controller.toggleChecklistBlock(checkBlockIdx)
        assertTrue(toggledChanged)
        assertEquals(1, toggledSnap.stats.checklistDone)

        // Find and Replace
        val matches = controller.findMatches("world")
        assertEquals(1, matches.size)
        val (replacedSnap, replacedCount) = controller.replaceAll("world", "Lumen")
        assertEquals(1, replacedCount)
        assertTrue(replacedSnap.html.contains("Lumen"))
        assertFalse(replacedSnap.html.contains("world"))
    }
}
