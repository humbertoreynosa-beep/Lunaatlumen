package com.example.domain

import com.example.capabilities.CapabilityRuntimeBridge
import com.example.capabilities.SnapshotDiffResult
import com.example.data.ai.AiScreenOperation
import com.example.data.model.LumenNodeType
import com.example.data.persistence.AtomicFileStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class AutonomyPolicy(
    val wire: String,
    val label: String,
    val description: String
) {
    SAFE_LOCAL_ONLY(
        wire = "safe_local_only",
        label = "Safe Local",
        description = "Auto-runs read/edit operations in-place; pauses for files, sandbox, external share, or delete."
    ),
    BOUNDED_WORKSPACE(
        wire = "bounded_workspace",
        label = "Bounded",
        description = "Auto-runs local edits, snapshots, & sandbox checks; pauses before external sharing or destructive delete."
    ),
    COPILOT_APPROVE_ALL(
        wire = "copilot_approve_all",
        label = "Copilot",
        description = "Plans each round autonomously but always asks approval before mutating workspace."
    );

    fun allowsAutonomousExecution(step: CorePlannedStep): Boolean {
        if (step.preconditionIssues.isNotEmpty()) return false
        return when (this) {
            COPILOT_APPROVE_ALL -> false
            SAFE_LOCAL_ONLY -> step.authCategory == AuthorizationCategory.SAFE_LOCAL
            BOUNDED_WORKSPACE -> step.authCategory == AuthorizationCategory.SAFE_LOCAL ||
                step.authCategory == AuthorizationCategory.SENSITIVE_ACTION
        }
    }

    companion object {
        fun fromWire(raw: String?): AutonomyPolicy =
            entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) } ?: BOUNDED_WORKSPACE
    }
}

enum class AutonomyPhase(val wire: String, val label: String) {
    IDLE("idle", "Idle"),
    OBSERVING("observing", "Observing Workspace"),
    RUNNING("running", "Running Autonomous Round"),
    PAUSED_FOR_APPROVAL("paused_for_approval", "Awaiting Escalation Approval"),
    PAUSED_BY_USER("paused_by_user", "Paused"),
    COMPLETED("completed", "Mission Accomplished"),
    BUDGET_EXHAUSTED("budget_exhausted", "Budget Limit Reached"),
    STOPPED("stopped", "Stopped");

    val isActiveLoop: Boolean
        get() = this == OBSERVING || this == RUNNING
}

data class AutonomyBudget(
    val maxRounds: Int = 5,
    val maxOperations: Int = 18,
    val maxConsecutiveFailures: Int = 2,
    val heartbeatIntervalMs: Long = 30_000L
) {
    fun clamped(): AutonomyBudget = copy(
        maxRounds = maxRounds.coerceIn(1, 12),
        maxOperations = maxOperations.coerceIn(1, 40),
        maxConsecutiveFailures = maxConsecutiveFailures.coerceIn(1, 5),
        heartbeatIntervalMs = heartbeatIntervalMs.coerceIn(5_000L, 300_000L)
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("max_rounds", maxRounds)
        put("max_operations", maxOperations)
        put("max_consecutive_failures", maxConsecutiveFailures)
        put("heartbeat_interval_ms", heartbeatIntervalMs)
    }

    companion object {
        fun fromJson(obj: JSONObject?): AutonomyBudget {
            if (obj == null) return AutonomyBudget()
            return AutonomyBudget(
                maxRounds = obj.optInt("max_rounds", 5),
                maxOperations = obj.optInt("max_operations", 18),
                maxConsecutiveFailures = obj.optInt("max_consecutive_failures", 2),
                heartbeatIntervalMs = obj.optLong("heartbeat_interval_ms", 30_000L)
            ).clamped()
        }
    }
}

data class AutonomousWatcherSpec(
    val id: String,
    val label: String,
    val description: String,
    val triggerType: String // workspace_event | heartbeat
)

object BuiltinAutonomousWatchers {
    const val SNAPSHOT_GUARD = "snapshot_guard"
    const val CODE_HEALTH_AUDIT = "code_health_audit"

    val all: List<AutonomousWatcherSpec> = listOf(
        AutonomousWatcherSpec(
            id = SNAPSHOT_GUARD,
            label = "Auto-Snapshot",
            description = "Captures immutable workspace checkpoints when files change or heartbeat ticks.",
            triggerType = "workspace_event+heartbeat"
        ),
        AutonomousWatcherSpec(
            id = CODE_HEALTH_AUDIT,
            label = "Code Audit",
            description = "Inspects workspace structure and flags syntax/file anomalies when code changes.",
            triggerType = "workspace_event"
        )
    )
}

data class AutonomousDecision(
    val goalSatisfied: Boolean,
    val reasoning: String,
    val nextSummary: String,
    val operations: List<AiScreenOperation>
)

data class AutonomousMissionState(
    val missionId: String = "",
    val goal: String = "",
    val phase: AutonomyPhase = AutonomyPhase.IDLE,
    val policy: AutonomyPolicy = AutonomyPolicy.BOUNDED_WORKSPACE,
    val budget: AutonomyBudget = AutonomyBudget(),
    val currentRound: Int = 0,
    val operationsExecuted: Int = 0,
    val consecutiveFailures: Int = 0,
    val baselineSnapshotId: String? = null,
    val lastSnapshotId: String? = null,
    val lastDecision: String = "",
    val stopReason: String? = null,
    val interruptedByRestart: Boolean = false,
    val enabledWatchers: Set<String> = emptySet(),
    val watcherEventsHandled: Int = 0,
    val lastHeartbeatMs: Long? = null,
    val missionLog: List<String> = emptyList()
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("mission_id", missionId)
        put("goal", goal)
        put("phase", phase.wire)
        put("policy", policy.wire)
        put("budget", budget.toJson())
        put("current_round", currentRound)
        put("operations_executed", operationsExecuted)
        put("consecutive_failures", consecutiveFailures)
        if (baselineSnapshotId != null) put("baseline_snapshot_id", baselineSnapshotId)
        if (lastSnapshotId != null) put("last_snapshot_id", lastSnapshotId)
        put("last_decision", lastDecision)
        if (stopReason != null) put("stop_reason", stopReason)
        put("interrupted_by_restart", interruptedByRestart)
        put("enabled_watchers", JSONArray(enabledWatchers.toList()))
        put("watcher_events_handled", watcherEventsHandled)
        if (lastHeartbeatMs != null) put("last_heartbeat_ms", lastHeartbeatMs)
        put("mission_log", JSONArray(missionLog.takeLast(20)))
    }
}

/**
 * Deterministic workspace observer + autonomous planner for Luna Core
 * enforcing bounded rounds, verification snapshots, and authorization policies.
 */
object DirectorAutonomousEngine {

    fun newMissionId(): String =
        "auto_${UUID.randomUUID().toString().replace("-", "").take(10)}"

    fun observeWorkspaceSummary(
        mission: AutonomousMissionState,
        bridge: CapabilityRuntimeBridge,
        diffFromBaseline: SnapshotDiffResult?
    ): String {
        val nodes = bridge.listNodes(includeTrashed = false)
        val fileCount = nodes.count { !it.isFolder }
        val folderCount = nodes.count { it.isFolder }
        val codeFiles = nodes.filter { it.nodeType == LumenNodeType.CODE }.map { it.name }
        val recentLog = mission.missionLog.takeLast(6).joinToString("\n") { "  - $it" }

        return buildString {
            appendLine("=== Autonomous Mission Observation ===")
            appendLine("Goal: ${mission.goal}")
            appendLine("Round: ${mission.currentRound + 1}/${mission.budget.maxRounds} | Ops Used: ${mission.operationsExecuted}/${mission.budget.maxOperations}")
            appendLine("Autonomy Policy: ${mission.policy.wire} (${mission.policy.label})")
            appendLine("Active Space: ${bridge.activeSpace.label} | Active File: ${bridge.activeNode?.name ?: "(none)"}")
            appendLine("Workspace: $fileCount files across $folderCount folders")
            if (codeFiles.isNotEmpty()) {
                appendLine("Code files: ${codeFiles.take(8).joinToString(", ")}")
            }
            if (diffFromBaseline != null &&
                (diffFromBaseline.added.isNotEmpty() || diffFromBaseline.modified.isNotEmpty() || diffFromBaseline.deleted.isNotEmpty())
            ) {
                appendLine(
                    "Changes since baseline (${diffFromBaseline.fromSnapshotId}): " +
                        "+${diffFromBaseline.added.size} added, ~${diffFromBaseline.modified.size} modified, -${diffFromBaseline.deleted.size} removed"
                )
            }
            if (recentLog.isNotBlank()) {
                appendLine("Recent Execution Log:")
                appendLine(recentLog)
            }
        }
    }

    /**
     * Checks hard safety budgets before allowing another autonomous round.
     */
    fun checkBudget(mission: AutonomousMissionState): String? {
        val b = mission.budget.clamped()
        return when {
            mission.currentRound >= b.maxRounds ->
                "Reached max autonomous rounds (${b.maxRounds})"
            mission.operationsExecuted >= b.maxOperations ->
                "Reached max autonomous operations (${b.maxOperations})"
            mission.consecutiveFailures >= b.maxConsecutiveFailures ->
                "Stopped after ${mission.consecutiveFailures} consecutive failures"
            else -> null
        }
    }

    /**
     * Filters/classifies a planned round against the active AutonomyPolicy.
     * Returns null if every step is safe to run autonomously, or a clear escalation reason
     * explaining which step requires user permission.
     */
    fun escalationReasonForPolicy(
        policy: AutonomyPolicy,
        steps: List<CorePlannedStep>
    ): String? {
        if (steps.isEmpty()) return null
        val blocked = steps.firstOrNull { !policy.allowsAutonomousExecution(it) } ?: return null
        return when {
            blocked.preconditionIssues.isNotEmpty() ->
                "Precondition review needed for '${blocked.title}': ${blocked.preconditionIssues.first()}"
            policy == AutonomyPolicy.COPILOT_APPROVE_ALL ->
                "Copilot mode requires approval before executing '${blocked.title}'"
            else ->
                "Autonomy boundary (${policy.label}) paused before ${blocked.authCategory.label} action '${blocked.title}'"
        }
    }

    /**
     * Deterministic offline/local planner for structured multi-round workspace goals
     * when cloud LLM planning is unavailable (offline mode, network outage, or local verification).
     */
    fun deterministicNextRound(
        mission: AutonomousMissionState,
        bridge: CapabilityRuntimeBridge
    ): AutonomousDecision {
        val g = mission.goal.trim().lowercase()
        val roundNum = mission.currentRound + 1
        val alreadyRanTree = mission.missionLog.any { it.contains("fs.read_tree") || it.contains("Read Workspace Tree") }
        val alreadyCreatedSnapshot = mission.missionLog.any { it.contains("workspace.snapshot_create") }
        val alreadyShared = mission.missionLog.any { it.contains("ShareWithContact") || it.contains("Share with") }

        // Multi-round inspect -> execute -> verify pattern
        if (roundNum == 1 && !alreadyRanTree) {
            val ops = buildList<AiScreenOperation> {
                add(AiScreenOperation.CapabilityCall("fs.read_tree", mapOf("path" to "/", "max_depth" to 4)))
                if (g.contains("snapshot") || g.contains("backup") || g.contains("checkpoint")) {
                    add(
                        AiScreenOperation.CapabilityCall(
                            "workspace.snapshot_create",
                            mapOf("label" to "auto_round_$roundNum")
                        )
                    )
                }
            }
            return AutonomousDecision(
                goalSatisfied = false,
                reasoning = "Round 1 observation: inspecting workspace tree before acting on goal.",
                nextSummary = "Observe workspace & baseline state",
                operations = ops
            )
        }

        // Check for requested share / external step in goal (triggers authorization boundary cleanly)
        val shareReq = ContactShareHelper.extractShareRequest(mission.goal)
        if (shareReq != null && !alreadyShared) {
            return AutonomousDecision(
                goalSatisfied = false,
                reasoning = "Workspace context gathered; requesting external share with ${shareReq.recipientQuery}.",
                nextSummary = "Share workspace update with ${shareReq.recipientQuery}",
                operations = listOf(
                    AiScreenOperation.ShareWithContact(
                        contactQuery = shareReq.recipientQuery,
                        note = shareReq.note
                    )
                )
            )
        }

        // Check for file audit / sandbox listing
        if ((g.contains("audit") || g.contains("verify") || g.contains("check") || g.contains("inspect")) &&
            !mission.missionLog.any { it.contains("proc.spawn") || it.contains("workspace.snapshot_create") }
        ) {
            val ops = mutableListOf<AiScreenOperation>()
            val codeNode = bridge.listNodes(false).firstOrNull { it.nodeType == LumenNodeType.CODE }
            if (codeNode != null) {
                ops += AiScreenOperation.CapabilityCall(
                    "fs.read_file",
                    mapOf("path" to bridge.nodePath(codeNode))
                )
            }
            if (!alreadyCreatedSnapshot) {
                ops += AiScreenOperation.CapabilityCall(
                    "workspace.snapshot_create",
                    mapOf("label" to "audit_verified")
                )
            }
            if (ops.isNotEmpty()) {
                return AutonomousDecision(
                    goalSatisfied = false,
                    reasoning = "Round $roundNum verification: reading target artifact and recording verified snapshot.",
                    nextSummary = "Inspect artifact & capture verification snapshot",
                    operations = ops
                )
            }
        }

        // Check if goal mentions creating a report or summary file
        if ((g.contains("report") || g.contains("summary") || g.contains("write") || g.contains("note")) &&
            !mission.missionLog.any { it.contains("fs.write_file") || it.contains("auto_report.md") }
        ) {
            val nodeCount = bridge.listNodes(false).count { !it.isFolder }
            val reportContent = "# Autonomous Report\n\nGoal: ${mission.goal}\nWorkspace files inspected: $nodeCount\nStatus: Verified\n"
            return AutonomousDecision(
                goalSatisfied = false,
                reasoning = "Round $roundNum synthesis: writing autonomous summary report to workspace.",
                nextSummary = "Write autonomous verification report",
                operations = listOf(
                    AiScreenOperation.CapabilityCall(
                        "fs.write_file",
                        mapOf(
                            "path" to "auto_report.md",
                            "content" to reportContent,
                            "create_if_missing" to true,
                            "overwrite" to true
                        )
                    )
                )
            )
        }

        return AutonomousDecision(
            goalSatisfied = true,
            reasoning = "All inspectable steps for goal '${mission.goal}' are verified and complete.",
            nextSummary = "Goal verified",
            operations = emptyList()
        )
    }
}

/**
 * Atomic JSON store persisting AutonomousMissionState and watcher preferences across app restarts.
 */
class AutonomousJournalStore(
    private val journalDir: File?
) {
    private fun fileFor(userId: String): File? {
        val dir = journalDir ?: return null
        if (!dir.exists()) dir.mkdirs()
        val safeUser = userId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(dir, "autonomous_mission_$safeUser.json")
    }

    @Synchronized
    fun save(userId: String, state: AutonomousMissionState) {
        val target = fileFor(userId) ?: return
        val json = state.toJsonObject().toString(2)
        AtomicFileStore.writeTextAtomic(target, json)
    }

    @Synchronized
    fun loadRestorable(userId: String): AutonomousMissionState? {
        val target = fileFor(userId) ?: return null
        val text = AtomicFileStore.readTextOrNull(target) ?: return null
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return null

        val rawPhase = obj.optString("phase", "idle")
        val parsedPhase = AutonomyPhase.entries.firstOrNull { it.wire == rawPhase } ?: AutonomyPhase.IDLE
        val watchersArr = obj.optJSONArray("enabled_watchers") ?: JSONArray()
        val watchers = (0 until watchersArr.length()).map { watchersArr.optString(it) }.filter { it.isNotBlank() }.toSet()
        val logArr = obj.optJSONArray("mission_log") ?: JSONArray()
        val logs = (0 until logArr.length()).map { logArr.optString(it) }.filter { it.isNotBlank() }

        val restoredPhase = when (parsedPhase) {
            AutonomyPhase.RUNNING, AutonomyPhase.OBSERVING -> AutonomyPhase.PAUSED_BY_USER
            else -> parsedPhase
        }
        val wasInterrupted = parsedPhase.isActiveLoop
        val reason = if (wasInterrupted) {
            "Autonomous mission interrupted by application restart — ready to resume."
        } else if (obj.has("stop_reason") && !obj.isNull("stop_reason")) {
            obj.optString("stop_reason")
        } else null

        return AutonomousMissionState(
            missionId = obj.optString("mission_id", ""),
            goal = obj.optString("goal", ""),
            phase = restoredPhase,
            policy = AutonomyPolicy.fromWire(obj.optString("policy", "bounded_workspace")),
            budget = AutonomyBudget.fromJson(obj.optJSONObject("budget")),
            currentRound = obj.optInt("current_round", 0),
            operationsExecuted = obj.optInt("operations_executed", 0),
            consecutiveFailures = obj.optInt("consecutive_failures", 0),
            baselineSnapshotId = if (obj.has("baseline_snapshot_id") && !obj.isNull("baseline_snapshot_id")) obj.optString("baseline_snapshot_id") else null,
            lastSnapshotId = if (obj.has("last_snapshot_id") && !obj.isNull("last_snapshot_id")) obj.optString("last_snapshot_id") else null,
            lastDecision = obj.optString("last_decision", ""),
            stopReason = reason,
            interruptedByRestart = wasInterrupted,
            enabledWatchers = watchers,
            watcherEventsHandled = obj.optInt("watcher_events_handled", 0),
            lastHeartbeatMs = if (obj.has("last_heartbeat_ms") && !obj.isNull("last_heartbeat_ms")) obj.optLong("last_heartbeat_ms") else null,
            missionLog = if (wasInterrupted) logs + "Restored after restart (paused for safety)" else logs
        )
    }
}
