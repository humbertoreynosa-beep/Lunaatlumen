package com.example.data.model

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class LumenSpace(val key: String, val label: String) {
    HOME("home", "Luna"),
    ACTIVITY("activity", "Activity"),
    FILES("files", "Files"),
    DOCS("docs", "Docs"),
    SHEETS("sheets", "Sheets"),
    SLIDES("slides", "Slides"),
    MEDIA("crop", "Media"),
    MAIL("mail", "Mail"),
    CODE("code", "Code");

    /** True for the spaces that make up the AI development environment (agent chat, editor/terminal, files, runs). */
    val isDevCore: Boolean
        get() = this == HOME || this == CODE || this == FILES || this == ACTIVITY

    companion object {
        private val devCoreOrder: List<LumenSpace>
            get() = listOf(HOME, CODE, FILES, ACTIVITY)

        /**
         * Spaces surfaced by navigation (orb swipe, space grid, palette, launcher, Ctrl+1..N).
         * Dev-first builds (`BuildConfig.DEV_FIRST`) show only the AI-development core. The remaining spaces still
         * exist and stay reachable by agents, capabilities and [resolve], so nothing is removed.
         */
        val navigable: List<LumenSpace>
            get() = if (com.example.BuildConfig.DEV_FIRST) devCoreOrder else entries

        fun fromKey(key: String?): LumenSpace =
            entries.firstOrNull { it.key == key } ?: HOME

        fun resolve(input: String?): LumenSpace? {
            val clean = input?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            return entries.firstOrNull {
                it.key.equals(clean, ignoreCase = true) ||
                    it.label.equals(clean, ignoreCase = true) ||
                    it.name.equals(clean, ignoreCase = true)
            } ?: when (clean) {
                "activity", "tasks", "task", "processes", "process", "system", "monitor", "telemetry", "ops" -> ACTIVITY
                "media", "image", "images", "picture", "photo", "studio", "crop", "video", "videos" -> MEDIA
                "doc", "docs", "document", "documents" -> DOCS
                "sheet", "sheets", "spreadsheet", "spreadsheets" -> SHEETS
                "slide", "slides", "deck", "presentation" -> SLIDES
                "file", "files", "explorer", "storage" -> FILES
                "email", "inbox", "messages" -> MAIL
                "editor", "terminal", "ide", "dev" -> CODE
                "home", "luna", "os", "shell", "dashboard", "start" -> HOME
                else -> null
            }
        }
    }
}

enum class LumenNodeType(val wire: String, val label: String, val space: LumenSpace?) {
    FOLDER("folder", "Folder", null),
    DOC("doc", "Document", LumenSpace.DOCS),
    SHEET("sheet", "Sheet", LumenSpace.SHEETS),
    SLIDES("slides", "Deck", LumenSpace.SLIDES),
    CODE("code", "Code", LumenSpace.CODE),
    IMAGE("image", "Image", LumenSpace.MEDIA);

    companion object {
        fun fromWire(wire: String): LumenNodeType =
            entries.firstOrNull { it.wire == wire } ?: DOC
    }
}

enum class MailFolder(val wire: String, val label: String) {
    INBOX("inbox", "Inbox"),
    SENT("sent", "Sent"),
    DRAFTS("drafts", "Drafts"),
    TRASH("trash", "Trash");

    companion object {
        fun fromWire(wire: String): MailFolder =
            entries.firstOrNull { it.wire == wire } ?: INBOX
    }
}

@IgnoreExtraProperties
data class UserWorkspace(
    val userId: String = "",
    val seeded: Boolean = false,
    val displayName: String? = null,
    val contactEmail: String? = null,
    val lumenHandle: String? = null,
    val lumenEmail: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = buildMap {
        put("userId", userId)
        put("seeded", seeded)
        if (!displayName.isNullOrBlank()) put("displayName", displayName.trim().take(100))
        if (!contactEmail.isNullOrBlank()) put("contactEmail", contactEmail.trim().take(254))
        if (!lumenHandle.isNullOrBlank() && !lumenEmail.isNullOrBlank()) {
            put("lumenHandle", lumenHandle)
            put("lumenEmail", lumenEmail)
        }
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }
}

@IgnoreExtraProperties
data class UserProfile(
    val userId: String = "",
    val seeded: Boolean = false,
    val displayName: String? = null,
    val contactEmail: String? = null,
    val lumenHandle: String? = null,
    val lumenEmail: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@IgnoreExtraProperties
data class LumenAddressClaim(
    val handle: String = "",
    val email: String = "",
    val ownerUid: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "handle" to handle,
        "email" to email,
        "ownerUid" to ownerUid,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )
}

@IgnoreExtraProperties
data class LumenNode(
    @DocumentId val id: String = "",
    val kind: String = "file",
    val type: String = "doc",
    val name: String = "Untitled",
    val parent: String = "root",
    val fav: Boolean = false,
    val tags: List<String> = emptyList(),
    val trashed: Boolean = false,
    val trashedAt: Long? = null,
    val opened: Long = 0L,
    val preview: Map<String, Any?> = emptyMap(),
    // Optional legacy fields retained only for backwards-compatible reads and in-memory convenience
    val content: Map<String, Any?> = emptyMap(),
    val history: List<Map<String, Any?>> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val isFolder: Boolean get() = kind == "folder"
    val nodeType: LumenNodeType get() = LumenNodeType.fromWire(type)

    val updatedMillis: Long
        get() = (updatedAt ?: createdAt)?.toDate()?.time ?: opened

    val createdMillis: Long
        get() = createdAt?.toDate()?.time ?: opened

    fun toCreateMap(): Map<String, Any> {
        val raw = mutableMapOf<String, Any?>(
            "kind" to kind,
            "type" to type,
            "name" to name.take(120),
            "parent" to parent,
            "fav" to fav,
            "tags" to tags.take(15).map { it.take(40) },
            "trashed" to trashed,
            "trashedAt" to trashedAt,
            "opened" to opened.coerceAtLeast(0L),
            "preview" to preview,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        @Suppress("UNCHECKED_CAST")
        return raw.filterValues { it != null } as Map<String, Any>
    }
}

@IgnoreExtraProperties
data class MailMessage(
    @DocumentId val id: String = "",
    val folder: String = "inbox",
    val from: String = "me",
    val to: String = "",
    val subject: String = "",
    val body: String = "",
    val unread: Boolean = false,
    val sample: Boolean = false,
    val starred: Boolean = false,
    val senderUid: String? = null,
    val recipientHandle: String? = null,
    val sentAtMs: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        val raw = mutableMapOf<String, Any?>(
            "folder" to folder,
            "from" to from.take(200),
            "to" to to.take(300),
            "subject" to subject.take(300),
            "body" to body.take(20000),
            "unread" to unread,
            "sample" to sample,
            "starred" to starred,
            "senderUid" to senderUid?.takeIf { it.isNotBlank() }?.take(128),
            "recipientHandle" to recipientHandle?.takeIf { it.isNotBlank() }?.take(40),
            "sentAtMs" to sentAtMs.coerceAtLeast(0L),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        @Suppress("UNCHECKED_CAST")
        return raw.filterValues { it != null } as Map<String, Any>
    }
}

sealed interface RecipientLookupResult {
    data object Empty : RecipientLookupResult
    data class LumenRegistered(
        val handle: String,
        val email: String,
        val ownerUid: String,
        val isSelf: Boolean
    ) : RecipientLookupResult

    data class LumenNotFound(
        val handle: String,
        val email: String
    ) : RecipientLookupResult

    data class ExternalEmail(
        val email: String
    ) : RecipientLookupResult

    data class Invalid(
        val reason: String
    ) : RecipientLookupResult
}

sealed interface MailSendResult {
    data class DeliveredInApp(
        val sentMessageId: String,
        val deliveredMessageId: String,
        val recipientEmail: String,
        val isSelf: Boolean
    ) : MailSendResult

    data class LocalPreviewSent(
        val sentMessageId: String,
        val recipientEmail: String
    ) : MailSendResult

    data class ExternalHandoffRequired(
        val sentMessageId: String,
        val externalEmail: String
    ) : MailSendResult

    data class RecipientNotFound(
        val recipientEmail: String
    ) : MailSendResult

    data class InvalidInput(
        val reason: String
    ) : MailSendResult
}

@IgnoreExtraProperties
data class LumenContact(
    @DocumentId val id: String = "",
    val name: String = "",
    val email: String = "",
    val role: String = "",
    val favorite: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "name" to name.trim().take(100),
        "email" to email.trim().take(254),
        "role" to role.trim().take(80),
        "favorite" to favorite,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )
}

sealed interface ShareContentResult {
    data class Sent(
        val contact: LumenContact,
        val subject: String,
        val summary: String,
        val externalHandoffBody: String? = null
    ) : ShareContentResult

    data class Ambiguous(
        val query: String,
        val candidates: List<LumenContact>,
        val note: String = ""
    ) : ShareContentResult

    data class ContactMissing(
        val query: String,
        val note: String = ""
    ) : ShareContentResult

    data class RecipientUnregistered(
        val contact: LumenContact,
        val subject: String,
        val body: String
    ) : ShareContentResult

    data class Error(val message: String) : ShareContentResult
}

data class SheetCell(
    val v: String = "",
    val b: Boolean = false
)

data class SlideElement(
    val id: String,
    val type: String, // "text" or "img"
    val x: Float = 8f,
    val y: Float = 20f,
    val w: Float = 84f,
    val h: Float = 20f,
    val size: Int = 32,
    val html: String = "",
    val align: String = "left",
    val src: String = ""
)

data class SlideItem(
    val id: String,
    val els: List<SlideElement> = emptyList()
)

data class DeckContent(
    val theme: String = "aurora",
    val slides: List<SlideItem> = emptyList()
)

data class VersionSnapshot(
    val t: Long = 0L,
    val content: Map<String, Any?> = emptyMap(),
    val id: String = "",
    val kind: String = "snapshot"
)

sealed interface ClipboardTrayItem {
    val id: String
    val fromSpace: String
    val createdAtMs: Long

    data class TextItem(
        override val id: String,
        override val fromSpace: String,
        override val createdAtMs: Long,
        val text: String
    ) : ClipboardTrayItem

    data class TableItem(
        override val id: String,
        override val fromSpace: String,
        override val createdAtMs: Long,
        val rows: List<List<String>>
    ) : ClipboardTrayItem

    data class ImageItem(
        override val id: String,
        override val fromSpace: String,
        override val createdAtMs: Long,
        val dataUrl: String
    ) : ClipboardTrayItem
}

enum class FilesScope {
    FOLDER, RECENT, FAVORITES, TRASH, TAG, SEARCH
}

enum class FilesSort(val key: String, val label: String) {
    UPDATED("updated", "Recent"),
    NAME("name", "Name"),
    TYPE("type", "Type"),
    CREATED("created", "Created")
}
