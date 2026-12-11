package com.example.domain

import com.example.data.model.LumenContact
import com.example.data.model.LumenNode
import com.example.data.model.LumenNodeType
import com.example.data.model.LumenSpace
import com.example.data.model.MailMessage

sealed interface ContactResolution {
    data class ExactSingle(val contact: LumenContact) : ContactResolution
    data class Ambiguous(val query: String, val candidates: List<LumenContact>) : ContactResolution
    data class NotFound(val query: String) : ContactResolution
}

data class ParsedShareRequest(
    val recipientQuery: String,
    val note: String = ""
)

object ContactShareHelper {

    private val SHARE_PATTERNS = listOf(
        Regex(
            """^\s*(?:please\s+|can you\s+|could you\s+)?(?:share|send|email|mail|forward)\s+(?:this|it|this file|this doc|this document|this sheet|this deck|this slide|this code|current file|active file)?\s*(?:with|to)\s+(.+?)(?:\s+(?:with note|saying|about|and say|and tell (?:him|her|them))\s+(.+))?\s*$""",
            RegexOption.IGNORE_CASE
        ),
        Regex(
            """^\s*(?:share|send)\s+(?:to|with)\s+(.+?)(?:\s*:\s*(.+))?\s*$""",
            RegexOption.IGNORE_CASE
        )
    )

    fun extractShareRequest(rawCommand: String): ParsedShareRequest? {
        val trimmed = rawCommand.trim()
        if (trimmed.isEmpty()) return null
        for (pattern in SHARE_PATTERNS) {
            val match = pattern.find(trimmed) ?: continue
            var recipient = match.groupValues.getOrNull(1)?.trim().orEmpty()
                .trimEnd('.', '!', '?')
            val note = match.groupValues.getOrNull(2)?.trim().orEmpty()
            // Avoid stealing generic prompts like "send an email to schedule a meeting"
            if (recipient.isNotBlank() &&
                !recipient.equals("me", ignoreCase = false) &&
                recipient.length <= 80 &&
                !recipient.lowercase().startsWith("schedule ") &&
                !recipient.lowercase().startsWith("ask ")
            ) {
                recipient = recipient.removePrefix("my contact ").removePrefix("contact ").trim()
                if (recipient.isNotEmpty()) {
                    return ParsedShareRequest(recipientQuery = recipient, note = note)
                }
            }
        }
        return null
    }

    fun resolveContact(query: String, contacts: List<LumenContact>): ContactResolution {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return ContactResolution.NotFound(query)

        val exactEmail = contacts.filter { it.email.trim().lowercase() == q }
        if (exactEmail.size == 1) return ContactResolution.ExactSingle(exactEmail.first())
        if (exactEmail.size > 1) return ContactResolution.Ambiguous(query, exactEmail)

        val exactFull = contacts.filter { it.name.trim().lowercase() == q }
        if (exactFull.size == 1) return ContactResolution.ExactSingle(exactFull.first())
        if (exactFull.size > 1) return ContactResolution.Ambiguous(query, exactFull)

        val exactFirstOrToken = contacts.filter { contact ->
            val tokens = contact.name.lowercase().split(Regex("""\s+""")).filter { it.isNotBlank() }
            tokens.firstOrNull() == q || q in tokens
        }
        if (exactFirstOrToken.size == 1) return ContactResolution.ExactSingle(exactFirstOrToken.first())
        if (exactFirstOrToken.size > 1) return ContactResolution.Ambiguous(query, exactFirstOrToken)

        val prefixMatches = contacts.filter { contact ->
            val nameLower = contact.name.lowercase()
            val emailLower = contact.email.lowercase()
            nameLower.startsWith(q) ||
                emailLower.startsWith(q) ||
                nameLower.split(Regex("""\s+""")).any { it.startsWith(q) }
        }
        if (prefixMatches.size == 1) return ContactResolution.ExactSingle(prefixMatches.first())
        if (prefixMatches.size > 1) return ContactResolution.Ambiguous(query, prefixMatches)

        val containsMatches = contacts.filter { contact ->
            contact.name.lowercase().contains(q) ||
                contact.email.lowercase().contains(q)
        }
        return when {
            containsMatches.size == 1 -> ContactResolution.ExactSingle(containsMatches.first())
            containsMatches.size > 1 -> ContactResolution.Ambiguous(query, containsMatches)
            else -> ContactResolution.NotFound(query)
        }
    }

    fun formatSharePayload(
        currentSpace: LumenSpace,
        node: LumenNode?,
        content: Map<String, Any?>,
        evaluatedSheet: Map<String, Any>? = null,
        openMail: MailMessage? = null,
        note: String = ""
    ): Pair<String, String> {
        val cleanNote = note.trim()
        val notePrefix = if (cleanNote.isNotEmpty()) "$cleanNote\n\n" else ""

        if (currentSpace == LumenSpace.MAIL && openMail != null && node == null) {
            val subject = "Shared: ${openMail.subject.ifBlank { "Lumen message" }}"
            val body = "${notePrefix}Forwarded from Lumen Mail (from ${openMail.from}):\n\n${openMail.body}"
            return subject.take(300) to body.take(19500)
        }

        if (node == null) {
            val subject = "Shared from Lumen ${currentSpace.label}"
            val body = "${notePrefix}Shared from Lumen Workspace (${currentSpace.label})."
            return subject.take(300) to body.take(19500)
        }

        val subject = "Shared: ${node.name}"
        val details = when (node.nodeType) {
            LumenNodeType.DOC -> {
                val plain = LumenPackage.htmlStripToPlain(content["html"] as? String ?: "")
                    .ifBlank { "(Empty document)" }
                "Document: ${node.name}\n\n$plain"
            }
            LumenNodeType.SHEET -> {
                val cells = LumenDefaults.mapToCells(content)
                val eval = evaluatedSheet ?: FormulaEngine.evaluateAll(cells)
                val csv = FormulaEngine.cellsToCsv(cells)
                val lines = csv.lines().take(30).joinToString("\n")
                val evaluatedCount = eval.count { (_, v) -> v.toString().isNotBlank() }
                "Spreadsheet: ${node.name} ($evaluatedCount populated cells)\n\n" +
                    if (lines.isNotBlank()) lines else "(Empty spreadsheet)"
            }
            LumenNodeType.SLIDES -> {
                val deck = LumenDefaults.mapToDeck(content)
                val outline = deck.slides.mapIndexed { idx, slide ->
                    val texts = slide.els.filter { it.type == "text" }
                        .map { LumenPackage.htmlStripToPlain(it.html) }
                        .filter { it.isNotBlank() }
                    "Slide ${idx + 1}: ${texts.joinToString("\n  ")}"
                }.joinToString("\n\n")
                "Presentation Deck: ${node.name} (${deck.slides.size} slides · ${deck.theme})\n\n$outline"
            }
            LumenNodeType.CODE -> {
                val lang = (content["lang"] as? String ?: "txt").uppercase()
                val code = (content["text"] as? String ?: "").ifBlank { "// empty file" }
                "Code File: ${node.name} ($lang)\n\n$code"
            }
            LumenNodeType.IMAGE -> {
                "Media Studio Asset: ${node.name}\n\n[Image attached in Lumen Workspace]"
            }
            LumenNodeType.FOLDER -> {
                "Folder: ${node.name}"
            }
        }
        return subject.take(300) to ("$notePrefix$details").take(19500)
    }
}
