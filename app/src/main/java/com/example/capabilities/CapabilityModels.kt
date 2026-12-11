package com.example.capabilities

import com.example.data.model.LumenNode
import com.example.data.model.LumenNodeType
import com.example.data.model.LumenSpace
import org.json.JSONArray
import org.json.JSONObject

enum class ParamType(val jsonSchemaType: String) {
    STRING("string"),
    INTEGER("integer"),
    NUMBER("number"),
    BOOLEAN("boolean"),
    ARRAY("array"),
    OBJECT("object")
}

data class ParamSpec(
    val name: String,
    val type: ParamType,
    val description: String,
    val required: Boolean = false,
    val defaultValue: Any? = null,
    val enumValues: List<String> = emptyList(),
    val itemType: ParamType? = null
) {
    fun toJsonSchemaProperty(): JSONObject = JSONObject().apply {
        put("type", type.jsonSchemaType)
        put("description", description)
        if (defaultValue != null) {
            put("default", jsonValue(defaultValue))
        }
        if (enumValues.isNotEmpty()) {
            put("enum", JSONArray(enumValues))
        }
        if (type == ParamType.ARRAY && itemType != null) {
            put("items", JSONObject().put("type", itemType.jsonSchemaType))
        }
    }
}

enum class CapabilityRiskLevel(val wire: String, val label: String) {
    SAFE_LOCAL("safe_local", "Safe Local"),
    PERMISSION_REQUIRED("permission_required", "Needs Permission"),
    DESTRUCTIVE("destructive", "Destructive")
}

data class CapabilityAnnotations(
    val title: String,
    val readOnlyHint: Boolean = false,
    val destructiveHint: Boolean = false,
    val idempotentHint: Boolean = false,
    val openWorldHint: Boolean = false,
    val riskLevel: CapabilityRiskLevel = CapabilityRiskLevel.SAFE_LOCAL,
    val requiresApproval: Boolean = false,
    val permissionReasonTemplate: String? = null,
    val spaceHint: LumenSpace? = null,
    val toolLabel: String = "Workspace"
) {
    fun toMcpAnnotationsJson(): JSONObject = JSONObject().apply {
        put("title", title)
        put("readOnlyHint", readOnlyHint)
        put("destructiveHint", destructiveHint)
        put("idempotentHint", idempotentHint)
        put("openWorldHint", openWorldHint)
        put("riskLevel", riskLevel.wire)
        put("requiresApproval", requiresApproval)
    }
}

data class ReturnFieldSpec(
    val name: String,
    val type: ParamType,
    val description: String,
    val required: Boolean = true,
    val itemType: ParamType? = null
) {
    fun toJsonSchemaProperty(): JSONObject = JSONObject().apply {
        put("type", type.jsonSchemaType)
        put("description", description)
        if (type == ParamType.ARRAY && itemType != null) {
            put("items", JSONObject().put("type", itemType.jsonSchemaType))
        }
    }
}

data class ReturnSchema(
    val description: String,
    val fields: List<ReturnFieldSpec>
) {
    fun toJsonSchema(): JSONObject {
        val props = JSONObject()
        val req = JSONArray()
        fields.forEach { field ->
            props.put(field.name, field.toJsonSchemaProperty())
            if (field.required) req.put(field.name)
        }
        return JSONObject().apply {
            put("type", "object")
            put("description", description)
            put("properties", props)
            if (req.length() > 0) put("required", req)
        }
    }
}

data class PreconditionRule(
    val id: String,
    val description: String,
    val check: (CapabilityInvocationContext, Map<String, Any?>) -> String?
)

sealed interface CapabilityExecutionOutcome {
    data class Success(
        val summary: String,
        val data: Map<String, Any?> = emptyMap(),
        val mutated: Boolean = false,
        val warnings: List<String> = emptyList()
    ) : CapabilityExecutionOutcome

    data class Failure(
        val errorCode: String,
        val message: String,
        val failedPrecondition: String? = null
    ) : CapabilityExecutionOutcome
}

data class CapabilityResult(
    val ok: Boolean,
    val capabilityId: String,
    val summary: String,
    val data: Map<String, Any?> = emptyMap(),
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val failedPrecondition: String? = null,
    val warnings: List<String> = emptyList(),
    val mutated: Boolean = false
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("ok", ok)
        put("capability", capabilityId)
        put("summary", summary)
        put("mutated", mutated)
        if (ok) {
            put("data", mapToJsonObject(data))
        } else {
            put("error", JSONObject().apply {
                put("code", errorCode ?: "CAPABILITY_ERROR")
                put("message", errorMessage ?: summary)
                if (failedPrecondition != null) {
                    put("precondition", failedPrecondition)
                }
            })
        }
        if (warnings.isNotEmpty()) {
            put("warnings", JSONArray(warnings))
        }
    }
}

enum class CapabilityChannel(val wire: String) {
    INTERNAL_HARNESS("internal_harness"),
    CLI("cli"),
    MCP("mcp"),
    INSPECTOR("inspector"),
    APP("app"),
    BACKGROUND_WORKER("background_worker")
}

data class CapabilityInvocationEvent(
    val id: String,
    val timestampMs: Long,
    val capabilityId: String,
    val channel: CapabilityChannel,
    val ok: Boolean,
    val mutated: Boolean,
    val durationMs: Long,
    val summary: String,
    val errorCode: String? = null,
    val argsSummary: String = ""
)

data class SandboxLimitsSummary(
    val timeoutMs: Int,
    val maxStdoutBytes: Int,
    val maxStderrBytes: Int,
    val maxOutputLines: Int,
    val maxWorkspaceBytes: Long,
    val maxWorkspaceFiles: Int,
    val maxConcurrentProcesses: Int
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("timeout_ms", timeoutMs)
        put("max_stdout_bytes", maxStdoutBytes)
        put("max_stderr_bytes", maxStderrBytes)
        put("max_output_lines", maxOutputLines)
        put("max_workspace_bytes", maxWorkspaceBytes)
        put("max_workspace_files", maxWorkspaceFiles)
        put("max_concurrent_processes", maxConcurrentProcesses)
    }
}

data class SpawnedProcessRecord(
    val pid: Int,
    val command: String,
    val cwd: String,
    val exitCode: Int,
    val stdout: List<String>,
    val stderr: List<String>,
    val status: String,
    val durationMs: Long,
    val startedAtMs: Long,
    val osPid: Long? = null,
    val runtime: String = "sandbox_posix",
    val snapshotId: String? = null,
    val postSnapshotId: String? = null,
    val endedAtMs: Long? = null,
    val stdoutBytes: Int = stdout.joinToString("\n").toByteArray(Charsets.UTF_8).size,
    val stderrBytes: Int = stderr.joinToString("\n").toByteArray(Charsets.UTF_8).size,
    val truncatedOutput: Boolean = false,
    val cancelReason: String? = null,
    val changedFiles: List<String> = emptyList(),
    val resourceLimits: SandboxLimitsSummary? = null
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("pid", pid)
        if (osPid != null) put("os_pid", osPid) else put("os_pid", JSONObject.NULL)
        put("runtime", runtime)
        put("command", command)
        put("cwd", cwd)
        put("status", status)
        put("exit_code", exitCode)
        put("duration_ms", durationMs)
        put("started_at_ms", startedAtMs)
        if (endedAtMs != null) put("ended_at_ms", endedAtMs)
        if (snapshotId != null) put("snapshot_id", snapshotId)
        if (postSnapshotId != null) put("post_snapshot_id", postSnapshotId)
        put("stdout_bytes", stdoutBytes)
        put("stderr_bytes", stderrBytes)
        put("truncated_output", truncatedOutput)
        if (cancelReason != null) put("cancel_reason", cancelReason)
        put("changed_files", JSONArray(changedFiles))
        if (resourceLimits != null) put("resource_limits", resourceLimits.toJsonObject())
        put("stdout", JSONArray(stdout))
        put("stderr", JSONArray(stderr))
    }
}

data class PlanStepSnapshot(
    val id: String,
    val capabilityId: String,
    val title: String,
    val detail: String,
    val riskLevel: String,
    val selected: Boolean,
    val status: String,
    val args: Map<String, Any?> = emptyMap(),
    val authCategory: String = "safe_local",
    val authStatus: String = "not_required",
    val attemptCount: Int = 0,
    val lastError: String? = null
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("capability", capabilityId)
        put("title", title)
        put("detail", detail)
        put("risk_level", riskLevel)
        put("auth_category", authCategory)
        put("auth_status", authStatus)
        put("selected", selected)
        put("status", status)
        put("attempt_count", attemptCount)
        if (lastError != null) put("last_error", lastError)
        if (args.isNotEmpty()) put("args", mapToJsonObject(args))
    }
}

data class DirectorPlanSnapshot(
    val intent: String,
    val summary: String,
    val phase: String,
    val revisionCount: Int,
    val steps: List<PlanStepSnapshot>,
    val taskId: String = "",
    val cycle: Int = 1,
    val baselineSnapshotId: String? = null,
    val executionLog: List<String> = emptyList()
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        if (taskId.isNotEmpty()) put("task_id", taskId)
        put("intent", intent)
        put("summary", summary)
        put("phase", phase)
        put("cycle", cycle)
        put("revision_count", revisionCount)
        if (baselineSnapshotId != null) put("baseline_snapshot_id", baselineSnapshotId)
        put("step_count", steps.size)
        put("steps", JSONArray().apply { steps.forEach { put(it.toJsonObject()) } })
        if (executionLog.isNotEmpty()) put("execution_log", JSONArray(executionLog))
    }
}

data class PlanRevisionAction(
    val action: String, // add | remove | toggle | replace_summary | reorder | retry_failed | reset_step
    val stepId: String? = null,
    val capabilityId: String? = null,
    val title: String? = null,
    val detail: String? = null,
    val args: Map<String, Any?> = emptyMap(),
    val selected: Boolean? = null,
    val insertAt: Int? = null
)

interface CapabilityRuntimeBridge {
    val activeSpace: LumenSpace
    val activeNode: LumenNode?
    val isDarkTheme: Boolean
    val focusMode: Boolean
    val liteMode: Boolean
    val desktopModeActive: Boolean
    val gitBranch: String
    val cwdFolderId: String
    val cwdPath: String

    fun listNodes(includeTrashed: Boolean = false): List<LumenNode>
    fun readNodeContent(node: LumenNode): Map<String, Any?>
    fun readNodePlainText(node: LumenNode): String
    fun nodePath(node: LumenNode): String
    fun resolveNode(rawPath: String): LumenNode?
    fun resolveFolderId(rawPath: String?): String?

    suspend fun writeFile(
        rawPath: String,
        contentText: String,
        createIfMissing: Boolean,
        overwrite: Boolean,
        append: Boolean
    ): WriteFileOutcome

    suspend fun trashNode(node: LumenNode): Boolean

    suspend fun spawnCommand(
        command: String,
        cwdPath: String?,
        timeoutMs: Int,
        maxStdoutBytes: Int = 65_536,
        maxStderrBytes: Int = 32_768,
        maxOutputLines: Int = 500,
        background: Boolean = false,
        syncBack: Boolean = false
    ): SpawnedProcessRecord

    fun getProcessStatus(pid: Int): SpawnedProcessRecord?
    suspend fun cancelProcess(pid: Int, force: Boolean = true, reason: String = "Cancelled by caller"): SpawnedProcessRecord?
    fun listProcesses(limit: Int = 20, statusFilter: String? = null): List<SpawnedProcessRecord>

    suspend fun createWorkspaceSnapshot(
        label: String = "manual",
        channel: CapabilityChannel = CapabilityChannel.INTERNAL_HARNESS,
        materialize: Boolean = false
    ): WorkspaceSnapshot

    fun listWorkspaceSnapshots(limit: Int = 20): List<WorkspaceSnapshot>
    fun diffWorkspaceSnapshot(fromSnapshotId: String, toSnapshotId: String? = null): SnapshotDiffResult?
    suspend fun restoreWorkspaceSnapshot(snapshotId: String): SnapshotRestoreOutcome?

    fun currentPlan(): DirectorPlanSnapshot?

    fun createPlan(
        intent: String,
        summary: String,
        actions: List<PlanRevisionAction>
    ): DirectorPlanSnapshot?

    fun revisePlan(
        reason: String,
        newSummary: String?,
        actions: List<PlanRevisionAction>
    ): DirectorPlanSnapshot?

    suspend fun setWorkspaceSetting(setting: String, enabled: Boolean?): String
    suspend fun navigateSpace(spaceKey: String): Boolean
    suspend fun openNode(node: LumenNode)

    /** Asks the configured AI model (Gemini, custom endpoint, or on-device) for a text completion; null when unavailable. */
    suspend fun modelComplete(system: String, user: String): String? = null

    fun autonomousStatus(): Map<String, Any?> = mapOf(
        "phase" to "idle",
        "policy" to "bounded_workspace",
        "current_round" to 0,
        "operations_executed" to 0,
        "enabled_watchers" to emptyList<String>(),
        "mission_log" to emptyList<String>()
    )

    suspend fun startAutonomousMission(
        goal: String,
        policyWire: String = "bounded_workspace",
        maxRounds: Int = 5,
        maxOperations: Int = 18
    ): Map<String, Any?>? = null

    suspend fun controlAutonomousMission(
        action: String,
        watcherId: String? = null,
        reason: String? = null
    ): Map<String, Any?>? = null

    fun osEnvironment(): Map<String, String> = OsEnvironmentStore.DEFAULT_ENV

    fun setOsEnvVar(key: String, value: String?): Map<String, String> = osEnvironment()

    suspend fun createDirectory(rawPath: String): MkdirOutcome? = null

    suspend fun moveOrRenameNode(sourcePath: String, targetPath: String): MoveRenameOutcome? = null

    suspend fun setNodeFavorite(rawPath: String, favorite: Boolean? = null): Pair<LumenNode, Boolean>? = null

    fun grepWorkspace(
        pattern: String,
        targetPath: String? = null,
        ignoreCase: Boolean = false,
        maxResults: Int = 50
    ): List<GrepMatchItem> {
        val opts = if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
        val regex = runCatching { Regex(pattern, opts) }.getOrElse {
            Regex(pattern, opts + RegexOption.LITERAL)
        }
        val all = listNodes(includeTrashed = false)
        val candidates: List<LumenNode> = if (targetPath.isNullOrBlank() || targetPath == "/" || targetPath == "~") {
            all.filter { !it.isFolder }
        } else {
            val target = resolveNode(targetPath) ?: return emptyList()
            if (!target.isFolder) {
                listOf(target)
            } else {
                val subIds = linkedSetOf(target.id)
                var added = true
                while (added) {
                    added = false
                    all.forEach { n ->
                        if (n.parent in subIds && subIds.add(n.id)) added = true
                    }
                }
                all.filter { !it.isFolder && it.parent in subIds }
            }
        }
        val out = mutableListOf<GrepMatchItem>()
        for (file in candidates) {
            val path = nodePath(file)
            readNodePlainText(file).lines().forEachIndexed { idx, line ->
                if (regex.containsMatchIn(line)) {
                    out += GrepMatchItem(path = path, lineNumber = idx + 1, lineText = line)
                    if (out.size >= maxResults) return out
                }
            }
        }
        return out
    }

    suspend fun editDocument(
        targetPath: String? = null,
        mode: String = "append",
        html: String
    ): Pair<LumenNode, String>? = null

    suspend fun editSheetCells(
        targetPath: String? = null,
        updates: Map<String, String> = emptyMap(),
        clearRefs: List<String> = emptyList()
    ): Pair<LumenNode, Map<String, Any>>? = null

    suspend fun editSlidesDeck(
        targetPath: String? = null,
        action: String = "add_slide",
        title: String? = null,
        bullets: List<String> = emptyList(),
        theme: String? = null
    ): Pair<LumenNode, String>? = null

    suspend fun listMailMessages(
        folder: String = "all",
        limit: Int = 20
    ): MailListResult? = null

    suspend fun sendMailMessage(
        to: String,
        subject: String,
        body: String
    ): MailSendOutcome? = null

    suspend fun scheduleBackgroundJob(
        capabilityId: String,
        args: Map<String, Any?> = emptyMap(),
        intervalMinutes: Int = 15,
        label: String = ""
    ): Map<String, Any?>? = null

    fun listBackgroundJobs(): Map<String, Any?> = mapOf(
        "enabled" to false,
        "daemon_running" to false,
        "interval_minutes" to 15,
        "jobs" to emptyList<Map<String, Any?>>(),
        "executions" to emptyList<Map<String, Any?>>()
    )

    suspend fun controlBackgroundOperation(
        action: String,
        jobId: String? = null,
        intervalMinutes: Int? = null,
        daemonEnabled: Boolean? = null,
        capabilityId: String? = null
    ): Map<String, Any?>? = null

    fun systemStatus(): Map<String, Any?> {
        val nodes = listNodes(includeTrashed = false)
        val procs = listProcesses(limit = 50, statusFilter = null)
        val snaps = listWorkspaceSnapshots(limit = 10)
        val bg = listBackgroundJobs()
        val auto = autonomousStatus()
        val env = osEnvironment()
        return mapOf(
            "os" to (env["OS"] ?: "Luna.OsX 3.0"),
            "active_space" to activeSpace.key,
            "active_file" to activeNode?.let { nodePath(it) },
            "cwd" to cwdPath,
            "git_branch" to gitBranch,
            "dark_theme" to isDarkTheme,
            "focus_mode" to focusMode,
            "lite_mode" to liteMode,
            "desktop_mode" to desktopModeActive,
            "files_count" to nodes.count { !it.isFolder },
            "folders_count" to nodes.count { it.isFolder },
            "running_processes" to procs.count { it.status == "running" },
            "total_processes" to procs.size,
            "snapshots_count" to snaps.size,
            "latest_snapshot_id" to snaps.firstOrNull()?.snapshotId,
            "autonomous_phase" to auto["phase"],
            "background" to bg,
            "env" to env
        )
    }

    fun listSystemServices(): Map<String, Any?> = mapOf(
        "total" to 0,
        "running" to 0,
        "degraded" to 0,
        "failed" to 0,
        "stopped" to 0,
        "services" to emptyList<Map<String, Any?>>()
    )

    suspend fun controlSystemService(serviceId: String, action: String): Map<String, Any?>? = null

    fun sendIpcMessage(
        sender: String,
        recipient: String,
        topic: String,
        payloadJson: String = "{}",
        correlationId: String? = null
    ): Map<String, Any?>? = null

    fun pollIpcMessages(
        recipient: String? = null,
        topic: String? = null,
        ackId: String? = null,
        limit: Int = 20
    ): Map<String, Any?> = mapOf(
        "total" to 0,
        "pending" to 0,
        "dead_letter" to 0,
        "envelopes" to emptyList<Map<String, Any?>>()
    )

    fun ipcStatus(): Map<String, Any?> = mapOf(
        "total" to 0,
        "pending" to 0,
        "delivered" to 0,
        "acknowledged" to 0,
        "dead_letter" to 0,
        "bound_service_connected" to false,
        "envelopes" to emptyList<Map<String, Any?>>()
    )

    fun hardwareTelemetry(): Map<String, Any?> = mapOf(
        "battery_pct" to -1,
        "charging" to false,
        "network_online" to false,
        "network_transport" to "none",
        "thermal_status" to "nominal",
        "display_count" to 1,
        "sensor_count" to 0
    )

    suspend fun sampleHardwareSensors(): Map<String, Any?> = mapOf(
        "sensors" to emptyList<Map<String, Any?>>(),
        "live_samples" to emptyMap<String, List<Float>>()
    )

    fun triggerHardwareHaptic(pattern: String = "tick"): Map<String, Any?> = mapOf(
        "triggered" to false,
        "pattern" to pattern
    )

    fun diagnosticStatus(): Map<String, Any?> = mapOf(
        "healthy" to true,
        "corrupt_files" to 0,
        "orphan_temp_files" to 0,
        "orphan_sandbox_dirs" to 0,
        "degraded_services" to emptyList<String>(),
        "issues" to emptyList<String>()
    )

    suspend fun performAutoRecovery(): Map<String, Any?> = mapOf(
        "post_check_healthy" to true,
        "summary" to "No issues found"
    )

    fun deviceStateSnapshot(): Map<String, Any?> = mapOf(
        "is_interactive" to true,
        "is_keyguard_locked" to false,
        "is_app_in_foreground" to false,
        "notifications_enabled" to false,
        "ringer_mode" to "normal",
        "streams" to emptyList<Map<String, Any?>>(),
        "music_volume_pct" to 0,
        "alarm_volume_pct" to 0,
        "clipboard_has_text" to false,
        "clipboard_char_count" to 0,
        "clipboard_preview" to "",
        "tts_ready" to false,
        "notifications_posted_count" to 0,
        "last_action_summary" to "Device bridge unavailable"
    )

    fun deviceClipboard(action: String, text: String = "", label: String = "Luna.OsX"): Map<String, Any?> = mapOf(
        "ok" to false,
        "action" to action,
        "error_code" to "DEVICE_UNAVAILABLE",
        "error_message" to "Device clipboard bridge is unavailable in this runtime."
    )

    fun devicePostNotification(title: String, message: String, priority: String = "default"): Map<String, Any?> = mapOf(
        "ok" to false,
        "error_code" to "DEVICE_UNAVAILABLE",
        "error_message" to "Device notification bridge is unavailable in this runtime."
    )

    fun deviceAudioControl(
        action: String,
        stream: String = "music",
        volumePct: Int? = null,
        speakText: String? = null
    ): Map<String, Any?> = mapOf(
        "ok" to false,
        "action" to action,
        "error_code" to "DEVICE_UNAVAILABLE",
        "error_message" to "Device audio/TTS bridge is unavailable in this runtime."
    )

    fun deviceOpenTarget(target: String, value: String = "", title: String = ""): Map<String, Any?> = mapOf(
        "ok" to false,
        "target" to target,
        "value" to value,
        "error_code" to "DEVICE_UNAVAILABLE",
        "error_message" to "Device Intent bridge is unavailable in this runtime."
    )

    fun submitUnattendedOrder(
        prompt: String,
        source: String = "capability",
        policyWire: String = "bounded_workspace",
        preAuthorized: Boolean = false,
        notifyOnComplete: Boolean = true,
        speakOnComplete: Boolean = false,
        maxRounds: Int = 5
    ): Map<String, Any?>? = null

    fun listUnattendedOrders(statusFilter: String? = null, limit: Int = 25): Map<String, Any?> = mapOf(
        "total" to 0,
        "active_count" to 0,
        "awaiting_approval_count" to 0,
        "orders" to emptyList<Map<String, Any?>>()
    )

    suspend fun controlUnattendedOrder(orderId: String, action: String): Map<String, Any?>? = null

    fun externalDevicesSnapshot(): Map<String, Any?> = mapOf(
        "total" to 0,
        "readable_count" to 0,
        "devices" to emptyList<Map<String, Any?>>()
    )

    fun externalListFiles(deviceId: String = "local_primary", path: String = "/"): Map<String, Any?> = mapOf(
        "ok" to false,
        "error_code" to "EXT_UNAVAILABLE",
        "error_message" to "External storage bridge is unavailable in this runtime."
    )

    fun externalReadFile(deviceId: String = "local_primary", path: String, maxBytes: Int = 262144): Map<String, Any?> = mapOf(
        "ok" to false,
        "error_code" to "EXT_UNAVAILABLE",
        "error_message" to "External storage bridge is unavailable in this runtime."
    )

    fun externalMountAction(action: String = "refresh", target: String = "local_primary"): Map<String, Any?> = mapOf(
        "ok" to false,
        "error_code" to "EXT_UNAVAILABLE",
        "error_message" to "External storage bridge is unavailable in this runtime."
    )

    suspend fun externalImportToWorkspace(
        deviceId: String = "local_primary",
        sourcePath: String,
        destPath: String? = null
    ): Map<String, Any?> = mapOf(
        "ok" to false,
        "error_code" to "EXT_UNAVAILABLE",
        "error_message" to "External storage bridge is unavailable in this runtime."
    )

    fun externalWriteFile(
        deviceId: String = "local_primary",
        path: String,
        content: String,
        append: Boolean = false,
        createDirs: Boolean = false
    ): Map<String, Any?> = mapOf(
        "ok" to false,
        "error_code" to "EXT_UNAVAILABLE",
        "error_message" to "External storage bridge is unavailable in this runtime."
    )

    fun externalMakeDirectory(
        deviceId: String = "local_primary",
        path: String
    ): Map<String, Any?> = mapOf(
        "ok" to false,
        "error_code" to "EXT_UNAVAILABLE",
        "error_message" to "External storage bridge is unavailable in this runtime."
    )

    fun externalDeleteEntry(
        deviceId: String = "local_primary",
        path: String
    ): Map<String, Any?> = mapOf(
        "ok" to false,
        "error_code" to "EXT_UNAVAILABLE",
        "error_message" to "External storage bridge is unavailable in this runtime."
    )

    suspend fun externalExportFromWorkspace(
        workspacePath: String,
        deviceId: String = "local_primary",
        destPath: String? = null
    ): Map<String, Any?> = mapOf(
        "ok" to false,
        "error_code" to "EXT_UNAVAILABLE",
        "error_message" to "External storage bridge is unavailable in this runtime."
    )

    fun executionLedger(): com.example.domain.LunaExecutionLedgerStore =
        DefaultBridgeLedgerRegistry.forBridge(this)

    suspend fun coreCollectResources(
        query: String = "",
        args: Map<String, Any?> = emptyMap()
    ): Map<String, Any?> {
        val bounds = com.example.domain.LunaParameterBounds.fromMap(args)
        val includeExt = (args["include_external"] as? Boolean) ?: true
        val bundle = com.example.domain.LunaResourceCollector.collect(
            bridge = this,
            query = query,
            rawBounds = bounds,
            includeExternalSamples = includeExt
        )
        return mapOf("ok" to true) + bundle.toMap()
    }

    suspend fun coreReason(
        goal: String,
        args: Map<String, Any?> = emptyMap()
    ): Map<String, Any?> {
        val bounds = com.example.domain.LunaParameterBounds.fromMap(args)
        val bundle = com.example.domain.LunaResourceCollector.collect(
            bridge = this,
            query = goal,
            rawBounds = bounds,
            includeExternalSamples = true
        )
        val analysis = com.example.domain.LunaReasoningEngine.analyze(goal, bundle, bounds)
        return mapOf("ok" to true) + analysis.toMap()
    }

    suspend fun coreDelegateAgent(
        roleWire: String,
        taskPrompt: String,
        capabilityId: String? = null,
        capabilityArgs: Map<String, Any?> = emptyMap(),
        args: Map<String, Any?> = emptyMap(),
        channel: CapabilityChannel = CapabilityChannel.INTERNAL_HARNESS
    ): Map<String, Any?> {
        val role = com.example.domain.SpecialistAgentRole.fromWire(roleWire)
            ?: return mapOf(
                "ok" to false,
                "error_code" to "UNKNOWN_AGENT_ROLE",
                "error_message" to "Unknown specialist agent role '$roleWire'. Valid: ${com.example.domain.SpecialistAgentRole.entries.joinToString { it.wire }}"
            )
        val bounds = com.example.domain.LunaParameterBounds.fromMap(args)
        val idempotencyKey = (args["idempotency_key"] as? String)?.trim()?.ifBlank { null }
        val report = com.example.domain.LunaMultiAgentOrchestrator.delegateToAgent(
            role = role,
            taskPrompt = taskPrompt,
            preferredCapabilityId = capabilityId,
            capabilityArgs = capabilityArgs,
            rawBounds = bounds,
            bridge = this,
            channel = channel,
            idempotencyKey = idempotencyKey,
            ledger = executionLedger()
        )
        return report.toMap()
    }

    suspend fun coreExecuteObjective(
        objective: String,
        args: Map<String, Any?> = emptyMap(),
        channel: CapabilityChannel = CapabilityChannel.INTERNAL_HARNESS
    ): Map<String, Any?> {
        val bounds = com.example.domain.LunaParameterBounds.fromMap(args)
        val objectiveId = (args["objective_id"] as? String)?.trim()?.ifBlank { null }
        val res = com.example.domain.LunaMultiAgentOrchestrator.executeObjective(
            objective = objective,
            rawBounds = bounds,
            bridge = this,
            channel = channel,
            objectiveId = objectiveId,
            ledger = executionLedger()
        )
        return res.toMap()
    }

    suspend fun coreResumeObjective(
        objectiveId: String? = null,
        args: Map<String, Any?> = emptyMap(),
        channel: CapabilityChannel = CapabilityChannel.INTERNAL_HARNESS
    ): Map<String, Any?> {
        val hasBoundsOverride = args.keys.any {
            it in setOf("max_sub_steps", "max_rounds", "max_files_scanned", "max_external_writes", "allow_external_write", "allow_external_comms", "allow_destructive")
        }
        val boundsOverride = if (hasBoundsOverride) com.example.domain.LunaParameterBounds.fromMap(args) else null
        val res = com.example.domain.LunaMultiAgentOrchestrator.resumeObjective(
            objectiveId = objectiveId?.trim()?.ifBlank { null },
            rawBoundsOverride = boundsOverride,
            bridge = this,
            channel = channel,
            ledger = executionLedger()
        )
        return res.toMap()
    }

    fun coreExplainActions(
        objectiveId: String? = null,
        limit: Int = 20
    ): Map<String, Any?> = executionLedger().explain(
        objectiveId = objectiveId?.trim()?.ifBlank { null },
        limit = limit.coerceIn(1, 100)
    )

    fun coreAgentStatus(): Map<String, Any?> = mapOf(
        "ok" to true,
        "agent_count" to com.example.domain.SpecialistAgentRole.entries.size,
        "default_bounds" to com.example.domain.LunaParameterBounds().toMap(),
        "agents" to com.example.domain.SpecialistAgentRole.entries.map { r ->
            mapOf(
                "role" to r.wire,
                "display_name" to r.displayName,
                "specialty" to r.specialty,
                "capabilities" to r.allowedCapabilities.toList().sorted()
            )
        }
    )

    fun uiInspect(): Map<String, Any?> = mapOf(
        "ok" to true,
        "active_space" to activeSpace.key,
        "active_file" to activeNode?.let { nodePath(it) },
        "ring_mode" to "closed",
        "fan_open" to false,
        "palette_open" to false,
        "tray_open" to false,
        "settings_open" to false,
        "capabilities_inspector_open" to false,
        "assistant_open" to false,
        "code_preview_open" to false,
        "dark_theme" to isDarkTheme,
        "focus_mode" to focusMode,
        "lite_mode" to liteMode,
        "desktop_mode" to desktopModeActive
    )

    suspend fun uiControl(action: String, args: Map<String, Any?> = emptyMap()): Map<String, Any?> =
        when (action.trim().lowercase()) {
            "navigate_space" -> {
                val space = (args["space"] as? String)?.trim()?.lowercase().orEmpty()
                val ok = navigateSpace(space)
                if (ok) uiInspect() + mapOf("ok" to true, "action" to action, "summary" to "Navigated UI to '$space'")
                else mapOf("ok" to false, "error_code" to "INVALID_SPACE", "error_message" to "Unknown space '$space'")
            }
            "set_theme" -> {
                val enabled = args["enabled"] as? Boolean
                val msg = setWorkspaceSetting("dark_theme", enabled)
                uiInspect() + mapOf("ok" to true, "action" to action, "summary" to msg)
            }
            "set_focus_mode" -> {
                val enabled = args["enabled"] as? Boolean
                val msg = setWorkspaceSetting("focus_mode", enabled)
                uiInspect() + mapOf("ok" to true, "action" to action, "summary" to msg)
            }
            "set_lite_mode" -> {
                val enabled = args["enabled"] as? Boolean
                val msg = setWorkspaceSetting("lite_mode", enabled)
                uiInspect() + mapOf("ok" to true, "action" to action, "summary" to msg)
            }
            "set_desktop_preview" -> {
                val enabled = args["enabled"] as? Boolean
                val msg = setWorkspaceSetting("desktop_preview", enabled)
                uiInspect() + mapOf("ok" to true, "action" to action, "summary" to msg)
            }
            else -> mapOf(
                "ok" to false,
                "error_code" to "UI_CONTROL_UNAVAILABLE",
                "error_message" to "UI overlay control '$action' requires the live interactive bridge."
            )
        }

    suspend fun createImageAsset(
        name: String,
        title: String,
        prompt: String,
        style: String,
        openMediaTab: Boolean = true
    ): Map<String, Any?> {
        val dataUrl = com.example.domain.BitmapUtils.createStyledArtworkDataUrlSync(
            title = title,
            prompt = prompt,
            style = style
        )
        val out = writeFile(
            rawPath = name,
            contentText = dataUrl,
            createIfMissing = true,
            overwrite = true,
            append = false
        )
        if (openMediaTab) {
            navigateSpace(LumenSpace.MEDIA.key)
            openNode(out.node)
        }
        return mapOf(
            "ok" to true,
            "id" to out.node.id,
            "name" to out.node.name,
            "path" to out.path,
            "active_space" to activeSpace.key,
            "summary" to "Created image '${out.node.name}'${if (openMediaTab) " and opened Media tab" else ""}"
        )
    }

    fun pluginSearch(query: String = "", category: String = ""): Map<String, Any?> = mapOf(
        "ok" to true,
        "query" to query,
        "category" to category.ifBlank { "all" },
        "total" to 0,
        "installed_count" to 0,
        "plugins" to emptyList<Map<String, Any?>>()
    )

    fun pluginList(): Map<String, Any?> = mapOf(
        "ok" to true,
        "count" to 0,
        "active_aliases" to emptyMap<String, String>(),
        "active_macros" to emptyMap<String, String>(),
        "plugins" to emptyList<Map<String, Any?>>()
    )

    suspend fun pluginInstall(
        pluginId: String? = null,
        manifestJson: String? = null,
        workspacePath: String? = null,
        url: String? = null,
        enable: Boolean = true
    ): Map<String, Any?> = mapOf(
        "ok" to false,
        "error_code" to "PLUGIN_UNAVAILABLE",
        "error_message" to "Plugin manager is unavailable in this runtime bridge."
    )

    suspend fun pluginManage(
        pluginId: String,
        action: String,
        confirm: Boolean = false,
        channel: CapabilityChannel = CapabilityChannel.INTERNAL_HARNESS
    ): Map<String, Any?> = mapOf(
        "ok" to false,
        "error_code" to "PLUGIN_UNAVAILABLE",
        "error_message" to "Plugin manager is unavailable in this runtime bridge."
    )

    fun remoteStatus(includeToken: Boolean = false): Map<String, Any?> = mapOf(
        "ok" to true,
        "server_running" to false,
        "remote_control_active" to false,
        "session_status" to "none",
        "emergency_stopped" to false
    )

    fun remoteServerControl(
        action: String,
        port: Int = 8765,
        host: String = "127.0.0.1"
    ): Map<String, Any?> = mapOf(
        "ok" to false,
        "error_code" to "REMOTE_UNAVAILABLE",
        "error_message" to "Remote access server is unavailable in this runtime bridge."
    )

    fun remoteSessionControl(
        action: String,
        args: Map<String, Any?> = emptyMap()
    ): Map<String, Any?> = mapOf(
        "ok" to false,
        "error_code" to "REMOTE_UNAVAILABLE",
        "error_message" to "Remote access manager is unavailable in this runtime bridge."
    )

    suspend fun remoteExecute(
        capabilityId: String?,
        capabilityArgs: Map<String, Any?> = emptyMap(),
        prompt: String?
    ): Map<String, Any?> = mapOf(
        "ok" to false,
        "error_code" to "REMOTE_UNAVAILABLE",
        "error_message" to "Remote access manager is unavailable in this runtime bridge."
    )

    fun onSelfDiagnosticUpdated(report: com.example.os.SelfDiagnosticReport) {}

    fun onProblemIsolated(report: com.example.os.ProblemIsolationReport) {}

    fun onSelfRepairCompleted(report: com.example.os.SelfRepairReport) {}

    fun localMemoryStore(): com.example.os.LocalMemoryStore =
        DefaultBridgeLocalMemoryRegistry.forBridge(this)

    fun remoteAccessManager(): com.example.os.RemoteAccessManager? = null

    fun pluginManager(): com.example.os.LunaPluginManager? = null

    fun appStorageRootDir(): java.io.File? = null

    fun webEngine(): com.example.domain.WebBrowserAndScraperEngine =
        com.example.domain.WebBrowserAndScraperEngine.defaultInstance

    fun browserController(): com.example.os.LumenBrowserController? = null

    suspend fun browserControl(
        action: String,
        url: String? = null,
        target: String? = null,
        value: String? = null,
        scrollY: Int? = null
    ): Map<String, Any?> = browserController()?.control(action, url, target, value, scrollY)
        ?: mapOf(
            "ok" to false,
            "error_code" to "BROWSER_UNAVAILABLE",
            "error_message" to "In-app Web Browser controller is not attached in this runtime."
        )

    fun gitHubClient(): com.example.data.service.GitHubApiClient =
        com.example.data.service.GitHubApiClient()

    fun currentGitState(): com.example.domain.TerminalGitState =
        com.example.domain.TerminalGitState()

    fun updateGitState(next: com.example.domain.TerminalGitState) {}

    suspend fun getGitHubToken(): String = ""

    suspend fun saveGitHubToken(token: String, username: String = "") {}

    suspend fun clearGitHubToken() {}

    suspend fun executeTerminalCommand(command: String): Map<String, Any?> = mapOf(
        "ok" to false,
        "exit_code" to 1,
        "stdout" to emptyList<String>(),
        "stderr" to listOf("Terminal bridge is unavailable in this runtime.")
    )

    fun screenAccessController(): com.example.os.LumenScreenAccessController? = null

    fun isScreenAccessAllowed(): Boolean = screenAccessController()?.state?.value?.allowed ?: false

    suspend fun setScreenAccessAllowed(allowed: Boolean) {
        screenAccessController()?.setConsentAllowed(allowed)
    }
}

private object DefaultBridgeLedgerRegistry {
    private val map = java.util.WeakHashMap<CapabilityRuntimeBridge, com.example.domain.LunaExecutionLedgerStore>()

    @Synchronized
    fun forBridge(bridge: CapabilityRuntimeBridge): com.example.domain.LunaExecutionLedgerStore {
        return map.getOrPut(bridge) { com.example.domain.LunaExecutionLedgerStore() }
    }
}

private object DefaultBridgeLocalMemoryRegistry {
    private val map = java.util.WeakHashMap<CapabilityRuntimeBridge, com.example.os.LocalMemoryStore>()

    @Synchronized
    fun forBridge(bridge: CapabilityRuntimeBridge): com.example.os.LocalMemoryStore {
        return map.getOrPut(bridge) { com.example.os.LocalMemoryStore() }
    }
}

data class WriteFileOutcome(
    val node: LumenNode,
    val path: String,
    val created: Boolean,
    val bytesWritten: Int
)

data class MkdirOutcome(
    val folder: LumenNode,
    val path: String,
    val created: Boolean
)

data class MoveRenameOutcome(
    val node: LumenNode,
    val fromPath: String,
    val toPath: String
)

data class GrepMatchItem(
    val path: String,
    val lineNumber: Int,
    val lineText: String
)

data class MailListResult(
    val folder: String,
    val totalCount: Int,
    val unreadCount: Int,
    val messages: List<Map<String, Any?>>
)

data class MailSendOutcome(
    val ok: Boolean,
    val status: String,
    val recipientEmail: String,
    val message: String,
    val externalHandoff: Boolean = false
)

data class CapabilityInvocationContext(
    val channel: CapabilityChannel,
    val bridge: CapabilityRuntimeBridge,
    val remotePrincipal: com.example.os.RemoteLeasePrincipal? = null,
    val pluginPrincipal: com.example.os.PluginTrustPrincipal? = null,
    val approvalGrant: com.example.os.ApprovalGrant? = null,
    val isLocalUserOrigin: Boolean = (remotePrincipal == null && pluginPrincipal == null && channel != CapabilityChannel.MCP)
)

data class CapabilityDefinition(
    val id: String,
    val summary: String,
    val description: String,
    val category: String,
    val params: List<ParamSpec>,
    val annotations: CapabilityAnnotations,
    val returns: ReturnSchema,
    val preconditions: List<PreconditionRule>,
    val executor: suspend (CapabilityInvocationContext, Map<String, Any?>) -> CapabilityExecutionOutcome
) {
    /**
     * Standard MCP `toolName` identifier using underscore or dot notation accepted by MCP specs.
     * Preserves the canonical `id` (e.g., `fs.read_tree`).
     */
    val mcpToolName: String get() = id

    fun inputJsonSchema(): JSONObject {
        val properties = JSONObject()
        val required = JSONArray()
        params.forEach { param ->
            properties.put(param.name, param.toJsonSchemaProperty())
            if (param.required) required.put(param.name)
        }
        return JSONObject().apply {
            put("type", "object")
            put("properties", properties)
            if (required.length() > 0) {
                put("required", required)
            }
            put("additionalProperties", false)
        }
    }

    fun toMcpToolJson(): JSONObject = JSONObject().apply {
        put("name", mcpToolName)
        put("description", description)
        put("inputSchema", inputJsonSchema())
        put("outputSchema", returns.toJsonSchema())
        put("annotations", annotations.toMcpAnnotationsJson())
        put(
            "x-preconditions",
            JSONArray().apply {
                preconditions.forEach { rule ->
                    put(JSONObject().put("id", rule.id).put("description", rule.description))
                }
            }
        )
    }

    fun toDescriptorJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("summary", summary)
        put("description", description)
        put("category", category)
        put("params", inputJsonSchema())
        put("annotations", annotations.toMcpAnnotationsJson())
        put("returns", returns.toJsonSchema())
        put(
            "preconditions",
            JSONArray().apply {
                preconditions.forEach { rule ->
                    put(JSONObject().put("id", rule.id).put("description", rule.description))
                }
            }
        )
        put("cli", "app cap $id --json")
    }
}

internal fun inferTypeForFileName(fileName: String): LumenNodeType {
    return when (fileName.substringAfterLast('.', "").lowercase()) {
        "doc", "rtf" -> LumenNodeType.DOC
        "csv" -> LumenNodeType.SHEET
        "png", "jpg", "jpeg", "webp" -> LumenNodeType.IMAGE
        else -> LumenNodeType.CODE
    }
}

internal fun inferLangForFileName(fileName: String): String {
    return when (fileName.substringAfterLast('.', "").lowercase()) {
        "html", "htm" -> "html"
        "js", "mjs", "jsx" -> "js"
        "ts", "tsx" -> "ts"
        "css" -> "css"
        "json" -> "json"
        "py" -> "py"
        "kt", "kts" -> "kt"
        "java" -> "java"
        "xml" -> "xml"
        "yaml", "yml" -> "yaml"
        "toml" -> "toml"
        "gradle" -> "gradle"
        "sh", "bash" -> "sh"
        "sql" -> "sql"
        "c", "h" -> "c"
        "cpp", "hpp" -> "cpp"
        "rs" -> "rs"
        "go" -> "go"
        "md", "markdown" -> "md"
        else -> "txt"
    }
}

internal fun jsonValue(value: Any?): Any = when (value) {
    null -> JSONObject.NULL
    is JSONObject, is JSONArray -> value
    is Boolean, is Int, is Long, is Double, is Float, is String -> value
    is Map<*, *> -> mapToJsonObject(value)
    is Iterable<*> -> listToJsonArray(value)
    else -> value.toString()
}

internal fun mapToJsonObject(map: Map<*, *>): JSONObject = JSONObject().apply {
    map.forEach { (k, v) ->
        if (k != null) put(k.toString(), jsonValue(v))
    }
}

internal fun listToJsonArray(items: Iterable<*>): JSONArray = JSONArray().apply {
    items.forEach { put(jsonValue(it)) }
}

internal fun jsonObjectToMap(obj: JSONObject?): Map<String, Any?> {
    if (obj == null) return emptyMap()
    val out = linkedMapOf<String, Any?>()
    val keys = obj.keys()
    while (keys.hasNext()) {
        val k = keys.next()
        out[k] = unwrapJsonValue(obj.opt(k))
    }
    return out
}

internal fun unwrapJsonValue(value: Any?): Any? = when (value) {
    null, JSONObject.NULL -> null
    is JSONObject -> jsonObjectToMap(value)
    is JSONArray -> (0 until value.length()).map { unwrapJsonValue(value.opt(it)) }
    else -> value
}
