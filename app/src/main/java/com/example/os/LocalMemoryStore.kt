package com.example.os

import com.example.data.persistence.AtomicFileStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.exp
import kotlin.math.ln

enum class MemoryCategory(val wire: String, val baseWeight: Float) {
    PREFERENCE("preference", 1.35f),
    QUIRK("quirk", 1.30f),
    CORRECTION("correction", 1.40f),
    PROJECT("project", 1.20f),
    FACT("fact", 1.05f),
    EPISODIC("episodic", 0.95f),
    NOTE("note", 0.90f);

    companion object {
        fun resolve(raw: String?): MemoryCategory {
            val clean = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.wire == clean } ?: NOTE
        }
    }
}

data class LocalMemoryEntry(
    val key: String,
    val value: String,
    val tags: List<String> = emptyList(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val category: String = MemoryCategory.NOTE.wire,
    val importance: Float = 0.65f,
    val createdAtMs: Long = updatedAtMs,
    val lastAccessedAtMs: Long = updatedAtMs,
    val accessCount: Int = 1,
    val source: String = "manual",
    val pinned: Boolean = false
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "key" to key,
        "value" to value,
        "tags" to tags,
        "updated_at_ms" to updatedAtMs,
        "category" to category,
        "importance" to importance,
        "created_at_ms" to createdAtMs,
        "last_accessed_at_ms" to lastAccessedAtMs,
        "access_count" to accessCount,
        "source" to source,
        "pinned" to pinned
    )
}

/**
 * Atomic persistent on-device semantic, preference, project, and episodic memory store enabling Luna
 * to retain preferences, past projects, quirks, and verified facts across sessions and months
 * without requiring cloud connectivity or repeated reminders.
 */
class LocalMemoryStore(
    private val storageDir: File? = null
) {
    private val storeFile: File?
        get() = storageDir?.let { File(it.apply { mkdirs() }, "local_memory.json") }

    private val entries = ConcurrentHashMap<String, LocalMemoryEntry>()
    private val lock = Any()
    private val _entriesFlow = MutableStateFlow<List<LocalMemoryEntry>>(emptyList())
    val entriesFlow: StateFlow<List<LocalMemoryEntry>> = _entriesFlow.asStateFlow()

    init {
        loadFromDisk()
    }

    fun save(key: String, value: String, tags: List<String> = emptyList()): LocalMemoryEntry =
        saveStructured(
            key = key,
            value = value,
            tags = tags,
            category = MemoryCategory.NOTE.wire,
            importance = 0.65f,
            source = "manual",
            pinned = false
        )

    fun saveStructured(
        key: String,
        value: String,
        tags: List<String> = emptyList(),
        category: String = MemoryCategory.NOTE.wire,
        importance: Float = 0.7f,
        source: String = "auto",
        pinned: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): LocalMemoryEntry {
        val cleanKey = key.trim().take(120)
        require(cleanKey.isNotEmpty()) { "Memory key must not be blank." }
        val cleanTags = tags.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct().take(16)
        val normCategory = MemoryCategory.resolve(category).wire
        val clampedImp = importance.coerceIn(0.1f, 1.0f)
        synchronized(lock) {
            val existing = entries[cleanKey]
            val mergedTags = ((existing?.tags.orEmpty()) + cleanTags).distinct().take(16)
            val entry = LocalMemoryEntry(
                key = cleanKey,
                value = value.take(16_384),
                tags = mergedTags,
                updatedAtMs = nowMs,
                category = normCategory,
                importance = maxOf(clampedImp, existing?.importance ?: clampedImp),
                createdAtMs = existing?.createdAtMs ?: nowMs,
                lastAccessedAtMs = nowMs,
                accessCount = (existing?.accessCount ?: 0) + 1,
                source = source.ifBlank { existing?.source ?: "auto" },
                pinned = pinned || (existing?.pinned == true)
            )
            entries[cleanKey] = entry
            persistLocked(nowMs)
            publishFlowLocked()
            return entry
        }
    }

    fun get(key: String): LocalMemoryEntry? {
        val clean = key.trim()
        synchronized(lock) {
            val existing = entries[clean] ?: return null
            val touched = existing.copy(
                lastAccessedAtMs = System.currentTimeMillis(),
                accessCount = existing.accessCount + 1
            )
            entries[clean] = touched
            publishFlowLocked()
            return touched
        }
    }

    fun delete(key: String): Boolean {
        val cleanKey = key.trim()
        synchronized(lock) {
            val removed = entries.remove(cleanKey) != null
            if (removed) {
                persistLocked()
                publishFlowLocked()
            }
            return removed
        }
    }

    fun clear(): Int {
        synchronized(lock) {
            val count = entries.size
            entries.clear()
            persistLocked()
            publishFlowLocked()
            return count
        }
    }

    fun list(
        tagFilter: String? = null,
        query: String? = null,
        limit: Int = 50,
        categoryFilter: String? = null
    ): List<LocalMemoryEntry> {
        val normTag = tagFilter?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val normQuery = query?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val normCat = categoryFilter?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        return entries.values
            .asSequence()
            .filter { e ->
                (normTag == null || normTag in e.tags) &&
                    (normCat == null || e.category.equals(normCat, ignoreCase = true)) &&
                    (normQuery == null ||
                        e.key.lowercase().contains(normQuery) ||
                        e.value.lowercase().contains(normQuery) ||
                        e.category.lowercase().contains(normQuery) ||
                        e.tags.any { it.contains(normQuery) })
            }
            .sortedWith(compareByDescending<LocalMemoryEntry> { it.pinned }.thenByDescending { it.updatedAtMs })
            .take(limit.coerceIn(1, 200))
            .toList()
    }

    /**
     * Multi-signal retrieval across preferences, quirks, corrections, and months-old projects:
     * combines lexical token match + category affinity + importance + logarithmic access reinforcement
     * + gentle multi-month exponential decay so durable user traits remain available over months.
     */
    fun recallRelevant(
        query: String,
        limit: Int = 10,
        nowMs: Long = System.currentTimeMillis(),
        alwaysIncludeAlwaysOnCategories: Boolean = true
    ): List<LocalMemoryEntry> {
        val snapshot = synchronized(lock) { entries.values.toList() }
        if (snapshot.isEmpty()) return emptyList()

        val qTokens = TOKEN_REGEX.findAll(query.lowercase())
            .map { it.value }
            .filter { it.length >= 2 }
            .toSet()

        val scored = snapshot.map { entry ->
            val hay = "${entry.key} ${entry.value} ${entry.tags.joinToString(" ")}".lowercase()
            val hayTokens = TOKEN_REGEX.findAll(hay).map { it.value }.toSet()

            val overlap = if (qTokens.isEmpty()) 0 else qTokens.count { t -> t in hayTokens || hay.contains(t) }
            val lexicalScore = if (qTokens.isEmpty()) 0.25f else (overlap.toFloat() / qTokens.size.coerceAtLeast(1).toFloat()) * 2.2f

            // Preferences, quirks, and corrections carry gentle decay across months (half-life ~180 days),
            // while regular notes decay faster (half-life ~60 days).
            val cat = MemoryCategory.resolve(entry.category)
            val ageDays = ((nowMs - entry.updatedAtMs).coerceAtLeast(0L)).toDouble() / 86_400_000.0
            val halfLifeDays = when (cat) {
                MemoryCategory.PREFERENCE, MemoryCategory.QUIRK, MemoryCategory.CORRECTION, MemoryCategory.PROJECT -> 180.0
                MemoryCategory.EPISODIC, MemoryCategory.FACT -> 120.0
                MemoryCategory.NOTE -> 60.0
            }
            val recencyFactor = exp(-0.693 * (ageDays / halfLifeDays)).toFloat().coerceIn(0.25f, 1.0f)
            val freqBoost = (1f + 0.18f * ln(entry.accessCount.coerceAtLeast(1).toFloat()))
            val pinnedBoost = if (entry.pinned) 0.75f else 0f
            val alwaysOnBoost = if (alwaysIncludeAlwaysOnCategories && cat in setOf(
                    MemoryCategory.PREFERENCE,
                    MemoryCategory.QUIRK,
                    MemoryCategory.CORRECTION
                )
            ) 0.55f else 0f

            val totalScore = (lexicalScore + alwaysOnBoost) * cat.baseWeight +
                entry.importance * recencyFactor * freqBoost +
                pinnedBoost
            entry to totalScore
        }

        val picked = scored
            .sortedByDescending { it.second }
            .take(limit.coerceIn(1, 50))
            .map { it.first }

        return picked
    }

    fun count(): Int = entries.size

    private fun loadFromDisk() {
        val file = storeFile ?: return
        synchronized(lock) {
            val read = AtomicFileStore.readTextWithRecovery(file, validateJson = true)
            val txt = read.text.orEmpty()
            if (txt.isBlank()) return
            val root = runCatching { JSONObject(txt) }.getOrNull() ?: return
            val arr = root.optJSONArray("entries") ?: return
            entries.clear()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val key = obj.optString("key", "").trim()
                if (key.isEmpty()) continue
                val value = obj.optString("value", "")
                val tagsArr = obj.optJSONArray("tags")
                val tags = buildList {
                    if (tagsArr != null) {
                        for (t in 0 until tagsArr.length()) {
                            tagsArr.optString(t, "").trim().takeIf { it.isNotEmpty() }?.let { add(it) }
                        }
                    }
                }
                val updatedAt = obj.optLong("updated_at_ms", System.currentTimeMillis())
                entries[key] = LocalMemoryEntry(
                    key = key,
                    value = value,
                    tags = tags,
                    updatedAtMs = updatedAt,
                    category = obj.optString("category", MemoryCategory.NOTE.wire),
                    importance = obj.optDouble("importance", 0.65).toFloat().coerceIn(0.1f, 1.0f),
                    createdAtMs = obj.optLong("created_at_ms", updatedAt),
                    lastAccessedAtMs = obj.optLong("last_accessed_at_ms", updatedAt),
                    accessCount = obj.optInt("access_count", 1).coerceAtLeast(1),
                    source = obj.optString("source", "manual"),
                    pinned = obj.optBoolean("pinned", false)
                )
            }
            publishFlowLocked()
        }
    }

    private fun persistLocked(nowMs: Long = System.currentTimeMillis()) {
        val file = storeFile ?: return
        val arr = JSONArray().apply {
            entries.values.sortedByDescending { it.updatedAtMs }.forEach { entry ->
                put(
                    JSONObject().apply {
                        put("key", entry.key)
                        put("value", entry.value)
                        put("tags", JSONArray(entry.tags))
                        put("updated_at_ms", entry.updatedAtMs)
                        put("category", entry.category)
                        put("importance", entry.importance.toDouble())
                        put("created_at_ms", entry.createdAtMs)
                        put("last_accessed_at_ms", entry.lastAccessedAtMs)
                        put("access_count", entry.accessCount)
                        put("source", entry.source)
                        put("pinned", entry.pinned)
                    }
                )
            }
        }
        val root = JSONObject().apply {
            put("version", 2)
            put("updated_at_ms", nowMs)
            put("entries", arr)
        }
        AtomicFileStore.writeTextAtomic(file, root.toString(2))
    }

    private fun publishFlowLocked() {
        _entriesFlow.value = entries.values
            .sortedWith(compareByDescending<LocalMemoryEntry> { it.pinned }.thenByDescending { it.updatedAtMs })
    }

    private companion object {
        val TOKEN_REGEX = Regex("[a-z0-9_+#.-]{2,}")
    }
}
