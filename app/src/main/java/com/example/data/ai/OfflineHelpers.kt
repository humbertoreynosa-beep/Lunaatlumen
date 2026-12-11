package com.example.data.ai

import com.example.data.model.SheetCell
import com.example.domain.FormulaEngine
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

object OfflineHelpers {
    private val STOP_WORDS = setOf(
        "a", "an", "the", "and", "or", "but", "if", "of", "to", "in", "on", "at", "for", "with",
        "by", "from", "as", "is", "are", "was", "were", "be", "been", "it", "this", "that",
        "these", "those", "i", "you", "he", "she", "we", "they", "my", "your", "our", "their",
        "its", "not", "no", "so", "do", "does", "did", "have", "has", "had", "will", "would",
        "can", "could", "should", "may", "might", "there", "here", "what", "which", "who",
        "whom", "when", "where", "why", "how", "all", "any", "each", "more", "most", "other",
        "some", "such", "than", "too", "very", "just", "about", "into", "over", "after", "before"
    )

    fun sentences(text: String): List<String> {
        val cleaned = text.replace(Regex("""\s+"""), " ").trim()
        if (cleaned.isEmpty()) return emptyList()
        return Regex("""[^.!?]+[.!?]+["')\]]*|[^.!?]+$""")
            .findAll(cleaned)
            .map { it.value.trim() }
            .filter { it.length > 2 }
            .toList()
    }

    fun summary(text: String, maxSentences: Int = 3): String {
        val ss = sentences(text)
        if (ss.isEmpty()) return "(nothing to summarize)"
        if (ss.size <= maxSentences) return ss.joinToString(" ")
        val wordRegex = Regex("""[a-z\u00c0-\u024f']+""")
        val freq = mutableMapOf<String, Int>()
        wordRegex.findAll(text.lowercase()).forEach { m ->
            val w = m.value
            if (w.length > 2 && w !in STOP_WORDS) {
                freq[w] = (freq[w] ?: 0) + 1
            }
        }
        val scored = ss.mapIndexed { idx, s ->
            val words = wordRegex.findAll(s.lowercase()).map { it.value }.toList()
            val sumFreq = words.sumOf { freq[it] ?: 0 }.toDouble()
            val score = sumFreq / sqrt(words.size + 1.0) + (if (idx == 0) 1.0 else 0.0)
            Triple(idx, s, score)
        }
        return scored.sortedByDescending { it.third }
            .take(maxSentences)
            .sortedBy { it.first }
            .joinToString("\n") { "• ${it.second}" }
    }

    fun countStats(text: String): String {
        val words = Regex("""\S+""").findAll(text.trim()).count()
        val ss = sentences(text).size
        val mins = max(1, (words / 230.0).roundToInt())
        return "$words words · ${text.length} characters · $ss sentences · ~$mins min read"
    }

    fun grammarCleanup(text: String): String {
        var t = text
            .replace(Regex("""[ \t]{2,}"""), " ")
            .replace(Regex("""\s+([,.;:!?])"""), "$1")
            .replace(Regex("""([,.;:!?])(?=[A-Za-z])"""), "$1 ")
            .replace(Regex("""\bi\b"""), "I")
        t = Regex("""(^|[.!?]\s+)([a-z])""").replace(t) { m ->
            m.groupValues[1] + m.groupValues[2].uppercase()
        }
        t = Regex("""\b(\w+) \1\b""", RegexOption.IGNORE_CASE).replace(t) { m ->
            m.groupValues[1]
        }
        return t
    }

    fun formulaFromWords(
        description: String,
        cells: Map<String, SheetCell>,
        selCol: Int,
        selRow: Int,
        anchorCol: Int,
        anchorRow: Int
    ): String {
        val d = description.lowercase()
        val fn = when {
            Regex("""aver|mean""").containsMatchIn(d) -> "AVERAGE"
            Regex("""\bmin|small|low""").containsMatchIn(d) -> "MIN"
            Regex("""\bmax|larg|high|big""").containsMatchIn(d) -> "MAX"
            Regex("""count|how many|number of""").containsMatchIn(d) -> "COUNT"
            Regex("""median""").containsMatchIn(d) -> "MEDIAN"
            Regex("""product|multipl""").containsMatchIn(d) -> "PRODUCT"
            else -> "SUM"
        }

        var rng = Regex("""\$?[A-Za-z]{1,2}\$?\d+\s*:\s*\$?[A-Za-z]{1,2}\$?\d+""")
            .find(description)?.value

        if (rng == null) {
            val colMatch = Regex("""column\s+([a-z]{1,2})\b""").find(d)
            if (colMatch != null) {
                val colStr = colMatch.groupValues[1].uppercase()
                var lastRow = 1
                for ((k, cell) in cells) {
                    val coord = FormulaEngine.parseRef(k)
                    if (coord != null && FormulaEngine.colName(coord.col) == colStr && cell.v.isNotEmpty()) {
                        lastRow = max(lastRow, coord.row + 1)
                    }
                }
                rng = "${colStr}2:${colStr}$lastRow"
            }
        }

        if (rng == null) {
            val r0 = minOf(anchorRow, selRow)
            val r1 = maxOf(anchorRow, selRow)
            val c0 = minOf(anchorCol, selCol)
            val c1 = maxOf(anchorCol, selCol)
            rng = if (r0 != r1 || c0 != c1) {
                "${FormulaEngine.refName(c0, r0)}:${FormulaEngine.refName(c1, r1)}"
            } else {
                var r = selRow - 1
                val cache = FormulaEngine.evaluateAll(cells)
                while (r >= 0 && cache[FormulaEngine.refName(selCol, r)] is Number) r--
                if (r < selRow - 1) {
                    "${FormulaEngine.refName(selCol, r + 1)}:${FormulaEngine.refName(selCol, selRow - 1)}"
                } else {
                    "${FormulaEngine.refName(selCol, 0)}:${FormulaEngine.refName(selCol, max(0, selRow - 1))}"
                }
            }
        }

        return "=$fn(${rng.replace(Regex("""\s"""), "").uppercase()})"
    }

    fun outlineSkeleton(topic: String): String {
        val t = topic.trim().ifEmpty { "Your topic" }
        return "# $t\n- Why it matters\n# The problem\n- What is broken today\n- Who feels it most\n# Our approach\n- Key idea\n- How it works\n# Plan\n- Milestones\n- Resources\n# Next steps\n- Decisions needed\n- Owners and dates"
    }

    fun emailTemplate(prompt: String): String {
        val t = prompt.trim().ifEmpty { "a quick update" }
        val cap = t.replaceFirstChar { it.uppercase() }.take(60)
        return "Subject: $cap\n\nHi,\n\nI wanted to reach out about $t.\n\n[Add the key details here.]\n\nLet me know what you think.\n\nBest regards,"
    }

    fun explainCodeOverview(code: String, lang: String): String {
        val lines = code.lines().size
        val fns = Regex("""function\s+([\w$]+)|([\w$]+)\s*=\s*(?:async\s*)?\([^)]*\)\s*=>|^\s*def\s+(\w+)""", RegexOption.MULTILINE)
            .findAll(code)
            .mapNotNull { m ->
                m.groupValues[1].ifEmpty { m.groupValues[2].ifEmpty { m.groupValues[3] } }.takeIf { it.isNotEmpty() }
            }
            .distinct()
            .take(12)
            .toList()
        val tags = if (lang == "html") {
            Regex("""<([a-z][\w-]*)""", RegexOption.IGNORE_CASE)
                .findAll(code)
                .map { it.groupValues[1].lowercase() }
                .distinct()
                .take(15)
                .toList()
        } else emptyList()

        return buildString {
            append("Offline overview (${lang.uppercase()}):\n")
            append("• $lines lines, ${code.length} characters\n")
            if (fns.isNotEmpty()) append("• Functions: ${fns.joinToString(", ")}\n")
            if (tags.isNotEmpty()) append("• HTML elements: ${tags.joinToString(", ")}\n")
            if (Regex("""fetch\(|XMLHttpRequest""").containsMatchIn(code)) {
                append("• Makes network requests\n")
            }
            if (Regex("""addEventListener|onclick""", RegexOption.IGNORE_CASE).containsMatchIn(code)) {
                append("• Handles user events\n")
            }
            append("\nUse Luna Core actions above for full plain-language analysis.")
        }
    }
}
