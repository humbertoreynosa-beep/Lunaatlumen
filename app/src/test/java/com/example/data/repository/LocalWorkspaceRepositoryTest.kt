package com.example.data.repository

import com.example.data.model.LumenContact
import com.example.data.model.LumenNode
import com.example.data.model.LumenNodeType
import com.example.data.model.MailFolder
import com.example.data.model.MailMessage
import com.example.data.model.MailSendResult
import com.example.data.model.RecipientLookupResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalWorkspaceRepositoryTest {

    @Test
    fun localWorkspace_seedsAndSupportsFullCrudWithoutFirebase() = runTest {
        val repo = LocalWorkspaceRepository()
        repo.ensureWorkspaceAndSeed("local-preview", "Local Preview")

        val ws = repo.getWorkspaceOnce("local-preview")
        assertNotNull(ws)
        assertEquals(true, ws?.seeded)
        repo.saveWorkspaceMetadata("local-preview", displayName = "Local Tester")
        assertEquals("Local Tester", repo.observeWorkspace("local-preview").first()?.displayName)

        val initialNodes = repo.getNodesOnce("local-preview")
        assertTrue(initialNodes.any { it.name == "Welcome to Lumen" })
        assertTrue(initialNodes.any { it.name == "Budget 2026" })
        assertTrue(initialNodes.any { it.name == "Product pitch" })
        assertEquals(5, initialNodes.size)

        val folder = repo.createFolder("local-preview", "Notes", "root")
        val doc = repo.createFile(
            userId = "local-preview",
            type = LumenNodeType.DOC,
            name = "Draft.doc",
            content = mapOf("html" to "<p>Hello</p>"),
            parent = folder.id
        )

        // Autosave without forceSnapshot shouldn't create version history entries when throttling/skipping
        repo.saveFileContent("local-preview", doc, mapOf("html" to "<p>Drafting</p>"), forceSnapshot = false)
        assertTrue(repo.getNodeRevisions("local-preview", doc.id).isEmpty())

        repo.saveFileContent("local-preview", doc, mapOf("html" to "<p>Updated v1</p>"), forceSnapshot = true)
        assertEquals(1, repo.getNodeRevisions("local-preview", doc.id).size)

        val v1 = repo.getNodeById("local-preview", doc.id)!!
        repo.saveFileContent("local-preview", v1, mapOf("html" to "<p>Updated v2</p>"), forceSnapshot = true)
        assertEquals(2, repo.getNodeRevisions("local-preview", doc.id).size)

        val v2Content = repo.getNodeContentOnce("local-preview", doc.id)
        assertEquals("<p>Updated v2</p>", v2Content["html"])
        assertEquals("Updated v2", repo.observeNode("local-preview", doc.id).first()?.preview?.get("snippet"))

        // Image original is split out cleanly and retrievable via getImageOriginalDataUrl
        val imgData = "data:image/png;base64,AAA"
        val origData = "data:image/png;base64,BBB_ORIGINAL"
        val photo = repo.createFile(
            userId = "local-preview",
            type = LumenNodeType.IMAGE,
            name = "Photo",
            content = mapOf("dataUrl" to imgData, "original" to origData),
            imageThumb = "data:image/jpeg;base64,THUMB"
        )
        assertEquals(origData, repo.getImageOriginalDataUrl("local-preview", photo.id))
        assertEquals("data:image/jpeg;base64,THUMB", photo.preview["thumb"])

        val directDoc = repo.saveDocument(
            "local-preview",
            LumenNode(
                kind = "file",
                type = LumenNodeType.CODE.wire,
                name = "app.kt",
                content = mapOf("text" to "fun main() {}", "lang" to "kt")
            )
        )
        assertNotNull(repo.getNodeById("local-preview", directDoc.id))

        repo.trashNode("local-preview", doc.id)
        val trashed = repo.getNodesOnce("local-preview").first { it.id == doc.id }
        assertTrue(trashed.trashed)

        repo.restoreNode("local-preview", doc.id, "root", "Draft.doc")
        val restored = repo.getNodesOnce("local-preview").first { it.id == doc.id }
        assertFalse(restored.trashed)
        assertEquals("root", restored.parent)

        repo.purgeNodes("local-preview", listOf(directDoc.id, photo.id))
        assertNull(repo.getNodeById("local-preview", directDoc.id))
        assertNull(repo.getImageOriginalDataUrl("local-preview", photo.id))

        val draftId = repo.saveMessage(
            "local-preview",
            MailMessage(
                folder = MailFolder.DRAFTS.wire,
                from = ws!!.lumenEmail!!,
                to = ws.lumenEmail!!,
                subject = "Self Draft",
                body = "Local body"
            )
        )
        assertTrue(draftId.isNotBlank())

        // Self @lumen.com lookup and in-app loopback delivery
        val selfLookup = repo.resolveMailRecipient(ws.lumenHandle!!, "local-preview")
        assertTrue(selfLookup is RecipientLookupResult.LumenRegistered && selfLookup.isSelf)

        val selfSend = repo.sendEmail(
            senderUserId = "local-preview",
            senderLumenEmail = ws.lumenEmail!!,
            rawTo = ws.lumenEmail!!,
            subject = "Loopback Note",
            body = "Testing local inbox delivery",
            draftId = draftId
        )
        assertTrue(selfSend is MailSendResult.DeliveredInApp && selfSend.isSelf)
        val delivered = selfSend as MailSendResult.DeliveredInApp

        val msgsAfterSelf = repo.observeMessages("local-preview").first()
        assertFalse(msgsAfterSelf.any { it.id == draftId })
        assertTrue(msgsAfterSelf.any { it.id == delivered.deliveredMessageId && it.folder == MailFolder.INBOX.wire && it.unread })
        assertTrue(msgsAfterSelf.any { it.id == delivered.sentMessageId && it.folder == MailFolder.SENT.wire })

        // Star toggle on delivered message
        repo.toggleMessageStarred("local-preview", delivered.deliveredMessageId, true)
        assertTrue(repo.observeMessages("local-preview").first().first { it.id == delivered.deliveredMessageId }.starred)

        // Other @lumen.com in local mode saves to Sent cleanly
        val otherLocal = repo.sendEmail(
            senderUserId = "local-preview",
            senderLumenEmail = ws.lumenEmail!!,
            rawTo = "ava@lumen.com",
            subject = "Hi Ava",
            body = "Local preview message"
        )
        assertTrue(otherLocal is MailSendResult.LocalPreviewSent)

        // External email triggers mailto handoff
        val ext = repo.sendEmail(
            senderUserId = "local-preview",
            senderLumenEmail = ws.lumenEmail!!,
            rawTo = "outside@example.org",
            subject = "External",
            body = "Hello"
        )
        assertTrue(ext is MailSendResult.ExternalHandoffRequired)

        // Contacts seeding and full CRUD
        val seededContacts = repo.getContactsOnce("local-preview")
        assertTrue(seededContacts.any { it.name == "John Miller" && it.email == "john@lumen.com" })
        assertTrue(seededContacts.any { it.name == "Ava Chen" && it.email == "ava@lumen.com" })

        val addedContact = repo.saveContact(
            "local-preview",
            LumenContact(name = "Priya Patel", email = "priya@lumen.com", role = "Design", favorite = true)
        )
        assertTrue(repo.observeContacts("local-preview").first().any { it.id == addedContact.id && it.favorite })

        val editedContact = repo.saveContact(
            "local-preview",
            addedContact.copy(role = "Staff Design", favorite = false)
        )
        assertEquals("Staff Design", repo.getContactsOnce("local-preview").first { it.id == editedContact.id }.role)

        repo.deleteContact("local-preview", editedContact.id)
        assertFalse(repo.getContactsOnce("local-preview").any { it.id == editedContact.id })
    }
}
