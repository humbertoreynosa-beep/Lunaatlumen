package com.example.domain

import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.CapabilityResult
import com.example.capabilities.CapabilityRiskLevel
import com.example.capabilities.CapabilityRuntimeBridge
import com.example.capabilities.DirectorCapabilityHarness
import com.example.capabilities.PlanRevisionAction
import com.example.capabilities.jsonObjectToMap
import com.example.capabilities.mapToJsonObject
import com.example.data.ai.AiCellMutation
import com.example.data.ai.AiChecklistEntry
import com.example.data.ai.AiScreenOperation
import com.example.data.model.LumenSpace
import com.example.data.persistence.AtomicFileStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Consistent authorization policy evaluator across internal operations,
 * capability registry calls, and external/destructive workflows.
 */
object AuthorizationPolicyEvaluator {

    fun classifyCategory(op: AiScreenOperation, capabilityId: String? = null): AuthorizationCategory {
        return when (op) {
            is AiScreenOperation.ShareWithContact,
            is AiScreenOperation.SendEmail,
            is AiScreenOperation.ComposeMailDraft -> AuthorizationCategory.EXTERNAL_ACCESS
            is AiScreenOperation.FileRename,
            is AiScreenOperation.FileCreate -> AuthorizationCategory.SENSITIVE_ACTION
            is AiScreenOperation.CapabilityCall -> classifyCapability(op.capabilityId)
            is AiScreenOperation.DocReplaceHtml,
            is AiScreenOperation.DocAppendHtml,
            is AiScreenOperation.DocInsertChecklist,
            is AiScreenOperation.DocInsertTable,
            is AiScreenOperation.SheetSetCells,
            is AiScreenOperation.SheetClearCells,
            is AiScreenOperation.SlidesAddSlide,
            is AiScreenOperation.SlidesSetTheme,
            is AiScreenOperation.CodeUpdate,
            is AiScreenOperation.FileToggleFavorite,
            is AiScreenOperation.FileOpen,
            is AiScreenOperation.NavigateSpace,
            is AiScreenOperation.MediaCreateImage,
            is AiScreenOperation.MediaCreateVideo,
            is AiScreenOperation.UiControl,
            is AiScreenOperation.ToggleTheme,
            is AiScreenOperation.ToggleFocus,
            is AiScreenOperation.ToggleLite -> AuthorizationCategory.SAFE_LOCAL
            is AiScreenOperation.TerminalRun -> if (isReadOnlyWorkspaceShellCommand(op.command)) {
                AuthorizationCategory.SAFE_LOCAL
            } else {
                AuthorizationCategory.SENSITIVE_ACTION
            }
        }
    }

    fun classifyCapability(capabilityId: String): AuthorizationCategory {
        val def = CapabilityRegistry.get(capabilityId) ?: return AuthorizationCategory.SENSITIVE_ACTION
        val ann = def.annotations
        return when {
            ann.destructiveHint || ann.riskLevel == CapabilityRiskLevel.DESTRUCTIVE ->
                AuthorizationCategory.DESTRUCTIVE
            ann.openWorldHint || (capabilityId.startsWith("mail.") && !ann.readOnlyHint) ->
                AuthorizationCategory.EXTERNAL_ACCESS
            ann.requiresApproval || ann.riskLevel == CapabilityRiskLevel.PERMISSION_REQUIRED ->
                AuthorizationCategory.SENSITIVE_ACTION
            else ->
                AuthorizationCategory.SAFE_LOCAL
        }
    }

    fun requiresExplicitAuthorization(step: CorePlannedStep): Boolean {
        return step.riskLevel == CoreRiskLevel.PERMISSION_REQUIRED ||
            step.authCategory != AuthorizationCategory.SAFE_LOCAL
    }

    fun grantForExecution(
        steps: List<CorePlannedStep>,
        taskId: String = "",
        bridgedPathResolver: ((Int, AiScreenOperation) -> String?)? = null
    ): List<CorePlannedStep> {
        return steps.mapIndexed { index, step ->
            if (!step.selected) {
                step.copy(
                    status = if (step.status == CoreStepStatus.DONE) CoreStepStatus.DONE else CoreStepStatus.SKIPPED,
                    authStatus = if (step.authCategory == AuthorizationCategory.SAFE_LOCAL) {
                        AuthorizationStatus.NOT_REQUIRED
                    } else if (step.authStatus == AuthorizationStatus.GRANTED) {
                        AuthorizationStatus.GRANTED
                    } else {
                        AuthorizationStatus.DENIED
                    }
                )
            } else if (step.status == CoreStepStatus.DONE) {
                step
            } else {
                val targetPair: Pair<String, Map<String, Any?>>? = when {
                    step.operation is AiScreenOperation.CapabilityCall ->
                        step.operation.capabilityId to step.operation.args
                    !step.capabilityId.isNullOrBlank() && step.capabilityArgs.isNotEmpty() ->
                        step.capabilityId to step.capabilityArgs
                    else ->
                        DirectorCapabilityHarness.mappingForOperation(
                            op = step.operation,
                            activeNodePath = bridgedPathResolver?.invoke(index, step.operation)
                        )
                }

                if (targetPair == null) {
                    step.copy(
                        status = CoreStepStatus.APPROVED,
                        authStatus = if (requiresExplicitAuthorization(step)) {
                            AuthorizationStatus.GRANTED
                        } else {
                            AuthorizationStatus.NOT_REQUIRED
                        }
                    )
                } else {
                    when (val resolution = CapabilityRegistry.resolveCanonicalArgs(targetPair.first, targetPair.second)) {
                        is CapabilityRegistry.CanonicalArgsResolution.Invalid -> {
                            step.copy(
                                status = CoreStepStatus.FAILED,
                                authStatus = AuthorizationStatus.DENIED,
                                approvalGrantId = null,
                                lastError = resolution.reason,
                                preconditionIssues = (step.preconditionIssues + resolution.reason).distinct()
                            )
                        }
                        is CapabilityRegistry.CanonicalArgsResolution.Valid -> {
                            val grantResult = com.example.os.UnifiedAuthorizationAuthority.tryMintApprovalGrant(
                                capabilityId = resolution.definition.id,
                                args = resolution.normalizedArgs,
                                categoryWire = step.authCategory.wire,
                                taskId = taskId
                            )
                            grantResult.fold(
                                onSuccess = { boundGrant ->
                                    step.copy(
                                        capabilityId = resolution.definition.id,
                                        capabilityArgs = resolution.normalizedArgs,
                                        status = CoreStepStatus.APPROVED,
                                        authStatus = if (requiresExplicitAuthorization(step)) {
                                            AuthorizationStatus.GRANTED
                                        } else {
                                            AuthorizationStatus.NOT_REQUIRED
                                        },
                                        approvalGrantId = boundGrant.grantId
                                    )
                                },
                                onFailure = { err ->
                                    val msg = err.localizedMessage ?: "Failed to mint canonical approval grant."
                                    step.copy(
                                        status = CoreStepStatus.FAILED,
                                        authStatus = AuthorizationStatus.DENIED,
                                        approvalGrantId = null,
                                        lastError = msg,
                                        preconditionIssues = (step.preconditionIssues + msg).distinct()
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    fun checkExecutionAuthorization(step: CorePlannedStep): String? {
        if (com.example.os.UnifiedAuthorizationAuthority.isEmergencyRevoked()) {
            return "Emergency revocation active across all channels; halting '${step.title}'"
        }
        if (step.authStatus == AuthorizationStatus.DENIED) {
            return step.lastError ?: "Authorization denied before executing '${step.title}'"
        }
        val grantId = step.approvalGrantId
        if (step.operation is AiScreenOperation.CapabilityCall) {
            val resolution = CapabilityRegistry.resolveCanonicalArgs(step.operation.capabilityId, step.operation.args)
            if (resolution is CapabilityRegistry.CanonicalArgsResolution.Invalid) {
                return "Cannot authorize invalid capability '${step.operation.capabilityId}': ${resolution.reason}"
            }
            val valid = resolution as CapabilityRegistry.CanonicalArgsResolution.Valid
            if (!grantId.isNullOrBlank()) {
                val grant = com.example.os.UnifiedAuthorizationAuthority.getGrant(grantId)
                    ?: return "Approval grant '$grantId' missing or revoked before executing '${step.title}'"
                val decision = com.example.os.UnifiedAuthorizationAuthority.verifyApprovalGrant(
                    grant = grant,
                    capabilityId = valid.definition.id,
                    args = valid.normalizedArgs
                )
                if (!decision.allowed) return decision.reason
            } else if (requiresExplicitAuthorization(step) || valid.definition.annotations.requiresApproval) {
                return "Authorization grant required before executing '${valid.definition.id}'"
            }
        } else if (!grantId.isNullOrBlank()) {
            val grant = com.example.os.UnifiedAuthorizationAuthority.getGrant(grantId)
                ?: return "Approval grant '$grantId' missing or revoked before executing '${step.title}'"
            val boundCapId = step.capabilityId
                ?: return "Missing capability binding for grant '$grantId' on '${step.title}'"
            val resolution = CapabilityRegistry.resolveCanonicalArgs(boundCapId, step.capabilityArgs)
            if (resolution is CapabilityRegistry.CanonicalArgsResolution.Invalid) {
                return "Cannot verify bridged capability '$boundCapId': ${resolution.reason}"
            }
            val valid = resolution as CapabilityRegistry.CanonicalArgsResolution.Valid
            val decision = com.example.os.UnifiedAuthorizationAuthority.verifyApprovalGrant(
                grant = grant,
                capabilityId = valid.definition.id,
                args = valid.normalizedArgs
            )
            if (!decision.allowed) return decision.reason
        }
        if (!requiresExplicitAuthorization(step)) return null
        if (step.authStatus == AuthorizationStatus.GRANTED) return null
        return "Authorization required (${step.authCategory.label}) before executing '${step.title}'"
    }
}

sealed interface StepInspectionVerdict {
    data class VerifiedSuccess(val summary: String, val mutated: Boolean) : StepInspectionVerdict
    data class RecoverableFailure(
        val reason: String,
        val errorCode: String? = null,
        val failedPrecondition: String? = null,
        val suggestedRepairActions: List<PlanRevisionAction> = emptyList(),
        val suggestedRepairSummary: String? = null
    ) : StepInspectionVerdict
}

/**
 * Inspects execution results from capabilities or workspace operations, detecting
 * broken outputs, precondition blocks, process failures, and deterministic repair plans.
 */
object DirectorResultInspector {

    fun inspectCapabilityResult(
        step: CorePlannedStep,
        result: CapabilityResult,
        bridge: CapabilityRuntimeBridge?
    ): StepInspectionVerdict {
        if (result.ok) {
            if (step.capabilityId == "proc.spawn") {
                val status = result.data["status"] as? String ?: "exited"
                val exitCode = (result.data["exit_code"] as? Number)?.toInt() ?: 0
                if (status == "timed_out") {
                    val cmd = step.capabilityArgs["command"] as? String ?: ""
                    val prevTimeout = (step.capabilityArgs["timeout_ms"] as? Number)?.toInt() ?: 5000
                    val nextTimeout = (prevTimeout * 2).coerceIn(1000, 30000)
                    val repair = if (prevTimeout < 15000 && cmd.isNotBlank()) {
                        listOf(
                            PlanRevisionAction(
                                action = "add",
                                stepId = "retry_${step.id}",
                                capabilityId = "proc.spawn",
                                title = "Retry sandboxed command with ${nextTimeout}ms timeout",
                                args = step.capabilityArgs + ("timeout_ms" to nextTimeout)
                            )
                        )
                    } else emptyList()
                    return StepInspectionVerdict.RecoverableFailure(
                        reason = "Process timed out after ${prevTimeout}ms",
                        errorCode = "PROCESS_TIMED_OUT",
                        suggestedRepairActions = repair,
                        suggestedRepairSummary = "Increase timeout to ${nextTimeout}ms"
                    )
                }
                if (status == "limit_exceeded") {
                    val stderrJoined = ((result.data["stderr"] as? List<*>) ?: emptyList<Any?>()).joinToString(" ")
                    return StepInspectionVerdict.RecoverableFailure(
                        reason = "Resource limit exceeded: $stderrJoined".trim(),
                        errorCode = "LIMIT_EXCEEDED"
                    )
                }
                if (status == "failed" || exitCode != 0) {
                    val stderrLine = ((result.data["stderr"] as? List<*>) ?: emptyList<Any?>())
                        .firstOrNull()?.toString()
                        ?: "Exited with code $exitCode"
                    return StepInspectionVerdict.RecoverableFailure(
                        reason = "Process failed (code $exitCode): $stderrLine",
                        errorCode = "PROCESS_FAILED"
                    )
                }
            }
            if (step.capabilityId == "code.eval_test") {
                val passed = (result.data["passed"] as? Boolean) ?: true
                if (!passed) {
                    val errCode = (result.data["error_code"] as? String) ?: "TEST_FAILURE"
                    val errMsg = (result.data["error_message"] as? String) ?: result.summary
                    val targetPath = (result.data["target_path"] as? String)
                        ?: (step.capabilityArgs["target_path"] as? String)
                    val repairs = buildList {
                        add(
                            PlanRevisionAction(
                                action = "add",
                                stepId = "isolate_${step.id}",
                                capabilityId = "diag.isolate",
                                title = "Isolate root cause for test failure",
                                args = buildMap {
                                    put("symptom", errMsg)
                                    if (!targetPath.isNullOrBlank()) put("target_path", targetPath)
                                    put("capability_id", "code.eval_test")
                                }
                            )
                        )
                        if (!targetPath.isNullOrBlank()) {
                            add(
                                PlanRevisionAction(
                                    action = "add",
                                    stepId = "analyze_${step.id}",
                                    capabilityId = "code.analyze",
                                    title = "Inspect '$targetPath' static issues",
                                    args = mapOf("path" to targetPath)
                                )
                            )
                        }
                    }
                    return StepInspectionVerdict.RecoverableFailure(
                        reason = errMsg,
                        errorCode = errCode,
                        suggestedRepairActions = repairs,
                        suggestedRepairSummary = "Isolate root cause and analyze failing target"
                    )
                }
            }
            if (step.capabilityId == "diag.repair") {
                val rolledBack = (result.data["actions_rolled_back"] as? Number)?.toInt() ?: 0
                val okRepair = (result.data["ok"] as? Boolean) ?: true
                if (!okRepair && rolledBack > 0) {
                    return StepInspectionVerdict.RecoverableFailure(
                        reason = result.summary,
                        errorCode = "REPAIR_VERIFICATION_FAILED",
                        suggestedRepairSummary = "Repair rolled back cleanly; manual patch or isolation needed"
                    )
                }
            }
            return StepInspectionVerdict.VerifiedSuccess(result.summary, result.mutated)
        }

        // Capability failed or precondition blocked — attempt deterministic repair suggestion + isolation
        val errMsg = result.errorMessage ?: result.summary
        val targetPathHint = (step.capabilityArgs["path"] ?: step.capabilityArgs["target_path"])?.toString()
        val repairs = mutableListOf<PlanRevisionAction>()
        if (result.failedPrecondition == "write_policy_satisfied" && step.capabilityId == "fs.write_file") {
            repairs += PlanRevisionAction(
                action = "add",
                stepId = "repair_${step.id}",
                capabilityId = "fs.write_file",
                title = "Write file allowing creation",
                args = step.capabilityArgs + ("create_if_missing" to true) + ("overwrite" to true)
            )
        } else if (result.failedPrecondition == "file_exists_and_not_folder" &&
            step.capabilityId == "fs.read_file" &&
            bridge != null
        ) {
            val requested = (step.capabilityArgs["path"] as? String)?.trim().orEmpty()
            val candidates = bridge.listNodes(includeTrashed = false).filter { !it.isFolder }
            val fuzzy = candidates.firstOrNull {
                it.name.equals(requested, ignoreCase = true) ||
                    it.name.contains(requested, ignoreCase = true) ||
                    requested.contains(it.name.substringBeforeLast('.'), ignoreCase = true)
            }
            if (fuzzy != null) {
                repairs += PlanRevisionAction(
                    action = "add",
                    stepId = "repair_${step.id}",
                    capabilityId = "fs.read_file",
                    title = "Read matching file '${bridge.nodePath(fuzzy)}'",
                    args = mapOf("path" to bridge.nodePath(fuzzy))
                )
            }
        }

        var isolatedSummary: String? = null
        if (repairs.isEmpty() && bridge != null &&
            step.capabilityId !in setOf("diag.isolate", "diag.repair", "diag.self_check")
        ) {
            val isolation = com.example.os.SelfDiagnosticRepairEngine.isolateProblem(
                bridge = bridge,
                symptom = errMsg,
                targetPath = targetPathHint,
                capabilityId = step.capabilityId
            )
            isolatedSummary = "${isolation.primaryComponent}: ${isolation.rootCause}"
            isolation.recommendedRepairs.take(2).forEachIndexed { idx, rec ->
                val cap = rec["capability"] as? String ?: return@forEachIndexed
                @Suppress("UNCHECKED_CAST")
                val recArgs = (rec["args"] as? Map<String, Any?>).orEmpty()
                val recTitle = (rec["title"] as? String) ?: "Isolated repair ($cap)"
                if (CapabilityRegistry.get(cap) != null) {
                    repairs += PlanRevisionAction(
                        action = "add",
                        stepId = "iso_repair_${step.id}_$idx",
                        capabilityId = cap,
                        title = recTitle,
                        args = recArgs
                    )
                }
            }
        }

        return StepInspectionVerdict.RecoverableFailure(
            reason = errMsg,
            errorCode = result.errorCode,
            failedPrecondition = result.failedPrecondition,
            suggestedRepairActions = repairs,
            suggestedRepairSummary = isolatedSummary ?: if (repairs.isNotEmpty()) "Auto-repaired ${step.capabilityId}" else null
        )
    }

    fun inspectOperationLog(step: CorePlannedStep, log: String?): StepInspectionVerdict {
        return if (!log.isNullOrBlank()) {
            StepInspectionVerdict.VerifiedSuccess(log, mutated = true)
        } else {
            StepInspectionVerdict.RecoverableFailure(
                reason = "Operation '${step.title}' produced no actionable output or target was unavailable.",
                errorCode = "OPERATION_NO_OP"
            )
        }
    }
}

enum class JournalPhase(val wire: String) {
    PLANNING("planning"),
    AWAITING_APPROVAL("awaiting_approval"),
    EXECUTING("executing"),
    RECOVERY_NEEDED("recovery_needed"),
    COMPLETED("completed")
}

data class PersistedDirectorTask(
    val taskId: String,
    val userId: String,
    val intent: String,
    val summary: String,
    val phase: JournalPhase,
    val revisionCount: Int,
    val cycle: Int,
    val activeIndex: Int,
    val failedStepIndex: Int?,
    val baselineSnapshotId: String?,
    val failureReason: String?,
    val approvalReason: String?,
    val steps: List<CorePlannedStep>,
    val executionLog: List<String>,
    val updatedAtMs: Long
)

/**
 * Atomic on-disk task journal so Director plans, approvals, multi-step checkpoints,
 * interrupted tasks, and failed operations survive application restarts and crashes.
 */
class DirectorJournalStore(
    private val journalDir: File?
) {
    private fun fileFor(userId: String): File? {
        val dir = journalDir ?: return null
        if (!dir.exists()) dir.mkdirs()
        val safeUser = userId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(dir, "director_task_$safeUser.json")
    }

    @Synchronized
    fun save(task: PersistedDirectorTask) {
        val target = fileFor(task.userId) ?: return
        val json = serializeTask(task).toString(2)
        AtomicFileStore.writeTextAtomic(target, json)
    }

    @Synchronized
    fun clear(userId: String) {
        fileFor(userId)?.let { AtomicFileStore.deleteAll(it) }
    }

    @Synchronized
    fun loadRestorableState(userId: String): CoreOrchestrationState? {
        val target = fileFor(userId) ?: return null
        val text = AtomicFileStore.readTextOrNull(target) ?: return null
        val parsed = runCatching {
            deserializeTask(JSONObject(text))
        }.getOrNull() ?: return null

        return when (parsed.phase) {
            JournalPhase.AWAITING_APPROVAL -> {
                if (parsed.steps.isEmpty()) null else CoreOrchestrationState.AwaitingApproval(
                    intent = parsed.intent,
                    summary = parsed.summary,
                    steps = parsed.steps,
                    requiresPermission = parsed.steps.any { AuthorizationPolicyEvaluator.requiresExplicitAuthorization(it) },
                    revisionCount = parsed.revisionCount,
                    taskId = parsed.taskId,
                    baselineSnapshotId = parsed.baselineSnapshotId,
                    cycle = parsed.cycle,
                    approvalReason = parsed.approvalReason ?: "Restored pending plan from previous session",
                    executionLog = parsed.executionLog
                )
            }
            JournalPhase.EXECUTING, JournalPhase.PLANNING -> {
                val interruptedIdx = parsed.steps.indexOfFirst {
                    it.status == CoreStepStatus.RUNNING || it.status == CoreStepStatus.FAILED
                }.takeIf { it >= 0 } ?: parsed.steps.indexOfFirst {
                    it.selected && it.status != CoreStepStatus.DONE && it.status != CoreStepStatus.SKIPPED
                }.takeIf { it >= 0 }

                val recoveredSteps = parsed.steps.mapIndexed { idx, step ->
                    if (step.status == CoreStepStatus.RUNNING) {
                        step.copy(
                            status = CoreStepStatus.FAILED,
                            lastError = "Interrupted by application restart"
                        )
                    } else step
                }
                val stepLabel = interruptedIdx?.let { recoveredSteps.getOrNull(it)?.title }
                val restartReason = if (stepLabel != null) {
                    "Application restarted while running '$stepLabel'"
                } else {
                    "Interrupted task restored after application restart"
                }
                CoreOrchestrationState.RecoveryNeeded(
                    taskId = parsed.taskId,
                    intent = parsed.intent,
                    summary = parsed.summary,
                    reason = restartReason,
                    steps = recoveredSteps,
                    failedStepIndex = interruptedIdx,
                    revisionCount = parsed.revisionCount,
                    cycle = parsed.cycle,
                    baselineSnapshotId = parsed.baselineSnapshotId,
                    interruptedByRestart = true,
                    canAutoReplan = true,
                    executionLog = parsed.executionLog + "Restored checkpoint after restart ($restartReason)"
                )
            }
            JournalPhase.RECOVERY_NEEDED -> {
                CoreOrchestrationState.RecoveryNeeded(
                    taskId = parsed.taskId,
                    intent = parsed.intent,
                    summary = parsed.summary,
                    reason = parsed.failureReason ?: "Task paused for recovery",
                    steps = parsed.steps,
                    failedStepIndex = parsed.failedStepIndex,
                    revisionCount = parsed.revisionCount,
                    cycle = parsed.cycle,
                    baselineSnapshotId = parsed.baselineSnapshotId,
                    interruptedByRestart = true,
                    canAutoReplan = true,
                    executionLog = parsed.executionLog
                )
            }
            JournalPhase.COMPLETED -> null
        }
    }

    companion object {
        fun newTaskId(): String = "task_${UUID.randomUUID().toString().take(8)}"

        fun serializeTask(task: PersistedDirectorTask): JSONObject = JSONObject().apply {
            put("task_id", task.taskId)
            put("user_id", task.userId)
            put("intent", task.intent)
            put("summary", task.summary)
            put("phase", task.phase.wire)
            put("revision_count", task.revisionCount)
            put("cycle", task.cycle)
            put("active_index", task.activeIndex)
            if (task.failedStepIndex != null) put("failed_step_index", task.failedStepIndex)
            if (task.baselineSnapshotId != null) put("baseline_snapshot_id", task.baselineSnapshotId)
            if (task.failureReason != null) put("failure_reason", task.failureReason)
            if (task.approvalReason != null) put("approval_reason", task.approvalReason)
            put("execution_log", JSONArray(task.executionLog))
            put("updated_at_ms", task.updatedAtMs)
            put("steps", JSONArray().apply { task.steps.forEach { put(serializeStep(it)) } })
        }

        fun deserializeTask(root: JSONObject): PersistedDirectorTask {
            val phaseWire = root.optString("phase", "completed")
            val phase = JournalPhase.entries.firstOrNull { it.wire == phaseWire } ?: JournalPhase.COMPLETED
            val stepsArr = root.optJSONArray("steps") ?: JSONArray()
            val steps = (0 until stepsArr.length()).mapNotNull { idx ->
                stepsArr.optJSONObject(idx)?.let { deserializeStep(it) }
            }
            val logsArr = root.optJSONArray("execution_log") ?: JSONArray()
            val logs = (0 until logsArr.length()).mapNotNull { idx ->
                logsArr.optString(idx, "").takeIf { it.isNotEmpty() }
            }
            return PersistedDirectorTask(
                taskId = root.optString("task_id", newTaskId()),
                userId = root.optString("user_id", ""),
                intent = root.optString("intent", ""),
                summary = root.optString("summary", ""),
                phase = phase,
                revisionCount = root.optInt("revision_count", 0),
                cycle = root.optInt("cycle", 1),
                activeIndex = root.optInt("active_index", 0),
                failedStepIndex = if (root.has("failed_step_index") && !root.isNull("failed_step_index")) {
                    root.optInt("failed_step_index")
                } else null,
                baselineSnapshotId = root.optString("baseline_snapshot_id", "").ifBlank { null },
                failureReason = root.optString("failure_reason", "").ifBlank { null },
                approvalReason = root.optString("approval_reason", "").ifBlank { null },
                steps = steps,
                executionLog = logs,
                updatedAtMs = root.optLong("updated_at_ms", System.currentTimeMillis())
            )
        }

        private fun serializeStep(step: CorePlannedStep): JSONObject = JSONObject().apply {
            put("id", step.id)
            put("title", step.title)
            put("detail", step.detail)
            put("tool_label", step.toolLabel)
            step.spaceHint?.let { put("space_hint", it.key) }
            put("risk_level", step.riskLevel.name)
            put("auth_category", step.authCategory.wire)
            put("auth_status", step.authStatus.wire)
            step.permissionReason?.let { put("permission_reason", it) }
            put("selected", step.selected)
            put("status", step.status.name)
            step.capabilityId?.let { put("capability_id", it) }
            put("capability_args", mapToJsonObject(step.capabilityArgs))
            put("read_only_hint", step.readOnlyHint)
            put("destructive_hint", step.destructiveHint)
            put("attempt_count", step.attemptCount)
            step.lastError?.let { put("last_error", it) }
            step.lastResultSummary?.let { put("last_result_summary", it) }
            put("operation", serializeOperation(step.operation))
        }

        private fun deserializeStep(obj: JSONObject): CorePlannedStep? {
            val opJson = obj.optJSONObject("operation") ?: return null
            val op = deserializeOperation(opJson) ?: return null
            val riskName = obj.optString("risk_level", CoreRiskLevel.SAFE_LOCAL.name)
            val risk = CoreRiskLevel.entries.firstOrNull { it.name == riskName } ?: CoreRiskLevel.SAFE_LOCAL
            val authCatWire = obj.optString("auth_category", AuthorizationCategory.SAFE_LOCAL.wire)
            val authCat = AuthorizationCategory.entries.firstOrNull { it.wire == authCatWire }
                ?: AuthorizationCategory.SAFE_LOCAL
            val authStatusWire = obj.optString("auth_status", AuthorizationStatus.NOT_REQUIRED.wire)
            val authStatus = AuthorizationStatus.entries.firstOrNull { it.wire == authStatusWire }
                ?: AuthorizationStatus.NOT_REQUIRED
            val statusName = obj.optString("status", CoreStepStatus.PENDING.name)
            val status = CoreStepStatus.entries.firstOrNull { it.name == statusName } ?: CoreStepStatus.PENDING
            val spaceKey = obj.optString("space_hint", "").ifBlank { null }
            val spaceHint = spaceKey?.let { k -> LumenSpace.entries.firstOrNull { it.key == k } }

            return CorePlannedStep(
                id = obj.optString("id", "step_${UUID.randomUUID().toString().take(6)}"),
                operation = op,
                title = obj.optString("title", "Step"),
                detail = obj.optString("detail", ""),
                toolLabel = obj.optString("tool_label", "Workspace"),
                spaceHint = spaceHint,
                riskLevel = risk,
                permissionReason = obj.optString("permission_reason", "").ifBlank { null },
                selected = obj.optBoolean("selected", true),
                status = status,
                capabilityId = obj.optString("capability_id", "").ifBlank { null },
                capabilityArgs = jsonObjectToMap(obj.optJSONObject("capability_args")),
                readOnlyHint = obj.optBoolean("read_only_hint", false),
                destructiveHint = obj.optBoolean("destructive_hint", false),
                authCategory = authCat,
                authStatus = authStatus,
                attemptCount = obj.optInt("attempt_count", 0),
                lastError = obj.optString("last_error", "").ifBlank { null },
                lastResultSummary = obj.optString("last_result_summary", "").ifBlank { null }
            )
        }

        private fun serializeOperation(op: AiScreenOperation): JSONObject = JSONObject().apply {
            when (op) {
                is AiScreenOperation.DocReplaceHtml -> {
                    put("type", "DocReplaceHtml")
                    put("html", op.html)
                }
                is AiScreenOperation.DocAppendHtml -> {
                    put("type", "DocAppendHtml")
                    put("html", op.html)
                }
                is AiScreenOperation.DocInsertChecklist -> {
                    put("type", "DocInsertChecklist")
                    put("items", JSONArray().apply {
                        op.items.forEach { put(JSONObject().put("text", it.text).put("checked", it.checked)) }
                    })
                }
                is AiScreenOperation.DocInsertTable -> {
                    put("type", "DocInsertTable")
                    put("rows", JSONArray().apply { op.rows.forEach { put(JSONArray(it)) } })
                }
                is AiScreenOperation.SheetSetCells -> {
                    put("type", "SheetSetCells")
                    put("cells", JSONArray().apply {
                        op.cells.forEach {
                            put(JSONObject().put("ref", it.ref).put("value", it.value).apply {
                                if (it.bold != null) put("bold", it.bold)
                            })
                        }
                    })
                }
                is AiScreenOperation.SheetClearCells -> {
                    put("type", "SheetClearCells")
                    put("refs", JSONArray(op.refs))
                }
                is AiScreenOperation.SlidesAddSlide -> {
                    put("type", "SlidesAddSlide")
                    put("title", op.title)
                    put("bullets", JSONArray(op.bullets))
                }
                is AiScreenOperation.SlidesSetTheme -> {
                    put("type", "SlidesSetTheme")
                    put("theme", op.theme)
                }
                is AiScreenOperation.CodeUpdate -> {
                    put("type", "CodeUpdate")
                    put("text", op.text)
                    op.lang?.let { put("lang", it) }
                }
                is AiScreenOperation.FileRename -> {
                    put("type", "FileRename")
                    put("newName", op.newName)
                }
                is AiScreenOperation.FileToggleFavorite -> {
                    put("type", "FileToggleFavorite")
                    op.favorite?.let { put("favorite", it) }
                }
                is AiScreenOperation.FileCreate -> {
                    put("type", "FileCreate")
                    put("fileType", op.fileType)
                    put("name", op.name)
                }
                is AiScreenOperation.FileOpen -> {
                    put("type", "FileOpen")
                    put("nameOrId", op.nameOrId)
                }
                is AiScreenOperation.NavigateSpace -> {
                    put("type", "NavigateSpace")
                    put("space", op.space)
                }
                is AiScreenOperation.ToggleTheme -> {
                    put("type", "ToggleTheme")
                    op.dark?.let { put("dark", it) }
                }
                is AiScreenOperation.ToggleFocus -> {
                    put("type", "ToggleFocus")
                    op.enabled?.let { put("enabled", it) }
                }
                is AiScreenOperation.ToggleLite -> {
                    put("type", "ToggleLite")
                    op.enabled?.let { put("enabled", it) }
                }
                is AiScreenOperation.ShareWithContact -> {
                    put("type", "ShareWithContact")
                    put("contactQuery", op.contactQuery)
                    put("note", op.note)
                }
                is AiScreenOperation.SendEmail -> {
                    put("type", "SendEmail")
                    put("to", op.to)
                    put("subject", op.subject)
                    put("body", op.body)
                }
                is AiScreenOperation.ComposeMailDraft -> {
                    put("type", "ComposeMailDraft")
                    put("to", op.to)
                    put("subject", op.subject)
                    put("body", op.body)
                }
                is AiScreenOperation.MediaCreateImage -> {
                    put("type", "MediaCreateImage")
                    put("name", op.name)
                    put("title", op.title)
                    put("prompt", op.prompt)
                    put("style", op.style)
                    put("openMediaTab", op.openMediaTab)
                }
                is AiScreenOperation.MediaCreateVideo -> {
                    put("type", "MediaCreateVideo")
                    put("name", op.name)
                    put("title", op.title)
                    put("prompt", op.prompt)
                    put("durationSeconds", op.durationSeconds)
                    put("openMediaTab", op.openMediaTab)
                }
                is AiScreenOperation.UiControl -> {
                    put("type", "UiControl")
                    put("action", op.action)
                    op.space?.let { put("space", it) }
                    op.ringMode?.let { put("ringMode", it) }
                    op.enabled?.let { put("enabled", it) }
                    op.message?.let { put("message", it) }
                }
                is AiScreenOperation.CapabilityCall -> {
                    put("type", "CapabilityCall")
                    put("capabilityId", op.capabilityId)
                    put("args", mapToJsonObject(op.args))
                }
                is AiScreenOperation.TerminalRun -> {
                    put("type", "TerminalRun")
                    put("command", op.command)
                    put("openCodeTab", op.openCodeTab)
                }
            }
        }

        private fun deserializeOperation(obj: JSONObject): AiScreenOperation? = when (obj.optString("type")) {
            "DocReplaceHtml" -> AiScreenOperation.DocReplaceHtml(obj.optString("html", ""))
            "DocAppendHtml" -> AiScreenOperation.DocAppendHtml(obj.optString("html", ""))
            "DocInsertChecklist" -> {
                val arr = obj.optJSONArray("items") ?: JSONArray()
                AiScreenOperation.DocInsertChecklist(
                    (0 until arr.length()).mapNotNull { i ->
                        arr.optJSONObject(i)?.let {
                            AiChecklistEntry(it.optString("text", ""), it.optBoolean("checked", false))
                        }
                    }
                )
            }
            "DocInsertTable" -> {
                val arr = obj.optJSONArray("rows") ?: JSONArray()
                AiScreenOperation.DocInsertTable(
                    (0 until arr.length()).mapNotNull { r ->
                        arr.optJSONArray(r)?.let { row ->
                            (0 until row.length()).map { c -> row.optString(c, "") }
                        }
                    }
                )
            }
            "SheetSetCells" -> {
                val arr = obj.optJSONArray("cells") ?: JSONArray()
                AiScreenOperation.SheetSetCells(
                    (0 until arr.length()).mapNotNull { i ->
                        arr.optJSONObject(i)?.let {
                            AiCellMutation(
                                ref = it.optString("ref", ""),
                                value = it.optString("value", ""),
                                bold = if (it.has("bold") && !it.isNull("bold")) it.optBoolean("bold") else null
                            )
                        }
                    }
                )
            }
            "SheetClearCells" -> {
                val arr = obj.optJSONArray("refs") ?: JSONArray()
                AiScreenOperation.SheetClearCells((0 until arr.length()).map { arr.optString(it, "") })
            }
            "SlidesAddSlide" -> {
                val arr = obj.optJSONArray("bullets") ?: JSONArray()
                AiScreenOperation.SlidesAddSlide(
                    obj.optString("title", "Slide"),
                    (0 until arr.length()).map { arr.optString(it, "") }
                )
            }
            "SlidesSetTheme" -> AiScreenOperation.SlidesSetTheme(obj.optString("theme", "aurora"))
            "CodeUpdate" -> AiScreenOperation.CodeUpdate(
                obj.optString("text", ""),
                obj.optString("lang", "").ifBlank { null }
            )
            "FileRename" -> AiScreenOperation.FileRename(obj.optString("newName", ""))
            "FileToggleFavorite" -> AiScreenOperation.FileToggleFavorite(
                if (obj.has("favorite") && !obj.isNull("favorite")) obj.optBoolean("favorite") else null
            )
            "FileCreate" -> AiScreenOperation.FileCreate(obj.optString("fileType", "doc"), obj.optString("name", ""))
            "FileOpen" -> AiScreenOperation.FileOpen(obj.optString("nameOrId", ""))
            "NavigateSpace" -> AiScreenOperation.NavigateSpace(obj.optString("space", "home"))
            "ToggleTheme" -> AiScreenOperation.ToggleTheme(
                if (obj.has("dark") && !obj.isNull("dark")) obj.optBoolean("dark") else null
            )
            "ToggleFocus" -> AiScreenOperation.ToggleFocus(
                if (obj.has("enabled") && !obj.isNull("enabled")) obj.optBoolean("enabled") else null
            )
            "ToggleLite" -> AiScreenOperation.ToggleLite(
                if (obj.has("enabled") && !obj.isNull("enabled")) obj.optBoolean("enabled") else null
            )
            "ShareWithContact" -> AiScreenOperation.ShareWithContact(
                obj.optString("contactQuery", ""),
                obj.optString("note", "")
            )
            "SendEmail" -> AiScreenOperation.SendEmail(
                obj.optString("to", ""),
                obj.optString("subject", ""),
                obj.optString("body", "")
            )
            "ComposeMailDraft" -> AiScreenOperation.ComposeMailDraft(
                obj.optString("to", ""),
                obj.optString("subject", ""),
                obj.optString("body", "")
            )
            "MediaCreateImage" -> AiScreenOperation.MediaCreateImage(
                name = obj.optString("name", "Luna Artwork.png"),
                title = obj.optString("title", "Luna Artwork"),
                prompt = obj.optString("prompt", ""),
                style = obj.optString("style", "aurora"),
                openMediaTab = obj.optBoolean("openMediaTab", true)
            )
            "MediaCreateVideo" -> AiScreenOperation.MediaCreateVideo(
                name = obj.optString("name", "Luna Video.mp4"),
                title = obj.optString("title", "Luna Video"),
                prompt = obj.optString("prompt", ""),
                durationSeconds = obj.optInt("durationSeconds", 6),
                openMediaTab = obj.optBoolean("openMediaTab", true)
            )
            "UiControl" -> AiScreenOperation.UiControl(
                action = obj.optString("action", "navigate_space"),
                space = obj.optString("space", "").ifBlank { null },
                ringMode = obj.optString("ringMode", "").ifBlank { null },
                enabled = if (obj.has("enabled") && !obj.isNull("enabled")) obj.optBoolean("enabled") else null,
                message = obj.optString("message", "").ifBlank { null }
            )
            "CapabilityCall" -> AiScreenOperation.CapabilityCall(
                obj.optString("capabilityId", ""),
                jsonObjectToMap(obj.optJSONObject("args"))
            )
            "TerminalRun" -> AiScreenOperation.TerminalRun(
                command = obj.optString("command", ""),
                openCodeTab = obj.optBoolean("openCodeTab", true)
            )
            else -> null
        }
    }
}
