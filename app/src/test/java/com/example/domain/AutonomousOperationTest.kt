package com.example.domain

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.capabilities.CapabilityRegistry
import com.example.data.ai.AiScreenOperation
import com.example.data.ai.LumenAiRepository
import com.example.data.model.LumenNodeType
import com.example.data.prefs.LumenPreferences
import com.example.data.repository.LocalWorkspaceRepository
import com.example.data.service.LocalUserProfileService
import com.example.os.UnifiedAuthorizationAuthority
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
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class AutonomousOperationTest {

    private suspend fun createHarness(
        journalDir: File? = null,
        sandboxDir: File? = null,
        userId: String = "auto-user"
    ): Triple<LumenViewModel, LocalWorkspaceRepository, File> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = File(
            System.getProperty("java.io.tmpdir"),
            "luna_auto_test_${UUID.randomUUID()}"
        ).apply { mkdirs() }
        val resolvedJournal = journalDir ?: File(root, "journal")
        val resolvedSandbox = sandboxDir ?: File(root, "sandbox")
        val repo = LocalWorkspaceRepository()
        val profile = LocalUserProfileService()
        val prefs = LumenPreferences(context)

        profile.ensureProfileAndAssignLumenAddress(userId, "Autonomy", "auto@example.com")
        repo.ensureWorkspaceAndSeed(userId, "Autonomy")

        val vm = LumenViewModel(
            repository = repo,
            profileService = profile,
            aiRepository = LumenAiRepository(),
            preferences = prefs,
            currentUserId = userId,
            currentUserDisplayName = "Autonomy",
            currentUserEmail = "auto@example.com",
            sandboxRootDir = resolvedSandbox,
            directorJournalDir = resolvedJournal
        )
        vm.nodesState.first { it is UiState.Success }
        vm.contactsState.first { it is UiState.Success }
        return Triple(vm, repo, root)
    }

    @Test
    fun multiRoundAutonomousMissionExecutesBoundedStepsAndCompletes(): Unit = runBlocking {
        withTimeout(15_000L) {
            CapabilityRegistry.all()
            val (vm, repo, root) = createHarness()
            try {
                // Seed a code file so code audit + report generation inspect real workspace state
                repo.createFile(
                    userId = "auto-user",
                    type = LumenNodeType.CODE,
                    name = "app.js",
                    content = mapOf("text" to "function hello() { return 1; }", "lang" to "js")
                )

                vm.startAutonomousMission(
                    goal = "Inspect workspace, verify code health, and write a summary report",
                    policy = AutonomyPolicy.BOUNDED_WORKSPACE,
                    budget = AutonomyBudget(maxRounds = 6, maxOperations = 12),
                    roundDecisionOverride = { state ->
                        DirectorAutonomousEngine.deterministicNextRound(state, vm.buildCapabilityBridge())
                    }
                )

                val done = vm.autonomousState.first { it.phase == AutonomyPhase.COMPLETED }
                assertTrue("Expected >= 2 autonomous rounds, got ${done.currentRound}", done.currentRound >= 2)
                assertTrue("Expected >= 2 executed operations, got ${done.operationsExecuted}", done.operationsExecuted >= 2)
                assertNotNull(done.baselineSnapshotId)
                assertNotNull(done.lastSnapshotId)

                val report = repo.getNodesOnce("auto-user").firstOrNull { !it.trashed && it.name == "auto_report.md" }
                assertNotNull("Autonomous mission should have created auto_report.md", report)
            } finally {
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun autonomyPolicyEscalatesForApprovalAndAutoResumesAfterGrant(): Unit = runBlocking {
        withTimeout(15_000L) {
            val (vm, repo, root) = createHarness()
            try {
                vm.startAutonomousMission(
                    goal = "Read workspace tree then write escalation_output.txt",
                    policy = AutonomyPolicy.SAFE_LOCAL_ONLY,
                    budget = AutonomyBudget(maxRounds = 5, maxOperations = 10),
                    roundDecisionOverride = { state ->
                        when (state.currentRound) {
                            0 -> AutonomousDecision(
                                goalSatisfied = false,
                                reasoning = "Round 1 safe inspection",
                                nextSummary = "Read workspace tree",
                                operations = listOf(
                                    AiScreenOperation.CapabilityCall("fs.read_tree", mapOf("path" to "/"))
                                )
                            )
                            1 -> AutonomousDecision(
                                goalSatisfied = false,
                                reasoning = "Round 2 requires writing a file outside Safe Local",
                                nextSummary = "Write escalation_output.txt",
                                operations = listOf(
                                    AiScreenOperation.CapabilityCall(
                                        "fs.write_file",
                                        mapOf(
                                            "path" to "escalation_output.txt",
                                            "content" to "approved autonomous output",
                                            "create_if_missing" to true
                                        )
                                    )
                                )
                            )
                            else -> AutonomousDecision(
                                goalSatisfied = true,
                                reasoning = "Verified output file present",
                                nextSummary = "Done",
                                operations = emptyList()
                            )
                        }
                    }
                )

                // Round 1 (fs.read_tree) runs automatically, Round 2 (fs.write_file) escalates for approval
                val paused = vm.autonomousState.first { it.phase == AutonomyPhase.PAUSED_FOR_APPROVAL }
                assertEquals(1, paused.currentRound)
                assertTrue(paused.stopReason?.contains("Safe Local") == true)
                val approval = vm.coreState.first { it is CoreOrchestrationState.AwaitingApproval }
                    as CoreOrchestrationState.AwaitingApproval
                assertEquals("fs.write_file", approval.steps.first().capabilityId)

                // Approving executes Round 2 and automatically advances to Round 3 completion
                vm.approveCorePlan()
                val completed = vm.autonomousState.first { it.phase == AutonomyPhase.COMPLETED }
                assertEquals(2, completed.currentRound)
                assertNotNull(repo.getNodesOnce("auto-user").firstOrNull { !it.trashed && it.name == "escalation_output.txt" })
            } finally {
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun hardRoundBudgetPreventsRunawayExecutionAndStopsSafely(): Unit = runBlocking {
        withTimeout(15_000L) {
            val (vm, _, root) = createHarness()
            try {
                vm.startAutonomousMission(
                    goal = "Endless loop test",
                    policy = AutonomyPolicy.BOUNDED_WORKSPACE,
                    budget = AutonomyBudget(maxRounds = 2, maxOperations = 20),
                    roundDecisionOverride = { state ->
                        AutonomousDecision(
                            goalSatisfied = false,
                            reasoning = "Keep reading tree round ${state.currentRound + 1}",
                            nextSummary = "Read workspace tree",
                            operations = listOf(
                                AiScreenOperation.CapabilityCall("fs.read_tree", mapOf("path" to "/"))
                            )
                        )
                    }
                )

                val exhausted = vm.autonomousState.first { it.phase == AutonomyPhase.BUDGET_EXHAUSTED }
                assertEquals(2, exhausted.currentRound)
                assertTrue(exhausted.stopReason?.contains("max autonomous rounds") == true)
            } finally {
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun pauseResumeKillSwitchAndRestartRecoveryWorkEndToEnd(): Unit = runBlocking {
        withTimeout(15_000L) {
            val sharedRoot = File(
                System.getProperty("java.io.tmpdir"),
                "luna_auto_restart_${UUID.randomUUID()}"
            ).apply { mkdirs() }
            val journalDir = File(sharedRoot, "director_journal")
            val sandboxDir = File(sharedRoot, "sandbox")
            val userId = "auto-restart-user"

            try {
                // 1) Simulate interrupted active autonomous mission on disk prior to app reboot
                val journal = AutonomousJournalStore(journalDir)
                journal.save(
                    userId,
                    AutonomousMissionState(
                        missionId = "auto_crash_77",
                        goal = "Write auto_report.md after reboot",
                        phase = AutonomyPhase.RUNNING,
                        policy = AutonomyPolicy.BOUNDED_WORKSPACE,
                        budget = AutonomyBudget(maxRounds = 4, maxOperations = 10),
                        currentRound = 1,
                        operationsExecuted = 1,
                        enabledWatchers = setOf(BuiltinAutonomousWatchers.SNAPSHOT_GUARD),
                        missionLog = listOf("Round 1 OK (fs.read_tree)")
                    )
                )

                val (vmAfterReboot, repo, _) = createHarness(journalDir, sandboxDir, userId)
                val restored = vmAfterReboot.autonomousState.value
                assertEquals(AutonomyPhase.PAUSED_BY_USER, restored.phase)
                assertTrue(restored.interruptedByRestart)
                assertEquals("auto_crash_77", restored.missionId)
                assertTrue(BuiltinAutonomousWatchers.SNAPSHOT_GUARD in restored.enabledWatchers)

                // 2) Resume and complete autonomously via offline deterministic loop
                vmAfterReboot.resumeAutonomousMission()
                val completed = vmAfterReboot.autonomousState.first { it.phase == AutonomyPhase.COMPLETED }
                assertNotNull(repo.getNodesOnce(userId).firstOrNull { !it.trashed && it.name == "auto_report.md" })
                assertFalse(completed.interruptedByRestart)

                // 3) Emergency kill switch halts mission immediately
                vmAfterReboot.startAutonomousMission(
                    goal = "Run pending mission for kill test",
                    policy = AutonomyPolicy.COPILOT_APPROVE_ALL,
                    roundDecisionOverride = {
                        AutonomousDecision(
                            goalSatisfied = false,
                            reasoning = "Requires approval",
                            nextSummary = "Copilot step",
                            operations = listOf(AiScreenOperation.CapabilityCall("fs.read_tree", mapOf("path" to "/")))
                        )
                    }
                )
                vmAfterReboot.autonomousState.first { it.phase == AutonomyPhase.PAUSED_FOR_APPROVAL }
                vmAfterReboot.emergencyKillAutonomousMission("Kill switch test")
                val killed = vmAfterReboot.autonomousState.first { it.phase == AutonomyPhase.STOPPED }
                assertEquals("Kill switch test", killed.stopReason)
                assertTrue(vmAfterReboot.coreState.value is CoreOrchestrationState.Idle)
            } finally {
                sharedRoot.deleteRecursively()
            }
        }
    }

    @Test
    fun proactiveWorkspaceWatchersReactToFileMutationsAndHeartbeats(): Unit = runBlocking {
        withTimeout(15_000L) {
            val (vm, _, root) = createHarness()
            try {
                // Arm both Snapshot Guard and Code Audit watchers via unified capability channel
                val armSnap = vm.invokeCapabilityForInspector(
                    "autonomous.control",
                    mapOf("action" to "toggle_watcher", "watcher_id" to BuiltinAutonomousWatchers.SNAPSHOT_GUARD)
                )
                assertTrue("Expected toggle_watcher snapshot_guard ok: ${armSnap.errorMessage}", armSnap.ok)

                val armAudit = vm.invokeCapabilityForInspector(
                    "autonomous.control",
                    mapOf("action" to "toggle_watcher", "watcher_id" to BuiltinAutonomousWatchers.CODE_HEALTH_AUDIT)
                )
                assertTrue("Expected toggle_watcher code_health_audit ok: ${armAudit.errorMessage}", armAudit.ok)

                val initialHandled = vm.autonomousState.first {
                    BuiltinAutonomousWatchers.CODE_HEALTH_AUDIT in it.enabledWatchers && it.watcherEventsHandled >= 2
                }.watcherEventsHandled

                // Write a code file with an unbalanced brace through capability channel
                val writeRes = vm.invokeCapabilityForInspector(
                    "fs.write_file",
                    mapOf(
                        "path" to "broken.js",
                        "content" to "function broken() { return 42;",
                        "create_if_missing" to true
                    )
                )
                assertTrue("Expected fs.write_file ok: ${writeRes.errorMessage}", writeRes.ok)

                val afterMutation = vm.autonomousState.first { it.watcherEventsHandled > initialHandled }
                assertTrue(
                    "Expected code audit warning in mission log: ${afterMutation.missionLog}",
                    afterMutation.missionLog.any { it.contains("brace warning") }
                )

                // Heartbeat tick updates timestamp cleanly
                vm.runAutonomousHeartbeatTick()
                assertNotNull(vm.autonomousState.value.lastHeartbeatMs)

                // Disarm watchers cleanly
                vm.toggleAutonomousWatcher(BuiltinAutonomousWatchers.SNAPSHOT_GUARD)
                vm.toggleAutonomousWatcher(BuiltinAutonomousWatchers.CODE_HEALTH_AUDIT)
                assertTrue(vm.autonomousState.value.enabledWatchers.isEmpty())
            } finally {
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun autonomousExecutionSucceedsWhenApprovedAndBlocksAbsentOrInvalidApproval(): Unit = runBlocking {
        withTimeout(15_000L) {
            UnifiedAuthorizationAuthority.resetState()
            val (vm, repo, root) = createHarness()
            try {
                // 1. COPILOT_APPROVE_ALL pauses before executing fs.write_file (with omitted defaults);
                // file must not exist until explicit approval mints a canonical grant, then completes cleanly.
                vm.startAutonomousMission(
                    goal = "Write copilot_verified.txt with canonical approval",
                    policy = AutonomyPolicy.COPILOT_APPROVE_ALL,
                    budget = AutonomyBudget(maxRounds = 3, maxOperations = 5),
                    roundDecisionOverride = { state ->
                        if (state.currentRound == 0) {
                            AutonomousDecision(
                                goalSatisfied = false,
                                reasoning = "Round 1 requires explicit copilot approval",
                                nextSummary = "Write copilot_verified.txt",
                                operations = listOf(
                                    AiScreenOperation.CapabilityCall(
                                        "fs.write_file",
                                        mapOf("path" to "copilot_verified.txt", "content" to "approved canonical")
                                    )
                                )
                            )
                        } else {
                            AutonomousDecision(
                                goalSatisfied = true,
                                reasoning = "Verified output written",
                                nextSummary = "Done",
                                operations = emptyList()
                            )
                        }
                    }
                )

                val paused = vm.autonomousState.first { it.phase == AutonomyPhase.PAUSED_FOR_APPROVAL }
                assertEquals(0, paused.currentRound)
                val approval = vm.coreState.first { it is CoreOrchestrationState.AwaitingApproval }
                    as CoreOrchestrationState.AwaitingApproval
                assertEquals(true, approval.steps.first().capabilityArgs["create_if_missing"])
                assertTrue(repo.getNodesOnce("auto-user").none { it.name == "copilot_verified.txt" })

                vm.approveCorePlan()
                val completed = vm.autonomousState.first { it.phase == AutonomyPhase.COMPLETED }
                assertEquals(1, completed.currentRound)
                assertNotNull(repo.getNodesOnce("auto-user").firstOrNull { !it.trashed && it.name == "copilot_verified.txt" })

                // 2. Autonomous round with invalid/unresolvable parameters blocks and fails closed even if approval is attempted
                vm.startAutonomousMission(
                    goal = "Attempt invalid capability call",
                    policy = AutonomyPolicy.BOUNDED_WORKSPACE,
                    budget = AutonomyBudget(maxRounds = 2, maxOperations = 5),
                    roundDecisionOverride = {
                        AutonomousDecision(
                            goalSatisfied = false,
                            reasoning = "Missing required content param",
                            nextSummary = "Invalid write attempt",
                            operations = listOf(
                                AiScreenOperation.CapabilityCall(
                                    "fs.write_file",
                                    mapOf("path" to "blocked_invalid.txt")
                                )
                            )
                        )
                    }
                )
                val blockedForReview = vm.autonomousState.first { it.phase == AutonomyPhase.PAUSED_FOR_APPROVAL }
                assertEquals(AutonomyPhase.PAUSED_FOR_APPROVAL, blockedForReview.phase)
                vm.coreState.first { it is CoreOrchestrationState.AwaitingApproval }
                vm.approveCorePlan()
                val failedAfterAttempt = vm.autonomousState.first {
                    it.phase == AutonomyPhase.PAUSED_BY_USER || it.phase == AutonomyPhase.STOPPED || it.phase == AutonomyPhase.BUDGET_EXHAUSTED
                }
                assertTrue(failedAfterAttempt.phase != AutonomyPhase.COMPLETED)
                assertTrue(repo.getNodesOnce("auto-user").none { it.name == "blocked_invalid.txt" })
            } finally {
                UnifiedAuthorizationAuthority.resetState()
                root.deleteRecursively()
            }
        }
    }
}
