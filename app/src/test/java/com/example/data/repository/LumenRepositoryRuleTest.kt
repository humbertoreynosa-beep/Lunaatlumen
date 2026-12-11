package com.example.data.repository

import com.example.base.FirestoreEmulatorTestBase
import com.example.data.model.LumenContact
import com.example.data.model.LumenNode
import com.example.data.model.LumenNodeType
import com.example.data.model.MailFolder
import com.example.data.model.MailMessage
import com.example.data.model.MailSendResult
import com.example.data.model.RecipientLookupResult
import com.example.data.service.AddressClaimResult
import com.example.data.service.FirestoreUserProfileService
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LumenRepositoryRuleTest : FirestoreEmulatorTestBase() {

    @Test
    fun ensureWorkspaceAndSeed_authenticatedOwner_createsInitialWorkspaceAndListSucceeds() = runBlocking {
        val aliceUid = signInTestUser(ALICE_EMAIL)
        val repository = LumenRepository(firestore)

        withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.ensureWorkspaceAndSeed(aliceUid, "Alice")
        }

        val workspace = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.getWorkspaceOnce(aliceUid)
        }
        assertNotNull(workspace)
        assertEquals(aliceUid, workspace?.userId)
        assertEquals(true, workspace?.seeded)

        val observedWorkspace = withTimeout(FLOW_TIMEOUT_MS) {
            repository.observeWorkspace(aliceUid).first { it?.seeded == true }
        }
        assertEquals("Alice", observedWorkspace?.displayName)

        withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.saveWorkspaceMetadata(aliceUid, displayName = "Alice Morgan")
        }
        val renamedWorkspace = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.getWorkspaceOnce(aliceUid)
        }
        assertEquals("Alice Morgan", renamedWorkspace?.displayName)

        val nodes = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.getNodesOnce(aliceUid)
        }
        assertTrue(nodes.any { it.name == "Welcome to Lumen" && it.type == "doc" })
        assertTrue(nodes.any { it.name == "Budget 2026" && it.type == "sheet" })

        val docNode = nodes.first { it.name == "Welcome to Lumen" }
        val docPayload = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.getNodeContentOnce(aliceUid, docNode.id)
        }
        assertTrue((docPayload["html"] as? String).orEmpty().isNotBlank())

        val observedMsgs = withTimeout(FLOW_TIMEOUT_MS) {
            repository.observeMessages(aliceUid).first { it.isNotEmpty() }
        }
        assertTrue(observedMsgs.any { it.folder == "inbox" })
    }

    @Test
    fun createSaveDocumentSnapshotMoveTrashRestorePurge_authenticatedOwner_succeeds() = runBlocking {
        val aliceUid = signInTestUser(ALICE_EMAIL)
        val repository = LumenRepository(firestore)
        withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.ensureWorkspaceAndSeed(aliceUid, "Alice")
        }

        val folder = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.createFolder(aliceUid, "TestFolder")
        }
        val file = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.createFile(
                userId = aliceUid,
                type = LumenNodeType.CODE,
                name = "hello.html",
                content = mapOf("text" to "<h1>Hi</h1>", "lang" to "html")
            )
        }
        assertTrue(file.id.isNotEmpty())

        // Autosave (forceSnapshot = false) updates payload without spamming revision docs
        withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.saveFileContent(
                userId = aliceUid,
                node = file,
                newContent = mapOf("text" to "<h1>Autosaved</h1>", "lang" to "html"),
                forceSnapshot = false
            )
        }
        assertEquals(0, withTimeout(DEFAULT_TIMEOUT_MS) { repository.getNodeRevisions(aliceUid, file.id).size })

        // Explicit manual save #1 records version snapshot in /revisions subcollection
        withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.saveFileContent(
                userId = aliceUid,
                node = file,
                newContent = mapOf("text" to "<h1>Updated v1</h1>", "lang" to "html"),
                forceSnapshot = true
            )
        }
        val v1 = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.getNodeById(aliceUid, file.id)
        }
        assertNotNull(v1)
        assertEquals("<h1>Updated v1</h1>", withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.getNodeContentOnce(aliceUid, file.id)["text"]
        })
        assertEquals(1, withTimeout(DEFAULT_TIMEOUT_MS) { repository.getNodeRevisions(aliceUid, file.id).size })

        // Rapid explicit manual save #2 appends another snapshot when forceSnapshot = true
        withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.saveFileContent(
                userId = aliceUid,
                node = v1!!,
                newContent = mapOf("text" to "<h1>Updated v2</h1>", "lang" to "html"),
                forceSnapshot = true
            )
        }
        val observedPayload = withTimeout(FLOW_TIMEOUT_MS) {
            repository.observeNodeContent(aliceUid, file.id).first {
                it["text"] == "<h1>Updated v2</h1>"
            }
        }
        assertEquals("<h1>Updated v2</h1>", observedPayload["text"])
        assertEquals(2, withTimeout(DEFAULT_TIMEOUT_MS) { repository.getNodeRevisions(aliceUid, file.id).size })

        // Image with 300KB dataUrl + separate original fits comfortably across node + payload + revisions/original
        val bigDataUrl = "data:image/jpeg;base64," + "A".repeat(300_000)
        val bigOriginal = "data:image/jpeg;base64," + "B".repeat(300_000)
        val photo = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.createFile(
                userId = aliceUid,
                type = LumenNodeType.IMAGE,
                name = "Large Photo",
                content = mapOf("dataUrl" to bigDataUrl, "original" to bigOriginal),
                imageThumb = "data:image/jpeg;base64,SMALLTHUMB"
            )
        }
        assertEquals(bigDataUrl, withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.getNodeContentOnce(aliceUid, photo.id)["dataUrl"]
        })
        assertEquals(bigOriginal, withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.getImageOriginalDataUrl(aliceUid, photo.id)
        })

        // Full document save (updating name, fav, tags, parent, content while preserving immutable kind/type/createdAt)
        val currentFile = withTimeout(DEFAULT_TIMEOUT_MS) { repository.getNodeById(aliceUid, file.id) }!!
        withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.saveDocument(
                aliceUid,
                currentFile.copy(
                    name = "landing.html",
                    parent = folder.id,
                    fav = true,
                    tags = listOf("web", "launch"),
                    content = observedPayload
                )
            )
        }
        val afterFullSave = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.getNodeById(aliceUid, file.id)
        }
        assertEquals("landing.html", afterFullSave?.name)
        assertEquals(folder.id, afterFullSave?.parent)
        assertTrue(afterFullSave?.fav == true)

        // Save new document directly via saveDocument
        val createdDirect = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.saveDocument(
                aliceUid,
                LumenNode(
                    kind = "file",
                    type = LumenNodeType.DOC.wire,
                    name = "Direct Cloud Note",
                    parent = "root",
                    content = mapOf("html" to "<p>Saved directly</p>")
                )
            )
        }
        assertTrue(createdDirect.id.isNotBlank())
        assertEquals(
            "<p>Saved directly</p>",
            withTimeout(DEFAULT_TIMEOUT_MS) { repository.getNodeContentOnce(aliceUid, createdDirect.id)["html"] }
        )

        withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.moveNode(aliceUid, file.id, folder.id, "landing.html")
            repository.trashNode(aliceUid, file.id)
        }

        val afterTrash = withTimeout(FLOW_TIMEOUT_MS) {
            repository.observeNodes(aliceUid).first { list ->
                list.any { it.id == file.id && it.trashed }
            }
        }
        assertTrue(afterTrash.first { it.id == file.id }.trashed)

        withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.restoreNode(aliceUid, file.id, "root", "landing.html")
        }
        val afterRestore = withTimeout(FLOW_TIMEOUT_MS) {
            repository.observeNodes(aliceUid).first { list ->
                list.any { it.id == file.id && !it.trashed && it.parent == "root" }
            }
        }
        assertFalse(afterRestore.first { it.id == file.id }.trashed)

        withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.purgeNodes(aliceUid, listOf(file.id, createdDirect.id, folder.id, photo.id))
        }
        assertNull(withTimeout(DEFAULT_TIMEOUT_MS) { repository.getNodeById(aliceUid, file.id) })
        assertTrue(withTimeout(DEFAULT_TIMEOUT_MS) { repository.getNodeContentOnce(aliceUid, file.id).isEmpty() })
        assertNull(withTimeout(DEFAULT_TIMEOUT_MS) { repository.getImageOriginalDataUrl(aliceUid, photo.id) })
    }

    @Test
    fun crossUserAccess_bobReadingOrWritingAliceWorkspaceAndNodes_failsWithPermissionDenied() = runBlocking {
        val aliceUid = signInTestUser(ALICE_EMAIL)
        val aliceRepo = LumenRepository(firestore)
        withTimeout(DEFAULT_TIMEOUT_MS) {
            aliceRepo.ensureWorkspaceAndSeed(aliceUid, "Alice")
        }
        val createdDoc = withTimeout(DEFAULT_TIMEOUT_MS) {
            aliceRepo.createFile(
                userId = aliceUid,
                type = LumenNodeType.DOC,
                name = "Private Doc",
                content = mapOf("html" to "<p>Secret</p>")
            )
        }

        signInTestUser(BOB_EMAIL)
        val bobRepo = LumenRepository(firestore)

        var listErr: Throwable? = null
        try {
            withTimeout(DEFAULT_TIMEOUT_MS) {
                bobRepo.getNodesOnce(aliceUid)
            }
        } catch (e: Throwable) {
            listErr = e
        }
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, listErr?.unwrapFirestoreException()?.code)

        var singleNodeErr: Throwable? = null
        try {
            withTimeout(DEFAULT_TIMEOUT_MS) {
                bobRepo.getNodeById(aliceUid, createdDoc.id)
            }
        } catch (e: Throwable) {
            singleNodeErr = e
        }
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, singleNodeErr?.unwrapFirestoreException()?.code)

        var payloadErr: Throwable? = null
        try {
            withTimeout(DEFAULT_TIMEOUT_MS) {
                bobRepo.getNodeContentOnce(aliceUid, createdDoc.id)
            }
        } catch (e: Throwable) {
            payloadErr = e
        }
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, payloadErr?.unwrapFirestoreException()?.code)

        var workspaceErr: Throwable? = null
        try {
            withTimeout(DEFAULT_TIMEOUT_MS) {
                bobRepo.getWorkspaceOnce(aliceUid)
            }
        } catch (e: Throwable) {
            workspaceErr = e
        }
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, workspaceErr?.unwrapFirestoreException()?.code)

        var msgWriteErr: Throwable? = null
        try {
            withTimeout(DEFAULT_TIMEOUT_MS) {
                bobRepo.saveMessage(
                    userId = aliceUid,
                    msg = MailMessage(
                        folder = "inbox",
                        from = "spoof@evil.test",
                        to = "alice",
                        subject = "Spoof",
                        body = "Blocked"
                    )
                )
            }
        } catch (e: Throwable) {
            msgWriteErr = e
        }
        assertEquals(
            FirebaseFirestoreException.Code.PERMISSION_DENIED,
            msgWriteErr?.unwrapFirestoreException()?.code
        )
    }

    @Test
    fun observeNodesAndWorkspace_unauthenticatedUser_failsWithPermissionDenied() = runBlocking {
        val aliceUid = signInTestUser(ALICE_EMAIL)
        auth.signOut()
        val repository = LumenRepository(firestore)

        var capturedNodes: Throwable? = null
        try {
            withTimeout(FLOW_TIMEOUT_MS) {
                repository.observeNodes(aliceUid).first()
            }
        } catch (e: Throwable) {
            capturedNodes = e
        }
        assertEquals(
            FirebaseFirestoreException.Code.PERMISSION_DENIED,
            capturedNodes?.unwrapFirestoreException()?.code
        )

        var capturedWorkspace: Throwable? = null
        try {
            withTimeout(FLOW_TIMEOUT_MS) {
                repository.observeWorkspace(aliceUid).first()
            }
        } catch (e: Throwable) {
            capturedWorkspace = e
        }
        assertEquals(
            FirebaseFirestoreException.Code.PERMISSION_DENIED,
            capturedWorkspace?.unwrapFirestoreException()?.code
        )
    }

    @Test
    fun sendEmail_inAppCrossUserAndExternalHandoff_enforcesRulesAndDelivers() = runBlocking {
        val tag = UUID.randomUUID().toString().replace("-", "").take(6)
        val aliceAddrEmail = "alice.m.$tag@example.com"
        val bobAddrEmail = "bob.m.$tag@example.com"
        val aliceHandle = "alice.m.$tag"
        val bobHandle = "bob.m.$tag"

        val profileService = FirestoreUserProfileService(firestore)
        val repository = LumenRepository(firestore)

        val aliceUid = signInTestUser(aliceAddrEmail)
        withTimeout(DEFAULT_TIMEOUT_MS) {
            val claim = profileService.claimUniqueLumenAddress(aliceUid, aliceHandle)
            assertTrue(claim is AddressClaimResult.Success)
            repository.ensureWorkspaceAndSeed(aliceUid, "Alice Mail")
        }

        val bobUid = signInTestUser(bobAddrEmail)
        withTimeout(DEFAULT_TIMEOUT_MS) {
            val claim = profileService.claimUniqueLumenAddress(bobUid, bobHandle)
            assertTrue(claim is AddressClaimResult.Success)
            repository.ensureWorkspaceAndSeed(bobUid, "Bob Mail")
        }

        // Alice looks up Bob's @lumen.com handle and unknown handles
        signInTestUser(aliceAddrEmail)
        val bobLookup = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.resolveMailRecipient("$bobHandle@lumen.com", aliceUid)
        }
        assertTrue(bobLookup is RecipientLookupResult.LumenRegistered)
        val registeredBob = bobLookup as RecipientLookupResult.LumenRegistered
        assertEquals(bobUid, registeredBob.ownerUid)
        assertFalse(registeredBob.isSelf)

        val unknownLookup = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.resolveMailRecipient("missing.$tag@lumen.com", aliceUid)
        }
        assertTrue(unknownLookup is RecipientLookupResult.LumenNotFound)

        // Unknown @lumen.com returns RecipientNotFound without faking delivery
        val failedSend = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.sendEmail(
                senderUserId = aliceUid,
                senderLumenEmail = "$aliceHandle@lumen.com",
                rawTo = "missing.$tag@lumen.com",
                subject = "Hello nobody",
                body = "Should fail cleanly"
            )
        }
        assertTrue(failedSend is MailSendResult.RecipientNotFound)

        // Save a draft then send it to Bob using bare handle (auto-normalized to @lumen.com)
        val draftId = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.saveMessage(
                aliceUid,
                MailMessage(
                    folder = MailFolder.DRAFTS.wire,
                    from = "$aliceHandle@lumen.com",
                    to = "$bobHandle@lumen.com",
                    subject = "Draft subject",
                    body = "Draft body"
                )
            )
        }
        val deliverResult = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.sendEmail(
                senderUserId = aliceUid,
                senderLumenEmail = "$aliceHandle@lumen.com",
                rawTo = bobHandle,
                subject = "Project Kickoff",
                body = "Ready when you are!",
                draftId = draftId
            )
        }
        assertTrue(deliverResult is MailSendResult.DeliveredInApp)
        val delivered = deliverResult as MailSendResult.DeliveredInApp
        assertEquals("$bobHandle@lumen.com", delivered.recipientEmail)

        // Draft was removed and Sent message persisted for Alice
        val aliceMessages = withTimeout(FLOW_TIMEOUT_MS) {
            repository.observeMessages(aliceUid).first { list ->
                list.any { it.id == delivered.sentMessageId }
            }
        }
        assertFalse(aliceMessages.any { it.id == draftId })
        val aliceSent = aliceMessages.first { it.id == delivered.sentMessageId }
        assertEquals(MailFolder.SENT.wire, aliceSent.folder)
        assertEquals("$bobHandle@lumen.com", aliceSent.to)

        // External email returns ExternalHandoffRequired and records in Sent
        val externalResult = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.sendEmail(
                senderUserId = aliceUid,
                senderLumenEmail = "$aliceHandle@lumen.com",
                rawTo = "partner@gmail.com",
                subject = "External Ping",
                body = "Opening mail app"
            )
        }
        assertTrue(externalResult is MailSendResult.ExternalHandoffRequired)

        // Sign in as Bob and verify the message arrived unread in his real Inbox, then toggle star/read
        signInTestUser(bobAddrEmail)
        val bobInboxList = withTimeout(FLOW_TIMEOUT_MS) {
            repository.observeMessages(bobUid).first { list ->
                list.any { it.id == delivered.deliveredMessageId }
            }
        }
        val inboxMsg = bobInboxList.first { it.id == delivered.deliveredMessageId }
        assertEquals(MailFolder.INBOX.wire, inboxMsg.folder)
        assertEquals("$aliceHandle@lumen.com", inboxMsg.from)
        assertEquals("Project Kickoff", inboxMsg.subject)
        assertEquals("Ready when you are!", inboxMsg.body)
        assertTrue(inboxMsg.unread)

        withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.toggleMessageStarred(bobUid, inboxMsg.id, true)
            repository.updateMessageFolderAndRead(bobUid, inboxMsg.id, MailFolder.INBOX.wire, unread = false)
        }
        val updatedBobInbox = withTimeout(FLOW_TIMEOUT_MS) {
            repository.observeMessages(bobUid).first { list ->
                list.any { it.id == inboxMsg.id && it.starred && !it.unread }
            }
        }
        assertTrue(updatedBobInbox.first { it.id == inboxMsg.id }.starred)
    }

    @Test
    fun contactsCrud_authenticatedOwnerAndCrossUserIsolation_enforcesRules() = runBlocking {
        val aliceUid = signInTestUser(ALICE_EMAIL)
        val repository = LumenRepository(firestore)
        withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.ensureWorkspaceAndSeed(aliceUid, "Alice")
        }

        // Seeded starter contacts should be readable by owner
        val seeded = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.getContactsOnce(aliceUid)
        }
        assertTrue(seeded.any { it.name == "John Miller" && it.email == "john@lumen.com" })

        // Create & update a contact
        val saved = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.saveContact(
                aliceUid,
                LumenContact(name = "Priya Patel", email = "priya@lumen.com", role = "Research", favorite = true)
            )
        }
        assertTrue(saved.id.isNotBlank())

        val observed = withTimeout(FLOW_TIMEOUT_MS) {
            repository.observeContacts(aliceUid).first { list -> list.any { it.id == saved.id } }
        }
        assertTrue(observed.any { it.id == saved.id && it.favorite })

        withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.saveContact(aliceUid, saved.copy(role = "Lead Research", favorite = false))
        }
        val updated = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.getContactsOnce(aliceUid).first { it.id == saved.id }
        }
        assertEquals("Lead Research", updated.role)
        assertFalse(updated.favorite)

        // Cross-user isolation: Bob cannot read or mutate Alice's contacts
        signInTestUser(BOB_EMAIL)
        var bobReadErr: Throwable? = null
        try {
            withTimeout(DEFAULT_TIMEOUT_MS) { repository.getContactsOnce(aliceUid) }
        } catch (e: Throwable) {
            bobReadErr = e
        }
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, bobReadErr?.unwrapFirestoreException()?.code)

        var bobWriteErr: Throwable? = null
        try {
            withTimeout(DEFAULT_TIMEOUT_MS) {
                repository.saveContact(aliceUid, LumenContact(name = "Evil", email = "evil@lumen.com"))
            }
        } catch (e: Throwable) {
            bobWriteErr = e
        }
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, bobWriteErr?.unwrapFirestoreException()?.code)

        // Unauthenticated isolation
        auth.signOut()
        var unauthObserveErr: Throwable? = null
        try {
            withTimeout(FLOW_TIMEOUT_MS) { repository.observeContacts(aliceUid).first() }
        } catch (e: Throwable) {
            unauthObserveErr = e
        }
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, unauthObserveErr?.unwrapFirestoreException()?.code)

        // Owner deletes contact
        signInTestUser(ALICE_EMAIL)
        withTimeout(DEFAULT_TIMEOUT_MS) { repository.deleteContact(aliceUid, saved.id) }
        assertFalse(withTimeout(DEFAULT_TIMEOUT_MS) { repository.getContactsOnce(aliceUid) }.any { it.id == saved.id })
    }

    private companion object {
        const val ALICE_EMAIL = "alice_lumen@test.com"
        const val BOB_EMAIL = "bob_lumen@test.com"
        const val DEFAULT_TIMEOUT_MS = 5000L
        const val FLOW_TIMEOUT_MS = 4000L
    }
}
