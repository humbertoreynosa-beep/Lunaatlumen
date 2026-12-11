package com.example.domain.lunajs

enum class TokType { NUM, STR, TEMPLATE, IDENT, KEYWORD, PUNCT, REGEX, EOF }

class Token(val type: TokType, val text: String, val line: Int, val col: Int, val nl: Boolean) {
    var num: Double = 0.0
    var parts: List<String> = emptyList()
    var exprs: List<String> = emptyList()
    var exprLines: List<Int> = emptyList()
    var flags: String = ""
    override fun toString() = "$type($text)"
}

class JsSyntaxError(message: String, val line: Int, val col: Int) : RuntimeException(message, null, false, false)

/** Tokenizer for the LunaJs JavaScript subset. */
object Lexer {
    private val KEYWORDS = setOf(
        "var", "let", "const", "function", "return", "if", "else", "for", "while", "do", "break", "continue",
        "new", "delete", "typeof", "instanceof", "in", "class", "extends", "super", "this", "null", "true", "false",
        "throw", "try", "catch", "finally", "switch", "case", "default", "void", "import", "export", "yield"
    )
    private val PUNCTS = listOf(
        ">>>=", "...", "===", "!==", "**=", "<<=", ">>=", ">>>", "&&=", "||=", "??=",
        "=>", "==", "!=", "<=", ">=", "&&", "||", "??", "?.", "++", "--", "+=", "-=", "*=", "/=", "%=", "&=", "|=", "^=", "<<", ">>", "**",
        "{", "}", "(", ")", "[", "]", ";", ",", "<", ">", "+", "-", "*", "/", "%", "&", "|", "^", "!", "~", "?", ":", "=", ".", "@"
    )

    fun tokenize(src: String, firstLine: Int = 1): List<Token> {
        val out = ArrayList<Token>()
        var i = 0
        var line = firstLine
        var lineStart = 0
        var nl = false
        val n = src.length
        if (src.startsWith("#!")) { while (i < n && src[i] != '\n') i++ }

        fun err(msg: String, at: Int = i): Nothing = throw JsSyntaxError(msg, line, at - lineStart + 1)

        fun regexAllowed(): Boolean {
            val p = out.lastOrNull() ?: return true
            return when (p.type) {
                TokType.NUM, TokType.STR, TokType.TEMPLATE, TokType.REGEX, TokType.IDENT -> false
                TokType.KEYWORD -> p.text !in setOf("this", "super", "null", "true", "false")
                TokType.PUNCT -> p.text !in setOf(")", "]", "}", "++", "--")
                TokType.EOF -> true
            }
        }

        while (i < n) {
            val c = src[i]
            if (c == '\n') { line++; i++; lineStart = i; nl = true; continue }
            if (c == ' ' || c == '\t' || c == '\r' || c == '\u00A0' || c == '\uFEFF') { i++; continue }
            if (c == '/' && i + 1 < n && src[i + 1] == '/') { while (i < n && src[i] != '\n') i++; continue }
            if (c == '/' && i + 1 < n && src[i + 1] == '*') {
                val startLine = line
                i += 2
                while (i < n && !(src[i] == '*' && i + 1 < n && src[i + 1] == '/')) {
                    if (src[i] == '\n') { line++; lineStart = i + 1; nl = true }
                    i++
                }
                if (i >= n) throw JsSyntaxError("Unterminated comment", startLine, 1)
                i += 2
                continue
            }
            val tokLine = line
            val tokCol = i - lineStart + 1
            // numbers
            if (c.isDigit() || (c == '.' && i + 1 < n && src[i + 1].isDigit())) {
                val st = i
                var value: Double
                if (c == '0' && i + 1 < n && (src[i + 1] == 'x' || src[i + 1] == 'X' || src[i + 1] == 'b' || src[i + 1] == 'B' || src[i + 1] == 'o' || src[i + 1] == 'O')) {
                    val radix = when (src[i + 1].lowercaseChar()) { 'x' -> 16; 'b' -> 2; else -> 8 }
                    i += 2
                    val ds = i
                    while (i < n && (src[i].isLetterOrDigit() || src[i] == '_')) i++
                    val digits = src.substring(ds, i).replace("_", "").removeSuffix("n")
                    value = digits.toLongOrNull(radix)?.toDouble() ?: err("Invalid number literal", st)
                } else {
                    while (i < n && (src[i].isDigit() || src[i] == '_')) i++
                    if (i < n && src[i] == '.') { i++; while (i < n && (src[i].isDigit() || src[i] == '_')) i++ }
                    if (i < n && (src[i] == 'e' || src[i] == 'E')) {
                        var j = i + 1
                        if (j < n && (src[j] == '+' || src[j] == '-')) j++
                        if (j < n && src[j].isDigit()) { i = j; while (i < n && src[i].isDigit()) i++ }
                    }
                    value = src.substring(st, i).replace("_", "").toDoubleOrNull() ?: err("Invalid number literal", st)
                    if (i < n && src[i] == 'n') i++ // BigInt suffix: treated as a plain number
                }
                val t = Token(TokType.NUM, src.substring(st, i), tokLine, tokCol, nl); t.num = value
                out += t; nl = false; continue
            }
            // identifiers / keywords
            if (c.isLetter() || c == '_' || c == '$' || c == '#') {
                val st = i
                i++
                while (i < n && (src[i].isLetterOrDigit() || src[i] == '_' || src[i] == '$')) i++
                val word = src.substring(st, i)
                val type = if (word in KEYWORDS) TokType.KEYWORD else TokType.IDENT
                out += Token(type, word, tokLine, tokCol, nl); nl = false; continue
            }
            // strings
            if (c == '"' || c == '\'') {
                val sb = StringBuilder()
                i++
                while (true) {
                    if (i >= n || src[i] == '\n') err("Unterminated string literal", tokCol + lineStart - 1)
                    val ch = src[i]
                    if (ch == c) { i++; break }
                    if (ch == '\\') { i = readEscape(src, i, sb) { line++; lineStart = it } } else { sb.append(ch); i++ }
                }
                val t = Token(TokType.STR, sb.toString(), tokLine, tokCol, nl)
                out += t; nl = false; continue
            }
            // template literals
            if (c == '`') {
                val parts = ArrayList<String>()
                val exprs = ArrayList<String>()
                val exprLines = ArrayList<Int>()
                var sb = StringBuilder()
                i++
                while (true) {
                    if (i >= n) throw JsSyntaxError("Unterminated template literal", tokLine, tokCol)
                    val ch = src[i]
                    if (ch == '`') { i++; break }
                    if (ch == '\\') { i = readEscape(src, i, sb) { line++; lineStart = it }; continue }
                    if (ch == '$' && i + 1 < n && src[i + 1] == '{') {
                        parts += sb.toString(); sb = StringBuilder()
                        i += 2
                        val es = i
                        val exprLine = line
                        var depth = 1
                        while (i < n && depth > 0) {
                            val e = src[i]
                            when {
                                e == '\n' -> { line++; lineStart = i + 1; i++ }
                                e == '{' -> { depth++; i++ }
                                e == '}' -> { depth--; if (depth > 0) i++ }
                                e == '"' || e == '\'' -> { i = skipString(src, i) }
                                e == '`' -> { i = skipTemplate(src, i) }
                                else -> i++
                            }
                        }
                        if (depth != 0) throw JsSyntaxError("Unterminated template expression", tokLine, tokCol)
                        exprs += src.substring(es, i); exprLines += exprLine
                        i++ // closing }
                        continue
                    }
                    if (ch == '\n') { line++; lineStart = i + 1 }
                    sb.append(ch); i++
                }
                parts += sb.toString()
                val t = Token(TokType.TEMPLATE, "`", tokLine, tokCol, nl)
                t.parts = parts; t.exprs = exprs; t.exprLines = exprLines
                out += t; nl = false; continue
            }
            // regex literal
            if (c == '/' && regexAllowed()) {
                val st = i
                i++
                var inClass = false
                while (true) {
                    if (i >= n || src[i] == '\n') err("Unterminated regular expression", st)
                    val ch = src[i]
                    if (ch == '\\') { i += 2; continue }
                    if (ch == '[') inClass = true else if (ch == ']') inClass = false
                    else if (ch == '/' && !inClass) break
                    i++
                }
                val body = src.substring(st + 1, i)
                i++
                val fs = i
                while (i < n && src[i].isLetter()) i++
                val t = Token(TokType.REGEX, body, tokLine, tokCol, nl); t.flags = src.substring(fs, i)
                out += t; nl = false; continue
            }
            // punctuation
            var matched: String? = null
            for (p in PUNCTS) { if (src.startsWith(p, i)) { matched = p; break } }
            if (matched == null) err("Unexpected character '${c}'")
            if (matched == "?." && i + 2 < n && src[i + 2].isDigit()) matched = "?"
            out += Token(TokType.PUNCT, matched, tokLine, tokCol, nl); nl = false
            i += matched.length
        }
        out += Token(TokType.EOF, "", line, i - lineStart + 1, true)
        return out
    }

    private fun skipString(src: String, start: Int): Int {
        val q = src[start]; var i = start + 1
        while (i < src.length && src[i] != q) { if (src[i] == '\\') i++; i++ }
        return i + 1
    }

    private fun skipTemplate(src: String, start: Int): Int {
        var i = start + 1
        while (i < src.length && src[i] != '`') {
            if (src[i] == '\\') { i += 2; continue }
            if (src[i] == '$' && i + 1 < src.length && src[i + 1] == '{') {
                i += 2; var d = 1
                while (i < src.length && d > 0) {
                    when (src[i]) { '{' -> d++; '}' -> d--; '"', '\'' -> { i = skipString(src, i); continue }; '`' -> { i = skipTemplate(src, i); continue } }
                    i++
                }
                continue
            }
            i++
        }
        return i + 1
    }

    /** Reads an escape sequence starting at the backslash; returns the index after it. */
    private fun readEscape(src: String, at: Int, sb: StringBuilder, onNewline: (Int) -> Unit): Int {
        var i = at + 1
        if (i >= src.length) return i
        val e = src[i]
        i++
        when (e) {
            'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r'); 'b' -> sb.append('\b')
            'f' -> sb.append('\u000C'); 'v' -> sb.append('\u000B'); '0' -> sb.append('\u0000')
            'x' -> { sb.append(src.substring(i, minOf(i + 2, src.length)).toInt(16).toChar()); i += 2 }
            'u' -> {
                if (i < src.length && src[i] == '{') {
                    val end = src.indexOf('}', i)
                    sb.appendCodePoint(src.substring(i + 1, end).toInt(16)); i = end + 1
                } else { sb.append(src.substring(i, minOf(i + 4, src.length)).toInt(16).toChar()); i += 4 }
            }
            '\n' -> onNewline(i)
            '\r' -> { if (i < src.length && src[i] == '\n') i++; onNewline(i) }
            else -> sb.append(e)
        }
        return i
    }
}
