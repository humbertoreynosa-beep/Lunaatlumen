package com.example.data.repository

import com.example.data.model.LumenContact
import com.example.data.model.LumenNode
import com.example.data.model.LumenNodeType
import com.example.data.model.MailFolder
import com.example.data.model.MailMessage
import com.example.data.model.MailSendResult
import com.example.data.model.RecipientLookupResult
import com.example.data.model.UserWorkspace
import com.example.data.model.VersionSnapshot
import com.example.data.persistence.AtomicFileStore
import com.example.domain.BitmapUtils
import com.example.domain.HtmlSanitizer
import com.example.domain.LumenDefaults
import com.google.firebase.Timestamp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Date
import java.util.UUID

class LocalWorkspaceRepository(
    private val storageDir: File? = null
) : WorkspaceRepository {
    private val ioLock = Any()
    private val workspaceFlow = MutableStateFlow<UserWorkspace?>(null)
    private val nodesFlow = MutableStateFlow<List<LumenNode>>(emptyList())
    private val payloadsFlow = MutableStateFlow<Map<String, Map<String, Any?>>>(emptyMap())
    private val revisionsFlow = MutableStateFlow<Map<String, List<VersionSnapshot>>>(emptyMap())
    private val lastSnapshotTimes = mutableMapOf<String, Long>()
    private val originalsMap = mutableMapOf<String, String>()
    private val messagesFlow = MutableStateFlow<List<MailMessage>>(emptyList())
    private val contactsFlow = MutableStateFlow<List<LumenContact>>(emptyList())
    private var seeded = false

    init {
        loadFromDisk()
    }

    override fun observeWorkspace(userId: String): Flow<UserWorkspace?> = workspaceFlow.asStateFlow()

    override suspend fun getWorkspaceOnce(userId: String): UserWorkspace? = workspaceFlow.value

    override suspend fun saveWorkspaceMetadata(
        userId: String,
        displayName: String?,
        seeded: Boolean?
    ) {
        val nowTs = Timestamp(Date(System.currentTimeMillis()))
        val cleanName = displayName?.trim()?.takeIf { it.isNotEmpty() }?.take(100)
        workspaceFlow.update { current ->
            if (current == null) {
                UserWorkspace(
                    userId = userId,
                    seeded = seeded ?: this.seeded,
                    displayName = cleanName,
                    createdAt = nowTs,
                    updatedAt = nowTs
                )
            } else {
                current.copy(
                    displayName = cleanName ?: current.displayName,
                    seeded = seeded ?: current.seeded,
                    updatedAt = nowTs
                )
            }
        }
        persistToDiskAsync()
    }

    override fun observeNodes(userId: String): Flow<List<LumenNode>> = nodesFlow.asStateFlow()

    override fun observeNode(userId: String, nodeId: String): Flow<LumenNode?> =
        nodesFlow.map { list -> list.firstOrNull { it.id == nodeId } }

    override fun observeNodeContent(userId: String, nodeId: String): Flow<Map<String, Any?>> =
        payloadsFlow.map { map -> map[nodeId] ?: emptyMap() }

    override fun observeMessages(userId: String): Flow<List<MailMessage>> = messagesFlow.asStateFlow()

    override fun observeContacts(userId: String): Flow<List<LumenContact>> = contactsFlow.asStateFlow()

    override suspend fun getNodesOnce(userId: String): List<LumenNode> = nodesFlow.value

    override suspend fun getNodeById(userId: String, nodeId: String): LumenNode? =
        nodesFlow.value.firstOrNull { it.id == nodeId }

    override suspend fun getNodeContentOnce(userId: String, nodeId: String): Map<String, Any?> =
        payloadsFlow.value[nodeId]
            ?: nodesFlow.value.firstOrNull { it.id == nodeId }?.content
            ?: emptyMap()

    override suspend fun getNodeRevisions(userId: String, nodeId: String): List<VersionSnapshot> =
        revisionsFlow.value[nodeId] ?: emptyList()

    override suspend fun getImageOriginalDataUrl(userId: String, nodeId: String): String? =
        originalsMap[nodeId] ?: (getNodeContentOnce(userId, nodeId)["dataUrl"] as? String)

    override suspend fun getContactsOnce(userId: String): List<LumenContact> = contactsFlow.value

    override suspend fun ensureWorkspaceAndSeed(userId: String, displayName: String?) {
        if (seeded) return
        seeded = true
        val nowMs = System.currentTimeMillis()
        val nowTs = Timestamp(Date(nowMs))
        val lumenAddr = LumenDefaults.defaultLumenAddress(displayName, null)
        val lumenHandle = lumenAddr.substringBefore('@')
        if (workspaceFlow.value == null) {
            workspaceFlow.value = UserWorkspace(
                userId = userId,
                seeded = true,
                displayName = displayName,
                lumenHandle = lumenHandle,
                lumenEmail = lumenAddr,
                createdAt = nowTs,
                updatedAt = nowTs
            )
        } else {
            workspaceFlow.update { it?.copy(seeded = true, updatedAt = nowTs) }
        }

        val projId = UUID.randomUUID().toString()
        val personalId = UUID.randomUUID().toString()
        val docId = UUID.randomUUID().toString()
        val sheetId = UUID.randomUUID().toString()
        val slidesId = UUID.randomUUID().toString()

        val welcomeContent = mapOf("html" to LumenDefaults.sampleWelcomeHtml())
        val budgetContent = LumenDefaults.cellsToMap(LumenDefaults.sampleBudgetCells())
        val pitchContent = LumenDefaults.deckToMap(LumenDefaults.defaultDeck())

        payloadsFlow.value = mapOf(
            docId to welcomeContent,
            sheetId to budgetContent,
            slidesId to pitchContent
        )

        nodesFlow.value = listOf(
            LumenNode(
                id = projId,
                kind = "folder",
                type = "folder",
                name = "Projects",
                parent = "root",
                opened = nowMs,
                createdAt = nowTs,
                updatedAt = nowTs
            ),
            LumenNode(
                id = personalId,
                kind = "folder",
                type = "folder",
                name = "Personal",
                parent = "root",
                opened = nowMs,
                createdAt = nowTs,
                updatedAt = nowTs
            ),
            LumenNode(
                id = docId,
                kind = "file",
                type = LumenNodeType.DOC.wire,
                name = "Welcome to Lumen",
                parent = "root",
                fav = true,
                tags = listOf("guide"),
                opened = nowMs,
                preview = LumenDefaults.buildPreview(LumenNodeType.DOC, welcomeContent),
                createdAt = nowTs,
                updatedAt = nowTs
            ),
            LumenNode(
                id = sheetId,
                kind = "file",
                type = LumenNodeType.SHEET.wire,
                name = "Budget 2026",
                parent = projId,
                tags = listOf("work"),
                opened = nowMs - 1000L,
                preview = LumenDefaults.buildPreview(LumenNodeType.SHEET, budgetContent),
                createdAt = nowTs,
                updatedAt = Timestamp(Date(nowMs - 1000L))
            ),
            LumenNode(
                id = slidesId,
                kind = "file",
                type = LumenNodeType.SLIDES.wire,
                name = "Product pitch",
                parent = projId,
                tags = listOf("work"),
                opened = nowMs - 2000L,
                preview = LumenDefaults.buildPreview(LumenNodeType.SLIDES, pitchContent),
                createdAt = nowTs,
                updatedAt = Timestamp(Date(nowMs - 2000L))
            )
        )

        messagesFlow.value = LumenDefaults.sampleMessages(nowMs, lumenAddr)
        if (contactsFlow.value.isEmpty()) {
            contactsFlow.value = LumenDefaults.starterContacts().map {
                it.copy(createdAt = nowTs, updatedAt = nowTs)
            }
        }
        persistToDiskAsync()
    }

    override suspend fun createFolder(userId: String, name: String, parent: String): LumenNode {
        val nowMs = System.currentTimeMillis()
        val nowTs = Timestamp(Date(nowMs))
        val created = LumenNode(
            id = UUID.randomUUID().toString(),
            kind = "folder",
            type = "folder",
            name = name.trim().ifEmpty { "New folder" }.take(120),
            parent = parent.ifBlank { "root" },
            opened = nowMs,
            createdAt = nowTs,
            updatedAt = nowTs
        )
        nodesFlow.update { it + created }
        persistToDiskAsync()
        return created
    }

    override suspend fun createFile(
        userId: String,
        type: LumenNodeType,
        name: String,
        content: Map<String, Any?>,
        parent: String,
        tags: List<String>,
        fav: Boolean,
        history: List<Map<String, Any?>>,
        imageThumb: String?
    ): LumenNode {
        val nowMs = System.currentTimeMillis()
        val nowTs = Timestamp(Date(nowMs))
        val id = UUID.randomUUID().toString()
        val origUrl = if (type == LumenNodeType.IMAGE) {
            (content["original"] as? String)?.takeIf { it.isNotBlank() }
                ?: (content["dataUrl"] as? String)?.takeIf { it.isNotBlank() }
        } else null
        val cleanPayload = stripAuxKeysForPayload(type, content)
        val thumb = if (type == LumenNodeType.IMAGE) {
            imageThumb ?: BitmapUtils.createThumbnailDataUrl(cleanPayload["dataUrl"] as? String)
        } else null
        val preview = LumenDefaults.buildPreview(type, cleanPayload, thumb)
        val maxHist = if (type == LumenNodeType.IMAGE) 2 else 15

        if (!origUrl.isNullOrBlank()) {
            originalsMap[id] = origUrl
        }
        payloadsFlow.update { it + (id to cleanPayload) }
        lastSnapshotTimes[id] = nowMs
        val revs = history.takeLast(maxHist).mapNotNull { entry ->
            val t = (entry["t"] as? Number)?.toLong() ?: return@mapNotNull null
            @Suppress("UNCHECKED_CAST")
            val c = (entry["content"] as? Map<String, Any?>)?.let { stripAuxKeysForPayload(type, it) }
                ?: return@mapNotNull null
            VersionSnapshot(t = t, content = c, id = UUID.randomUUID().toString(), kind = "snapshot")
        }
        if (revs.isNotEmpty()) {
            revisionsFlow.update { it + (id to revs) }
        }

        val created = LumenNode(
            id = id,
            kind = "file",
            type = type.wire,
            name = name.trim().ifEmpty { LumenDefaults.defaultName(type) }.take(120),
            parent = parent.ifBlank { "root" },
            fav = fav,
            tags = tags.take(15).map { it.take(40) },
            opened = nowMs,
            preview = preview,
            createdAt = nowTs,
            updatedAt = nowTs
        )
        nodesFlow.update { it + created }
        persistToDiskAsync()
        return created
    }

    override suspend fun saveFileContent(
        userId: String,
        node: LumenNode,
        newContent: Map<String, Any?>,
        forceSnapshot: Boolean,
        imageThumb: String?
    ) {
        val now = System.currentTimeMillis()
        val nowTs = Timestamp(Date(now))
        val type = node.nodeType
        val cleanPayload = stripAuxKeysForPayload(type, newContent)
        val explicitOriginal = if (type == LumenNodeType.IMAGE) {
            (newContent["original"] as? String)?.takeIf { it.isNotBlank() }
        } else null
        if (explicitOriginal != null && !originalsMap.containsKey(node.id)) {
            originalsMap[node.id] = explicitOriginal
        }
        val prevContent = payloadsFlow.value[node.id] ?: emptyMap()
        val curRevs = revisionsFlow.value[node.id] ?: emptyList()
        val lastSnapTime = lastSnapshotTimes[node.id]
            ?: curRevs.lastOrNull()?.t
            ?: node.createdMillis
        val contentChanged = prevContent != cleanPayload
        val shouldSnapshot = contentChanged &&
            (forceSnapshot || now - lastSnapTime > 60_000L)

        payloadsFlow.update { it + (node.id to cleanPayload) }

        if (shouldSnapshot && prevContent.isNotEmpty()) {
            val maxHist = if (type == LumenNodeType.IMAGE) 2 else 15
            val snap = VersionSnapshot(
                t = now,
                content = prevContent,
                id = UUID.randomUUID().toString(),
                kind = "snapshot"
            )
            revisionsFlow.update { it + (node.id to (curRevs + snap).takeLast(maxHist)) }
            lastSnapshotTimes[node.id] = now
        }

        val resolvedThumb = if (type == LumenNodeType.IMAGE) {
            imageThumb ?: BitmapUtils.createThumbnailDataUrl(cleanPayload["dataUrl"] as? String)
                ?: (node.preview["thumb"] as? String)
        } else null
        val preview = LumenDefaults.buildPreview(type, cleanPayload, resolvedThumb)

        nodesFlow.update { list ->
            list.map { item ->
                if (item.id != node.id) {
                    item
                } else {
                    item.copy(
                        preview = preview,
                        opened = now,
                        updatedAt = nowTs
                    )
                }
            }
        }
        persistToDiskAsync()
    }

    override suspend fun saveDocument(userId: String, node: LumenNode): LumenNode {
        val nowMs = System.currentTimeMillis()
        val nowTs = Timestamp(Date(nowMs))
        val docId = node.id.ifBlank { UUID.randomUUID().toString() }
        val type = node.nodeType
        val cleanPayload = stripAuxKeysForPayload(type, node.content)
        val thumb = if (type == LumenNodeType.IMAGE) {
            (node.preview["thumb"] as? String)
                ?: BitmapUtils.createThumbnailDataUrl(cleanPayload["dataUrl"] as? String)
        } else null
        val preview = LumenDefaults.buildPreview(type, cleanPayload, thumb)

        if (!node.isFolder && cleanPayload.isNotEmpty()) {
            payloadsFlow.update { it + (docId to cleanPayload) }
        }

        val normalized = node.copy(
            id = docId,
            name = node.name.trim().ifEmpty { LumenDefaults.defaultName(type) }.take(120),
            parent = node.parent.ifBlank { "root" },
            tags = node.tags.take(15).map { it.take(40) },
            opened = if (node.opened > 0L) node.opened else nowMs,
            preview = preview,
            content = emptyMap(),
            history = emptyList(),
            createdAt = node.createdAt ?: nowTs,
            updatedAt = nowTs
        )
        nodesFlow.update { list ->
            if (list.any { it.id == docId }) {
                list.map { existing ->
                    if (existing.id == docId) {
                        normalized.copy(
                            kind = existing.kind,
                            type = existing.type,
                            createdAt = existing.createdAt ?: normalized.createdAt
                        )
                    } else {
                        existing
                    }
                }
            } else {
                list + normalized
            }
        }
        persistToDiskAsync()
        return normalized
    }

    override suspend fun updateNodeMeta(
        userId: String,
        nodeId: String,
        name: String?,
        fav: Boolean?,
        tags: List<String>?,
        opened: Long?
    ) {
        val nowTs = Timestamp(Date(System.currentTimeMillis()))
        nodesFlow.update { list ->
            list.map { item ->
                if (item.id != nodeId) item
                else item.copy(
                    name = name?.trim()?.ifEmpty { "Untitled" }?.take(120) ?: item.name,
                    fav = fav ?: item.fav,
                    tags = tags?.take(15)?.map { it.take(40) } ?: item.tags,
                    opened = opened ?: item.opened,
                    updatedAt = nowTs
                )
            }
        }
        persistToDiskAsync()
    }

    override suspend fun moveNode(userId: String, nodeId: String, newParent: String, resolvedName: String) {
        val nowTs = Timestamp(Date(System.currentTimeMillis()))
        nodesFlow.update { list ->
            list.map { item ->
                if (item.id != nodeId) item
                else item.copy(parent = newParent.ifBlank { "root" }, name = resolvedName.take(120), updatedAt = nowTs)
            }
        }
        persistToDiskAsync()
    }

    override suspend fun trashNode(userId: String, nodeId: String) {
        val nowMs = System.currentTimeMillis()
        val nowTs = Timestamp(Date(nowMs))
        nodesFlow.update { list ->
            list.map { item ->
                if (item.id != nodeId) item
                else item.copy(trashed = true, trashedAt = nowMs, updatedAt = nowTs)
            }
        }
        persistToDiskAsync()
    }

    override suspend fun restoreNode(userId: String, nodeId: String, targetParent: String, resolvedName: String) {
        val nowTs = Timestamp(Date(System.currentTimeMillis()))
        nodesFlow.update { list ->
            list.map { item ->
                if (item.id != nodeId) item
                else item.copy(
                    trashed = false,
                    trashedAt = null,
                    parent = targetParent.ifBlank { "root" },
                    name = resolvedName.take(120),
                    updatedAt = nowTs
                )
            }
        }
        persistToDiskAsync()
    }

    override suspend fun purgeNodes(userId: String, nodeIds: List<String>) {
        if (nodeIds.isEmpty()) return
        val dead = nodeIds.toSet()
        nodesFlow.update { list -> list.filterNot { it.id in dead } }
        payloadsFlow.update { map -> map.filterKeys { it !in dead } }
        revisionsFlow.update { map -> map.filterKeys { it !in dead } }
        dead.forEach { originalsMap.remove(it) }
        persistToDiskAsync()
    }

    override suspend fun resolveMailRecipient(
        rawTo: String,
        currentUserId: String
    ): RecipientLookupResult {
        val parsed = parseRecipientInput(rawTo)
        return when (parsed) {
            is ParsedRecipient.Empty -> RecipientLookupResult.Empty
            is ParsedRecipient.Invalid -> RecipientLookupResult.Invalid(parsed.reason)
            is ParsedRecipient.External -> RecipientLookupResult.ExternalEmail(parsed.email)
            is ParsedRecipient.Lumen -> {
                val myHandle = workspaceFlow.value?.lumenHandle
                if (myHandle == parsed.handle) {
                    RecipientLookupResult.LumenRegistered(
                        handle = parsed.handle,
                        email = parsed.email,
                        ownerUid = currentUserId,
                        isSelf = true
                    )
                } else {
                    RecipientLookupResult.LumenNotFound(
                        handle = parsed.handle,
                        email = parsed.email
                    )
                }
            }
        }
    }

    override suspend fun sendEmail(
        senderUserId: String,
        senderLumenEmail: String,
        rawTo: String,
        subject: String,
        body: String,
        draftId: String?
    ): MailSendResult {
        if (subject.length > 300) {
            return MailSendResult.InvalidInput("Subject cannot exceed 300 characters.")
        }
        if (body.length > 20000) {
            return MailSendResult.InvalidInput("Message body cannot exceed 20,000 characters.")
        }
        val cleanSubject = subject.trim().ifEmpty { "(no subject)" }
        val now = System.currentTimeMillis()
        val nowTs = Timestamp(Date(now))
        val parsed = parseRecipientInput(rawTo)
        val senderFrom = senderLumenEmail.trim().ifBlank {
            workspaceFlow.value?.lumenEmail ?: "local@${LumenDefaults.LUMEN_DOMAIN}"
        }
        val senderHandle = senderFrom.substringBefore('@').lowercase()

        return when (parsed) {
            ParsedRecipient.Empty -> MailSendResult.InvalidInput("Enter a recipient address first.")
            is ParsedRecipient.Invalid -> MailSendResult.InvalidInput(parsed.reason)
            is ParsedRecipient.External -> {
                val sentId = UUID.randomUUID().toString()
                val sentMsg = MailMessage(
                    id = sentId,
                    folder = MailFolder.SENT.wire,
                    from = senderFrom,
                    to = parsed.email,
                    subject = cleanSubject,
                    body = body,
                    unread = false,
                    sample = false,
                    starred = false,
                    senderUid = senderUserId,
                    sentAtMs = now,
                    createdAt = nowTs,
                    updatedAt = nowTs
                )
                messagesFlow.update { list ->
                    list.filterNot { !draftId.isNullOrBlank() && it.id == draftId } + sentMsg
                }
                persistToDiskAsync()
                MailSendResult.ExternalHandoffRequired(sentId, parsed.email)
            }
            is ParsedRecipient.Lumen -> {
                val isSelf = parsed.handle == senderHandle || parsed.handle == workspaceFlow.value?.lumenHandle
                val sentId = UUID.randomUUID().toString()
                val sentMsg = MailMessage(
                    id = sentId,
                    folder = MailFolder.SENT.wire,
                    from = senderFrom,
                    to = parsed.email,
                    subject = cleanSubject,
                    body = body,
                    unread = false,
                    sample = false,
                    starred = false,
                    senderUid = senderUserId,
                    recipientHandle = parsed.handle,
                    sentAtMs = now,
                    createdAt = nowTs,
                    updatedAt = nowTs
                )
                if (isSelf) {
                    val inboxId = UUID.randomUUID().toString()
                    val inboxMsg = MailMessage(
                        id = inboxId,
                        folder = MailFolder.INBOX.wire,
                        from = senderFrom,
                        to = parsed.email,
                        subject = cleanSubject,
                        body = body,
                        unread = true,
                        sample = false,
                        starred = false,
                        senderUid = senderUserId,
                        recipientHandle = parsed.handle,
                        sentAtMs = now,
                        createdAt = nowTs,
                        updatedAt = nowTs
                    )
                    messagesFlow.update { list ->
                        list.filterNot { !draftId.isNullOrBlank() && it.id == draftId } + sentMsg + inboxMsg
                    }
                    persistToDiskAsync()
                    MailSendResult.DeliveredInApp(
                        sentMessageId = sentId,
                        deliveredMessageId = inboxId,
                        recipientEmail = parsed.email,
                        isSelf = true
                    )
                } else {
                    messagesFlow.update { list ->
                        list.filterNot { !draftId.isNullOrBlank() && it.id == draftId } + sentMsg
                    }
                    persistToDiskAsync()
                    MailSendResult.LocalPreviewSent(
                        sentMessageId = sentId,
                        recipientEmail = parsed.email
                    )
                }
            }
        }
    }

    override suspend fun saveMessage(userId: String, msg: MailMessage): String {
        val id = msg.id.ifBlank { UUID.randomUUID().toString() }
        val nowTs = Timestamp(Date(System.currentTimeMillis()))
        val normalized = msg.copy(id = id, updatedAt = nowTs, createdAt = msg.createdAt ?: nowTs)
        messagesFlow.update { list ->
            if (list.any { it.id == id }) {
                list.map { if (it.id == id) normalized else it }
            } else {
                list + normalized
            }
        }
        persistToDiskAsync()
        return id
    }

    override suspend fun updateMessageFolderAndRead(
        userId: String,
        messageId: String,
        folder: String,
        unread: Boolean
    ) {
        val nowTs = Timestamp(Date(System.currentTimeMillis()))
        messagesFlow.update { list ->
            list.map { item ->
                if (item.id != messageId) item
                else item.copy(folder = folder, unread = unread, updatedAt = nowTs)
            }
        }
        persistToDiskAsync()
    }

    override suspend fun toggleMessageStarred(
        userId: String,
        messageId: String,
        starred: Boolean
    ) {
        val nowTs = Timestamp(Date(System.currentTimeMillis()))
        messagesFlow.update { list ->
            list.map { item ->
                if (item.id != messageId) item
                else item.copy(starred = starred, updatedAt = nowTs)
            }
        }
        persistToDiskAsync()
    }

    override suspend fun deleteMessage(userId: String, messageId: String) {
        messagesFlow.update { list -> list.filterNot { it.id == messageId } }
        persistToDiskAsync()
    }

    override suspend fun saveContact(userId: String, contact: LumenContact): LumenContact {
        val nowTs = Timestamp(Date(System.currentTimeMillis()))
        val id = contact.id.ifBlank { UUID.randomUUID().toString() }
        val normalized = LumenContact(
            id = id,
            name = contact.name.trim().ifEmpty { "Contact" }.take(100),
            email = contact.email.trim().take(254),
            role = contact.role.trim().take(80),
            favorite = contact.favorite,
            createdAt = contact.createdAt ?: nowTs,
            updatedAt = nowTs
        )
        contactsFlow.update { list ->
            if (list.any { it.id == id }) {
                list.map { if (it.id == id) normalized.copy(createdAt = it.createdAt ?: nowTs) else it }
            } else {
                list + normalized
            }
        }
        persistToDiskAsync()
        return normalized
    }

    override suspend fun deleteContact(userId: String, contactId: String) {
        contactsFlow.update { list -> list.filterNot { it.id == contactId } }
        persistToDiskAsync()
    }

    private fun stripAuxKeysForPayload(
        type: LumenNodeType,
        content: Map<String, Any?>
    ): Map<String, Any?> = buildMap {
        for ((k, v) in content) {
            if (v == null) continue
            if (type == LumenNodeType.IMAGE && (k == "original" || k == "thumb")) continue
            if (type == LumenNodeType.DOC && k == "html" && v is String) {
                put(k, HtmlSanitizer.sanitize(v))
                continue
            }
            put(k, v)
        }
    }

    private suspend fun persistToDiskAsync() = withContext(Dispatchers.IO) {
        persistToDisk()
    }

    private fun persistToDisk() {
        val dir = storageDir ?: return
        synchronized(ioLock) {
            runCatching {
                dir.mkdirs()
                workspaceFlow.value?.let { ws ->
                    val wsObj = JSONObject().apply {
                        put("userId", ws.userId)
                        put("seeded", ws.seeded || seeded)
                        ws.displayName?.let { put("displayName", it) }
                        ws.contactEmail?.let { put("contactEmail", it) }
                        ws.lumenHandle?.let { put("lumenHandle", it) }
                        ws.lumenEmail?.let { put("lumenEmail", it) }
                        ws.createdAt?.toDate()?.time?.let { put("createdAtMs", it) }
                        ws.updatedAt?.toDate()?.time?.let { put("updatedAtMs", it) }
                    }
                    atomicWrite(File(dir, "workspace.json"), wsObj.toString())
                }

                val nodesArr = JSONArray()
                nodesFlow.value.forEach { n ->
                    nodesArr.put(
                        JSONObject().apply {
                            put("id", n.id)
                            put("kind", n.kind)
                            put("type", n.type)
                            put("name", n.name)
                            put("parent", n.parent)
                            put("fav", n.fav)
                            put("tags", JSONArray(n.tags))
                            put("trashed", n.trashed)
                            if (n.trashedAt != null) put("trashedAt", n.trashedAt)
                            put("opened", n.opened)
                            put("preview", toJsonObject(n.preview))
                            n.createdAt?.toDate()?.time?.let { put("createdAtMs", it) }
                            n.updatedAt?.toDate()?.time?.let { put("updatedAtMs", it) }
                        }
                    )
                }
                atomicWrite(File(dir, "nodes.json"), nodesArr.toString())

                val payloadsObj = JSONObject()
                payloadsFlow.value.forEach { (id, map) ->
                    payloadsObj.put(id, toJsonObject(map))
                }
                atomicWrite(File(dir, "payloads.json"), payloadsObj.toString())

                val revObj = JSONObject()
                revisionsFlow.value.forEach { (id, list) ->
                    val arr = JSONArray()
                    list.forEach { snap ->
                        arr.put(
                            JSONObject().apply {
                                put("id", snap.id)
                                put("t", snap.t)
                                put("kind", snap.kind)
                                put("content", toJsonObject(snap.content))
                            }
                        )
                    }
                    revObj.put(id, arr)
                }
                atomicWrite(File(dir, "revisions.json"), revObj.toString())

                val origObj = JSONObject()
                originalsMap.forEach { (id, dataUrl) -> origObj.put(id, dataUrl) }
                atomicWrite(File(dir, "originals.json"), origObj.toString())

                val msgArr = JSONArray()
                messagesFlow.value.forEach { m ->
                    msgArr.put(
                        JSONObject().apply {
                            put("id", m.id)
                            put("folder", m.folder)
                            put("from", m.from)
                            put("to", m.to)
                            put("subject", m.subject)
                            put("body", m.body)
                            put("unread", m.unread)
                            put("sample", m.sample)
                            put("starred", m.starred)
                            m.senderUid?.let { put("senderUid", it) }
                            m.recipientHandle?.let { put("recipientHandle", it) }
                            put("sentAtMs", m.sentAtMs)
                            m.createdAt?.toDate()?.time?.let { put("createdAtMs", it) }
                            m.updatedAt?.toDate()?.time?.let { put("updatedAtMs", it) }
                        }
                    )
                }
                atomicWrite(File(dir, "messages.json"), msgArr.toString())

                val contactArr = JSONArray()
                contactsFlow.value.forEach { c ->
                    contactArr.put(
                        JSONObject().apply {
                            put("id", c.id)
                            put("name", c.name)
                            put("email", c.email)
                            put("role", c.role)
                            put("favorite", c.favorite)
                            c.createdAt?.toDate()?.time?.let { put("createdAtMs", it) }
                            c.updatedAt?.toDate()?.time?.let { put("updatedAtMs", it) }
                        }
                    )
                }
                atomicWrite(File(dir, "contacts.json"), contactArr.toString())
            }
        }
    }

    private fun loadFromDisk() {
        val dir = storageDir ?: return
        synchronized(ioLock) {
            runCatching {
                val wsFile = File(dir, "workspace.json")
                AtomicFileStore.readTextOrNull(wsFile)?.let { text ->
                    val obj = JSONObject(text)
                    val ws = UserWorkspace(
                        userId = obj.optString("userId", ""),
                        seeded = obj.optBoolean("seeded", false),
                        displayName = obj.optString("displayName").takeIf { it.isNotEmpty() },
                        contactEmail = obj.optString("contactEmail").takeIf { it.isNotEmpty() },
                        lumenHandle = obj.optString("lumenHandle").takeIf { it.isNotEmpty() },
                        lumenEmail = obj.optString("lumenEmail").takeIf { it.isNotEmpty() },
                        createdAt = obj.optLong("createdAtMs", 0L).takeIf { it > 0L }?.let { Timestamp(Date(it)) },
                        updatedAt = obj.optLong("updatedAtMs", 0L).takeIf { it > 0L }?.let { Timestamp(Date(it)) }
                    )
                    workspaceFlow.value = ws
                    seeded = ws.seeded
                }

                val nodesFile = File(dir, "nodes.json")
                AtomicFileStore.readTextOrNull(nodesFile)?.let { text ->
                    val arr = JSONArray(text)
                    val parsedNodes = (0 until arr.length()).mapNotNull { idx ->
                        val o = arr.optJSONObject(idx) ?: return@mapNotNull null
                        val tagsArr = o.optJSONArray("tags")
                        val tags = if (tagsArr != null) {
                            (0 until tagsArr.length()).mapNotNull { tagsArr.optString(it).takeIf(String::isNotEmpty) }
                        } else emptyList()
                        LumenNode(
                            id = o.optString("id", ""),
                            kind = o.optString("kind", "file"),
                            type = o.optString("type", "doc"),
                            name = o.optString("name", "Untitled"),
                            parent = o.optString("parent", "root"),
                            fav = o.optBoolean("fav", false),
                            tags = tags,
                            trashed = o.optBoolean("trashed", false),
                            trashedAt = if (o.has("trashedAt") && !o.isNull("trashedAt")) o.optLong("trashedAt") else null,
                            opened = o.optLong("opened", 0L),
                            preview = fromJsonObject(o.optJSONObject("preview")),
                            createdAt = o.optLong("createdAtMs", 0L).takeIf { it > 0L }?.let { Timestamp(Date(it)) },
                            updatedAt = o.optLong("updatedAtMs", 0L).takeIf { it > 0L }?.let { Timestamp(Date(it)) }
                        )
                    }
                    nodesFlow.value = parsedNodes
                    if (parsedNodes.isNotEmpty()) seeded = true
                }

                val payloadsFile = File(dir, "payloads.json")
                AtomicFileStore.readTextOrNull(payloadsFile)?.let { text ->
                    val obj = JSONObject(text)
                    val out = linkedMapOf<String, Map<String, Any?>>()
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val id = keys.next()
                        out[id] = fromJsonObject(obj.optJSONObject(id))
                    }
                    payloadsFlow.value = out
                }

                val revFile = File(dir, "revisions.json")
                AtomicFileStore.readTextOrNull(revFile)?.let { text ->
                    val obj = JSONObject(text)
                    val out = linkedMapOf<String, List<VersionSnapshot>>()
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val id = keys.next()
                        val arr = obj.optJSONArray(id) ?: continue
                        val list = (0 until arr.length()).mapNotNull { idx ->
                            val sObj = arr.optJSONObject(idx) ?: return@mapNotNull null
                            VersionSnapshot(
                                t = sObj.optLong("t", 0L),
                                content = fromJsonObject(sObj.optJSONObject("content")),
                                id = sObj.optString("id", ""),
                                kind = sObj.optString("kind", "snapshot")
                            )
                        }
                        out[id] = list
                    }
                    revisionsFlow.value = out
                }

                val origFile = File(dir, "originals.json")
                AtomicFileStore.readTextOrNull(origFile)?.let { text ->
                    val obj = JSONObject(text)
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        originalsMap[k] = obj.optString(k, "")
                    }
                }

                val msgFile = File(dir, "messages.json")
                AtomicFileStore.readTextOrNull(msgFile)?.let { text ->
                    val arr = JSONArray(text)
                    messagesFlow.value = (0 until arr.length()).mapNotNull { idx ->
                        val o = arr.optJSONObject(idx) ?: return@mapNotNull null
                        MailMessage(
                            id = o.optString("id", ""),
                            folder = o.optString("folder", "inbox"),
                            from = o.optString("from", "me"),
                            to = o.optString("to", ""),
                            subject = o.optString("subject", ""),
                            body = o.optString("body", ""),
                            unread = o.optBoolean("unread", false),
                            sample = o.optBoolean("sample", false),
                            starred = o.optBoolean("starred", false),
                            senderUid = o.optString("senderUid").takeIf { it.isNotEmpty() },
                            recipientHandle = o.optString("recipientHandle").takeIf { it.isNotEmpty() },
                            sentAtMs = o.optLong("sentAtMs", 0L),
                            createdAt = o.optLong("createdAtMs", 0L).takeIf { it > 0L }?.let { Timestamp(Date(it)) },
                            updatedAt = o.optLong("updatedAtMs", 0L).takeIf { it > 0L }?.let { Timestamp(Date(it)) }
                        )
                    }
                }

                val contactFile = File(dir, "contacts.json")
                AtomicFileStore.readTextOrNull(contactFile)?.let { text ->
                    val arr = JSONArray(text)
                    contactsFlow.value = (0 until arr.length()).mapNotNull { idx ->
                        val o = arr.optJSONObject(idx) ?: return@mapNotNull null
                        LumenContact(
                            id = o.optString("id", ""),
                            name = o.optString("name", ""),
                            email = o.optString("email", ""),
                            role = o.optString("role", ""),
                            favorite = o.optBoolean("favorite", false),
                            createdAt = o.optLong("createdAtMs", 0L).takeIf { it > 0L }?.let { Timestamp(Date(it)) },
                            updatedAt = o.optLong("updatedAtMs", 0L).takeIf { it > 0L }?.let { Timestamp(Date(it)) }
                        )
                    }
                }
            }
        }
    }

    private fun atomicWrite(target: File, text: String) {
        AtomicFileStore.writeTextAtomic(target, text)
    }

    private fun toJsonAny(value: Any?): Any = when (value) {
        null -> JSONObject.NULL
        is JSONObject, is JSONArray -> value
        is Boolean, is Int, is Long, is Double, is Float, is String -> value
        is Map<*, *> -> toJsonObject(value)
        is Iterable<*> -> JSONArray().apply { value.forEach { put(toJsonAny(it)) } }
        else -> value.toString()
    }

    private fun toJsonObject(map: Map<*, *>?): JSONObject = JSONObject().apply {
        map?.forEach { (k, v) ->
            if (k != null) put(k.toString(), toJsonAny(v))
        }
    }

    private fun fromJsonAny(value: Any?): Any? = when (value) {
        null, JSONObject.NULL -> null
        is JSONObject -> fromJsonObject(value)
        is JSONArray -> (0 until value.length()).map { fromJsonAny(value.opt(it)) }
        else -> value
    }

    private fun fromJsonObject(obj: JSONObject?): Map<String, Any?> {
        if (obj == null) return emptyMap()
        val out = linkedMapOf<String, Any?>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            out[k] = fromJsonAny(obj.opt(k))
        }
        return out
    }
}
