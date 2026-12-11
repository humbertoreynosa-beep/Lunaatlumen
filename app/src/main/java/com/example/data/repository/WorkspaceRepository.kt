package com.example.data.repository

import com.example.data.model.LumenContact
import com.example.data.model.LumenNode
import com.example.data.model.LumenNodeType
import com.example.data.model.MailMessage
import com.example.data.model.MailSendResult
import com.example.data.model.RecipientLookupResult
import com.example.data.model.UserWorkspace
import com.example.data.model.VersionSnapshot
import kotlinx.coroutines.flow.Flow

interface WorkspaceRepository {
    fun observeWorkspace(userId: String): Flow<UserWorkspace?>
    suspend fun getWorkspaceOnce(userId: String): UserWorkspace?
    suspend fun saveWorkspaceMetadata(
        userId: String,
        displayName: String? = null,
        seeded: Boolean? = null
    )

    fun observeNodes(userId: String): Flow<List<LumenNode>>
    fun observeNode(userId: String, nodeId: String): Flow<LumenNode?>
    fun observeNodeContent(userId: String, nodeId: String): Flow<Map<String, Any?>>
    fun observeMessages(userId: String): Flow<List<MailMessage>>
    fun observeContacts(userId: String): Flow<List<LumenContact>>
    suspend fun getNodesOnce(userId: String): List<LumenNode>
    suspend fun getNodeById(userId: String, nodeId: String): LumenNode?
    suspend fun getNodeContentOnce(userId: String, nodeId: String): Map<String, Any?>
    suspend fun getNodeRevisions(userId: String, nodeId: String): List<VersionSnapshot>
    suspend fun getImageOriginalDataUrl(userId: String, nodeId: String): String?
    suspend fun getContactsOnce(userId: String): List<LumenContact>
    suspend fun ensureWorkspaceAndSeed(userId: String, displayName: String? = null)

    suspend fun createFolder(
        userId: String,
        name: String,
        parent: String = "root"
    ): LumenNode

    suspend fun createFile(
        userId: String,
        type: LumenNodeType,
        name: String,
        content: Map<String, Any?>,
        parent: String = "root",
        tags: List<String> = emptyList(),
        fav: Boolean = false,
        history: List<Map<String, Any?>> = emptyList(),
        imageThumb: String? = null
    ): LumenNode

    suspend fun saveFileContent(
        userId: String,
        node: LumenNode,
        newContent: Map<String, Any?>,
        forceSnapshot: Boolean = false,
        imageThumb: String? = null
    )

    suspend fun saveDocument(userId: String, node: LumenNode): LumenNode

    suspend fun updateNodeMeta(
        userId: String,
        nodeId: String,
        name: String? = null,
        fav: Boolean? = null,
        tags: List<String>? = null,
        opened: Long? = null
    )

    suspend fun moveNode(
        userId: String,
        nodeId: String,
        newParent: String,
        resolvedName: String
    )

    suspend fun trashNode(userId: String, nodeId: String)

    suspend fun restoreNode(
        userId: String,
        nodeId: String,
        targetParent: String,
        resolvedName: String
    )

    suspend fun purgeNodes(userId: String, nodeIds: List<String>)

    suspend fun resolveMailRecipient(
        rawTo: String,
        currentUserId: String
    ): RecipientLookupResult

    suspend fun sendEmail(
        senderUserId: String,
        senderLumenEmail: String,
        rawTo: String,
        subject: String,
        body: String,
        draftId: String? = null
    ): MailSendResult

    suspend fun saveMessage(userId: String, msg: MailMessage): String

    suspend fun updateMessageFolderAndRead(
        userId: String,
        messageId: String,
        folder: String,
        unread: Boolean
    )

    suspend fun toggleMessageStarred(
        userId: String,
        messageId: String,
        starred: Boolean
    )

    suspend fun deleteMessage(userId: String, messageId: String)

    suspend fun saveContact(userId: String, contact: LumenContact): LumenContact

    suspend fun deleteContact(userId: String, contactId: String)
}
