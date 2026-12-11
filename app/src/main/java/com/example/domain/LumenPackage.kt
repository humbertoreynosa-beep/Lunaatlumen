package com.example.domain

import com.example.data.model.LumenNode
import com.example.data.model.LumenNodeType
import com.example.data.model.VersionSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

data class UnpackedLumenFile(
    val type: LumenNodeType,
    val name: String,
    val tags: List<String>,
    val fav: Boolean,
    val content: Map<String, Any?>,
    val history: List<Map<String, Any?>>
)

object LumenPackage {
    const val SUPPORTED_VERSION = 1L
    private const val MAX_COMPRESSED_BYTES = 10 * 1024 * 1024
    private const val MAX_UNCOMPRESSED_BYTES = 16 * 1024 * 1024
    private const val MAX_SINGLE_ASSET_B64_CHARS = 2 * 1024 * 1024
    private const val MAX_HISTORY_ENTRIES = 15

    private val DATA_URL_REGEX = Regex("""data:([\w/+.-]+);base64,([A-Za-z0-9+/=]+)""")
    private val ASSET_REF_REGEX = Regex("""lumen-asset:([A-Za-z0-9_-]{1,64})""")
    private val ASSET_ID_REGEX = Regex("""^[A-Za-z0-9_-]{1,64}$""")
    private val BASE64_REGEX = Regex("""^[A-Za-z0-9+/=]+$""")

    fun suggestedFileName(node: LumenNode): String {
        val clean = node.name.replace(Regex("""[\\/:*?"<>|]+"""), "_")
            .replace(Regex("""\.lumen$""", RegexOption.IGNORE_CASE), "")
        return "$clean.lumen"
    }

    suspend fun pack(
        node: LumenNode,
        contentOverride: Map<String, Any?> = node.content,
        historyRevisions: List<VersionSnapshot> = emptyList()
    ): ByteArray = withContext(Dispatchers.Default) {
        packSync(node, contentOverride, historyRevisions)
    }

    fun packSync(
        node: LumenNode,
        contentOverride: Map<String, Any?> = node.content,
        historyRevisions: List<VersionSnapshot> = emptyList()
    ): ByteArray {
        val assets = linkedMapOf<String, Pair<String, String>>() // id -> (mime, base64)

        fun extractFromAny(v: Any?): Any? = when (v) {
            is String -> DATA_URL_REGEX.replace(v) { mr ->
                val mime = mr.groupValues[1]
                val b64 = mr.groupValues[2]
                val existing = assets.entries.firstOrNull { it.value.second == b64 }
                if (existing != null) {
                    "lumen-asset:${existing.key}"
                } else {
                    val id = "a${assets.size + 1}"
                    assets[id] = mime to b64
                    "lumen-asset:$id"
                }
            }
            is List<*> -> v.map { extractFromAny(it) }
            is Map<*, *> -> buildMap<String, Any?> {
                for ((k, item) in v) {
                    if (k is String) put(k, extractFromAny(item))
                }
            }
            else -> v
        }

        val resolvedContent = if (contentOverride.isNotEmpty()) contentOverride else node.content
        val extractedContent = extractFromAny(resolvedContent)

        val rawHistoryList: List<Map<String, Any?>> = if (historyRevisions.isNotEmpty()) {
            historyRevisions.map { mapOf("t" to it.t, "content" to it.content) }
        } else {
            node.history
        }
        val extractedHistory = rawHistoryList.takeLast(MAX_HISTORY_ENTRIES).mapNotNull { h ->
            val t = (h["t"] as? Number)?.toLong() ?: return@mapNotNull null
            val c = extractFromAny(h["content"])
            mapOf("t" to t, "content" to c)
        }

        val root = JSONObject().apply {
            put("format", "lumen")
            put("version", SUPPORTED_VERSION)
            put("app", "Lumen Office")
            put("type", node.type)
            put("meta", JSONObject().apply {
                put("name", node.name)
                put("created", node.createdMillis)
                put("updated", node.updatedMillis)
                put("tags", JSONArray(node.tags))
                put("fav", node.fav)
            })
            put("content", toJsonValue(extractedContent))
            put("assets", JSONObject().apply {
                for ((id, pair) in assets) {
                    put(id, JSONObject().apply {
                        put("mime", pair.first)
                        put("data", pair.second)
                    })
                }
            })
            put("history", toJsonValue(extractedHistory))
        }

        val rawBytes = root.toString().toByteArray(StandardCharsets.UTF_8)
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { it.write(rawBytes) }
        return baos.toByteArray()
    }

    suspend fun unpack(bytes: ByteArray, fallbackName: String = "Imported"): UnpackedLumenFile =
        withContext(Dispatchers.Default) {
            unpackSync(bytes, fallbackName)
        }

    fun unpackSync(bytes: ByteArray, fallbackName: String = "Imported"): UnpackedLumenFile {
        require(bytes.isNotEmpty()) { "File is empty" }
        require(bytes.size <= MAX_COMPRESSED_BYTES) { "File exceeds maximum supported size" }

        val jsonText = if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
            readGzipBounded(bytes, MAX_UNCOMPRESSED_BYTES)
        } else {
            require(bytes.size <= MAX_UNCOMPRESSED_BYTES) { "File exceeds maximum supported size" }
            bytes.toString(StandardCharsets.UTF_8)
        }

        val root = try {
            JSONObject(jsonText)
        } catch (_: Exception) {
            throw IllegalArgumentException("Malformed .lumen package")
        }

        val format = root.opt("format") as? String
        require(format == "lumen") { "Not a valid .lumen file" }

        // Strict version validation: only integer version 1 is supported
        if (!root.has("version")) {
            throw IllegalArgumentException("Missing .lumen file-format version")
        }
        val rawVersion = root.opt("version")
        val versionNum: Long = when (rawVersion) {
            is Int -> rawVersion.toLong()
            is Long -> rawVersion
            else -> throw IllegalArgumentException("Invalid .lumen file-format version: $rawVersion")
        }
        if (versionNum != SUPPORTED_VERSION) {
            throw IllegalArgumentException("Unsupported .lumen file-format version: v$versionNum")
        }

        val typeStr = root.opt("type") as? String
            ?: throw IllegalArgumentException("Missing document type")
        val type = LumenNodeType.entries.firstOrNull { it.wire == typeStr && it != LumenNodeType.FOLDER }
            ?: throw IllegalArgumentException("Unsupported Lumen type: $typeStr")

        // Strict meta validation
        val metaObj = root.opt("meta") as? JSONObject
            ?: throw IllegalArgumentException("Missing or invalid metadata block")
        val rawName = when (val n = metaObj.opt("name")) {
            null, JSONObject.NULL -> ""
            is String -> n
            else -> throw IllegalArgumentException("Invalid metadata name")
        }
        val name = rawName.trim().ifBlank { fallbackName }.take(120)

        val fav = when (val f = metaObj.opt("fav")) {
            null, JSONObject.NULL -> false
            is Boolean -> f
            else -> throw IllegalArgumentException("Invalid metadata favorite flag")
        }

        val tags = when (val tVal = metaObj.opt("tags")) {
            null, JSONObject.NULL -> emptyList()
            is JSONArray -> {
                val list = mutableListOf<String>()
                val count = minOf(tVal.length(), 15)
                for (i in 0 until count) {
                    val item = tVal.opt(i) as? String
                        ?: throw IllegalArgumentException("Invalid tag entry at index $i")
                    val clean = item.trim().take(40)
                    if (clean.isNotEmpty()) list.add(clean)
                }
                list.distinct()
            }
            else -> throw IllegalArgumentException("Invalid metadata tags list")
        }

        // Strict asset validation (safe image MIME types only, valid base64)
        val assets = mutableMapOf<String, Pair<String, String>>()
        if (root.has("assets") && root.opt("assets") != JSONObject.NULL) {
            val assetsObj = root.opt("assets") as? JSONObject
                ?: throw IllegalArgumentException("Invalid assets block")
            for (key in assetsObj.keys()) {
                require(ASSET_ID_REGEX.matches(key)) { "Invalid asset identifier: $key" }
                val item = assetsObj.opt(key) as? JSONObject
                    ?: throw IllegalArgumentException("Invalid asset entry: $key")
                val mime = (item.opt("mime") as? String)?.trim()?.lowercase(Locale.US)
                    ?: throw IllegalArgumentException("Missing asset MIME type: $key")
                require(HtmlSanitizer.isAllowedImageMime(mime)) {
                    "Unsupported or unsafe asset MIME type: $mime"
                }
                val data = (item.opt("data") as? String)?.trim()
                    ?: throw IllegalArgumentException("Missing asset payload: $key")
                require(data.isNotEmpty() && data.length <= MAX_SINGLE_ASSET_B64_CHARS && BASE64_REGEX.matches(data)) {
                    "Invalid asset base64 payload: $key"
                }
                assets[key] = mime to data
            }
        }

        // Content is mandatory and must be a JSONObject matching the node's schema
        val contentObj = root.opt("content") as? JSONObject
            ?: throw IllegalArgumentException("Missing or invalid document content")
        val content = validateAndNormalizeContent(
            type = type,
            rawContent = fromJsonObject(contentObj),
            assets = assets
        )

        // Strict history validation (bounded & every revision adheres to type schema + sanitization)
        val history = if (!root.has("history") || root.opt("history") == JSONObject.NULL) {
            emptyList()
        } else {
            val histArr = root.opt("history") as? JSONArray
                ?: throw IllegalArgumentException("Invalid history block")
            val entries = mutableListOf<Map<String, Any?>>()
            for (idx in 0 until histArr.length()) {
                val obj = histArr.opt(idx) as? JSONObject
                    ?: throw IllegalArgumentException("Invalid history entry at index $idx")
                val rawT = obj.opt("t")
                val t: Long = when (rawT) {
                    is Int -> rawT.toLong()
                    is Long -> rawT
                    else -> throw IllegalArgumentException("Invalid history timestamp at index $idx")
                }
                require(t >= 0L) { "Negative history timestamp at index $idx" }
                val hContentObj = obj.opt("content") as? JSONObject
                    ?: throw IllegalArgumentException("Invalid history content at index $idx")
                val validatedHContent = validateAndSanitizeHistoryContent(type, fromJsonObject(hContentObj), assets)
                entries.add(mapOf("t" to t, "content" to validatedHContent))
            }
            entries.takeLast(MAX_HISTORY_ENTRIES)
        }

        return UnpackedLumenFile(
            type = type,
            name = name,
            tags = tags,
            fav = fav,
            content = content,
            history = history
        )
    }

    private fun validateAndSanitizeHistoryContent(
        type: LumenNodeType,
        rawContent: Map<String, Any?>,
        assets: Map<String, Pair<String, String>>
    ): Map<String, Any?> = validateAndNormalizeContent(type, rawContent, assets)

    private fun validateAndNormalizeContent(
        type: LumenNodeType,
        rawContent: Map<String, Any?>,
        assets: Map<String, Pair<String, String>>
    ): Map<String, Any?> {
        fun resolveAssetRefs(text: String): String {
            return ASSET_REF_REGEX.replace(text) { mr ->
                val id = mr.groupValues[1]
                val asset = assets[id] ?: throw IllegalArgumentException("Missing referenced asset: $id")
                "data:${asset.first};base64,${asset.second}"
            }
        }

        return when (type) {
            LumenNodeType.DOC -> {
                val rawHtml = rawContent["html"] as? String
                    ?: throw IllegalArgumentException("Doc content must contain string 'html'")
                val resolvedHtml = resolveAssetRefs(rawHtml)
                val sanitizedHtml = HtmlSanitizer.sanitize(resolvedHtml)
                mapOf("html" to sanitizedHtml)
            }
            LumenNodeType.SHEET -> {
                val rawCells = rawContent["cells"] as? Map<*, *>
                    ?: throw IllegalArgumentException("Sheet content must contain object 'cells'")
                val normalized = linkedMapOf<String, Map<String, Any>>()
                for ((k, v) in rawCells) {
                    val cellKey = k as? String
                        ?: throw IllegalArgumentException("Sheet cell key must be string")
                    val coord = FormulaEngine.parseRef(cellKey)
                        ?: throw IllegalArgumentException("Invalid sheet cell reference: $cellKey")
                    require(coord.col in 0 until FormulaEngine.COLS && coord.row in 0 until FormulaEngine.ROWS) {
                        "Sheet cell out of bounds: $cellKey"
                    }
                    val cellMap = v as? Map<*, *>
                        ?: throw IllegalArgumentException("Sheet cell '$cellKey' must be an object")
                    val rawVal = cellMap["v"] as? String
                        ?: throw IllegalArgumentException("Sheet cell '$cellKey' must contain string 'v'")
                    val bold = when (val b = cellMap["b"]) {
                        null -> false
                        is Boolean -> b
                        else -> throw IllegalArgumentException("Sheet cell '$cellKey' bold flag must be boolean")
                    }
                    val canonicalKey = FormulaEngine.refName(coord.col, coord.row)
                    if (rawVal.isNotEmpty() || bold) {
                        normalized[canonicalKey] = buildMap {
                            put("v", rawVal)
                            if (bold) put("b", true)
                        }
                    }
                }
                mapOf("cells" to normalized)
            }
            LumenNodeType.SLIDES -> {
                val theme = when (val th = rawContent["theme"]) {
                    null -> "aurora"
                    is String -> th.ifBlank { "aurora" }.take(32)
                    else -> throw IllegalArgumentException("Slides 'theme' must be string")
                }
                val rawSlides = rawContent["slides"] as? List<*>
                    ?: throw IllegalArgumentException("Slides content must contain list 'slides'")
                require(rawSlides.isNotEmpty()) { "Slides deck must contain at least one slide" }

                val validatedSlides = rawSlides.mapIndexed { sIdx, sAny ->
                    val sMap = sAny as? Map<*, *>
                        ?: throw IllegalArgumentException("Slide at index $sIdx must be an object")
                    val sid = (sMap["id"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                        ?: throw IllegalArgumentException("Slide at index $sIdx missing string 'id'")
                    val rawEls = sMap["els"] as? List<*>
                        ?: throw IllegalArgumentException("Slide '$sid' must contain list 'els'")

                    val validatedEls = rawEls.mapIndexed { eIdx, eAny ->
                        val eMap = eAny as? Map<*, *>
                            ?: throw IllegalArgumentException("Element $eIdx in slide '$sid' must be an object")
                        val elId = (eMap["id"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                            ?: LumenDefaults.newUid()
                        val elType = eMap["type"] as? String
                            ?: throw IllegalArgumentException("Element $eIdx in slide '$sid' missing 'type'")
                        require(elType == "text" || elType == "img") {
                            "Unsupported slide element type: $elType"
                        }
                        val x = (eMap["x"] as? Number)?.toDouble()
                            ?: throw IllegalArgumentException("Slide element '$elId' missing numeric 'x'")
                        val y = (eMap["y"] as? Number)?.toDouble()
                            ?: throw IllegalArgumentException("Slide element '$elId' missing numeric 'y'")
                        val w = (eMap["w"] as? Number)?.toDouble()
                            ?: throw IllegalArgumentException("Slide element '$elId' missing numeric 'w'")
                        val h = (eMap["h"] as? Number)?.toDouble()
                            ?: throw IllegalArgumentException("Slide element '$elId' missing numeric 'h'")

                        buildMap<String, Any?> {
                            put("id", elId)
                            put("type", elType)
                            put("x", x.coerceIn(0.0, 100.0))
                            put("y", y.coerceIn(0.0, 100.0))
                            put("w", w.coerceIn(1.0, 100.0))
                            put("h", h.coerceIn(1.0, 100.0))
                            if (elType == "text") {
                                val rawHtml = eMap["html"] as? String
                                    ?: throw IllegalArgumentException("Text slide element '$elId' must contain string 'html'")
                                val align = when (val a = eMap["align"]) {
                                    null -> "left"
                                    is String -> if (a in listOf("left", "center", "right")) a else "left"
                                    else -> throw IllegalArgumentException("Slide element '$elId' align must be string")
                                }
                                val size = when (val sz = eMap["size"]) {
                                    null -> 32L
                                    is Number -> sz.toLong().coerceIn(8L, 140L)
                                    else -> throw IllegalArgumentException("Slide element '$elId' size must be numeric")
                                }
                                put("size", size)
                                put("html", HtmlSanitizer.sanitize(rawHtml))
                                put("align", align)
                            } else {
                                val rawSrc = eMap["src"] as? String
                                    ?: throw IllegalArgumentException("Image slide element '$elId' must contain string 'src'")
                                val resolvedSrc = if (rawSrc.isEmpty()) "" else resolveAssetRefs(rawSrc)
                                if (resolvedSrc.isNotEmpty()) {
                                    require(HtmlSanitizer.isSafeImageDataUrl(resolvedSrc)) {
                                        "Unsafe or invalid image source in slide element '$elId'"
                                    }
                                }
                                put("src", resolvedSrc)
                            }
                        }
                    }
                    mapOf("id" to sid, "els" to validatedEls)
                }
                mapOf("theme" to theme, "slides" to validatedSlides)
            }
            LumenNodeType.CODE -> {
                val text = rawContent["text"] as? String
                    ?: throw IllegalArgumentException("Code content must contain string 'text'")
                val lang = (rawContent["lang"] as? String)?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }
                    ?: throw IllegalArgumentException("Code content must contain non-empty string 'lang'")
                require(lang.length <= 20) { "Invalid code language identifier" }
                mapOf("text" to text, "lang" to lang)
            }
            LumenNodeType.IMAGE -> {
                val rawUrl = rawContent["dataUrl"] as? String
                    ?: throw IllegalArgumentException("Image content must contain string 'dataUrl'")
                val resolvedUrl = if (rawUrl.isEmpty()) "" else resolveAssetRefs(rawUrl)
                if (resolvedUrl.isNotEmpty()) {
                    require(HtmlSanitizer.isSafeImageDataUrl(resolvedUrl)) {
                        "Invalid or unsupported image dataUrl"
                    }
                }
                buildMap {
                    put("dataUrl", resolvedUrl)
                    val origRaw = rawContent["original"]
                    if (origRaw != null) {
                        val origStr = origRaw as? String
                            ?: throw IllegalArgumentException("Image 'original' field must be string")
                        if (origStr.isNotEmpty()) {
                            val resolvedOrig = resolveAssetRefs(origStr)
                            require(HtmlSanitizer.isSafeImageDataUrl(resolvedOrig)) {
                                "Invalid or unsupported image original dataUrl"
                            }
                            put("original", resolvedOrig)
                        }
                    }
                }
            }
            LumenNodeType.FOLDER -> emptyMap()
        }
    }

    private fun readGzipBounded(bytes: ByteArray, maxBytes: Int): String {
        val baos = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        GZIPInputStream(ByteArrayInputStream(bytes)).use { gis ->
            var total = 0
            while (true) {
                val read = gis.read(buf)
                if (read < 0) break
                total += read
                require(total <= maxBytes) { "Decompressed .lumen archive exceeds maximum allowed size" }
                baos.write(buf, 0, read)
            }
        }
        return baos.toString(StandardCharsets.UTF_8.name())
    }

    private fun toJsonValue(v: Any?): Any = when (v) {
        null -> JSONObject.NULL
        is Map<*, *> -> JSONObject().apply {
            for ((k, item) in v) {
                if (k is String) put(k, toJsonValue(item))
            }
        }
        is List<*> -> JSONArray().apply {
            for (item in v) put(toJsonValue(item))
        }
        is Number, is Boolean, is String -> v
        else -> v.toString()
    }

    private fun fromJsonObject(obj: JSONObject): Map<String, Any?> {
        val map = linkedMapOf<String, Any?>()
        for (k in obj.keys()) {
            map[k] = fromJsonAny(obj.opt(k))
        }
        return map
    }

    private fun fromJsonAny(v: Any?): Any? = when (v) {
        null, JSONObject.NULL -> null
        is JSONObject -> fromJsonObject(v)
        is JSONArray -> (0 until v.length()).map { fromJsonAny(v.opt(it)) }
        is Int -> v.toLong()
        else -> v
    }

    fun htmlStripToPlain(html: String): String {
        return html
            .replace(Regex("""<hr\s*/?>""", RegexOption.IGNORE_CASE), "\n---\n")
            .replace(Regex("""<(br|/p|/h\d|/li|/blockquote|/tr|/pre|/figcaption)>""", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("""<li\b[^>]*data-checked\s*=\s*"true"[^>]*>""", RegexOption.IGNORE_CASE), "[x] ")
            .replace(Regex("""<li\b[^>]*data-checked\s*=\s*"false"[^>]*>""", RegexOption.IGNORE_CASE), "[ ] ")
            .replace(Regex("""<li[^>]*>""", RegexOption.IGNORE_CASE), "• ")
            .replace(Regex("""<(td|th)[^>]*>""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""<[^>]+>"""), "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
    }

    fun exportDocHtmlDocument(title: String, bodyHtml: String): String {
        val escapedTitle = HtmlSanitizer.escapeHtml(title)
        val safeBody = HtmlSanitizer.sanitize(bodyHtml)
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>$escapedTitle</title>" +
            "<style>body{font-family:system-ui,sans-serif;max-width:800px;margin:40px auto;line-height:1.7;padding:0 20px}" +
            "img{max-width:100%;border-radius:10px}blockquote{border-left:3px solid #6366f1;padding-left:14px;color:#555}" +
            "code{background:#f1f5f9;padding:2px 5px;border-radius:4px;font-family:monospace}" +
            "pre{background:#f1f5f9;padding:14px;border-radius:8px;overflow-x:auto}pre code{background:none;padding:0}" +
            "mark{background:#fef08a;padding:1px 3px;border-radius:3px}" +
            "table{border-collapse:collapse;width:100%;margin:12px 0}th,td{border:1px solid #cbd5e1;padding:8px 10px;text-align:left}" +
            "[data-align='center']{text-align:center}[data-align='right']{text-align:right}" +
            "li[data-checked]{list-style:none;margin-left:-18px}li[data-checked='true']::before{content:'☑ ';color:#16a34a}" +
            "li[data-checked='false']::before{content:'☐ ';color:#64748b}" +
            "</style></head><body>$safeBody</body></html>"
    }
}
