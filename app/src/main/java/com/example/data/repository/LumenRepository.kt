package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.data.firebase.OperationType
import com.example.data.firebase.handleFirestoreError
import com.example.data.model.LumenContact
import com.example.data.model.LumenNode
import com.example.data.model.LumenNodeType
import com.example.data.model.MailFolder
import com.example.data.model.MailMessage
import com.example.data.model.MailSendResult
import com.example.data.model.RecipientLookupResult
import com.example.data.model.UserWorkspace
import com.example.data.model.VersionSnapshot
import com.example.domain.BitmapUtils
import com.example.domain.HtmlSanitizer
import com.example.domain.LumenDefaults
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

typealias FirestoreWorkspaceRepository = LumenRepository

class LumenRepository(private val db: FirebaseFirestore) : WorkspaceRepository {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val lastSnapshotTimes = ConcurrentHashMap<String, Long>()

    private fun userDocRef(userId: String) = db.collection(USERS_COLLECTION).document(userId)
    private fun nodesCol(userId: String) = userDocRef(userId).collection(NODES_COLLECTION)
    private fun payloadDoc(userId: String, nodeId: String) =
        nodesCol(userId).document(nodeId).collection(PAYLOAD_COLLECTION).document(CURRENT_PAYLOAD_ID)

    private fun revisionsCol(userId: String, nodeId: String) =
        nodesCol(userId).document(nodeId).collection(REVISIONS_COLLECTION)

    private fun messagesCol(userId: String) = userDocRef(userId).collection(MESSAGES_COLLECTION)
    private fun contactsCol(userId: String) = userDocRef(userId).collection(CONTACTS_COLLECTION)
    private fun addressDocRef(handle: String) = db.collection(ADDRESSES_COLLECTION).document(handle)

    private fun <T> Flow<T>.logAndRethrowFirestoreErrors(
        operationType: OperationType,
        path: String
    ): Flow<T> = catch { error ->
        val fsErr = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (fsErr == null && error is CancellationException) throw error
        handleFirestoreError(error, operationType, path)
        throw error
    }

    override fun observeWorkspace(userId: String): Flow<UserWorkspace?> {
        val ref = userDocRef(userId)
        return ref.snapshots()
            .map { snapshot ->
                if (!snapshot.exists()) {
                    null
                } else {
                    snapshot.toObject(
                        UserWorkspace::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
            }
            .flowOn(Dispatchers.Default)
            .logAndRethrowFirestoreErrors(OperationType.GET, ref.path)
    }

    override suspend fun getWorkspaceOnce(userId: String): UserWorkspace? {
        val ref = userDocRef(userId)
        return try {
            val snap = ref.get().await()
            withContext(Dispatchers.Default) {
                if (!snap.exists()) {
                    null
                } else {
                    snap.toObject(
                        UserWorkspace::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, ref.path)
            throw e
        }
    }

    override suspend fun saveWorkspaceMetadata(
        userId: String,
        displayName: String?,
        seeded: Boolean?
    ) {
        val ref = userDocRef(userId)
        val cleanName = displayName?.trim()?.takeIf { it.isNotEmpty() }?.take(100)
        try {
            val snap = ref.get().await()
            if (!snap.exists()) {
                ref.set(
                    UserWorkspace(
                        userId = userId,
                        seeded = seeded ?: false,
                        displayName = cleanName
                    ).toCreateMap()
                ).await()
            } else {
                val updates = buildMap<String, Any> {
                    if (cleanName != null) put("displayName", cleanName)
                    if (seeded != null) put("seeded", seeded)
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                ref.update(updates).await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, ref.path)
            throw e
        }
    }

    override fun observeNodes(userId: String): Flow<List<LumenNode>> {
        val col = nodesCol(userId)
        return col.snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    LumenNode::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }
            .flowOn(Dispatchers.Default)
            .logAndRethrowFirestoreErrors(OperationType.LIST, col.path)
    }

    override fun observeNode(userId: String, nodeId: String): Flow<LumenNode?> {
        require(nodeId.isNotBlank()) { "Node ID must not be blank" }
        val ref = nodesCol(userId).document(nodeId)
        return ref.snapshots()
            .map { snapshot ->
                if (!snapshot.exists()) {
                    null
                } else {
                    snapshot.toObject(
                        LumenNode::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
            }
            .flowOn(Dispatchers.Default)
            .logAndRethrowFirestoreErrors(OperationType.GET, ref.path)
    }

    override fun observeNodeContent(userId: String, nodeId: String): Flow<Map<String, Any?>> {
        require(nodeId.isNotBlank()) { "Node ID must not be blank" }
        val ref = payloadDoc(userId, nodeId)
        return ref.snapshots()
            .map { snapshot ->
                if (snapshot.exists()) {
                    extractContentMap(snapshot.get("content"))
                } else {
                    // Legacy fallback for pre-migration documents with inline content
                    val legacySnap = nodesCol(userId).document(nodeId).get().await()
                    if (legacySnap.exists()) extractContentMap(legacySnap.get("content")) else emptyMap()
                }
            }
            .flowOn(Dispatchers.Default)
            .logAndRethrowFirestoreErrors(OperationType.GET, ref.path)
    }

    override fun observeMessages(userId: String): Flow<List<MailMessage>> {
        val col = messagesCol(userId)
        return col.snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    MailMessage::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }
            .flowOn(Dispatchers.Default)
            .logAndRethrowFirestoreErrors(OperationType.LIST, col.path)
    }

    override fun observeContacts(userId: String): Flow<List<LumenContact>> {
        val col = contactsCol(userId)
        return col.snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    LumenContact::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                ).sortedBy { it.name.lowercase() }
            }
            .flowOn(Dispatchers.Default)
            .logAndRethrowFirestoreErrors(OperationType.LIST, col.path)
    }

    override suspend fun getNodesOnce(userId: String): List<LumenNode> {
        val col = nodesCol(userId)
        return try {
            val snap = col.get().await()
            withContext(Dispatchers.Default) {
                snap.toObjects(
                    LumenNode::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, col.path)
            throw e
        }
    }

    override suspend fun getNodeById(userId: String, nodeId: String): LumenNode? {
        require(nodeId.isNotBlank()) { "Node ID must not be blank" }
        val ref = nodesCol(userId).document(nodeId)
        return try {
            val snap = ref.get().await()
            withContext(Dispatchers.Default) {
                if (!snap.exists()) {
                    null
                } else {
                    snap.toObject(
                        LumenNode::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, ref.path)
            throw e
        }
    }

    override suspend fun getNodeContentOnce(userId: String, nodeId: String): Map<String, Any?> {
        require(nodeId.isNotBlank()) { "Node ID must not be blank" }
        val ref = payloadDoc(userId, nodeId)
        return try {
            val snap = ref.get().await()
            if (snap.exists()) {
                withContext(Dispatchers.Default) { extractContentMap(snap.get("content")) }
            } else {
                val legacySnap = nodesCol(userId).document(nodeId).get().await()
                withContext(Dispatchers.Default) {
                    if (legacySnap.exists()) extractContentMap(legacySnap.get("content")) else emptyMap()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, ref.path)
            throw e
        }
    }

    override suspend fun getNodeRevisions(userId: String, nodeId: String): List<VersionSnapshot> {
        require(nodeId.isNotBlank()) { "Node ID must not be blank" }
        val col = revisionsCol(userId, nodeId)
        return try {
            val snap = col.get().await()
            val subRevs = withContext(Dispatchers.Default) {
                snap.documents.mapNotNull { doc ->
                    val kind = doc.getString("kind") ?: "snapshot"
                    if (kind == ORIGINAL_KIND) return@mapNotNull null
                    val t = (doc.get("t") as? Number)?.toLong() ?: return@mapNotNull null
                    val content = extractContentMap(doc.get("content"))
                    VersionSnapshot(t = t, content = content, id = doc.id, kind = kind)
                }.sortedBy { it.t }
            }
            if (subRevs.isNotEmpty()) {
                subRevs
            } else {
                // Legacy inline history fallback
                val legacy = getNodeById(userId, nodeId)?.history.orEmpty()
                legacy.mapNotNull { entry ->
                    val t = (entry["t"] as? Number)?.toLong() ?: return@mapNotNull null
                    VersionSnapshot(t = t, content = extractContentMap(entry["content"]))
                }.sortedBy { it.t }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, col.path)
            throw e
        }
    }

    override suspend fun getImageOriginalDataUrl(userId: String, nodeId: String): String? {
        require(nodeId.isNotBlank()) { "Node ID must not be blank" }
        val origRef = revisionsCol(userId, nodeId).document(ORIGINAL_REV_ID)
        return try {
            val snap = origRef.get().await()
            if (snap.exists()) {
                val content = extractContentMap(snap.get("content"))
                content["dataUrl"] as? String
            } else {
                val current = getNodeContentOnce(userId, nodeId)
                (current["original"] as? String)?.takeIf { it.isNotBlank() }
                    ?: (current["dataUrl"] as? String)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, origRef.path)
            throw e
        }
    }

    override suspend fun getContactsOnce(userId: String): List<LumenContact> {
        val col = contactsCol(userId)
        return try {
            val snap = col.get().await()
            withContext(Dispatchers.Default) {
                snap.toObjects(
                    LumenContact::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                ).sortedBy { it.name.lowercase() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, col.path)
            throw e
        }
    }

    override suspend fun ensureWorkspaceAndSeed(userId: String, displayName: String?) {
        val uRef = userDocRef(userId)
        try {
            val snap = uRef.get().await()
            val alreadySeeded = snap.exists() && (snap.getBoolean("seeded") == true)
            if (snap.exists() && alreadySeeded) return

            val existingNodes = nodesCol(userId).limit(1).get().await()
            if (!snap.exists() || (!alreadySeeded && existingNodes.isEmpty)) {
                val now = System.currentTimeMillis()
                val batch = db.batch()
                if (!snap.exists()) {
                    batch.set(
                        uRef,
                        UserWorkspace(
                            userId = userId,
                            seeded = true,
                            displayName = displayName
                        ).toCreateMap()
                    )
                } else {
                    batch.update(
                        uRef,
                        mapOf(
                            "seeded" to true,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }

                val projId = UUID.randomUUID().toString()
                val personalId = UUID.randomUUID().toString()
                val welcomeDocId = UUID.randomUUID().toString()
                val budgetId = UUID.randomUUID().toString()
                val pitchId = UUID.randomUUID().toString()

                batch.set(
                    nodesCol(userId).document(projId),
                    LumenNode(
                        kind = "folder",
                        type = "folder",
                        name = "Projects",
                        parent = "root",
                        opened = now
                    ).toCreateMap()
                )
                batch.set(
                    nodesCol(userId).document(personalId),
                    LumenNode(
                        kind = "folder",
                        type = "folder",
                        name = "Personal",
                        parent = "root",
                        opened = now
                    ).toCreateMap()
                )

                val welcomeContent = mapOf("html" to LumenDefaults.sampleWelcomeHtml())
                batch.set(
                    nodesCol(userId).document(welcomeDocId),
                    LumenNode(
                        kind = "file",
                        type = LumenNodeType.DOC.wire,
                        name = "Welcome to Lumen",
                        parent = "root",
                        fav = true,
                        tags = listOf("guide"),
                        opened = now,
                        preview = LumenDefaults.buildPreview(LumenNodeType.DOC, welcomeContent)
                    ).toCreateMap()
                )
                batch.set(
                    payloadDoc(userId, welcomeDocId),
                    mapOf("content" to welcomeContent, "updatedAt" to FieldValue.serverTimestamp())
                )

                val budgetContent = LumenDefaults.cellsToMap(LumenDefaults.sampleBudgetCells())
                batch.set(
                    nodesCol(userId).document(budgetId),
                    LumenNode(
                        kind = "file",
                        type = LumenNodeType.SHEET.wire,
                        name = "Budget 2026",
                        parent = projId,
                        tags = listOf("work"),
                        opened = now - 1000L,
                        preview = LumenDefaults.buildPreview(LumenNodeType.SHEET, budgetContent)
                    ).toCreateMap()
                )
                batch.set(
                    payloadDoc(userId, budgetId),
                    mapOf("content" to budgetContent, "updatedAt" to FieldValue.serverTimestamp())
                )

                val pitchContent = LumenDefaults.deckToMap(LumenDefaults.defaultDeck())
                batch.set(
                    nodesCol(userId).document(pitchId),
                    LumenNode(
                        kind = "file",
                        type = LumenNodeType.SLIDES.wire,
                        name = "Product pitch",
                        parent = projId,
                        tags = listOf("work"),
                        opened = now - 2000L,
                        preview = LumenDefaults.buildPreview(LumenNodeType.SLIDES, pitchContent)
                    ).toCreateMap()
                )
                batch.set(
                    payloadDoc(userId, pitchId),
                    mapOf("content" to pitchContent, "updatedAt" to FieldValue.serverTimestamp())
                )

                val existingMail = messagesCol(userId).limit(1).get().await()
                if (existingMail.isEmpty) {
                    val lumenAddr = snap.getString("lumenEmail")?.takeIf { it.isNotBlank() }
                        ?: LumenDefaults.defaultLumenAddress(displayName, null)
                    LumenDefaults.sampleMessages(now, lumenAddr).forEach { msg ->
                        batch.set(messagesCol(userId).document(msg.id), msg.toCreateMap())
                    }
                }
                val existingContacts = contactsCol(userId).limit(1).get().await()
                if (existingContacts.isEmpty) {
                    LumenDefaults.starterContacts().forEach { contact ->
                        batch.set(contactsCol(userId).document(contact.id), contact.toCreateMap())
                    }
                }
                batch.commit().await()
            } else if (!alreadySeeded) {
                uRef.update(
                    mapOf(
                        "seeded" to true,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, uRef.path)
            throw e
        }
    }

    override suspend fun createFolder(
        userId: String,
        name: String,
        parent: String
    ): LumenNode {
        val id = UUID.randomUUID().toString()
        val node = LumenNode(
            id = id,
            kind = "folder",
            type = "folder",
            name = name.trim().ifEmpty { "New folder" }.take(120),
            parent = parent.ifBlank { "root" },
            opened = System.currentTimeMillis()
        )
        val ref = nodesCol(userId).document(id)
        try {
            ref.set(node.toCreateMap()).await()
            return node
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, ref.path)
            throw e
        }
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
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val origUrl = if (type == LumenNodeType.IMAGE) {
            (content["original"] as? String)?.takeIf { it.isNotBlank() }
                ?: (content["dataUrl"] as? String)?.takeIf { it.isNotBlank() }
        } else null
        val cleanPayload = stripAuxKeysForPayload(type, content)
        val resolvedThumb = if (type == LumenNodeType.IMAGE) {
            imageThumb ?: BitmapUtils.createThumbnailDataUrl(cleanPayload["dataUrl"] as? String)
        } else null
        val preview = withContext(Dispatchers.Default) {
            LumenDefaults.buildPreview(type, cleanPayload, resolvedThumb)
        }
        val maxHist = if (type == LumenNodeType.IMAGE) MAX_IMAGE_REVISIONS else MAX_REVISIONS

        val node = LumenNode(
            id = id,
            kind = "file",
            type = type.wire,
            name = name.trim().ifEmpty { LumenDefaults.defaultName(type) }.take(120),
            parent = parent.ifBlank { "root" },
            fav = fav,
            tags = tags.take(15).map { it.take(40) },
            opened = now,
            preview = preview,
            content = cleanPayload
        )
        val nodeRef = nodesCol(userId).document(id)
        try {
            val batch = db.batch()
            batch.set(nodeRef, node.toCreateMap())
            batch.set(
                payloadDoc(userId, id),
                mapOf(
                    "content" to cleanPayload,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            if (!origUrl.isNullOrBlank()) {
                batch.set(
                    revisionsCol(userId, id).document(ORIGINAL_REV_ID),
                    mapOf(
                        "t" to now,
                        "kind" to ORIGINAL_KIND,
                        "content" to mapOf("dataUrl" to origUrl),
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            history.takeLast(maxHist).forEachIndexed { idx, entry ->
                val t = (entry["t"] as? Number)?.toLong() ?: now
                val revContent = stripAuxKeysForPayload(type, extractContentMap(entry["content"]))
                val revId = "rev_${now}_$idx"
                batch.set(
                    revisionsCol(userId, id).document(revId),
                    mapOf(
                        "t" to t.coerceAtLeast(0L),
                        "kind" to SNAPSHOT_KIND,
                        "content" to revContent,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.commit().await()
            lastSnapshotTimes[id] = now
            return node
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, nodeRef.path)
            throw e
        }
    }

    override suspend fun saveFileContent(
        userId: String,
        node: LumenNode,
        newContent: Map<String, Any?>,
        forceSnapshot: Boolean,
        imageThumb: String?
    ) {
        require(node.id.isNotBlank()) { "Node ID must not be blank" }
        val nodeRef = nodesCol(userId).document(node.id)
        val pRef = payloadDoc(userId, node.id)
        val now = System.currentTimeMillis()
        val type = node.nodeType

        val cleanNewPayload = stripAuxKeysForPayload(type, newContent)
        val explicitOriginal = if (type == LumenNodeType.IMAGE) {
            (newContent["original"] as? String)?.takeIf { it.isNotBlank() }
        } else null
        val resolvedThumb = if (type == LumenNodeType.IMAGE) {
            imageThumb
                ?: BitmapUtils.createThumbnailDataUrl(cleanNewPayload["dataUrl"] as? String)
                ?: (node.preview["thumb"] as? String)
        } else null
        val newPreview = withContext(Dispatchers.Default) {
            LumenDefaults.buildPreview(type, cleanNewPayload, resolvedThumb)
        }

        try {
            val lastSnapTime = lastSnapshotTimes[node.id] ?: node.createdMillis
            val shouldAttemptSnapshot = forceSnapshot || (now - lastSnapTime > SNAPSHOT_INTERVAL_MS)

            var previousContent: Map<String, Any?>? = null
            if (shouldAttemptSnapshot) {
                val currentSnap = pRef.get().await()
                previousContent = if (currentSnap.exists()) {
                    extractContentMap(currentSnap.get("content"))
                } else {
                    node.content.takeIf { it.isNotEmpty() }
                }
            }

            val contentChanged = previousContent != null && previousContent.isNotEmpty() && previousContent != cleanNewPayload

            val batch = db.batch()
            batch.set(
                pRef,
                mapOf(
                    "content" to cleanNewPayload,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.update(
                nodeRef,
                mapOf(
                    "preview" to newPreview,
                    "opened" to now,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )

            if (explicitOriginal != null && !revisionsCol(userId, node.id).document(ORIGINAL_REV_ID).get().await().exists()) {
                batch.set(
                    revisionsCol(userId, node.id).document(ORIGINAL_REV_ID),
                    mapOf(
                        "t" to now,
                        "kind" to ORIGINAL_KIND,
                        "content" to mapOf("dataUrl" to explicitOriginal),
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            if (shouldAttemptSnapshot && contentChanged) {
                val revId = "rev_${now}_${UUID.randomUUID().toString().take(8)}"
                batch.set(
                    revisionsCol(userId, node.id).document(revId),
                    mapOf(
                        "t" to now,
                        "kind" to SNAPSHOT_KIND,
                        "content" to previousContent,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
                lastSnapshotTimes[node.id] = now
            }

            batch.commit().await()

            if (shouldAttemptSnapshot && contentChanged) {
                pruneOldRevisions(userId, node.id, type)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, nodeRef.path)
            throw e
        }
    }

    private suspend fun pruneOldRevisions(userId: String, nodeId: String, type: LumenNodeType) {
        val maxKeep = if (type == LumenNodeType.IMAGE) MAX_IMAGE_REVISIONS else MAX_REVISIONS
        val col = revisionsCol(userId, nodeId)
        val snap = col.get().await()
        val snapshots = snap.documents
            .filter { (it.getString("kind") ?: SNAPSHOT_KIND) == SNAPSHOT_KIND }
            .sortedBy { (it.get("t") as? Number)?.toLong() ?: 0L }
        if (snapshots.size <= maxKeep) return
        val toDelete = snapshots.take(snapshots.size - maxKeep)
        val batch = db.batch()
        toDelete.forEach { batch.delete(it.reference) }
        batch.commit().await()
    }

    override suspend fun saveDocument(userId: String, node: LumenNode): LumenNode {
        val docId = node.id.ifBlank { UUID.randomUUID().toString() }
        val ref = nodesCol(userId).document(docId)
        val now = System.currentTimeMillis()
        val type = node.nodeType
        val cleanPayload = stripAuxKeysForPayload(type, node.content)
        val resolvedThumb = if (type == LumenNodeType.IMAGE) {
            (node.preview["thumb"] as? String)
                ?: BitmapUtils.createThumbnailDataUrl(cleanPayload["dataUrl"] as? String)
        } else null
        val preview = withContext(Dispatchers.Default) {
            LumenDefaults.buildPreview(type, cleanPayload, resolvedThumb)
        }
        val normalized = node.copy(
            id = docId,
            name = node.name.trim().ifEmpty { LumenDefaults.defaultName(type) }.take(120),
            parent = node.parent.ifBlank { "root" },
            tags = node.tags.take(15).map { it.take(40) },
            opened = if (node.opened > 0L) node.opened else now,
            preview = preview,
            content = cleanPayload
        )
        try {
            val snap = ref.get().await()
            val batch = db.batch()
            if (!snap.exists()) {
                batch.set(ref, normalized.toCreateMap())
            } else {
                val metaPayload = buildMap<String, Any> {
                    put("name", normalized.name)
                    put("parent", normalized.parent)
                    put("fav", normalized.fav)
                    put("tags", normalized.tags)
                    put("trashed", normalized.trashed)
                    if (normalized.trashedAt != null) {
                        put("trashedAt", normalized.trashedAt)
                    } else if (snap.contains("trashedAt")) {
                        put("trashedAt", FieldValue.delete())
                    }
                    put("opened", normalized.opened)
                    put("preview", preview)
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                batch.update(ref, metaPayload)
            }
            if (!normalized.isFolder && (cleanPayload.isNotEmpty() || !snap.exists())) {
                batch.set(
                    payloadDoc(userId, docId),
                    mapOf(
                        "content" to cleanPayload,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.commit().await()
            return normalized
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, ref.path)
            throw e
        }
    }

    override suspend fun updateNodeMeta(
        userId: String,
        nodeId: String,
        name: String?,
        fav: Boolean?,
        tags: List<String>?,
        opened: Long?
    ) {
        require(nodeId.isNotBlank()) { "Node ID must not be blank" }
        val ref = nodesCol(userId).document(nodeId)
        val payload = buildMap<String, Any> {
            if (name != null) put("name", name.trim().ifEmpty { "Untitled" }.take(120))
            if (fav != null) put("fav", fav)
            if (tags != null) put("tags", tags.take(15).map { it.take(40) })
            if (opened != null) put("opened", opened.coerceAtLeast(0L))
            put("updatedAt", FieldValue.serverTimestamp())
        }
        try {
            ref.update(payload).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, ref.path)
            throw e
        }
    }

    override suspend fun moveNode(
        userId: String,
        nodeId: String,
        newParent: String,
        resolvedName: String
    ) {
        require(nodeId.isNotBlank()) { "Node ID must not be blank" }
        val ref = nodesCol(userId).document(nodeId)
        val payload = mapOf(
            "parent" to newParent.ifBlank { "root" },
            "name" to resolvedName.trim().ifEmpty { "Untitled" }.take(120),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        try {
            ref.update(payload).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, ref.path)
            throw e
        }
    }

    override suspend fun trashNode(userId: String, nodeId: String) {
        require(nodeId.isNotBlank()) { "Node ID must not be blank" }
        val ref = nodesCol(userId).document(nodeId)
        val payload = mapOf(
            "trashed" to true,
            "trashedAt" to System.currentTimeMillis(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        try {
            ref.update(payload).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, ref.path)
            throw e
        }
    }

    override suspend fun restoreNode(
        userId: String,
        nodeId: String,
        targetParent: String,
        resolvedName: String
    ) {
        require(nodeId.isNotBlank()) { "Node ID must not be blank" }
        val ref = nodesCol(userId).document(nodeId)
        val payload = mapOf(
            "trashed" to false,
            "trashedAt" to FieldValue.delete(),
            "parent" to targetParent.ifBlank { "root" },
            "name" to resolvedName.trim().ifEmpty { "Untitled" }.take(120),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        try {
            ref.update(payload).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, ref.path)
            throw e
        }
    }

    override suspend fun purgeNodes(userId: String, nodeIds: List<String>) {
        val uniqueIds = nodeIds.filter { it.isNotBlank() }.distinct()
        if (uniqueIds.isEmpty()) return
        val col = nodesCol(userId)
        try {
            val refsToDelete = mutableListOf<com.google.firebase.firestore.DocumentReference>()
            for (id in uniqueIds) {
                lastSnapshotTimes.remove(id)
                refsToDelete.add(payloadDoc(userId, id))
                val revs = revisionsCol(userId, id).get().await()
                revs.documents.forEach { refsToDelete.add(it.reference) }
                refsToDelete.add(col.document(id))
            }
            refsToDelete.chunked(BATCH_DELETE_LIMIT).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { ref -> batch.delete(ref) }
                batch.commit().await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, col.path)
            throw e
        }
    }

    // --- Mail operations ---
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
                val ref = addressDocRef(parsed.handle)
                try {
                    val snap = ref.get().await()
                    if (!snap.exists()) {
                        RecipientLookupResult.LumenNotFound(parsed.handle, parsed.email)
                    } else {
                        val ownerUid = snap.getString("ownerUid").orEmpty()
                        val email = snap.getString("email")?.takeIf { it.isNotBlank() } ?: parsed.email
                        if (ownerUid.isBlank()) {
                            RecipientLookupResult.LumenNotFound(parsed.handle, parsed.email)
                        } else {
                            RecipientLookupResult.LumenRegistered(
                                handle = parsed.handle,
                                email = email,
                                ownerUid = ownerUid,
                                isSelf = ownerUid == currentUserId
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    handleFirestoreError(e, OperationType.GET, ref.path)
                    throw e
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
        val resolvedRecipient = resolveMailRecipient(rawTo, senderUserId)

        return when (resolvedRecipient) {
            RecipientLookupResult.Empty ->
                MailSendResult.InvalidInput("Enter a recipient address first.")
            is RecipientLookupResult.Invalid ->
                MailSendResult.InvalidInput(resolvedRecipient.reason)
            is RecipientLookupResult.LumenNotFound ->
                MailSendResult.RecipientNotFound(resolvedRecipient.email)
            is RecipientLookupResult.ExternalEmail -> {
                val senderFrom = resolveAuthoritativeSenderEmail(senderUserId, senderLumenEmail)
                val sentId = UUID.randomUUID().toString()
                val sentRef = messagesCol(senderUserId).document(sentId)
                try {
                    val batch = db.batch()
                    batch.set(
                        sentRef,
                        MailMessage(
                            id = sentId,
                            folder = MailFolder.SENT.wire,
                            from = senderFrom,
                            to = resolvedRecipient.email,
                            subject = cleanSubject,
                            body = body,
                            unread = false,
                            sample = false,
                            starred = false,
                            senderUid = senderUserId,
                            sentAtMs = now
                        ).toCreateMap()
                    )
                    if (!draftId.isNullOrBlank()) {
                        batch.delete(messagesCol(senderUserId).document(draftId))
                    }
                    batch.commit().await()
                    MailSendResult.ExternalHandoffRequired(sentId, resolvedRecipient.email)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    handleFirestoreError(e, OperationType.WRITE, sentRef.path)
                    throw e
                }
            }
            is RecipientLookupResult.LumenRegistered -> {
                val senderFrom = resolveAuthoritativeSenderEmail(senderUserId, senderLumenEmail)
                val sentId = UUID.randomUUID().toString()
                val deliveredId = UUID.randomUUID().toString()
                val sentRef = messagesCol(senderUserId).document(sentId)
                val inboxRef = messagesCol(resolvedRecipient.ownerUid).document(deliveredId)
                try {
                    val batch = db.batch()
                    batch.set(
                        sentRef,
                        MailMessage(
                            id = sentId,
                            folder = MailFolder.SENT.wire,
                            from = senderFrom,
                            to = resolvedRecipient.email,
                            subject = cleanSubject,
                            body = body,
                            unread = false,
                            sample = false,
                            starred = false,
                            senderUid = senderUserId,
                            recipientHandle = resolvedRecipient.handle,
                            sentAtMs = now
                        ).toCreateMap()
                    )
                    batch.set(
                        inboxRef,
                        MailMessage(
                            id = deliveredId,
                            folder = MailFolder.INBOX.wire,
                            from = senderFrom,
                            to = resolvedRecipient.email,
                            subject = cleanSubject,
                            body = body,
                            unread = true,
                            sample = false,
                            starred = false,
                            senderUid = senderUserId,
                            recipientHandle = resolvedRecipient.handle,
                            sentAtMs = now
                        ).toCreateMap()
                    )
                    if (!draftId.isNullOrBlank()) {
                        batch.delete(messagesCol(senderUserId).document(draftId))
                    }
                    batch.commit().await()
                    MailSendResult.DeliveredInApp(
                        sentMessageId = sentId,
                        deliveredMessageId = deliveredId,
                        recipientEmail = resolvedRecipient.email,
                        isSelf = resolvedRecipient.isSelf
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    handleFirestoreError(e, OperationType.WRITE, inboxRef.path)
                    throw e
                }
            }
        }
    }

    private suspend fun resolveAuthoritativeSenderEmail(userId: String, fallback: String): String {
        val ref = userDocRef(userId)
        val snap = try {
            ref.get().await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, ref.path)
            throw e
        }
        val persisted = snap.getString("lumenEmail")?.takeIf { it.isNotBlank() }
        return persisted ?: fallback.trim().takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Claim a @${LumenDefaults.LUMEN_DOMAIN} address before sending mail.")
    }

    override suspend fun saveMessage(userId: String, msg: MailMessage): String {
        val id = msg.id.ifBlank { UUID.randomUUID().toString() }
        val ref = messagesCol(userId).document(id)
        try {
            val snap = ref.get().await()
            if (snap.exists()) {
                val updates = mutableMapOf<String, Any>(
                    "folder" to msg.folder,
                    "from" to msg.from.take(200),
                    "to" to msg.to.take(300),
                    "subject" to msg.subject.take(300),
                    "body" to msg.body.take(20000),
                    "unread" to msg.unread,
                    "starred" to msg.starred,
                    "sentAtMs" to msg.sentAtMs.coerceAtLeast(0L),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                msg.senderUid?.takeIf { it.isNotBlank() }?.let { updates["senderUid"] = it.take(128) }
                msg.recipientHandle?.takeIf { it.isNotBlank() }?.let { updates["recipientHandle"] = it.take(40) }
                ref.update(updates).await()
            } else {
                ref.set(msg.copy(id = id).toCreateMap()).await()
            }
            return id
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, ref.path)
            throw e
        }
    }

    override suspend fun updateMessageFolderAndRead(
        userId: String,
        messageId: String,
        folder: String,
        unread: Boolean
    ) {
        val ref = messagesCol(userId).document(messageId)
        try {
            ref.update(
                mapOf(
                    "folder" to folder,
                    "unread" to unread,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, ref.path)
            throw e
        }
    }

    override suspend fun toggleMessageStarred(
        userId: String,
        messageId: String,
        starred: Boolean
    ) {
        val ref = messagesCol(userId).document(messageId)
        try {
            ref.update(
                mapOf(
                    "starred" to starred,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, ref.path)
            throw e
        }
    }

    override suspend fun deleteMessage(userId: String, messageId: String) {
        val ref = messagesCol(userId).document(messageId)
        try {
            ref.delete().await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, ref.path)
            throw e
        }
    }

    override suspend fun saveContact(userId: String, contact: LumenContact): LumenContact {
        val id = contact.id.ifBlank { UUID.randomUUID().toString() }
        val normalized = contact.copy(
            id = id,
            name = contact.name.trim().ifEmpty { "Contact" }.take(100),
            email = contact.email.trim().take(254),
            role = contact.role.trim().take(80)
        )
        val ref = contactsCol(userId).document(id)
        try {
            val snap = ref.get().await()
            if (snap.exists()) {
                ref.update(
                    mapOf(
                        "name" to normalized.name,
                        "email" to normalized.email,
                        "role" to normalized.role,
                        "favorite" to normalized.favorite,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                ref.set(normalized.toCreateMap()).await()
            }
            return normalized
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, ref.path)
            throw e
        }
    }

    override suspend fun deleteContact(userId: String, contactId: String) {
        require(contactId.isNotBlank()) { "Contact ID must not be blank" }
        val ref = contactsCol(userId).document(contactId)
        try {
            ref.delete().await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, ref.path)
            throw e
        }
    }

    private fun extractContentMap(raw: Any?): Map<String, Any?> {
        val m = raw as? Map<*, *> ?: return emptyMap()
        return buildMap {
            for ((k, v) in m) {
                if (k is String && v != null) put(k, v)
            }
        }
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

    private companion object {
        const val USERS_COLLECTION = "users"
        const val ADDRESSES_COLLECTION = "lumenAddresses"
        const val NODES_COLLECTION = "nodes"
        const val PAYLOAD_COLLECTION = "payload"
        const val CURRENT_PAYLOAD_ID = "current"
        const val REVISIONS_COLLECTION = "revisions"
        const val ORIGINAL_REV_ID = "original"
        const val ORIGINAL_KIND = "original"
        const val SNAPSHOT_KIND = "snapshot"
        const val MESSAGES_COLLECTION = "messages"
        const val CONTACTS_COLLECTION = "contacts"
        const val SNAPSHOT_INTERVAL_MS = 60_000L
        const val MAX_REVISIONS = 15
        const val MAX_IMAGE_REVISIONS = 2
        const val BATCH_DELETE_LIMIT = 450
    }
}

internal sealed interface ParsedRecipient {
    data object Empty : ParsedRecipient
    data class Lumen(val handle: String, val email: String) : ParsedRecipient
    data class External(val email: String) : ParsedRecipient
    data class Invalid(val reason: String) : ParsedRecipient
}

internal fun parseRecipientInput(rawTo: String): ParsedRecipient {
    val trimmed = rawTo.trim()
    if (trimmed.isEmpty()) return ParsedRecipient.Empty
    if (trimmed.contains(',') || trimmed.contains(';')) {
        return ParsedRecipient.Invalid("Enter a single recipient email or @${LumenDefaults.LUMEN_DOMAIN} handle.")
    }
    return if (trimmed.contains("@")) {
        val local = trimmed.substringBefore("@").trim()
        val domain = trimmed.substringAfter("@").trim().lowercase()
        if (domain.isEmpty() || domain == LumenDefaults.LUMEN_DOMAIN) {
            parseHandlePart(local)
        } else {
            val candidate = "$local@$domain"
            if (LumenDefaults.isValidExternalEmail(candidate)) {
                ParsedRecipient.External(candidate)
            } else {
                ParsedRecipient.Invalid("Enter a valid email address or @${LumenDefaults.LUMEN_DOMAIN} handle.")
            }
        }
    } else {
        parseHandlePart(trimmed)
    }
}

private fun parseHandlePart(localPart: String): ParsedRecipient {
    if (!LumenDefaults.hasHandleCharacters(localPart)) {
        return ParsedRecipient.Invalid("Enter letters or numbers for the @${LumenDefaults.LUMEN_DOMAIN} handle.")
    }
    val strippedLength = localPart.lowercase()
        .replace(Regex("""[\s_]+"""), ".")
        .replace(Regex("""[^a-z0-9.-]"""), "")
        .replace(Regex("""\.{2,}"""), ".")
        .trim('.', '-')
        .length
    if (strippedLength < 2) {
        return ParsedRecipient.Invalid("Handle must be at least 2 characters.")
    }
    val handle = LumenDefaults.sanitizeMailHandle(localPart)
    if (!LumenDefaults.isValidMailHandle(handle)) {
        return ParsedRecipient.Invalid("Enter a valid @${LumenDefaults.LUMEN_DOMAIN} handle.")
    }
    return ParsedRecipient.Lumen(handle = handle, email = "$handle@${LumenDefaults.LUMEN_DOMAIN}")
}
