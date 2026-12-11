package com.example.domain

import com.example.data.model.DeckContent
import com.example.data.model.LumenContact
import com.example.data.model.LumenNodeType
import com.example.data.model.MailMessage
import com.example.data.model.SheetCell
import com.example.data.model.SlideElement
import com.example.data.model.SlideItem
import java.util.UUID

object LumenDefaults {
    fun defaultName(type: LumenNodeType): String = when (type) {
        LumenNodeType.SHEET -> "Untitled sheet"
        LumenNodeType.DOC -> "Untitled document"
        LumenNodeType.SLIDES -> "Untitled deck"
        LumenNodeType.CODE -> "untitled.html"
        LumenNodeType.IMAGE -> "Untitled image"
        LumenNodeType.FOLDER -> "New folder"
    }

    fun defaultContentMap(type: LumenNodeType): Map<String, Any?> = when (type) {
        LumenNodeType.SHEET -> mapOf("cells" to emptyMap<String, Any?>())
        LumenNodeType.DOC -> mapOf("html" to "")
        LumenNodeType.CODE -> mapOf(
            "text" to "<!doctype html>\n<h1>Hello from Lumen Code</h1>\n<script>\n  document.body.style.fontFamily = \"sans-serif\";\n</script>\n",
            "lang" to "html"
        )
        LumenNodeType.SLIDES -> deckToMap(defaultDeck())
        LumenNodeType.IMAGE -> mapOf("dataUrl" to "")
        LumenNodeType.FOLDER -> emptyMap()
    }

    fun defaultDeck(): DeckContent = DeckContent(
        theme = "aurora",
        slides = listOf(
            SlideItem(
                id = newUid(),
                els = listOf(
                    SlideElement(
                        id = newUid(),
                        type = "text",
                        x = 8f,
                        y = 30f,
                        w = 84f,
                        h = 22f,
                        size = 64,
                        html = "<b>Your big idea</b>"
                    ),
                    SlideElement(
                        id = newUid(),
                        type = "text",
                        x = 8f,
                        y = 56f,
                        w = 84f,
                        h = 14f,
                        size = 28,
                        html = "Tap to edit · drag to move"
                    )
                )
            )
        )
    )

    fun newUid(): String = UUID.randomUUID().toString()

    fun sampleBudgetCells(): Map<String, SheetCell> = linkedMapOf(
        "A1" to SheetCell("Item", true),
        "B1" to SheetCell("Q1", true),
        "C1" to SheetCell("Q2", true),
        "D1" to SheetCell("Total", true),
        "A2" to SheetCell("Design"),
        "B2" to SheetCell("1200"),
        "C2" to SheetCell("1450"),
        "D2" to SheetCell("=B2+C2"),
        "A3" to SheetCell("Hosting"),
        "B3" to SheetCell("300"),
        "C3" to SheetCell("320"),
        "D3" to SheetCell("=B3+C3"),
        "A4" to SheetCell("Marketing"),
        "B4" to SheetCell("800"),
        "C4" to SheetCell("950"),
        "D4" to SheetCell("=B4+C4"),
        "A5" to SheetCell("Total", true),
        "B5" to SheetCell("=SUM(B2:B4)"),
        "C5" to SheetCell("=SUM(C2:C4)"),
        "D5" to SheetCell("=SUM(D2:D4)", true),
        "A6" to SheetCell("Average"),
        "B6" to SheetCell("=AVERAGE(B2:B4)"),
        "C6" to SheetCell("=AVERAGE(C2:C4)"),
        "D6" to SheetCell("=ROUND(AVERAGE(D2:D4),1)")
    )

    fun sampleWelcomeHtml(): String =
        "<h1>Welcome to Lumen</h1>" +
            "<p>Lumen is one calm workspace for <b>documents</b>, <b>sheets</b>, <b>slides</b>, <b>media</b>, <b>code</b> and <b>mail</b>.</p>" +
            "<h2>Tips</h2>" +
            "<ul>" +
            "<li>Everything autosaves safely to your private cloud workspace (see <i>Files</i>).</li>" +
            "<li>Save any file as a portable <b>.lumen</b> package to share or back up on your device.</li>" +
            "<li>Tap the floating Lumen Orb at the bottom to jump across spaces or create new files.</li>" +
            "</ul>" +
            "<blockquote>Tip: version history keeps the last snapshots of every file.</blockquote>"

    const val LUMEN_DOMAIN = "lumen.com"
    private val VALID_HANDLE_REGEX = Regex("""^[a-z0-9]([a-z0-9.-]{0,38}[a-z0-9])?$""")

    fun isValidMailHandle(handle: String): Boolean =
        handle.length in 2..40 &&
            VALID_HANDLE_REGEX.matches(handle) &&
            !handle.contains("..")

    fun hasHandleCharacters(raw: String): Boolean {
        val localPart = raw.trim().substringBefore('@')
        return localPart.any { it.isLetterOrDigit() }
    }

    fun sanitizeMailHandle(raw: String): String {
        var cleaned = raw.trim()
            .substringBefore('@')
            .lowercase()
            .replace(Regex("""[\s_]+"""), ".")
            .replace(Regex("""[^a-z0-9.-]"""), "")
            .replace(Regex("""\.{2,}"""), ".")
            .trim('.', '-')
            .take(40)
            .trim('.', '-')
        if (cleaned.isEmpty()) cleaned = "user"
        if (cleaned.length < 2) cleaned = "${cleaned}1"
        return cleaned
    }

    fun withHandleSuffix(baseHandle: String, suffix: String): String {
        val cleanBase = sanitizeMailHandle(baseHandle)
        val cleanSuffix = suffix.lowercase().replace(Regex("""[^a-z0-9-]"""), "").take(12)
        if (cleanSuffix.isEmpty()) return cleanBase
        val maxBaseLen = (40 - cleanSuffix.length - 1).coerceAtLeast(2)
        val trimmedBase = cleanBase.take(maxBaseLen).trim('.', '-').ifEmpty { "u" }
        return sanitizeMailHandle("$trimmedBase.$cleanSuffix")
    }

    fun candidateHandles(
        displayName: String?,
        contactEmail: String?,
        uid: String
    ): List<String> {
        val seed = when {
            !contactEmail.isNullOrBlank() && contactEmail.contains("@") -> contactEmail.substringBefore('@')
            !displayName.isNullOrBlank() && !displayName.equals("Local Preview", ignoreCase = true) -> displayName
            else -> "lumen.${uid.take(4).ifBlank { "user" }}"
        }
        val base = sanitizeMailHandle(seed)
        val out = linkedSetOf(base)
        for (i in 1..6) {
            out += withHandleSuffix(base, i.toString())
        }
        val uidSlug = uid.lowercase().replace(Regex("""[^a-z0-9]"""), "").take(4)
        if (uidSlug.isNotEmpty()) {
            out += withHandleSuffix(base, uidSlug)
        }
        repeat(5) {
            out += withHandleSuffix(base, (100..9999).random().toString())
        }
        return out.toList()
    }

    fun makeLumenAddress(nameOrHandle: String): String {
        val handle = sanitizeMailHandle(nameOrHandle)
        return "$handle@$LUMEN_DOMAIN"
    }

    fun defaultLumenAddress(displayName: String?, accountEmail: String?): String {
        val seed = when {
            !accountEmail.isNullOrBlank() && accountEmail.contains("@") -> accountEmail.substringBefore('@')
            !displayName.isNullOrBlank() && !displayName.equals("Local Preview", ignoreCase = true) -> displayName
            else -> "local"
        }
        return makeLumenAddress(seed)
    }

    private val EXTERNAL_EMAIL_REGEX = Regex("""^[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}$""")

    fun isValidExternalEmail(email: String): Boolean =
        email.length <= 254 && EXTERNAL_EMAIL_REGEX.matches(email.trim())

    fun normalizeRecipientAddress(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.contains("@")) {
            val local = trimmed.substringBefore("@").trim()
            val domain = trimmed.substringAfter("@").trim().lowercase()
            if (domain.isEmpty() || domain == LUMEN_DOMAIN) {
                if (local.isEmpty() || !hasHandleCharacters(local)) ""
                else "${sanitizeMailHandle(local)}@$LUMEN_DOMAIN"
            } else {
                "$local@$domain"
            }
        } else {
            if (!hasHandleCharacters(trimmed)) "" else makeLumenAddress(trimmed)
        }
    }

    fun randomLumenAddress(): String {
        val prefixes = listOf("nova", "aurora", "prism", "orbit", "sol", "atlas", "vega", "lyra")
        val suffix = (100..999).random()
        return "${prefixes.random()}.$suffix@$LUMEN_DOMAIN"
    }

    fun sampleMessages(
        nowMs: Long = System.currentTimeMillis(),
        userLumenAddress: String = "you@$LUMEN_DOMAIN"
    ): List<MailMessage> = listOf(
        MailMessage(
            id = newUid(),
            folder = "inbox",
            from = "Ava Chen <ava@$LUMEN_DOMAIN>",
            to = userLumenAddress,
            subject = "Q3 planning deck — quick review?",
            body = "Hi!\n\nCould you take a look at the planning deck before Thursday? Mostly slide 4 (timeline).\n\nThanks,\nAva",
            unread = true,
            sample = true,
            sentAtMs = nowMs - 3_600_000L
        ),
        MailMessage(
            id = newUid(),
            folder = "inbox",
            from = "Lumen <hello@$LUMEN_DOMAIN>",
            to = userLumenAddress,
            subject = "Welcome to your @lumen.com mailbox",
            body = "Your workspace address is $userLumenAddress.\n\nYou can message any registered @lumen.com user directly inside Lumen Mail, send a test note to your own address, or enter an external email to compose via your device's mail app.\n\nUse \"Change @lumen.com\" anytime to claim your preferred unique handle.",
            unread = true,
            sample = true,
            sentAtMs = nowMs - 86_400_000L
        ),
        MailMessage(
            id = newUid(),
            folder = "inbox",
            from = "Marco Ruiz <marco@$LUMEN_DOMAIN>",
            to = userLumenAddress,
            subject = "Budget sheet numbers",
            body = "The totals in column D look off by one row — can you double-check the SUM range?\n\nMarco",
            unread = false,
            sample = true,
            sentAtMs = nowMs - 2 * 86_400_000L
        ),
        MailMessage(
            id = newUid(),
            folder = "sent",
            from = userLumenAddress,
            to = "team@$LUMEN_DOMAIN",
            subject = "Notes from today",
            body = "Attached are the notes. Talk soon.",
            unread = false,
            sample = true,
            sentAtMs = nowMs - 3 * 86_400_000L
        )
    )

    fun starterContacts(): List<LumenContact> = listOf(
        LumenContact(
            id = "contact_ava_chen",
            name = "Ava Chen",
            email = "ava@$LUMEN_DOMAIN",
            role = "Product Design",
            favorite = true
        ),
        LumenContact(
            id = "contact_marco_ruiz",
            name = "Marco Ruiz",
            email = "marco@$LUMEN_DOMAIN",
            role = "Finance & Ops",
            favorite = true
        ),
        LumenContact(
            id = "contact_john_miller",
            name = "John Miller",
            email = "john@$LUMEN_DOMAIN",
            role = "Engineering",
            favorite = false
        ),
        LumenContact(
            id = "contact_lumen_team",
            name = "Lumen Team",
            email = "team@$LUMEN_DOMAIN",
            role = "Workspace",
            favorite = false
        )
    )

    // --- Map Serialization / Deserialization Helpers (Safe Number coercion, no direct 'as Int') ---
    fun cellsToMap(cells: Map<String, SheetCell>): Map<String, Any?> {
        val raw = linkedMapOf<String, Any?>()
        for ((k, c) in cells) {
            if (c.v.isNotEmpty() || c.b) {
                raw[k] = buildMap {
                    put("v", c.v)
                    if (c.b) put("b", true)
                }
            }
        }
        return mapOf("cells" to raw)
    }

    fun mapToCells(content: Map<String, Any?>): Map<String, SheetCell> {
        val out = linkedMapOf<String, SheetCell>()
        val raw = content["cells"] as? Map<*, *> ?: return out
        for ((k, v) in raw) {
            val key = k as? String ?: continue
            val cellMap = v as? Map<*, *> ?: continue
            val valueStr = cellMap["v"]?.toString() ?: ""
            val bold = cellMap["b"] as? Boolean ?: false
            if (valueStr.isNotEmpty() || bold) {
                out[key] = SheetCell(v = valueStr, b = bold)
            }
        }
        return out
    }

    fun deckToMap(deck: DeckContent): Map<String, Any?> = mapOf(
        "theme" to deck.theme,
        "slides" to deck.slides.map { s ->
            mapOf(
                "id" to s.id,
                "els" to s.els.map { e ->
                    buildMap<String, Any?> {
                        put("id", e.id)
                        put("type", e.type)
                        put("x", e.x.toDouble())
                        put("y", e.y.toDouble())
                        put("w", e.w.toDouble())
                        put("h", e.h.toDouble())
                        if (e.type == "text") {
                            put("size", e.size.toLong())
                            put("html", e.html)
                            put("align", e.align)
                        } else {
                            put("src", e.src)
                        }
                    }
                }
            )
        }
    )

    fun mapToDeck(content: Map<String, Any?>): DeckContent {
        val theme = content["theme"] as? String ?: "aurora"
        val rawSlides = content["slides"] as? List<*> ?: emptyList<Any?>()
        val slides = rawSlides.mapNotNull { sAny ->
            val sMap = sAny as? Map<*, *> ?: return@mapNotNull null
            val sid = sMap["id"] as? String ?: newUid()
            val rawEls = sMap["els"] as? List<*> ?: emptyList<Any?>()
            val els = rawEls.mapNotNull { eAny ->
                val eMap = eAny as? Map<*, *> ?: return@mapNotNull null
                SlideElement(
                    id = eMap["id"] as? String ?: newUid(),
                    type = eMap["type"] as? String ?: "text",
                    x = (eMap["x"] as? Number)?.toFloat() ?: 8f,
                    y = (eMap["y"] as? Number)?.toFloat() ?: 20f,
                    w = (eMap["w"] as? Number)?.toFloat() ?: 84f,
                    h = (eMap["h"] as? Number)?.toFloat() ?: 20f,
                    size = (eMap["size"] as? Number)?.toInt() ?: 32,
                    html = eMap["html"] as? String ?: "",
                    align = eMap["align"] as? String ?: "left",
                    src = eMap["src"] as? String ?: ""
                )
            }
            SlideItem(id = sid, els = els)
        }
        return if (slides.isEmpty()) defaultDeck() else DeckContent(theme = theme, slides = slides)
    }

    fun buildPreview(
        type: LumenNodeType,
        content: Map<String, Any?>,
        imageThumb: String? = null
    ): Map<String, Any?> = when (type) {
        LumenNodeType.FOLDER -> emptyMap()
        LumenNodeType.DOC -> {
            val plain = LumenPackage.htmlStripToPlain(content["html"] as? String ?: "")
            mapOf("snippet" to plain.take(220))
        }
        LumenNodeType.CODE -> {
            val text = content["text"] as? String ?: ""
            val lang = content["lang"] as? String ?: "html"
            mapOf(
                "snippet" to text.lines().take(4).joinToString("\n").take(260),
                "lang" to lang.take(20)
            )
        }
        LumenNodeType.SHEET -> {
            val cells = mapToCells(content)
            val evaluated = FormulaEngine.evaluateAll(cells)
            val previewCells = linkedMapOf<String, Map<String, Any>>()
            for (r in 0..2) {
                for (c in 0..2) {
                    val id = FormulaEngine.refName(c, r)
                    val cell = cells[id] ?: continue
                    val disp = if (cell.v.isEmpty()) "" else FormulaEngine.formatValue(evaluated[id]).take(48)
                    if (disp.isNotEmpty() || cell.b) {
                        previewCells[id] = buildMap {
                            put("v", disp)
                            if (cell.b) put("b", true)
                        }
                    }
                }
            }
            mapOf("cells" to previewCells)
        }
        LumenNodeType.SLIDES -> {
            val deck = mapToDeck(content)
            val firstTitle = deck.slides.firstOrNull()?.els?.firstOrNull { it.type == "text" }?.html
                ?.let { LumenPackage.htmlStripToPlain(it) }
                ?.take(120)
                ?: ""
            mapOf(
                "title" to firstTitle,
                "count" to deck.slides.size.toLong(),
                "theme" to deck.theme.take(32)
            )
        }
        LumenNodeType.IMAGE -> {
            val thumb = imageThumb?.takeIf { it.isNotBlank() && it.length <= 40_000 }
                ?: (content["thumb"] as? String)?.takeIf { it.isNotBlank() && it.length <= 40_000 }
            if (thumb != null) mapOf("thumb" to thumb) else emptyMap()
        }
    }
}
