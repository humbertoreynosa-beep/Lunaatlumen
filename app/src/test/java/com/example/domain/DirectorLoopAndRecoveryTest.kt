package com.example.domain

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.PlanRevisionAction
import com.example.os.UnifiedAuthorizationAuthority
import com.example.data.ai.AiAgentPlan
import com.example.data.ai.AiScreenOperation
import com.example.data.ai.LumenAiRepository
import com.example.data.model.LumenContact
import com.example.data.model.LumenNodeType
import com.example.data.model.LumenSpace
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class DirectorLoopAndRecoveryTest {

    private suspend fun createHarness(
        journalDir: File? = null,
        sandboxDir: File? = null,
        userId: String = "director-user"
    ): Triple<LumenViewModel, LocalWorkspaceRepository, File> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = File(
            System.getProperty("java.io.tmpdir"),
            "luna_director_test_${UUID.randomUUID()}"
        ).apply { mkdirs() }
        val resolvedJournal = journalDir ?: File(root, "journal")
        val resolvedSandbox = sandboxDir ?: File(root, "sandbox")
        val repo = LocalWorkspaceRepository()
        val profile = LocalUserProfileService()
        val prefs = LumenPreferences(context)

        profile.ensureProfileAndAssignLumenAddress(userId, "Director", "director@example.com")
        repo.ensureWorkspaceAndSeed(userId, "Director")

        val vm = LumenViewModel(
            repository = repo,
            profileService = profile,
            aiRepository = LumenAiRepository(),
            preferences = prefs,
            currentUserId = userId,
            currentUserDisplayName = "Director",
            currentUserEmail = "director@example.com",
            sandboxRootDir = resolvedSandbox,
            directorJournalDir = resolvedJournal
        )
        vm.nodesState.first { it is UiState.Success }
        vm.contactsState.first { it is UiState.Success }
        return Triple(vm, repo, root)
    }

    @Test
    fun consistentAuthorizationPolicyClassifiesDestructiveExternalAndSensitiveActions(): Unit = runBlocking {
        CapabilityRegistry.all() // ensure built-ins registered
        assertEquals(AuthorizationCategory.DESTRUCTIVE, AuthorizationPolicyEvaluator.classifyCapability("fs.delete_file"))
        assertEquals(AuthorizationCategory.DESTRUCTIVE, AuthorizationPolicyEvaluator.classifyCapability("workspace.snapshot_restore"))
        assertEquals(AuthorizationCategory.SENSITIVE_ACTION, AuthorizationPolicyEvaluator.classifyCapability("proc.spawn"))
        assertEquals(AuthorizationCategory.SENSITIVE_ACTION, AuthorizationPolicyEvaluator.classifyCapability("fs.write_file"))
        assertEquals(AuthorizationCategory.SAFE_LOCAL, AuthorizationPolicyEvaluator.classifyCapability("fs.read_tree"))
        assertEquals(AuthorizationCategory.SAFE_LOCAL, AuthorizationPolicyEvaluator.classifyCapability("plan.inspect"))

        val contacts = listOf(LumenContact(id = "c1", name = "John Miller", email = "john@lumen.com"))
        val plan = AiAgentPlan(
            summary = "Read tree, delete temp, and share externally",
            reply = "Ready",
            operations = listOf(
                AiScreenOperation.CapabilityCall("fs.read_tree", mapOf("path" to "/")),
                AiScreenOperation.CapabilityCall("fs.delete_file", mapOf("path" to "old.txt", "confirm" to true)),
                AiScreenOperation.ShareWithContact("John", "Review")
            )
        )
        val steps = CoreRiskClassifier.buildPlanSteps(plan, LumenSpace.CODE, "main.js", contacts)
        assertEquals(AuthorizationCategory.SAFE_LOCAL, steps[0].authCategory)
        assertEquals(AuthorizationStatus.NOT_REQUIRED, steps[0].authStatus)

        assertEquals(AuthorizationCategory.DESTRUCTIVE, steps[1].authCategory)
        assertEquals(AuthorizationStatus.PENDING, steps[1].authStatus)
        assertTrue(AuthorizationPolicyEvaluator.requiresExplicitAuthorization(steps[1]))
        assertNotNull(AuthorizationPolicyEvaluator.checkExecutionAuthorization(steps[1]))

        assertEquals(AuthorizationCategory.EXTERNAL_ACCESS, steps[2].authCategory)
        assertEquals(AuthorizationStatus.PENDING, steps[2].authStatus)
        assertTrue(AuthorizationPolicyEvaluator.requiresExplicitAuthorization(steps[2]))
    }

    @Test
    fun midFlightRevisionAddingSensitiveOrDestructiveStepPausesForAuthorization(): Unit = runBlocking {
        withTimeout(15_000L) {
            val (vm, repo, root) = createHarness()
            try {
                // Start with a multi-step safe plan so it initially pauses for preview;
                // then inspect and revise by adding an unapproved destructive step
                val doc = repo.getNodesOnce("director-user").first { it.nodeType == LumenNodeType.DOC }
                vm.openNode(doc)

                val plan = AiAgentPlan(
                    summary = "Safe read + write check",
                    reply = "Prepared",
                    operations = listOf(
                        AiScreenOperation.CapabilityCall("fs.read_tree", mapOf("path" to "/")),
                        AiScreenOperation.CapabilityCall("workspace.context", emptyMap())
                    )
                )
                vm.routeAgentPlanThroughCore("inspect workspace", plan, doc)

                val awaiting = vm.coreState.first { it is CoreOrchestrationState.AwaitingApproval }
                    as CoreOrchestrationState.AwaitingApproval
                assertFalse(awaiting.requiresPermission)

                // Revise plan via capability interface to add a destructive fs.delete_file step
                val reviseRes = vm.invokeCapabilityForInspector(
                    "plan.revise",
                    mapOf(
                        "reason" to "Add cleanup delete step",
                        "actions" to listOf(
                            mapOf(
                                "action" to "add",
                                "step_id" to "del_step",
                                "capability" to "fs.delete_file",
                                "title" to "Delete doc",
                                "args" to mapOf("path" to doc.name, "confirm" to true)
                            )
                        )
                    )
                )
                assertTrue(reviseRes.ok)

                val revisedAwaiting = vm.coreState.value as CoreOrchestrationState.AwaitingApproval
                assertTrue(revisedAwaiting.requiresPermission)
                assertEquals(1, revisedAwaiting.revisionCount)
                assertEquals(AuthorizationCategory.DESTRUCTIVE, revisedAwaiting.steps.last().authCategory)

                // Even if an unapproved sensitive/destructive step enters execution, runtime gate halts it:
                val unapprovedStep = revisedAwaiting.steps.last().copy(selected = true, authStatus = AuthorizationStatus.PENDING)
                assertNotNull(AuthorizationPolicyEvaluator.checkExecutionAuthorization(unapprovedStep))
            } finally {
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun directorExecutionLoopAutoReplansOnRecoverableFailureAndCompletes(): Unit = runBlocking {
        withTimeout(15_000L) {
            val (vm, repo, root) = createHarness()
            try {
                // 1) Auto-repair safe fuzzy read: requesting "Welcome" instead of exact "Welcome to Lumen"
                val doc = repo.getNodesOnce("director-user").first { it.nodeType == LumenNodeType.DOC }
                val safeFuzzyPlan = AiAgentPlan(
                    summary = "Read welcome note",
                    reply = "Reading",
                    operations = listOf(
                        AiScreenOperation.CapabilityCall("fs.read_file", mapOf("path" to "Welcome"))
                    )
                )
                vm.routeAgentPlanThroughCore("read welcome note", safeFuzzyPlan, doc)
                val initialPreconditionGate = vm.coreState.first { it is CoreOrchestrationState.AwaitingApproval }
                    as CoreOrchestrationState.AwaitingApproval
                assertTrue(initialPreconditionGate.steps[0].preconditionIssues.isNotEmpty())
                vm.approveCorePlan()

                val completed = vm.coreState.first { it is CoreOrchestrationState.Completed }
                    as CoreOrchestrationState.Completed
                assertTrue("Expected cycle >= 2 after auto-replan, got ${completed.cycle}", completed.cycle >= 2)
                assertTrue("Expected revisionCount >= 1, got ${completed.revisionCount}", completed.revisionCount >= 1)
                assertTrue(completed.executionLog.any { it.contains("REPLAN") })

                // 2) Auto-repair permissioned write policy: create_if_missing=false on missing file
                val writeRepairPlan = AiAgentPlan(
                    summary = "Update missing notes file",
                    reply = "Updating",
                    operations = listOf(
                        AiScreenOperation.CapabilityCall(
                            "fs.write_file",
                            mapOf(
                                "path" to "auto_repaired.txt",
                                "content" to "repaired content",
                                "create_if_missing" to false
                            )
                        )
                    )
                )
                vm.routeAgentPlanThroughCore("update notes", writeRepairPlan, doc)
                val gate1 = vm.coreState.first { it is CoreOrchestrationState.AwaitingApproval }
                    as CoreOrchestrationState.AwaitingApproval
                vm.approveCorePlan()

                // Auto-repaired step modifies workspace -> pauses cleanly for approval with repair step appended
                val gate2 = vm.coreState.first {
                    it is CoreOrchestrationState.AwaitingApproval && it.revisionCount >= 1
                } as CoreOrchestrationState.AwaitingApproval
                assertTrue(gate2.steps.any { it.status == CoreStepStatus.FAILED })
                assertTrue(gate2.steps.any {
                    it.capabilityId == "fs.write_file" && it.capabilityArgs["create_if_missing"] == true
                })
                vm.approveCorePlan()

                vm.coreState.first { it is CoreOrchestrationState.Completed }
                val created = repo.getNodesOnce("director-user").firstOrNull { it.name == "auto_repaired.txt" }
                assertNotNull("Expected repaired step to write auto_repaired.txt", created)
            } finally {
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun directorFailureRecoverySupportsReplanSkipAndSnapshotRollback(): Unit = runBlocking {
        withTimeout(15_000L) {
            val (vm, repo, root) = createHarness()
            try {
                val doc = repo.getNodesOnce("director-user").first { it.nodeType == LumenNodeType.DOC }
                val failPlan = AiAgentPlan(
                    summary = "Create patch then inspect missing file",
                    reply = "Running",
                    operations = listOf(
                        AiScreenOperation.CapabilityCall(
                            "fs.write_file",
                            mapOf("path" to "patch_artifact.txt", "content" to "v1", "create_if_missing" to true)
                        ),
                        AiScreenOperation.CapabilityCall(
                            "proc.spawn",
                            mapOf("command" to "cat definitely_missing_file_xyz.txt")
                        )
                    )
                )
                vm.routeAgentPlanThroughCore("patch and inspect", failPlan, doc)
                vm.coreState.first { it is CoreOrchestrationState.AwaitingApproval }
                vm.approveCorePlan()

                // Step 1 succeeds, step 2 fails with exit code != 0 -> enters RecoveryNeeded
                val recovery = vm.coreState.first { it is CoreOrchestrationState.RecoveryNeeded }
                    as CoreOrchestrationState.RecoveryNeeded
                assertEquals(CoreStepStatus.DONE, recovery.steps[0].status)
                assertEquals(CoreStepStatus.FAILED, recovery.steps[1].status)
                assertEquals(1, recovery.failedStepIndex)
                assertNotNull(recovery.baselineSnapshotId)
                assertNotNull(repo.getNodesOnce("director-user").firstOrNull { it.name == "patch_artifact.txt" })

                // Replan from recovery -> preserves DONE step & moves to AwaitingApproval
                vm.replanCoreTaskFromFailure()
                val replannedApproval = vm.coreState.first { it is CoreOrchestrationState.AwaitingApproval }
                    as CoreOrchestrationState.AwaitingApproval
                assertEquals(CoreStepStatus.DONE, replannedApproval.steps[0].status)
                assertTrue(replannedApproval.revisionCount >= 1)

                // Rollback from AwaitingApproval using baseline snapshot removes patch_artifact.txt
                vm.rollbackCoreTaskToSnapshot()
                vm.coreState.first { it is CoreOrchestrationState.Idle }
                assertNull(
                    "Snapshot rollback should have removed patch_artifact.txt",
                    repo.getNodesOnce("director-user").firstOrNull { !it.trashed && it.name == "patch_artifact.txt" }
                )
            } finally {
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun directorRestoresInterruptedAndPendingTasksAcrossApplicationRestart(): Unit = runBlocking {
        withTimeout(15_000L) {
            val sharedRoot = File(
                System.getProperty("java.io.tmpdir"),
                "luna_restart_test_${UUID.randomUUID()}"
            ).apply { mkdirs() }
            val journalDir = File(sharedRoot, "director_journal")
            val sandboxDir = File(sharedRoot, "sandbox")
            val userId = "restart-user"

            try {
                // 1) Simulate interrupted in-flight EXECUTING task on disk before app restart
                val store = DirectorJournalStore(journalDir)
                val step1 = CorePlannedStep(
                    id = "s1",
                    operation = AiScreenOperation.CapabilityCall("fs.read_tree", mapOf("path" to "/")),
                    title = "Read workspace tree",
                    detail = "path=/",
                    toolLabel = "Files",
                    status = CoreStepStatus.DONE
                )
                val step2 = CorePlannedStep(
                    id = "s2",
                    operation = AiScreenOperation.CapabilityCall("fs.write_file", mapOf("path" to "resumed.txt", "content" to "recovered!", "create_if_missing" to true)),
                    title = "Write resumed.txt",
                    detail = "resumed.txt",
                    toolLabel = "Files",
                    riskLevel = CoreRiskLevel.PERMISSION_REQUIRED,
                    authCategory = AuthorizationCategory.SENSITIVE_ACTION,
                    authStatus = AuthorizationStatus.GRANTED,
                    status = CoreStepStatus.RUNNING
                )
                store.save(
                    PersistedDirectorTask(
                        taskId = "task_crash_99",
                        userId = userId,
                        intent = "Audit and write resumed output",
                        summary = "Interrupted write workflow",
                        phase = JournalPhase.EXECUTING,
                        revisionCount = 0,
                        cycle = 1,
                        activeIndex = 1,
                        failedStepIndex = null,
                        baselineSnapshotId = null,
                        failureReason = null,
                        approvalReason = null,
                        steps = listOf(step1, step2),
                        executionLog = listOf("OK [fs.read_tree]: Listed 3 nodes"),
                        updatedAtMs = System.currentTimeMillis()
                    )
                )

                // 2) Cold boot a brand new LumenViewModel pointing at the same journal directory
                val (vmAfterRestart, repo, _) = createHarness(
                    journalDir = journalDir,
                    sandboxDir = sandboxDir,
                    userId = userId
                )
                val restored = vmAfterRestart.coreState.first { it is CoreOrchestrationState.RecoveryNeeded }
                    as CoreOrchestrationState.RecoveryNeeded
                assertTrue("Expected interruptedByRestart=true", restored.interruptedByRestart)
                assertEquals("task_crash_99", restored.taskId)
                assertEquals(CoreStepStatus.DONE, restored.steps[0].status)
                assertEquals(CoreStepStatus.FAILED, restored.steps[1].status)
                assertTrue(restored.steps[1].lastError?.contains("restart", ignoreCase = true) == true)

                // 3) User resumes -> step 1 stays DONE, step 2 executes cleanly -> journal clears on Idle/Completed
                vmAfterRestart.resumeOrRetryCorePlan()
                val done = vmAfterRestart.coreState.first { it is CoreOrchestrationState.Completed }
                    as CoreOrchestrationState.Completed
                assertEquals("task_crash_99", done.taskId)
                assertNotNull(repo.getNodesOnce(userId).firstOrNull { it.name == "resumed.txt" })

                // Journal should be cleared upon completion
                assertNull(store.loadRestorableState(userId))

                // 4) Also verify AwaitingApproval plan persists across restart via second ViewModel instance
                val vm1Plan = AiAgentPlan(
                    summary = "Pending file delete across restart",
                    reply = "Ready",
                    operations = listOf(
                        AiScreenOperation.CapabilityCall("fs.delete_file", mapOf("path" to "resumed.txt", "confirm" to true))
                    )
                )
                vmAfterRestart.routeAgentPlanThroughCore("delete resumed.txt", vm1Plan, null)
                vmAfterRestart.coreState.first { it is CoreOrchestrationState.AwaitingApproval }

                val (vmReboot2, _, _) = createHarness(
                    journalDir = journalDir,
                    sandboxDir = sandboxDir,
                    userId = userId
                )
                val restoredApproval = vmReboot2.coreState.first { it is CoreOrchestrationState.AwaitingApproval }
                    as CoreOrchestrationState.AwaitingApproval
                assertEquals(AuthorizationCategory.DESTRUCTIVE, restoredApproval.steps[0].authCategory)
                assertEquals("Pending file delete across restart", restoredApproval.summary)
            } finally {
                sharedRoot.deleteRecursively()
            }
        }
    }

    @Test
    fun bridgedOperationsPreserveApprovalGrantAndRejectDriftOrMissingGrant(): Unit = runBlocking {
        withTimeout(15_000L) {
            UnifiedAuthorizationAuthority.resetState()
            CapabilityRegistry.clearEvents()
            val (vm, repo, root) = createHarness()
            try {
                // 1. Bridged protected operation (FileRename -> fs.move_rename) binds grant to canonical args and executes with grant
                val targetDoc = repo.createFile(
                    userId = "director-user",
                    type = LumenNodeType.DOC,
                    name = "bridge_source.doc",
                    content = mapOf("html" to "<p>Bridge test</p>")
                )
                vm.nodesState.first { state ->
                    state is UiState.Success && state.data.any { it.id == targetDoc.id }
                }
                vm.openNode(targetDoc)
                val renamePlan = AiAgentPlan(
                    summary = "Rename bridged doc",
                    reply = "Renaming",
                    operations = listOf(AiScreenOperation.FileRename("bridge_renamed.doc"))
                )
                vm.routeAgentPlanThroughCore("rename bridge_source.doc", renamePlan, targetDoc)

                val awaiting = vm.coreState.first { it is CoreOrchestrationState.AwaitingApproval }
                    as CoreOrchestrationState.AwaitingApproval
                assertEquals("fs.move_rename", awaiting.steps[0].capabilityId)
                assertEquals("bridge_source.doc", awaiting.steps[0].capabilityArgs["source_path"])
                assertEquals("bridge_renamed.doc", awaiting.steps[0].capabilityArgs["target_path"])
                assertNotNull(AuthorizationPolicyEvaluator.checkExecutionAuthorization(awaiting.steps[0]))

                CapabilityRegistry.clearEvents()
                vm.approveCorePlan()
                val completed = vm.coreState.first { it is CoreOrchestrationState.Completed }
                    as CoreOrchestrationState.Completed
                assertEquals(CoreStepStatus.DONE, completed.steps[0].status)
                assertTrue(
                    CapabilityRegistry.eventsFlow.value.any {
                        it.capabilityId == "fs.move_rename" &&
                            it.channel == CapabilityChannel.INTERNAL_HARNESS &&
                            it.ok
                    }
                )
                assertNotNull(repo.getNodesOnce("director-user").firstOrNull { !it.trashed && it.name == "bridge_renamed.doc" })

                // 2. Switching active target node BEFORE execution after AwaitingApproval causes drift rejection cleanly
                val decoyDoc = repo.createFile(
                    userId = "director-user",
                    type = LumenNodeType.DOC,
                    name = "untouched_decoy.doc",
                    content = mapOf("html" to "<p>Decoy</p>")
                )
                val renamedNode = repo.getNodesOnce("director-user").first { !it.trashed && it.name == "bridge_renamed.doc" }
                vm.nodesState.first { state ->
                    state is UiState.Success &&
                        state.data.any { it.id == renamedNode.id } &&
                        state.data.any { it.id == decoyDoc.id }
                }
                vm.openNode(renamedNode)
                val driftPlan = AiAgentPlan(
                    summary = "Rename after drift",
                    reply = "Renaming",
                    operations = listOf(AiScreenOperation.FileRename("should_not_apply.doc"))
                )
                vm.routeAgentPlanThroughCore("rename renamedNode", driftPlan, renamedNode)
                val driftAwaiting = vm.coreState.first { it is CoreOrchestrationState.AwaitingApproval }
                    as CoreOrchestrationState.AwaitingApproval
                assertEquals("bridge_renamed.doc", driftAwaiting.steps[0].capabilityArgs["source_path"])

                // Switch active DOC to decoyDoc BEFORE approving! Approval grant binds to bridge_renamed.doc,
                // whereas runtime targetNodeForOperation resolves decoyDoc -> mapping mismatch must fail closed!
                vm.openNode(decoyDoc)
                vm.approveCorePlan()
                val driftBlocked = vm.coreState.first { it is CoreOrchestrationState.RecoveryNeeded }
                    as CoreOrchestrationState.RecoveryNeeded
                assertEquals(CoreStepStatus.FAILED, driftBlocked.steps[0].status)
                assertNull(repo.getNodesOnce("director-user").firstOrNull { !it.trashed && it.name == "should_not_apply.doc" })
                assertNotNull(repo.getNodesOnce("director-user").firstOrNull { !it.trashed && it.name == "untouched_decoy.doc" })
            } finally {
                UnifiedAuthorizationAuthority.resetState()
                root.deleteRecursively()
            }
        }
    }
}
