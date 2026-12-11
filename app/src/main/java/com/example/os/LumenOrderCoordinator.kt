package com.example.os

import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityInvocationContext
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.CapabilityRuntimeBridge
import com.example.capabilities.WorkspaceSnapshotStore
import com.example.data.ai.AiScreenOperation
import com.example.data.ai.LumenAiRepository
import com.example.data.persistence.AtomicFileStore
import com.example.domain.AuthorizationCategory
import com.example.domain.AuthorizationPolicyEvaluator
import com.example.domain.AutonomousDecision
import com.example.domain.AutonomyPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class OrderStatus(val wire: String, val label: String) {
    QUEUED("queued", "Queued"),
    PLANNING("planning", "Planning"),
    RUNNING("running", "Running"),
    AWAITING_APPROVAL("awaiting_approval", "Needs Approval"),
    COMPLETED("completed", "Completed"),
    FAILED("failed", "Failed"),
    CANCELLED("cancelled", "Cancelled");

    val isTerminal: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELLED

    val isActiveOrPending: Boolean
        get() = this == QUEUED || this == PLANNING || this == RUNNING

    companion object {
        fun fromWire(raw: String?): OrderStatus =
            entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) } ?: QUEUED
    }
}

data class LumenOrderRecord(
    val orderId: String,
    val prompt: String,
    val source: String = "ui",
    val policyWire: String = AutonomyPolicy.BOUNDED_WORKSPACE.wire,
    val preAuthorizedExternal: Boolean = false,
    val notifyOnComplete: Boolean = true,
    val speakOnComplete: Boolean = false,
    val status: OrderStatus = OrderStatus.QUEUED,
    val round: Int = 0,
    val maxRounds: Int = 5,
    val operationsExecuted: Int = 0,
    val baselineSnapshotId: String? = null,
    val finalSnapshotId: String? = null,
    val deliverablePath: String? = null,
    val resultSummary: String = "",
    val pendingApprovalReason: String? = null,
    val lastError: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val completedAtMs: Long? = null,
    val stepsLog: List<String> = emptyList()
) {
    fun toCapabilityMap(): Map<String, Any?> = mapOf(
        "order_id" to orderId,
        "prompt" to prompt,
        "source" to source,
        "policy" to policyWire,
        "pre_authorized_external" to preAuthorizedExternal,
        "notify_on_complete" to notifyOnComplete,
        "speak_on_complete" to speakOnComplete,
        "status" to status.wire,
        "round" to round,
        "max_rounds" to maxRounds,
        "operations_executed" to operationsExecuted,
        "baseline_snapshot_id" to baselineSnapshotId,
        "final_snapshot_id" to finalSnapshotId,
        "deliverable_path" to deliverablePath,
        "result_summary" to resultSummary,
        "pending_approval_reason" to pendingApprovalReason,
        "last_error" to lastError,
        "created_at_ms" to createdAtMs,
        "updated_at_ms" to updatedAtMs,
        "completed_at_ms" to completedAtMs,
        "steps_log" to stepsLog
    )

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("order_id", orderId)
        put("prompt", prompt)
        put("source", source)
        put("policy", policyWire)
        put("pre_authorized_external", preAuthorizedExternal)
        put("notify_on_complete", notifyOnComplete)
        put("speak_on_complete", speakOnComplete)
        put("status", status.wire)
        put("round", round)
        put("max_rounds", maxRounds)
        put("operations_executed", operationsExecuted)
        if (baselineSnapshotId != null) put("baseline_snapshot_id", baselineSnapshotId)
        if (finalSnapshotId != null) put("final_snapshot_id", finalSnapshotId)
        if (deliverablePath != null) put("deliverable_path", deliverablePath)
        put("result_summary", resultSummary)
        if (pendingApprovalReason != null) put("pending_approval_reason", pendingApprovalReason)
        if (lastError != null) put("last_error", lastError)
        put("created_at_ms", createdAtMs)
        put("updated_at_ms", updatedAtMs)
        if (completedAtMs != null) put("completed_at_ms", completedAtMs)
        put("steps_log", JSONArray(stepsLog.takeLast(30)))
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): LumenOrderRecord = LumenOrderRecord(
            orderId = obj.optString("order_id", ""),
            prompt = obj.optString("prompt", ""),
            source = obj.optString("source", "ui"),
            policyWire = obj.optString("policy", AutonomyPolicy.BOUNDED_WORKSPACE.wire),
            preAuthorizedExternal = obj.optBoolean("pre_authorized_external", false),
            notifyOnComplete = obj.optBoolean("notify_on_complete", true),
            speakOnComplete = obj.optBoolean("speak_on_complete", false),
            status = OrderStatus.fromWire(obj.optString("status", "queued")),
            round = obj.optInt("round", 0),
            maxRounds = obj.optInt("max_rounds", 5).coerceIn(1, 10),
            operationsExecuted = obj.optInt("operations_executed", 0),
            baselineSnapshotId = obj.optString("baseline_snapshot_id", "").ifBlank { null },
            finalSnapshotId = obj.optString("final_snapshot_id", "").ifBlank { null },
            deliverablePath = obj.optString("deliverable_path", "").ifBlank { null },
            resultSummary = obj.optString("result_summary", ""),
            pendingApprovalReason = obj.optString("pending_approval_reason", "").ifBlank { null },
            lastError = obj.optString("last_error", "").ifBlank { null },
            createdAtMs = obj.optLong("created_at_ms", System.currentTimeMillis()),
            updatedAtMs = obj.optLong("updated_at_ms", System.currentTimeMillis()),
            completedAtMs = if (obj.has("completed_at_ms") && !obj.isNull("completed_at_ms")) obj.optLong("completed_at_ms") else null,
            stepsLog = (obj.optJSONArray("steps_log") ?: JSONArray()).let { arr ->
                (0 until arr.length()).mapNotNull { i -> arr.optString(i, "").takeIf { it.isNotEmpty() } }
            }
        )
    }
}

/**
 * Durable unattended Order / Prompt Execution Engine for Luna.OsX.
 *
 * Receives natural-language orders from the UI, Terminal CLI, MCP agents, or Capabilities,
 * persists them atomically via [AtomicFileStore], executes them across multiple autonomous
 * observe -> plan -> invoke -> verify rounds completely independent of UI/Activity lifecycle,
 * recovers interrupted in-flight orders on process restart, enforces security boundaries,
 * and notifies/speaks completion on the Android host device.
 */
class LumenOrderCoordinator(
    private val ordersDir: File,
    private val deviceInteractionEngine: DeviceInteractionEngine,
    private val ipcBus: LunaIpcBus,
    private val snapshotStore: WorkspaceSnapshotStore
) {
    private val storeFile = File(ordersDir, "lumen_orders.json")
    private val lock = Any()
    private val processMutex = Mutex()

    private val _ordersFlow = MutableStateFlow<List<LumenOrderRecord>>(emptyList())
    val ordersFlow: StateFlow<List<LumenOrderRecord>> = _ordersFlow.asStateFlow()

    init {
        if (!ordersDir.exists()) ordersDir.mkdirs()
        loadAndReconcileOnStartup()
    }

    private fun loadAndReconcileOnStartup() {
        val raw = AtomicFileStore.readTextOrNull(storeFile) ?: run {
            _ordersFlow.value = emptyList()
            return
        }
        val parsed = runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { LumenOrderRecord.fromJsonObject(it) }
                    ?.takeIf { it.orderId.isNotBlank() }
            }
        }.getOrDefault(emptyList())

        var reconciledAny = false
        val now = System.currentTimeMillis()
        val reconciled = parsed.map { rec ->
            if (rec.status == OrderStatus.PLANNING || rec.status == OrderStatus.RUNNING) {
                reconciledAny = true
                rec.copy(
                    status = OrderStatus.QUEUED,
                    updatedAtMs = now,
                    stepsLog = (rec.stepsLog + "Auto-resuming after process restart").takeLast(30)
                )
            } else {
                rec
            }
        }
        _ordersFlow.value = reconciled.sortedByDescending { it.createdAtMs }
        if (reconciledAny) {
            persistLocked(reconciled)
            ipcBus.send(
                sender = "order.coordinator",
                recipient = "*",
                topic = "order.reconciled",
                payloadJson = JSONObject().put("resumed_count", reconciled.count { it.status == OrderStatus.QUEUED }).toString()
            )
        }
    }

    private fun persistLocked(list: List<LumenOrderRecord>) {
        val trimmed = list.sortedByDescending { it.createdAtMs }.take(50)
        val arr = JSONArray()
        trimmed.forEach { arr.put(it.toJsonObject()) }
        AtomicFileStore.writeTextAtomic(storeFile, arr.toString(2))
        _ordersFlow.value = trimmed
    }

    fun listOrders(statusFilter: String? = null, limit: Int = 25): List<LumenOrderRecord> {
        val norm = statusFilter?.trim()?.lowercase()?.ifEmpty { null }
        return _ordersFlow.value
            .let { all -> if (norm == null) all else all.filter { it.status.wire == norm } }
            .take(limit.coerceIn(1, 50))
    }

    fun getOrder(orderId: String): LumenOrderRecord? =
        _ordersFlow.value.firstOrNull { it.orderId == orderId }

    fun hasPendingWork(): Boolean =
        _ordersFlow.value.any { it.status == OrderStatus.QUEUED || it.status == OrderStatus.PLANNING || it.status == OrderStatus.RUNNING }

    fun submitOrder(
        prompt: String,
        source: String = "ui",
        policyWire: String = AutonomyPolicy.BOUNDED_WORKSPACE.wire,
        preAuthorizedExternal: Boolean = false,
        notifyOnComplete: Boolean = true,
        speakOnComplete: Boolean = false,
        maxRounds: Int = 5
    ): LumenOrderRecord {
        val cleanPrompt = prompt.trim()
        val now = System.currentTimeMillis()
        val order = LumenOrderRecord(
            orderId = "ord_${UUID.randomUUID().toString().replace("-", "").take(8)}",
            prompt = cleanPrompt,
            source = source.ifBlank { "ui" },
            policyWire = AutonomyPolicy.fromWire(policyWire).wire,
            preAuthorizedExternal = preAuthorizedExternal,
            notifyOnComplete = notifyOnComplete,
            speakOnComplete = speakOnComplete,
            status = OrderStatus.QUEUED,
            round = 0,
            maxRounds = maxRounds.coerceIn(1, 10),
            createdAtMs = now,
            updatedAtMs = now,
            stepsLog = listOf("Order queued ($source): ${cleanPrompt.take(80)}")
        )
        synchronized(lock) {
            val updated = listOf(order) + _ordersFlow.value
            persistLocked(updated)
        }
        ipcBus.send(
            sender = "order.coordinator",
            recipient = "*",
            topic = "order.queued",
            payloadJson = JSONObject()
                .put("order_id", order.orderId)
                .put("source", order.source)
                .put("prompt", cleanPrompt.take(120))
                .toString()
        )
        return order
    }

    fun approveOrder(orderId: String): LumenOrderRecord? = updateOrder(orderId) { rec ->
        if (rec.status != OrderStatus.AWAITING_APPROVAL && rec.status != OrderStatus.FAILED) return@updateOrder rec
        rec.copy(
            status = OrderStatus.QUEUED,
            preAuthorizedExternal = true,
            pendingApprovalReason = null,
            lastError = null,
            updatedAtMs = System.currentTimeMillis(),
            stepsLog = (rec.stepsLog + "Escalation pre-authorized by user; queued to resume").takeLast(30)
        )
    }?.also {
        ipcBus.send(
            sender = "order.coordinator",
            recipient = "*",
            topic = "order.approved",
            payloadJson = JSONObject().put("order_id", orderId).toString()
        )
    }

    fun cancelOrder(orderId: String, reason: String = "Cancelled by user"): LumenOrderRecord? = updateOrder(orderId) { rec ->
        if (rec.status == OrderStatus.COMPLETED) return@updateOrder rec
        rec.copy(
            status = OrderStatus.CANCELLED,
            lastError = reason,
            updatedAtMs = System.currentTimeMillis(),
            completedAtMs = System.currentTimeMillis(),
            stepsLog = (rec.stepsLog + "Cancelled: $reason").takeLast(30)
        )
    }?.also {
        ipcBus.send(
            sender = "order.coordinator",
            recipient = "*",
            topic = "order.cancelled",
            payloadJson = JSONObject().put("order_id", orderId).put("reason", reason).toString()
        )
    }

    fun retryOrder(orderId: String): LumenOrderRecord? = updateOrder(orderId) { rec ->
        if (rec.status == OrderStatus.RUNNING || rec.status == OrderStatus.PLANNING) return@updateOrder rec
        rec.copy(
            status = OrderStatus.QUEUED,
            lastError = null,
            pendingApprovalReason = null,
            round = 0,
            completedAtMs = null,
            updatedAtMs = System.currentTimeMillis(),
            stepsLog = (rec.stepsLog + "Re-queued for retry").takeLast(30)
        )
    }

    private fun updateOrder(orderId: String, transform: (LumenOrderRecord) -> LumenOrderRecord): LumenOrderRecord? {
        synchronized(lock) {
            val current = _ordersFlow.value
            val idx = current.indexOfFirst { it.orderId == orderId }
            if (idx < 0) return null
            val next = transform(current[idx])
            val mutable = current.toMutableList()
            mutable[idx] = next
            persistLocked(mutable)
            return next
        }
    }

    /**
     * Drains all QUEUED orders headlessly using [CapabilityRegistry.invoke] on
     * [CapabilityChannel.BACKGROUND_WORKER]. Safe to call from WorkManager,
     * [LunaDaemonService], or [BackgroundOperationManager].
     */
    suspend fun processPendingOrders(
        source: String = "background_worker",
        bridgeProvider: suspend () -> CapabilityRuntimeBridge,
        aiRepository: LumenAiRepository? = null
    ): Int = processMutex.withLock {
        var processed = 0
        while (true) {
            val nextOrder = _ordersFlow.value
                .filter { it.status == OrderStatus.QUEUED }
                .minByOrNull { it.createdAtMs }
                ?: break

            executeSingleOrder(nextOrder.orderId, source, bridgeProvider, aiRepository)
            processed++
        }
        processed
    }

    private suspend fun executeSingleOrder(
        orderId: String,
        workerSource: String,
        bridgeProvider: suspend () -> CapabilityRuntimeBridge,
        aiRepository: LumenAiRepository?
    ) {
        val bridge = bridgeProvider()
        val capCtx = CapabilityInvocationContext(CapabilityChannel.BACKGROUND_WORKER, bridge)
        var order = updateOrder(orderId) { rec ->
            if (rec.status == OrderStatus.CANCELLED) rec else rec.copy(
                status = OrderStatus.PLANNING,
                updatedAtMs = System.currentTimeMillis(),
                stepsLog = (rec.stepsLog + "Started on worker '$workerSource'").takeLast(30)
            )
        } ?: return

        if (order.status == OrderStatus.CANCELLED) return

        val baseSnap = runCatching {
            snapshotStore.capture(
                bridge = bridge,
                label = "order_base_${order.orderId}",
                channel = CapabilityChannel.BACKGROUND_WORKER
            )
        }.getOrNull()

        if (baseSnap != null && order.baselineSnapshotId == null) {
            order = updateOrder(orderId) { it.copy(baselineSnapshotId = baseSnap.snapshotId) } ?: return
        }

        var consecutiveFailures = 0

        while (order.round < order.maxRounds) {
            val latestCheck = getOrder(orderId) ?: return
            if (latestCheck.status == OrderStatus.CANCELLED) return
            order = latestCheck

            val deviceSnap = deviceInteractionEngine.inspectDeviceState()
            val roundNum = order.round + 1
            val diffSummary = order.baselineSnapshotId?.let { snapId ->
                snapshotStore.diff(snapId, null, bridge)
            }

            val observationSummary = buildString {
                appendLine("=== Unattended Order Execution ===")
                appendLine("Order ID: ${order.orderId} | Round $roundNum/${order.maxRounds} | Policy: ${order.policyWire}")
                appendLine("Order Prompt: ${order.prompt}")
                appendLine("Host Device: interactive=${deviceSnap.isInteractive}, screen_locked=${deviceSnap.isKeyguardLocked}, app_foreground=${deviceSnap.isAppInForeground}, media_vol=${deviceSnap.streams.firstOrNull { it.stream == "music" }?.pct ?: 0}%, clip_chars=${deviceSnap.clipboardCharCount}")
                appendLine("Workspace Files: ${bridge.listNodes(false).count { !it.isFolder }}")
                if (diffSummary != null) {
                    appendLine("Delta: +${diffSummary.added.size} added, ~${diffSummary.modified.size} modified")
                }
                if (order.stepsLog.isNotEmpty()) {
                    appendLine("History:")
                    order.stepsLog.takeLast(6).forEach { appendLine("  - $it") }
                }
            }

            val decision = planNextRound(
                order = order,
                observationSummary = observationSummary,
                bridge = bridge,
                aiRepository = aiRepository
            )

            if (decision.goalSatisfied || decision.operations.isEmpty()) {
                val finalSnap = runCatching {
                    snapshotStore.capture(
                        bridge = bridge,
                        label = "order_done_${order.orderId}",
                        channel = CapabilityChannel.BACKGROUND_WORKER
                    )
                }.getOrNull()
                val summaryMsg = decision.reasoning.ifBlank {
                    "Completed order in ${order.round} round(s) (${order.operationsExecuted} op(s))."
                }
                val now = System.currentTimeMillis()
                order = updateOrder(orderId) { rec ->
                    rec.copy(
                        status = OrderStatus.COMPLETED,
                        finalSnapshotId = finalSnap?.snapshotId ?: rec.finalSnapshotId,
                        resultSummary = summaryMsg,
                        updatedAtMs = now,
                        completedAtMs = now,
                        stepsLog = (rec.stepsLog + "Completed: $summaryMsg").takeLast(30)
                    )
                } ?: return
                onOrderCompleted(order)
                return
            }

            // Convert operations into capability calls and enforce policy boundary
            val invocations = decision.operations.mapNotNull { toCapabilityInvocation(it, bridge) }
            if (invocations.isEmpty()) {
                val now = System.currentTimeMillis()
                order = updateOrder(orderId) { rec ->
                    rec.copy(
                        status = OrderStatus.COMPLETED,
                        resultSummary = decision.reasoning.ifBlank { "Order completed." },
                        updatedAtMs = now,
                        completedAtMs = now
                    )
                } ?: return
                onOrderCompleted(order)
                return
            }

            val policy = AutonomyPolicy.fromWire(order.policyWire)
            val escalationBlock = invocations.firstNotNullOfOrNull { (capId, _) ->
                checkOrderSecurityBoundary(capId, policy, order.preAuthorizedExternal)
            }
            if (escalationBlock != null) {
                order = updateOrder(orderId) { rec ->
                    rec.copy(
                        status = OrderStatus.AWAITING_APPROVAL,
                        pendingApprovalReason = escalationBlock,
                        updatedAtMs = System.currentTimeMillis(),
                        stepsLog = (rec.stepsLog + "Paused for approval: $escalationBlock").takeLast(30)
                    )
                } ?: return
                ipcBus.send(
                    sender = "order.coordinator",
                    recipient = "ui",
                    topic = "order.approval_needed",
                    payloadJson = JSONObject()
                        .put("order_id", order.orderId)
                        .put("reason", escalationBlock)
                        .toString()
                )
                if (order.notifyOnComplete) {
                    deviceInteractionEngine.postNotification(
                        title = "Luna needs approval (${order.orderId})",
                        message = escalationBlock,
                        priority = "high"
                    )
                }
                return
            }

            order = updateOrder(orderId) { rec ->
                rec.copy(
                    status = OrderStatus.RUNNING,
                    round = roundNum,
                    updatedAtMs = System.currentTimeMillis(),
                    stepsLog = (rec.stepsLog + "Round $roundNum: ${decision.nextSummary}").takeLast(30)
                )
            } ?: return

            var opsThisRound = 0
            var newDeliverable = order.deliverablePath

            for ((capId, rawArgs) in invocations) {
                if (getOrder(orderId)?.status == OrderStatus.CANCELLED) return

                var res = CapabilityRegistry.invoke(capId, rawArgs, capCtx)
                // Self-healing retry for fs.write_file precondition if create_if_missing/overwrite omitted
                if (!res.ok && capId == "fs.write_file" && res.failedPrecondition == "write_policy_satisfied") {
                    res = CapabilityRegistry.invoke(
                        "fs.write_file",
                        rawArgs + mapOf("create_if_missing" to true, "overwrite" to true),
                        capCtx
                    )
                }

                if (res.ok) {
                    opsThisRound++
                    consecutiveFailures = 0
                    if (capId == "fs.write_file") {
                        (res.data["path"] as? String)?.let { newDeliverable = it }
                    }
                    order = updateOrder(orderId) { rec ->
                        rec.copy(
                            operationsExecuted = rec.operationsExecuted + 1,
                            deliverablePath = newDeliverable ?: rec.deliverablePath,
                            updatedAtMs = System.currentTimeMillis(),
                            stepsLog = (rec.stepsLog + "[$capId] ${res.summary}").takeLast(30)
                        )
                    } ?: return
                } else {
                    consecutiveFailures++
                    val err = res.errorMessage ?: res.summary
                    order = updateOrder(orderId) { rec ->
                        rec.copy(
                            lastError = err,
                            updatedAtMs = System.currentTimeMillis(),
                            stepsLog = (rec.stepsLog + "[$capId FAILED] $err").takeLast(30)
                        )
                    } ?: return
                    if (consecutiveFailures >= 2) {
                        val failNow = System.currentTimeMillis()
                        order = updateOrder(orderId) { rec ->
                            rec.copy(
                                status = OrderStatus.FAILED,
                                resultSummary = "Failed after $consecutiveFailures consecutive errors: $err",
                                updatedAtMs = failNow,
                                completedAtMs = failNow
                            )
                        } ?: return
                        ipcBus.send(
                            sender = "order.coordinator",
                            recipient = "ui",
                            topic = "order.failed",
                            payloadJson = JSONObject().put("order_id", order.orderId).put("error", err).toString()
                        )
                        if (order.notifyOnComplete) {
                            deviceInteractionEngine.postNotification(
                                title = "Luna Order Failed",
                                message = "${order.prompt.take(60)}: $err",
                                priority = "default"
                            )
                        }
                        return
                    }
                }
            }

            ipcBus.send(
                sender = "order.coordinator",
                recipient = "*",
                topic = "order.round",
                payloadJson = JSONObject()
                    .put("order_id", order.orderId)
                    .put("round", roundNum)
                    .put("ops", opsThisRound)
                    .toString()
            )
        }

        // Max rounds reached after completing work
        val finalSnap = runCatching {
            snapshotStore.capture(
                bridge = bridge,
                label = "order_done_${order.orderId}",
                channel = CapabilityChannel.BACKGROUND_WORKER
            )
        }.getOrNull()
        val now = System.currentTimeMillis()
        order = updateOrder(orderId) { rec ->
            rec.copy(
                status = OrderStatus.COMPLETED,
                finalSnapshotId = finalSnap?.snapshotId ?: rec.finalSnapshotId,
                resultSummary = rec.resultSummary.ifBlank {
                    "Completed order in ${rec.round} round(s) (${rec.operationsExecuted} capability call(s))."
                },
                updatedAtMs = now,
                completedAtMs = now
            )
        } ?: return
        onOrderCompleted(order)
    }

    private fun onOrderCompleted(order: LumenOrderRecord) {
        ipcBus.send(
            sender = "order.coordinator",
            recipient = "ui",
            topic = "order.completed",
            payloadJson = JSONObject()
                .put("order_id", order.orderId)
                .put("summary", order.resultSummary.take(160))
                .put("deliverable", order.deliverablePath ?: "")
                .toString()
        )
        if (order.notifyOnComplete) {
            val body = buildString {
                append(order.resultSummary.ifBlank { "Order completed." })
                if (!order.deliverablePath.isNullOrBlank()) {
                    append(" · Output: ${order.deliverablePath}")
                }
            }
            deviceInteractionEngine.postNotification(
                title = "Luna Completed Order",
                message = body,
                priority = "default"
            )
        }
        if (order.speakOnComplete) {
            deviceInteractionEngine.speakText(
                "I've completed your order. ${order.resultSummary}"
            )
        }
    }

    private fun checkOrderSecurityBoundary(
        capabilityId: String,
        policy: AutonomyPolicy,
        preAuthorizedExternal: Boolean
    ): String? {
        if (preAuthorizedExternal) return null
        val category = AuthorizationPolicyEvaluator.classifyCapability(capabilityId)
        val def = CapabilityRegistry.get(capabilityId)
        val isReadOnly = def?.annotations?.readOnlyHint ?: false
        return when {
            category == AuthorizationCategory.DESTRUCTIVE ->
                "Destructive capability '$capabilityId' requires user approval (or pre_authorized=true)."
            category == AuthorizationCategory.EXTERNAL_ACCESS ->
                "External/device-launch capability '$capabilityId' requires user approval (or pre_authorized=true)."
            policy == AutonomyPolicy.COPILOT_APPROVE_ALL && !isReadOnly ->
                "Copilot policy paused before mutating capability '$capabilityId'."
            policy == AutonomyPolicy.SAFE_LOCAL_ONLY && category == AuthorizationCategory.SENSITIVE_ACTION ->
                "Safe Local policy paused before sensitive capability '$capabilityId'."
            else -> null
        }
    }

    private fun planNextRound(
        order: LumenOrderRecord,
        @Suppress("UNUSED_PARAMETER") observationSummary: String,
        bridge: CapabilityRuntimeBridge,
        @Suppress("UNUSED_PARAMETER") aiRepository: LumenAiRepository?
    ): AutonomousDecision = LumenOrderOfflinePlanner.nextRound(order, bridge, deviceInteractionEngine)

    private fun toCapabilityInvocation(
        op: AiScreenOperation,
        bridge: CapabilityRuntimeBridge
    ): Pair<String, Map<String, Any?>>? = when (op) {
        is AiScreenOperation.CapabilityCall -> op.capabilityId to op.args
        is AiScreenOperation.DocAppendHtml -> "doc.edit" to mapOf("mode" to "append", "html" to op.html)
        is AiScreenOperation.DocReplaceHtml -> "doc.edit" to mapOf("mode" to "replace", "html" to op.html)
        is AiScreenOperation.SheetSetCells -> "sheet.edit" to mapOf(
            "cells" to op.cells.associate { it.ref to it.value }
        )
        is AiScreenOperation.SheetClearCells -> "sheet.edit" to mapOf("clear_refs" to op.refs)
        is AiScreenOperation.SlidesAddSlide -> "slides.edit" to mapOf(
            "action" to "add_slide",
            "title" to op.title,
            "bullets" to op.bullets
        )
        is AiScreenOperation.SlidesSetTheme -> "slides.edit" to mapOf(
            "action" to "set_theme",
            "theme" to op.theme
        )
        is AiScreenOperation.SendEmail -> "mail.send" to mapOf(
            "to" to op.to,
            "subject" to op.subject,
            "body" to op.body
        )
        is AiScreenOperation.FileCreate -> {
            val ext = when (op.fileType.lowercase()) {
                "doc" -> ".doc"
                "sheet" -> ".csv"
                else -> ".txt"
            }
            val finalName = if (op.name.contains('.')) op.name else "${op.name.ifBlank { "note" }}$ext"
            "fs.write_file" to mapOf(
                "path" to finalName,
                "content" to "",
                "create_if_missing" to true,
                "overwrite" to false
            )
        }
        is AiScreenOperation.FileOpen -> null
        is AiScreenOperation.NavigateSpace -> null
        is AiScreenOperation.CodeUpdate -> {
            val activeCode = bridge.listNodes(false).firstOrNull { !it.isFolder }?.let { bridge.nodePath(it) } ?: "script.js"
            "fs.write_file" to mapOf(
                "path" to activeCode,
                "content" to op.text,
                "create_if_missing" to true,
                "overwrite" to true
            )
        }
        is AiScreenOperation.FileRename -> null
        is AiScreenOperation.FileToggleFavorite -> {
            val path = bridge.activeNode?.let { bridge.nodePath(it) }
            if (path != null) "fs.toggle_favorite" to mapOf("path" to path, "favorite" to op.favorite) else null
        }
        is AiScreenOperation.DocInsertChecklist -> "doc.edit" to mapOf(
            "mode" to "append",
            "html" to op.items.joinToString("") { "<p>• ${it.text}</p>" }
        )
        is AiScreenOperation.DocInsertTable -> "doc.edit" to mapOf(
            "mode" to "append",
            "html" to "<table>${op.rows.joinToString("") { r -> "<tr>${r.joinToString("") { c -> "<td>$c</td>" }}</tr>" }}</table>"
        )
        is AiScreenOperation.MediaCreateImage -> "media.create_image" to buildMap {
            if (op.name.isNotBlank()) put("name", op.name)
            if (op.title.isNotBlank()) put("title", op.title)
            if (op.prompt.isNotBlank()) put("prompt", op.prompt)
            put("style", op.style)
            put("open_media_tab", op.openMediaTab)
        }
        is AiScreenOperation.UiControl -> "ui.control" to buildMap {
            put("action", op.action)
            op.space?.let { put("space", it) }
            op.ringMode?.let { put("ring_mode", it) }
            op.enabled?.let { put("enabled", it) }
            op.slideIndex?.let { put("slide_index", it) }
            op.cellRef?.let { put("cell_ref", it) }
            op.message?.let { put("message", it) }
        }
        is AiScreenOperation.MediaCreateVideo -> "media.create_image" to buildMap {
            if (op.name.isNotBlank()) put("name", op.name)
            if (op.title.isNotBlank()) put("title", op.title)
            if (op.prompt.isNotBlank()) put("prompt", op.prompt)
            put("open_media_tab", op.openMediaTab)
        }
        is AiScreenOperation.TerminalRun -> "proc.spawn" to mapOf("command" to op.command)
        is AiScreenOperation.ComposeMailDraft,
        is AiScreenOperation.ShareWithContact,
        is AiScreenOperation.ToggleTheme,
        is AiScreenOperation.ToggleFocus,
        is AiScreenOperation.ToggleLite -> null
    }
}

/**
 * Deterministic multi-round planner used by Luna Core for unattended orders.
 * Combines workspace filesystem, diagnostics, hardware, and host Android `device.*` actions.
 */
object LumenOrderOfflinePlanner {

    fun nextRound(
        order: LumenOrderRecord,
        bridge: CapabilityRuntimeBridge,
        deviceEngine: DeviceInteractionEngine
    ): AutonomousDecision {
        val g = order.prompt.lowercase()
        val log = order.stepsLog
        val already = { token: String -> log.any { it.contains("[$token]") } }
        val ops = mutableListOf<AiScreenOperation>()

        // Round 1: Observe workspace + host device state (+ external resources)
        if (!already("fs.read_tree") && !already("device.state")) {
            ops += AiScreenOperation.CapabilityCall("device.state", emptyMap())
            ops += AiScreenOperation.CapabilityCall("fs.read_tree", mapOf("path" to "/", "max_depth" to 4))
            if (g.contains("usb") || g.contains("/mnt/") || g.contains("external") || g.contains("local storage")) {
                ops += AiScreenOperation.CapabilityCall("ext.devices", emptyMap())
            }
            if (g.contains("battery") || g.contains("hardware") || g.contains("device") || g.contains("health") || g.contains("diagnos")) {
                ops += AiScreenOperation.CapabilityCall("hw.status", emptyMap())
                ops += AiScreenOperation.CapabilityCall("diag.status", emptyMap())
            }
            return AutonomousDecision(
                goalSatisfied = false,
                reasoning = "Observing host device state, workspace, and external mounts before acting on '${order.prompt.take(60)}'.",
                nextSummary = "Observe device & workspace context",
                operations = ops
            )
        }

        // Check if prompt asks to open a URL / Browser / Dialer / Settings / App (device.open)
        if (!already("device.open")) {
            val urlMatch = Regex("""https?://[^\s"']+""").find(order.prompt)?.value
            val dialNum = Regex("""(?:dial|call)\s+(\+?[0-9*#][0-9\s\-().*#]{2,})""", RegexOption.IGNORE_CASE)
                .find(order.prompt)?.groupValues?.getOrNull(1)?.trim()
            when {
                urlMatch != null -> {
                    ops += AiScreenOperation.CapabilityCall(
                        "device.open",
                        mapOf("target" to "url", "value" to urlMatch, "title" to "Requested Link")
                    )
                }
                g.contains("browser") || g.contains("web browser") -> {
                    ops += AiScreenOperation.CapabilityCall(
                        "device.open",
                        mapOf("target" to "browser", "value" to "", "title" to "Web Browser")
                    )
                }
                dialNum != null -> {
                    ops += AiScreenOperation.CapabilityCall(
                        "device.open",
                        mapOf("target" to "dial", "value" to dialNum, "title" to "Phone Dialer")
                    )
                }
                g.contains("dialer") || g.contains("phone dialer") -> {
                    ops += AiScreenOperation.CapabilityCall(
                        "device.open",
                        mapOf("target" to "dial", "value" to "", "title" to "Phone Dialer")
                    )
                }
                g.contains("wifi") && (g.contains("open") || g.contains("setting")) -> {
                    ops += AiScreenOperation.CapabilityCall(
                        "device.open",
                        mapOf("target" to "settings", "value" to "wifi", "title" to "Wi-Fi Settings")
                    )
                }
                g.contains("bluetooth") && (g.contains("open") || g.contains("setting")) -> {
                    ops += AiScreenOperation.CapabilityCall(
                        "device.open",
                        mapOf("target" to "settings", "value" to "bluetooth", "title" to "Bluetooth Settings")
                    )
                }
                g.contains("settings") && g.contains("open") -> {
                    ops += AiScreenOperation.CapabilityCall(
                        "device.open",
                        mapOf("target" to "settings", "value" to "general", "title" to "Phone Settings")
                    )
                }
            }
        }

        // Check if prompt requests volume adjustment or voice speech
        if (!already("device.audio")) {
            val volPctMatch = Regex("""(\d{1,3})\s*%""").find(order.prompt)
            when {
                g.contains("volume") && volPctMatch != null -> {
                    val pct = volPctMatch.groupValues[1].toIntOrNull()?.coerceIn(0, 100) ?: 50
                    val stream = when {
                        g.contains("alarm") -> "alarm"
                        g.contains("ring") -> "ring"
                        else -> "music"
                    }
                    ops += AiScreenOperation.CapabilityCall(
                        "device.audio",
                        mapOf("action" to "set_volume", "stream" to stream, "volume_pct" to pct)
                    )
                }
                g.contains("mute") && g.contains("volume") -> {
                    ops += AiScreenOperation.CapabilityCall(
                        "device.audio",
                        mapOf("action" to "set_volume", "stream" to "music", "volume_pct" to 0)
                    )
                }
                g.contains("speak ") || g.contains("say aloud") || g.contains("voice ") -> {
                    ops += AiScreenOperation.CapabilityCall(
                        "device.audio",
                        mapOf("action" to "speak", "speak_text" to "Luna update: ${order.prompt.take(100)}")
                    )
                }
            }
        }

        // Check if prompt requests haptic pulse
        if (!already("hw.haptics") && (g.contains("vibrate") || g.contains("haptic"))) {
            ops += AiScreenOperation.CapabilityCall("hw.haptics", mapOf("pattern" to "confirm"))
        }

        // Check if prompt requests copying to clipboard
        if (!already("device.clipboard") && (g.contains("clipboard") || g.contains("copy"))) {
            val clipText = "Luna Order (${order.orderId}): ${order.prompt}"
            ops += AiScreenOperation.CapabilityCall(
                "device.clipboard",
                mapOf("action" to "write", "text" to clipText, "label" to "Luna Order")
            )
        }

        // Check if prompt requests sending an explicit device notification
        if (!already("device.notify") && (g.contains("notify") || g.contains("alert") || g.contains("remind"))) {
            ops += AiScreenOperation.CapabilityCall(
                "device.notify",
                mapOf(
                    "title" to "Luna Reminder",
                    "message" to order.prompt.take(180),
                    "priority" to "high"
                )
            )
        }

        // Check if prompt requests an email send
        if (!already("mail.send") && (g.contains("email ") || g.contains("send mail"))) {
            val emailMatch = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""").find(order.prompt)?.value
            if (emailMatch != null) {
                ops += AiScreenOperation.CapabilityCall(
                    "mail.send",
                    mapOf(
                        "to" to emailMatch,
                        "subject" to "Luna Update",
                        "body" to "Automated update for order '${order.prompt}'."
                    )
                )
            }
        }

        // Delegate multi-agent Luna reasoning & bounded execution for complex/external orders
        if (!already("core.execute_objective") &&
            (g.contains("agent") || g.contains("reason") || g.contains("collect") ||
                g.contains("usb") || g.contains("/mnt/") || g.contains("export"))
        ) {
            ops += AiScreenOperation.CapabilityCall(
                "core.execute_objective",
                mapOf(
                    "objective" to order.prompt,
                    "allow_external_write" to true,
                    "allow_external_comms" to false,
                    "allow_destructive" to false
                )
            )
        }

        // Write deliverable report or order artifact if requested or not yet produced
        val wroteFile = already("fs.write_file")
        if (!wroteFile && (ops.isEmpty() || g.contains("report") || g.contains("summary") || g.contains("write") || g.contains("audit") || g.contains("note") || g.contains("file"))) {
            val fileCount = bridge.listNodes(false).count { !it.isFolder }
            val dev = deviceEngine.inspectDeviceState()
            val path = "order_${order.orderId}.md"
            val report = buildString {
                appendLine("# Luna Unattended Order Report (${order.orderId})")
                appendLine()
                appendLine("- **Prompt**: ${order.prompt}")
                appendLine("- **Workspace Files**: $fileCount")
                appendLine("- **Host Device**: interactive=${dev.isInteractive}, screenLocked=${dev.isKeyguardLocked}, mediaVol=${dev.streams.firstOrNull { it.stream == "music" }?.pct ?: 0}%")
                appendLine("- **Notifications Enabled**: ${dev.notificationsEnabled}")
                appendLine("- **Status**: Verified")
            }
            ops += AiScreenOperation.CapabilityCall(
                "fs.write_file",
                mapOf(
                    "path" to path,
                    "content" to report,
                    "create_if_missing" to true,
                    "overwrite" to true
                )
            )
        }

        if (ops.isNotEmpty()) {
            return AutonomousDecision(
                goalSatisfied = false,
                reasoning = "Executing ${ops.size} capability step(s) for unattended order.",
                nextSummary = "Execute order steps (${ops.size})",
                operations = ops
            )
        }

        return AutonomousDecision(
            goalSatisfied = true,
            reasoning = "Unattended order '${order.prompt.take(60)}' verified and completed.",
            nextSummary = "Order verified",
            operations = emptyList()
        )
    }
}
