package com.example.domain

import com.example.data.persistence.AtomicFileStore
import com.example.ui.LunaChatMessage
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Atomic, unbounded per-user conversation store for Luna Core.
 * Persists full chat messages cleanly across sessions without arbitrary turn caps.
 */
class LunaChatHistoryStore(
    private val baseDir: File?
) {
    private fun fileForUser(userId: String): File? {
        val dir = baseDir ?: return null
        val safeUser = userId.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "default" }
        return File(dir, "luna_chat_history_$safeUser.json")
    }

    fun load(userId: String): List<LunaChatMessage> {
        val file = fileForUser(userId) ?: return emptyList()
        val raw = AtomicFileStore.readTextOrNull(file) ?: return emptyList()
        return runCatching {
            val root = JSONObject(raw)
            val arr = root.optJSONArray("messages") ?: return@runCatching emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val text = obj.optString("text", "")
                    if (text.isBlank()) continue
                    val actionsArr = obj.optJSONArray("actionsTaken") ?: JSONArray()
                    val actions = (0 until actionsArr.length())
                        .map { idx -> actionsArr.optString(idx, "").trim() }
                        .filter { it.isNotEmpty() }
                    val attachmentsArr = obj.optJSONArray("attachmentLabels") ?: JSONArray()
                    val attachmentLabels = (0 until attachmentsArr.length())
                        .map { idx -> attachmentsArr.optString(idx, "").trim() }
                        .filter { it.isNotEmpty() }
                    add(
                        LunaChatMessage(
                            id = obj.optString("id", "").ifBlank { LumenDefaults.newUid() },
                            isUser = obj.optBoolean("isUser", true),
                            text = text,
                            timestampMs = obj.optLong("timestampMs", System.currentTimeMillis()),
                            actionsTaken = actions,
                            isFallback = obj.optBoolean("isFallback", false),
                            attachmentLabels = attachmentLabels
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun save(userId: String, messages: List<LunaChatMessage>) {
        val file = fileForUser(userId) ?: return
        val arr = JSONArray()
        messages.forEach { msg ->
            arr.put(
                JSONObject().apply {
                    put("id", msg.id)
                    put("isUser", msg.isUser)
                    put("text", msg.text)
                    put("timestampMs", msg.timestampMs)
                    put("actionsTaken", JSONArray(msg.actionsTaken))
                    put("isFallback", msg.isFallback)
                    put("attachmentLabels", JSONArray(msg.attachmentLabels))
                }
            )
        }
        val root = JSONObject().apply {
            put("version", 1)
            put("updatedAtMs", System.currentTimeMillis())
            put("messages", arr)
        }
        AtomicFileStore.writeTextAtomic(file, root.toString())
    }

    fun clear(userId: String) {
        val file = fileForUser(userId) ?: return
        if (file.exists()) {
            file.delete()
        }
    }
}
