package com.example.domain

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.AiAgentPlan
import com.example.data.ai.AiCellMutation
import com.example.data.ai.AiChecklistEntry
import com.example.data.ai.AiScreenOperation
import com.example.data.ai.AiUiState
import com.example.data.ai.LumenAiRepository
import com.example.data.model.LumenContact
import com.example.data.model.LumenNodeType
import com.example.data.model.LumenSpace
import com.example.data.model.MailFolder
import com.example.data.model.ShareContentResult
import com.example.data.prefs.LumenPreferences
import com.example.data.repository.LocalWorkspaceRepository
import com.example.data.service.LocalUserProfileService
import com.example.ui.LumenViewModel
import com.example.ui.UiState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class AiAgentAndContactShareTest {

    @Test
    fun contactShareHelper_parsesNaturalLanguageAndResolvesContacts() {
        val req1 = ContactShareHelper.extractShareRequest("share this with John")
        assertNotNull(req1)
        assertEquals("John", req1?.recipientQuery)
        assertEquals("", req1?.note)

        val req2 = ContactShareHelper.extractShareRequest("please send this doc to Ava saying urgent review")
        assertNotNull(req2)
        assertEquals("Ava", req2?.recipientQuery)
        assertEquals("urgent review", req2?.note)

        val john1 = LumenContact(id = "1", name = "John Miller", email = "john@lumen.com")
        val john2 = LumenContact(id = "2", name = "John Doe", email = "jdoe@lumen.com")
        val ava = LumenContact(id = "3", name = "Ava Chen", email = "ava@lumen.com")

        val exact = ContactShareHelper.resolveContact("Ava", listOf(john1, ava))
        assertTrue(exact is ContactResolution.ExactSingle && exact.contact.email == "ava@lumen.com")

        val ambiguous = ContactShareHelper.resolveContact("John", listOf(john1, john2, ava))
        assertTrue(ambiguous is ContactResolution.Ambiguous && ambiguous.candidates.size == 2)

        val missing = ContactShareHelper.resolveContact("Priya", listOf(john1, ava))
        assertTrue(missing is ContactResolution.NotFound)
    }

    @Test
    fun parseAgentPlan_deserializesStructuredOperationsAndSummary() {
        val rawJson = """
            {
              "summary": "Checklist, formula, roadmap slide, theme & share",
              "reply": "Added the checklist and updated sheet cell CURRENT.",
              "operations": [
                {
                  "op": "doc_insert_checklist",
                  "checklistItems": [
                    { "text": "Finalize slides", "checked": false },
                    { "text": "Share with John", "checked": true }
                  ]
                },
                {
                  "op": "sheet_set_cells",
                  "cells": [
                    { "ref": "CURRENT", "value": "=SUM(B2:B4)", "bold": true }
                  ]
                },
                {
                  "op": "slides_add_slide",
                  "title": "Q4 Roadmap",
                  "bullets": ["Ship v2", "Launch mobile"]
                },
                {
                  "op": "toggle_theme",
                  "enabled": false
                },
                {
                  "op": "share_with_contact",
                  "contactQuery": "John",
                  "note": "Check slide 2"
                }
              ]
            }
        """.trimIndent()

        val plan = LumenAiRepository.parseAgentPlan(rawJson)
        assertEquals("Checklist, formula, roadmap slide, theme & share", plan.summary)
        assertEquals("Added the checklist and updated sheet cell CURRENT.", plan.reply)
        assertEquals(5, plan.operations.size)

        val checklist = plan.operations[0] as AiScreenOperation.DocInsertChecklist
        assertEquals(2, checklist.items.size)
        assertEquals("Finalize slides", checklist.items[0].text)
        assertTrue(checklist.items[1].checked)

        val sheetMut = plan.operations[1] as AiScreenOperation.SheetSetCells
        assertEquals("CURRENT", sheetMut.cells[0].ref)
        assertEquals("=SUM(B2:B4)", sheetMut.cells[0].value)
        assertEquals(true, sheetMut.cells[0].bold)

        val slideAdd = plan.operations[2] as AiScreenOperation.SlidesAddSlide
        assertEquals("Q4 Roadmap", slideAdd.title)
        assertEquals(listOf("Ship v2", "Launch mobile"), slideAdd.bullets)

        val theme = plan.operations[3] as AiScreenOperation.ToggleTheme
        assertEquals(false, theme.dark)

        val share = plan.operations[4] as AiScreenOperation.ShareWithContact
        assertEquals("John", share.contactQuery)
        assertEquals("Check slide 2", share.note)
    }

    @Test
    fun coreRiskClassifier_distinguishesSafeLocalVsPermissionRequiredAndPreResolvesContacts() {
        val contacts = listOf(
            LumenContact(id = "c1", name = "John Miller", email = "john@lumen.com"),
            LumenContact(id = "c2", name = "Ava Chen", email = "ava@lumen.com")
        )

        val safePlan = AiAgentPlan(
            reply = "Updated B7",
            operations = listOf(AiScreenOperation.SheetSetCells(listOf(AiCellMutation("B7", "=SUM(B2:B6)"))))
        )
        val safeSteps = CoreRiskClassifier.buildPlanSteps(safePlan, LumenSpace.SHEETS, "Budget", contacts)
        assertEquals(1, safeSteps.size)
        assertEquals(CoreRiskLevel.SAFE_LOCAL, safeSteps[0].riskLevel)
        assertFalse(CoreRiskClassifier.needsApproval(safeSteps, alwaysPreview = false))
        assertTrue(CoreRiskClassifier.needsApproval(safeSteps, alwaysPreview = true))

        val sharePlan = AiAgentPlan(
            reply = "Share with John",
            operations = listOf(AiScreenOperation.ShareWithContact("John", "Q4 numbers"))
        )
        val shareSteps = CoreRiskClassifier.buildPlanSteps(sharePlan, LumenSpace.DOCS, "Notes", contacts)
        assertEquals(1, shareSteps.size)
        assertEquals(CoreRiskLevel.PERMISSION_REQUIRED, shareSteps[0].riskLevel)
        assertEquals("john@lumen.com", shareSteps[0].resolvedContact?.email)
        assertTrue(CoreRiskClassifier.needsApproval(shareSteps, alwaysPreview = false))

        val multiSafePlan = AiAgentPlan(
            reply = "Checklist + Theme",
            operations = listOf(
                AiScreenOperation.DocInsertChecklist(listOf(AiChecklistEntry("Item 1"))),
                AiScreenOperation.ToggleTheme(dark = false)
            )
        )
        val multiSteps = CoreRiskClassifier.buildPlanSteps(multiSafePlan, LumenSpace.DOCS, "Notes", contacts)
        assertTrue(multiSteps.all { it.riskLevel == CoreRiskLevel.SAFE_LOCAL })
        assertTrue(CoreRiskClassifier.needsApproval(multiSteps, alwaysPreview = false))
    }

    @Test
    fun viewModel_shareThisWithJohn_gatesBehindPermissionAndExecutesOnApprove(): Unit = runBlocking {
        withTimeout(15_000L) {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val repo = LocalWorkspaceRepository()
            val profileService = LocalUserProfileService()
            val prefs = LumenPreferences(context)
            val userId = "local-preview"

            profileService.ensureProfileAndAssignLumenAddress(userId, "Tester", "tester@example.com")
            repo.ensureWorkspaceAndSeed(userId, "Tester")

            val vm = LumenViewModel(
                repository = repo,
                profileService = profileService,
                aiRepository = LumenAiRepository(),
                preferences = prefs,
                currentUserId = userId,
                currentUserDisplayName = "Tester",
                currentUserEmail = "tester@example.com"
            )

            vm.nodesState.first { it is UiState.Success }
            vm.contactsState.first { it is UiState.Success }
            val contacts = repo.getContactsOnce(userId)
            assertTrue(contacts.any { it.name == "John Miller" && it.email == "john@lumen.com" })

            val docNode = repo.getNodesOnce(userId).first { it.nodeType == LumenNodeType.DOC }
            vm.openNode(docNode)
            vm.activeNodeContents.first { (it[docNode.id]?.get("html") as? String)?.isNotBlank() == true }

            // 1) "share this with John" enters AwaitingApproval with pre-resolved John Miller before sending
            vm.runInteractiveAssistant("share this with John")
            val awaiting = vm.coreState.first { it is CoreOrchestrationState.AwaitingApproval }
                as CoreOrchestrationState.AwaitingApproval
            assertTrue(awaiting.requiresPermission)
            assertEquals(1, awaiting.steps.size)
            assertEquals("john@lumen.com", awaiting.steps[0].resolvedContact?.email)
            assertFalse(
                repo.observeMessages(userId).first().any {
                    it.folder == MailFolder.SENT.wire && it.to == "john@lumen.com"
                }
            )

            // 2) Approve -> executes and persists Sent mail
            vm.approveCorePlan()
            val shareState = vm.aiShareResult.first { it != null }
            assertTrue("Expected Sent, got $shareState", shareState is ShareContentResult.Sent)
            val sent = shareState as ShareContentResult.Sent
            assertEquals("John Miller", sent.contact.name)
            assertEquals("john@lumen.com", sent.contact.email)
            vm.coreState.first { it is CoreOrchestrationState.Completed }

            val messages = repo.observeMessages(userId).first()
            assertTrue(
                messages.any {
                    it.folder == MailFolder.SENT.wire &&
                        it.to == "john@lumen.com" &&
                        it.body.contains("Welcome to Lumen")
                }
            )

            // 3) Ambiguous contact check: add second John, resolve inline in permission card, then approve
            val secondJohn = repo.saveContact(userId, LumenContact(name = "John Doe", email = "jdoe@lumen.com"))
            vm.contactsState.first { it is UiState.Success && it.data.any { c -> c.email == "jdoe@lumen.com" } }
            vm.runInteractiveAssistant("share this with John")
            val ambigApproval = vm.coreState.first {
                it is CoreOrchestrationState.AwaitingApproval &&
                    it.steps.firstOrNull()?.contactResolution is ContactResolution.Ambiguous
            } as CoreOrchestrationState.AwaitingApproval

            val stepId = ambigApproval.steps[0].id
            vm.selectCoreStepContact(stepId, secondJohn)
            vm.approveCorePlan()

            val resolvedShare = vm.aiShareResult.first { it is ShareContentResult.Sent && it.contact.email == "jdoe@lumen.com" }
            assertTrue(resolvedShare is ShareContentResult.Sent)

            // 4) Cancel test leaves messages untouched for unapproved plan
            vm.runInteractiveAssistant("share this with Priya")
            val priyaApproval = vm.coreState.first {
                it is CoreOrchestrationState.AwaitingApproval &&
                    it.steps.firstOrNull()?.contactResolution is ContactResolution.NotFound
            } as CoreOrchestrationState.AwaitingApproval
            vm.cancelCorePlan()
            assertTrue(vm.coreState.value is CoreOrchestrationState.Idle)
            assertFalse(repo.observeMessages(userId).first().any { it.to == "priya@lumen.com" })

            // 5) Quick-add inline contact resolution inside Core card + Approve
            vm.runInteractiveAssistant("share this with Priya")
            val priyaPending = vm.coreState.first {
                it is CoreOrchestrationState.AwaitingApproval &&
                    it.steps.firstOrNull()?.contactResolution is ContactResolution.NotFound
            } as CoreOrchestrationState.AwaitingApproval
            vm.quickAddCoreContact(priyaPending.steps[0].id, "Priya Patel", "priya@lumen.com")
            vm.coreState.first {
                it is CoreOrchestrationState.AwaitingApproval &&
                    it.steps.firstOrNull()?.resolvedContact?.email == "priya@lumen.com"
            }
            vm.approveCorePlan()
            val priyaShare = vm.aiShareResult.first { it is ShareContentResult.Sent && it.contact.email == "priya@lumen.com" }
            assertTrue(priyaShare is ShareContentResult.Sent)
            assertTrue(repo.getContactsOnce(userId).any { it.name == "Priya Patel" })
            @Suppress("UNUSED_VARIABLE")
            val unusedRef = priyaApproval
        }
    }

    @Test
    fun viewModel_coreMultiStepApprovalToggleAndUndo_worksAcrossDocSheetAndTheme(): Unit = runBlocking {
        withTimeout(15_000L) {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val repo = LocalWorkspaceRepository()
            val profileService = LocalUserProfileService()
            val prefs = LumenPreferences(context)
            val userId = "local-preview"

            profileService.ensureProfileAndAssignLumenAddress(userId, "Tester", "tester@example.com")
            repo.ensureWorkspaceAndSeed(userId, "Tester")
            prefs.setDarkTheme(true)

            val vm = LumenViewModel(
                repository = repo,
                profileService = profileService,
                aiRepository = LumenAiRepository(),
                preferences = prefs,
                currentUserId = userId,
                currentUserDisplayName = "Tester"
            )
            vm.nodesState.first { it is UiState.Success }

            // 1) Multi-step plan pauses for review, allows toggling off a step, and executes remaining steps on Approve
            val docNode = repo.getNodesOnce(userId).first { it.nodeType == LumenNodeType.DOC }
            vm.openNode(docNode)
            val allContents = vm.activeNodeContents.first { (it[docNode.id]?.get("html") as? String)?.isNotBlank() == true }
            val origDocContent = allContents[docNode.id]!!
            val origHtml = origDocContent["html"] as String

            val docPlan = AiAgentPlan(
                reply = "Added checklist and switched theme.",
                summary = "Add release checklist and switch to light glass theme",
                operations = listOf(
                    AiScreenOperation.DocInsertChecklist(
                        listOf(
                            AiChecklistEntry("Verify build", checked = false),
                            AiChecklistEntry("Deploy rules", checked = true)
                        )
                    ),
                    AiScreenOperation.ToggleTheme(dark = false)
                )
            )
            vm.routeAgentPlanThroughCore("Add checklist and switch to light theme", docPlan, docNode)

            val awaiting = vm.coreState.first { it is CoreOrchestrationState.AwaitingApproval }
                as CoreOrchestrationState.AwaitingApproval
            assertEquals(2, awaiting.steps.size)
            assertFalse(awaiting.requiresPermission) // both are SAFE_LOCAL, gated because multi-step

            // Approve both steps
            vm.approveCorePlan()
            val completed = vm.coreState.first { it is CoreOrchestrationState.Completed }
                as CoreOrchestrationState.Completed
            assertTrue(completed.steps.all { it.status == CoreStepStatus.DONE })

            val updatedHtml = repo.observeNodeContent(userId, docNode.id)
                .first { (it["html"] as? String)?.contains("Verify build") == true }["html"] as String
            assertTrue(updatedHtml.contains("Verify build"))
            assertTrue(vm.canUndoAi.value)
            assertFalse(vm.prefs.first { !it.darkTheme }.darkTheme)
            assertEquals(2, vm.aiActionsTaken.value.size)

            // Undo reverts both Document & Theme
            vm.undoLastAiChanges()
            val revertedHtml = repo.observeNodeContent(userId, docNode.id).first { (it["html"] as? String) == origHtml }["html"] as String
            assertEquals(origHtml, revertedHtml)
            assertFalse(vm.canUndoAi.value)
            assertTrue(vm.prefs.first { it.darkTheme }.darkTheme)

            // 2) Single SAFE_LOCAL step routes cleanly without pausing when alwaysPreview = false
            val sheetNode = repo.getNodesOnce(userId).first { it.nodeType == LumenNodeType.SHEET }
            vm.openNode(sheetNode)
            vm.selectSheetCell(col = 1, row = 6) // B7 -> CURRENT
            val sheetPlan = AiAgentPlan(
                reply = "Updated B7 and E2",
                operations = listOf(
                    AiScreenOperation.SheetSetCells(
                        listOf(
                            AiCellMutation(ref = "CURRENT", value = "=B2*2", bold = true),
                            AiCellMutation(ref = "E2", value = "Updated", bold = false)
                        )
                    )
                )
            )
            vm.routeAgentPlanThroughCore("Update B7 and E2", sheetPlan, sheetNode)

            val updatedCells = LumenDefaults.mapToCells(
                repo.observeNodeContent(userId, sheetNode.id).first {
                    LumenDefaults.mapToCells(it)["B7"]?.v == "=B2*2"
                }
            )
            assertEquals("=B2*2", updatedCells["B7"]?.v)
            assertEquals(true, updatedCells["B7"]?.b)
            assertEquals("Updated", updatedCells["E2"]?.v)
            assertTrue(vm.coreState.value is CoreOrchestrationState.Completed)
            val sheetSuccess = vm.aiState.value as? AiUiState.Success
            assertEquals("Updated B7 and E2", sheetSuccess?.text)

            // 3) Test toggling off one step in AwaitingApproval skips that step cleanly
            vm.routeAgentPlanThroughCore("Add checklist but keep dark theme", docPlan, docNode)
            val pendingToggle = vm.coreState.first { it is CoreOrchestrationState.AwaitingApproval }
                as CoreOrchestrationState.AwaitingApproval
            vm.toggleCoreStep(pendingToggle.steps[1].id) // deselect ToggleTheme
            vm.approveCorePlan()
            val afterToggle = vm.coreState.first { it is CoreOrchestrationState.Completed }
                as CoreOrchestrationState.Completed
            assertEquals(CoreStepStatus.DONE, afterToggle.steps[0].status)
            assertEquals(CoreStepStatus.SKIPPED, afterToggle.steps[1].status)
            assertTrue(vm.prefs.value.darkTheme) // Theme remained dark!

            // 4) Verify Luna fallback responses use first-person voice ("I", "my") and not third-person
            val fallback = vm.buildLocalConversationalFallback(
                action = com.example.data.ai.AiAction.ASK,
                userInput = "Summarize my week",
                contextText = ""
            )
            assertTrue("Expected first-person voice in fallback: $fallback", fallback.contains("Here is my local reply") && fallback.contains("I received"))
            assertTrue("Should not refer to Luna in third person: $fallback", !fallback.contains("Luna local reply"))
        }
    }
}
