package com.example.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

/**
 * Lightweight, zero-offset-shift syntax highlighter for the Luna.OsX Code Editor.
 */
fun syntaxHighlightTransformation(lang: String, isDark: Boolean): VisualTransformation {
    val cleanLang = lang.trim().lowercase()
    return VisualTransformation { text ->
        TransformedText(
            highlightCodeAnnotated(text, cleanLang, isDark),
            OffsetMapping.Identity
        )
    }
}

private val KEYWORDS_BY_LANG = mapOf(
    "kt" to setOf(
        "package", "import", "class", "interface", "object", "data", "sealed", "enum",
        "fun", "val", "var", "if", "else", "when", "for", "while", "return", "suspend",
        "private", "public", "internal", "override", "true", "false", "null", "try", "catch"
    ),
    "js" to setOf(
        "const", "let", "var", "function", "return", "if", "else", "for", "while",
        "async", "await", "import", "export", "from", "class", "new", "true", "false", "null",
        "try", "catch", "switch", "case", "break"
    ),
    "py" to setOf(
        "def", "class", "return", "if", "elif", "else", "for", "while", "in", "import",
        "from", "as", "with", "try", "except", "True", "False", "None", "and", "or", "not", "async", "await"
    ),
    "sh" to setOf(
        "if", "then", "else", "fi", "for", "in", "do", "done", "export", "alias", "macro",
        "echo", "grep", "awk", "sed", "jq", "diff", "ext", "git", "app", "sandbox"
    ),
    "css" to setOf(
        "color", "background", "display", "flex", "grid", "padding", "margin", "border",
        "font", "width", "height", "position", "absolute", "relative", "important"
    )
)

private val STRING_REGEX = Regex("""\"([^\"\\]|\\.)*\"|'([^'\\]|\\.)*'""")
private val COMMENT_SLASH_REGEX = Regex("""//.*$|/\*[\s\S]*?\*/""", RegexOption.MULTILINE)
private val COMMENT_HASH_REGEX = Regex("""#.*$""", RegexOption.MULTILINE)
private val HTML_TAG_REGEX = Regex("""</?[A-Za-z][A-Za-z0-9:-]*|/?>""")
private val NUMBER_REGEX = Regex("""\b\d+(?:\.\d+)?\b""")
private val IDENT_REGEX = Regex("""\b[A-Za-z_][A-Za-z0-9_]*\b""")
private val JSON_KEY_REGEX = Regex("""\"([^\"\\]|\\.)*\"(?=\s*:)""")

private fun highlightCodeAnnotated(source: AnnotatedString, lang: String, isDark: Boolean): AnnotatedString {
    val raw = source.text
    if (raw.isEmpty() || raw.length > 24_000) return source

    val keywordColor = if (isDark) Color(0xFFB388FF) else Color(0xFF6200EA)
    val stringColor = if (isDark) Color(0xFF69F0AE) else Color(0xFF00796B)
    val commentColor = if (isDark) Color(0xFF7B8AA8) else Color(0xFF607D8B)
    val numberColor = if (isDark) Color(0xFFFFB74D) else Color(0xFFD84315)
    val tagColor = if (isDark) Color(0xFF40C4FF) else Color(0xFF0277BD)

    val builder = AnnotatedString.Builder(raw)

    // 1. Numbers
    NUMBER_REGEX.findAll(raw).forEach { m ->
        builder.addStyle(SpanStyle(color = numberColor), m.range.first, m.range.last + 1)
    }

    // 2. Keywords / HTML tags / Markdown headers
    when (lang) {
        "html", "htm", "xml" -> {
            HTML_TAG_REGEX.findAll(raw).forEach { m ->
                builder.addStyle(
                    SpanStyle(color = tagColor, fontWeight = FontWeight.SemiBold),
                    m.range.first,
                    m.range.last + 1
                )
            }
        }
        "md" -> {
            Regex("""^#{1,6}\s+.*$""", RegexOption.MULTILINE).findAll(raw).forEach { m ->
                builder.addStyle(
                    SpanStyle(color = tagColor, fontWeight = FontWeight.Bold),
                    m.range.first,
                    m.range.last + 1
                )
            }
        }
        else -> {
            val kwSet = KEYWORDS_BY_LANG[lang].orEmpty()
            if (kwSet.isNotEmpty()) {
                IDENT_REGEX.findAll(raw).forEach { m ->
                    if (m.value in kwSet) {
                        builder.addStyle(
                            SpanStyle(color = keywordColor, fontWeight = FontWeight.SemiBold),
                            m.range.first,
                            m.range.last + 1
                        )
                    }
                }
            }
        }
    }

    // 3. Strings (and JSON property keys)
    STRING_REGEX.findAll(raw).forEach { m ->
        builder.addStyle(SpanStyle(color = stringColor), m.range.first, m.range.last + 1)
    }
    if (lang == "json") {
        JSON_KEY_REGEX.findAll(raw).forEach { m ->
            builder.addStyle(
                SpanStyle(color = tagColor, fontWeight = FontWeight.Medium),
                m.range.first,
                m.range.last + 1
            )
        }
    }

    // 4. Comments always win visually over inner tokens
    val commentPattern = when (lang) {
        "py", "sh" -> COMMENT_HASH_REGEX
        "html", "htm", "xml" -> Regex("""<!--[\s\S]*?-->""")
        else -> COMMENT_SLASH_REGEX
    }
    commentPattern.findAll(raw).forEach { m ->
        builder.addStyle(
            SpanStyle(color = commentColor, fontStyle = FontStyle.Italic),
            m.range.first,
            m.range.last + 1
        )
    }

    return builder.toAnnotatedString()
}
