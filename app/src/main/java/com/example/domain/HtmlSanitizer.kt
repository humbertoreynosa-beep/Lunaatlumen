package com.example.domain

import java.util.Locale

object HtmlSanitizer {

    private val DANGEROUS_BLOCK_TAGS = listOf(
        "script", "style", "iframe", "frame", "frameset", "object", "embed",
        "applet", "svg", "math", "form", "noscript", "template", "textarea",
        "select", "button", "title", "audio", "video", "canvas", "portal"
    )

    private val DANGEROUS_BLOCK_REGEX = Regex(
        """<\s*(${DANGEROUS_BLOCK_TAGS.joinToString("|")})\b[^>]*>[\s\S]*?(?:<\s*/\s*\1\s*>|$)""",
        setOf(RegexOption.IGNORE_CASE)
    )

    private val DANGEROUS_STRAY_TAG_REGEX = Regex(
        """<\s*/?\s*(?:${DANGEROUS_BLOCK_TAGS.joinToString("|")}|meta|link|base|input|param|source|track|area|map)\b[^>]*>""",
        setOf(RegexOption.IGNORE_CASE)
    )

    private val COMMENT_REGEX = Regex("""<!--[\s\S]*?-->""")
    private val GENERIC_TAG_REGEX = Regex("""<\s*(/?)\s*([a-zA-Z0-9:-]+)([^>]*)>""")
    private val ATTR_REGEX = Regex(
        """([a-zA-Z_:][a-zA-Z0-9_.:-]*)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+)))?"""
    )

    private val SAFE_VOID_TAGS = setOf("br", "hr", "img")
    private val SAFE_CONTAINER_TAGS = setOf(
        "p", "b", "strong", "i", "em", "u", "s", "strike", "del", "ins",
        "sub", "sup", "mark", "h1", "h2", "h3", "h4", "h5", "h6",
        "ul", "ol", "li", "blockquote", "pre", "code",
        "figure", "figcaption",
        "table", "thead", "tbody", "tfoot", "tr", "th", "td",
        "div", "span", "a"
    )
    private val ALIGNABLE_TAGS = setOf("p", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote")
    private val SAFE_ALIGN_VALUES = setOf("left", "center", "right")

    private val SAFE_IMAGE_DATA_URL_REGEX = Regex(
        """^data:image/(png|jpeg|jpg|webp|gif);base64,[A-Za-z0-9+/=]+$""",
        RegexOption.IGNORE_CASE
    )
    private val SAFE_ASSET_REF_REGEX = Regex("""^lumen-asset:[A-Za-z0-9_-]{1,64}$""")
    private val NUMERIC_ENTITY_DEC = Regex("""&#(\d+);?""")
    private val NUMERIC_ENTITY_HEX = Regex("""&#x([0-9a-fA-F]+);?""")

    fun sanitize(rawHtml: String): String {
        if (rawHtml.isEmpty()) return ""
        var current = rawHtml.replace("\u0000", "")

        // Iteratively remove HTML comments and dangerous block/void elements until fixpoint
        // so nested obfuscations like <scr<script>ipt> cannot reconstruct dangerous tags.
        var previous: String
        var guard = 0
        do {
            previous = current
            current = COMMENT_REGEX.replace(current, "")
            current = DANGEROUS_BLOCK_REGEX.replace(current, "")
            current = DANGEROUS_STRAY_TAG_REGEX.replace(current, "")
            guard++
        } while (current != previous && guard < 8)

        // Allowlist-filter every remaining HTML tag and scrub attributes
        val rebuilt = StringBuilder(current.length)
        var cursor = 0
        for (match in GENERIC_TAG_REGEX.findAll(current)) {
            if (match.range.first > cursor) {
                rebuilt.append(current.substring(cursor, match.range.first))
            }
            cursor = match.range.last + 1

            val isClosing = match.groupValues[1] == "/"
            val tagName = match.groupValues[2].lowercase(Locale.US)
            val rawAttrs = match.groupValues[3]

            val isSafeVoid = tagName in SAFE_VOID_TAGS
            val isSafeContainer = tagName in SAFE_CONTAINER_TAGS

            if (!isSafeVoid && !isSafeContainer) {
                // Disallowed tag: omit tag wrapper cleanly
                continue
            }
            if (isClosing) {
                if (!isSafeVoid) {
                    rebuilt.append("</").append(tagName).append('>')
                }
                continue
            }

            val attrs = parseAttributes(rawAttrs)
            when (tagName) {
                "a" -> {
                    val safeHref = attrs["href"]?.let { sanitizeLinkHref(it) }
                    if (safeHref != null) {
                        rebuilt.append("<a href=\"")
                            .append(escapeAttribute(safeHref))
                            .append("\" rel=\"noopener noreferrer\">")
                    } else {
                        rebuilt.append("<a>")
                    }
                }
                "img" -> {
                    val safeSrc = attrs["src"]?.let { sanitizeImageSrc(it) }
                    if (safeSrc != null) {
                        rebuilt.append("<img src=\"").append(escapeAttribute(safeSrc)).append('"')
                        attrs["alt"]?.takeIf { it.isNotBlank() }?.let { alt ->
                            rebuilt.append(" alt=\"").append(escapeAttribute(alt.take(200))).append('"')
                        }
                        attrs["width"]?.toIntOrNull()?.takeIf { it in 1..4096 }?.let { w ->
                            rebuilt.append(" width=\"").append(w).append('"')
                        }
                        attrs["height"]?.toIntOrNull()?.takeIf { it in 1..4096 }?.let { h ->
                            rebuilt.append(" height=\"").append(h).append('"')
                        }
                        rebuilt.append(" />")
                    }
                }
                "br" -> rebuilt.append("<br>")
                "hr" -> rebuilt.append("<hr>")
                "li" -> {
                    rebuilt.append("<li")
                    val checked = attrs["data-checked"]?.trim()?.lowercase(Locale.US)
                    if (checked == "true" || checked == "false") {
                        rebuilt.append(" data-checked=\"").append(checked).append('"')
                    }
                    rebuilt.append('>')
                }
                "th", "td" -> {
                    rebuilt.append('<').append(tagName)
                    attrs["colspan"]?.toIntOrNull()?.takeIf { it in 1..50 }?.let {
                        rebuilt.append(" colspan=\"").append(it).append('"')
                    }
                    attrs["rowspan"]?.toIntOrNull()?.takeIf { it in 1..50 }?.let {
                        rebuilt.append(" rowspan=\"").append(it).append('"')
                    }
                    rebuilt.append('>')
                }
                else -> {
                    rebuilt.append('<').append(tagName)
                    if (tagName in ALIGNABLE_TAGS) {
                        val align = attrs["data-align"]?.trim()?.lowercase(Locale.US)
                        if (align != null && align in SAFE_ALIGN_VALUES) {
                            rebuilt.append(" data-align=\"").append(align).append('"')
                        }
                    }
                    rebuilt.append('>')
                }
            }
        }
        if (cursor < current.length) {
            rebuilt.append(current.substring(cursor))
        }
        return rebuilt.toString()
    }

    fun isSafeImageDataUrl(value: String): Boolean {
        val compact = value.trim()
        return SAFE_IMAGE_DATA_URL_REGEX.matches(compact)
    }

    fun isAllowedImageMime(mime: String): Boolean {
        return when (mime.trim().lowercase(Locale.US)) {
            "image/png", "image/jpeg", "image/jpg", "image/webp", "image/gif" -> true
            else -> false
        }
    }

    fun sanitizeImageSrc(rawSrc: String): String? {
        val decoded = decodeHtmlEntities(rawSrc).replace(Regex("""[\u0000-\u001F\u007F]"""), "").trim()
        if (decoded.isEmpty()) return null
        if (SAFE_IMAGE_DATA_URL_REGEX.matches(decoded)) return decoded
        if (SAFE_ASSET_REF_REGEX.matches(decoded)) return decoded
        val lower = decoded.lowercase(Locale.US)
        if (lower.startsWith("https://") || lower.startsWith("http://")) return decoded
        return null
    }

    fun sanitizeLinkHref(rawHref: String): String? {
        val decoded = decodeHtmlEntities(rawHref).replace(Regex("""[\u0000-\u0020\u007F]"""), "").trim()
        if (decoded.isEmpty()) return null
        val lower = decoded.lowercase(Locale.US)
        return when {
            lower.startsWith("https://") || lower.startsWith("http://") || lower.startsWith("mailto:") -> decoded
            lower.startsWith("#") -> decoded
            !lower.contains(':') -> decoded // safe relative link
            else -> null
        }
    }

    fun escapeHtml(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    fun escapeAttribute(raw: String): String = escapeHtml(raw)

    private fun parseAttributes(rawAttrs: String): Map<String, String> {
        if (rawAttrs.isBlank()) return emptyMap()
        val out = linkedMapOf<String, String>()
        for (m in ATTR_REGEX.findAll(rawAttrs)) {
            val name = m.groupValues[1].lowercase(Locale.US)
            if (name.startsWith("on") || name == "style" || name == "srcdoc") continue
            val value = m.groupValues[2].ifEmpty {
                m.groupValues[3].ifEmpty { m.groupValues[4] }
            }
            out[name] = value
        }
        return out
    }

    private fun decodeHtmlEntities(input: String): String {
        var s = input
            .replace("&colon;", ":", ignoreCase = true)
            .replace("&tab;", "\t", ignoreCase = true)
            .replace("&newline;", "\n", ignoreCase = true)
            .replace("&amp;", "&", ignoreCase = true)
            .replace("&quot;", "\"", ignoreCase = true)
            .replace("&#39;", "'", ignoreCase = true)
            .replace("&lt;", "<", ignoreCase = true)
            .replace("&gt;", ">", ignoreCase = true)
        s = NUMERIC_ENTITY_DEC.replace(s) { m ->
            m.groupValues[1].toIntOrNull()?.takeIf { it in 1..0x10FFFF }?.toChar()?.toString() ?: ""
        }
        s = NUMERIC_ENTITY_HEX.replace(s) { m ->
            m.groupValues[1].toIntOrNull(16)?.takeIf { it in 1..0x10FFFF }?.toChar()?.toString() ?: ""
        }
        return s
    }
}
