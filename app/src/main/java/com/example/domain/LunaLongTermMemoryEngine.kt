package com.example.domain

import com.example.os.LocalMemoryEntry
import com.example.os.LocalMemoryStore
import com.example.os.MemoryCategory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DistilledMemoryOutcome(
    val savedEntries: List<LocalMemoryEntry>,
    val forgottenKeys: List<String> = emptyList()
)

/**
 * Persistent cross-session and cross-project memory distiller & retriever for Luna.
 *
 * Automatically extracts user preferences, workflow quirks, past/active projects, explicit
 * "remember that..." directives, and user corrections from conversations and workspace activity,
 * persisting them in `LocalMemoryStore` so Luna recalls them seamlessly months later without
 * needing reminders.
 */
object LunaLongTermMemoryEngine {

    private val PREF_PATTERNS = listOf(
        Regex("""\b(?:i\s+prefer|i\s+like|my\s+favorite\s+\w+\s+is|i\s+always\s+use|always\s+use|never\s+use|please\s+always|please\s+keep\s+answers|keep\s+your\s+replies|i\s+hate\s+when)\s+([^.!?\n]{4,140})""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:call\s+me|my\s+name\s+is)\s+([A-Za-z0-9 _'-]{2,40})""", RegexOption.IGNORE_CASE)
    )

    private val PROJECT_PATTERNS = listOf(
        Regex("""\b(?:i(?:'m| am)\s+working\s+on|i(?:'m| am)\s+building|this\s+project\s+is|our\s+project\s+uses|the\s+app\s+uses|my\s+project\s+is)\s+([^.!?\n]{4,160})""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:for\s+my\s+([A-Za-z0-9_-]{3,32})\s+project)\b""", RegexOption.IGNORE_CASE)
    )

    private val QUIRK_PATTERNS = listOf(
        Regex("""\b(?:my\s+quirk\s+is|i\s+usually|i\s+tend\s+to|by\s+habit\s+i|i\s+prefer\s+testing\s+with)\s+([^.!?\n]{4,140})""", RegexOption.IGNORE_CASE)
    )

    private val CORRECTION_PATTERNS = listOf(
        Regex("""\b(?:don't\s+forget|stop\s+doing|never\s+suggest|remember\s+not\s+to|actually\s+we\s+switched\s+to)\s+([^.!?\n]{4,140})""", RegexOption.IGNORE_CASE)
    )

    private val EXPLICIT_REMEMBER_REGEX = Regex(
        """^(?:please\s+)?remember\s+(?:that\s+|for\s+later\s+|across\s+sessions\s+)?(.{4,280})$""",
        RegexOption.IGNORE_CASE
    )

    private val EXPLICIT_FORGET_REGEX = Regex(
        """^(?:please\s+)?forget\s+(?:about\s+|the\s+memory\s+|key\s+)?["']?([A-Za-z0-9_.: -]{2,80})["']?$""",
        RegexOption.IGNORE_CASE
    )

    fun distillAndPersist(
        store: LocalMemoryStore,
        userInput: String,
        assistantReply: String = "",
        activeSpace: String = "home",
        activeFileName: String? = null,
        activeLanguage: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): DistilledMemoryOutcome {
        val raw = userInput.trim()
        if (raw.isEmpty()) return DistilledMemoryOutcome(emptyList())

        val saved = mutableListOf<LocalMemoryEntry>()
        val forgotten = mutableListOf<String>()

        // 0. Explicit "forget <key or topic>"
        val forgetMatch = EXPLICIT_FORGET_REGEX.matchEntire(raw)
        if (forgetMatch != null) {
            val target = forgetMatch.groupValues[1].trim()
            if (store.delete(target)) {
                forgotten += target
            } else {
                store.list(query = target, limit = 5).forEach { candidate ->
                    if (store.delete(candidate.key)) forgotten += candidate.key
                }
            }
            return DistilledMemoryOutcome(savedEntries = emptyList(), forgottenKeys = forgotten)
        }

        // 1. Explicit "remember that ..."
        val rememberMatch = EXPLICIT_REMEMBER_REGEX.matchEntire(raw)
        if (rememberMatch != null && !raw.lowercase().startsWith("remember locally ")) {
            val note = rememberMatch.groupValues[1].trim()
            val cat = inferCategory(note)
            val slug = slugify(note, maxLen = 36)
            saved += store.saveStructured(
                key = "${cat.wire}.$slug",
                value = note,
                tags = listOf(cat.wire, "explicit", activeSpace.lowercase()),
                category = cat.wire,
                importance = 0.95f,
                source = "explicit_chat",
                pinned = true,
                nowMs = nowMs
            )
        }

        // 2. Implicit Preferences
        PREF_PATTERNS.forEach { rx ->
            rx.findAll(raw).forEach { m ->
                val fragment = m.value.trim().trimEnd('.', '!')
                val slug = slugify(m.groupValues.getOrNull(1).orEmpty().ifBlank { fragment }, 32)
                if (slug.isNotBlank()) {
                    saved += store.saveStructured(
                        key = "pref.$slug",
                        value = fragment,
                        tags = listOf("preference", activeSpace.lowercase()),
                        category = MemoryCategory.PREFERENCE.wire,
                        importance = 0.90f,
                        source = "distilled_chat",
                        pinned = false,
                        nowMs = nowMs
                    )
                }
            }
        }

        // 3. Implicit Projects & Stack
        PROJECT_PATTERNS.forEach { rx ->
            rx.findAll(raw).forEach { m ->
                val fragment = m.value.trim().trimEnd('.', '!')
                val slug = slugify(m.groupValues.getOrNull(1).orEmpty().ifBlank { fragment }, 32)
                if (slug.isNotBlank()) {
                    saved += store.saveStructured(
                        key = "project.$slug",
                        value = buildString {
                            append(fragment)
                            if (!activeFileName.isNullOrBlank()) append(" (file: $activeFileName)")
                        },
                        tags = buildList {
                            add("project")
                            if (!activeLanguage.isNullOrBlank()) add(activeLanguage.lowercase())
                        },
                        category = MemoryCategory.PROJECT.wire,
                        importance = 0.88f,
                        source = "distilled_project",
                        pinned = false,
                        nowMs = nowMs
                    )
                }
            }
        }

        // 4. Implicit Quirks / Habits
        QUIRK_PATTERNS.forEach { rx ->
            rx.findAll(raw).forEach { m ->
                val fragment = m.value.trim().trimEnd('.', '!')
                val slug = slugify(m.groupValues.getOrNull(1).orEmpty().ifBlank { fragment }, 32)
                if (slug.isNotBlank()) {
                    saved += store.saveStructured(
                        key = "quirk.$slug",
                        value = fragment,
                        tags = listOf("quirk", "habit"),
                        category = MemoryCategory.QUIRK.wire,
                        importance = 0.88f,
                        source = "distilled_quirk",
                        pinned = false,
                        nowMs = nowMs
                    )
                }
            }
        }

        // 5. Implicit Corrections / Avoidances
        CORRECTION_PATTERNS.forEach { rx ->
            rx.findAll(raw).forEach { m ->
                val fragment = m.value.trim().trimEnd('.', '!')
                val slug = slugify(m.groupValues.getOrNull(1).orEmpty().ifBlank { fragment }, 32)
                if (slug.isNotBlank()) {
                    saved += store.saveStructured(
                        key = "correction.$slug",
                        value = fragment,
                        tags = listOf("correction", activeSpace.lowercase()),
                        category = MemoryCategory.CORRECTION.wire,
                        importance = 0.94f,
                        source = "distilled_correction",
                        pinned = false,
                        nowMs = nowMs
                    )
                }
            }
        }

        // 6. Rolling cross-session episodic digest for meaningful turns
        if (raw.length >= 16 && !raw.lowercase().startsWith("hi") && !raw.lowercase().startsWith("hey")) {
            val dateTag = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))
            val existingLines = store.get("episode.last_sessions")?.value
                ?.lines()
                ?.map { it.trim() }
                ?.filter { it.isNotBlank() }
                .orEmpty()
            val fileSuffix = activeFileName?.takeIf { it.isNotBlank() }?.let { " [$activeSpace/$it]" } ?: " [$activeSpace]"
            val snippet = raw.replace('\n', ' ').replace(Regex("\\s+"), " ").take(110)
            val newBullet = "[$dateTag]$fileSuffix User: $snippet" +
                if (assistantReply.isNotBlank()) " -> Outcome: ${assistantReply.replace('\n', ' ').take(75)}" else ""
            val merged = (existingLines.filterNot { it.contains(snippet.take(40)) } + newBullet).takeLast(10)
            saved += store.saveStructured(
                key = "episode.last_sessions",
                value = merged.joinToString("\n"),
                tags = listOf("episodic", "history", activeSpace.lowercase()),
                category = MemoryCategory.EPISODIC.wire,
                importance = 0.72f,
                source = "episodic_digest",
                pinned = false,
                nowMs = nowMs
            )
        }

        return DistilledMemoryOutcome(savedEntries = saved.distinctBy { it.key }, forgottenKeys = forgotten)
    }

    fun recordWorkspaceProjectTouch(
        store: LocalMemoryStore,
        fileName: String,
        fileType: String,
        language: String? = null,
        summaryHint: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): LocalMemoryEntry {
        val cleanName = fileName.trim().ifBlank { "workspace_file" }
        val slug = slugify(cleanName, 36)
        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))
        val desc = buildString {
            append("Project artifact \"$cleanName\" ($fileType")
            if (!language.isNullOrBlank()) append(", $language")
            append("), last active $dateStr")
            if (!summaryHint.isNullOrBlank()) append(" — ${summaryHint.take(90)}")
        }
        return store.saveStructured(
            key = "workspace.$slug",
            value = desc,
            tags = buildList {
                add("project")
                add(fileType.lowercase())
                if (!language.isNullOrBlank()) add(language.lowercase())
            },
            category = MemoryCategory.PROJECT.wire,
            importance = 0.76f,
            source = "workspace_activity",
            pinned = false,
            nowMs = nowMs
        )
    }

    fun buildPromptMemoryBlock(
        store: LocalMemoryStore,
        query: String,
        activeSpace: String? = null,
        activeFileName: String? = null,
        limit: Int = 8,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val combinedQuery = listOfNotNull(query, activeSpace, activeFileName).joinToString(" ")
        val recalled = store.recallRelevant(combinedQuery, limit = limit, nowMs = nowMs)
        if (recalled.isEmpty()) return ""

        val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return buildString {
            appendLine("[LONG-TERM PERSISTENT MEMORY ACROSS SESSIONS]")
            recalled.forEach { entry ->
                val dateStr = dateFmt.format(Date(entry.updatedAtMs))
                val compactVal = entry.value.replace('\n', ' ').take(240)
                appendLine("- (${entry.category}, $dateStr) ${entry.key}: $compactVal")
            }
        }.trim()
    }

    private fun inferCategory(text: String): MemoryCategory {
        val q = text.lowercase()
        return when {
            q.contains("prefer") || q.contains("favorite") || q.contains("always") || q.contains("never") -> MemoryCategory.PREFERENCE
            q.contains("project") || q.contains("app") || q.contains("repo") || q.contains("stack") -> MemoryCategory.PROJECT
            q.contains("quirk") || q.contains("habit") || q.contains("tend to") -> MemoryCategory.QUIRK
            q.contains("mistake") || q.contains("correction") || q.contains("avoid") -> MemoryCategory.CORRECTION
            else -> MemoryCategory.FACT
        }
    }

    private fun slugify(raw: String, maxLen: Int): String =
        raw.lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(maxLen)
            .ifBlank { "note_${raw.hashCode().toUInt().toString(16)}" }
}
