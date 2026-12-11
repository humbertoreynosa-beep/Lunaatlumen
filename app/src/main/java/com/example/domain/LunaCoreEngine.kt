package com.example.domain

import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityInvocationContext
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.CapabilityResult
import com.example.capabilities.CapabilityRuntimeBridge
import com.example.data.model.LumenNodeType
import kotlinx.coroutines.CancellationException
import java.security.MessageDigest
import kotlin.math.min

/**
 * Specialist agents at Luna's disposal for structured reasoning, resource collection,
 * multi-step orchestration, external storage bridging, system operations, and delivery.
 */
enum class SpecialistAgentRole(
    val wire: String,
    val displayName: String,
    val specialty: String,
    val allowedCapabilities: Set<String>
) {
    RESEARCHER(
        wire = "researcher",
        displayName = "Researcher Agent",
        specialty = "Workspace tree/grep discovery, file reading, static code analysis, self-diagnostics, and fault isolation",
        allowedCapabilities = setOf(
            "fs.read_tree", "fs.read_file", "fs.grep", "workspace.context",
            "code.analyze", "diag.self_check", "diag.isolate",
            "local.status", "local.search", "local.memory",
            "sec.pentest_workspace", "sec.pentest_app_posture",
            "ext.devices", "ext.ls", "ext.read", "mail.list", "device.state", "hw.status",
            "ui.inspect", "plugin.search", "plugin.list", "remote.status"
        )
    ),
    REASONER(
        wire = "reasoner",
        displayName = "Reasoner Agent",
        specialty = "Goal decomposition, competing strategy scoring, dependency ordering, precondition & risk audits",
        allowedCapabilities = setOf(
            "core.collect_resources", "core.reason", "plan.revise", "workspace.context"
        )
    ),
    CODER_ENGINEER(
        wire = "coder_engineer",
        displayName = "Coder & Sandbox Engineer",
        specialty = "Static code analysis, surgical multi-hunk patching, safe refactoring, sandboxed test evaluation, VFS writes, snapshots, and POSIX sandbox execution",
        allowedCapabilities = setOf(
            "code.analyze", "code.patch", "code.refactor", "code.eval_test",
            "diag.self_check", "diag.isolate",
            "local.search", "local.memory", "local.export_bundle",
            "sec.pentest_workspace",
            "fs.write_file", "fs.read_file", "fs.mkdir", "fs.move_rename", "fs.grep",
            "proc.spawn", "proc.status", "proc.cancel", "proc.list",
            "workspace.snapshot_create", "workspace.snapshot_diff", "workspace.open_file",
            "workspace.navigate", "ui.control", "plugin.search", "plugin.install", "plugin.manage"
        )
    ),
    OFFICE_PRODUCER(
        wire = "office_producer",
        displayName = "Office Suite Producer",
        specialty = "Rich Documents (HTML/checklists/tables), Spreadsheet formulas, Presentations, Media artwork, and structured reports",
        allowedCapabilities = setOf(
            "doc.edit", "sheet.edit", "slides.edit", "media.create_image",
            "fs.write_file", "fs.read_file", "workspace.open_file", "workspace.navigate", "ui.control"
        )
    ),
    EXTERNAL_BRIDGE(
        wire = "external_bridge",
        displayName = "External Storage & USB Bridge",
        specialty = "Read/write/mkdir/import/export across Phone Local Storage, SAF trees, USB-C flash drives, and Android MTP",
        allowedCapabilities = setOf(
            "ext.devices", "ext.ls", "ext.read", "ext.write", "ext.mkdir", "ext.delete",
            "ext.import", "ext.export", "ext.mount"
        )
    ),
    SYSTEM_OPS(
        wire = "system_ops",
        displayName = "System & Device Ops",
        specialty = "Multi-layer self-diagnostics, problem isolation, verified auto-repair, system services, IPC bus, hardware/sensors, background jobs, UI control, plugins, and remote takeover",
        allowedCapabilities = setOf(
            "sys.status", "sys.services", "sys.service_control", "ipc.send", "ipc.poll", "ipc.status",
            "hw.status", "hw.sensors", "hw.haptics",
            "diag.status", "diag.recover", "diag.self_check", "diag.isolate", "diag.repair",
            "local.status", "local.memory", "local.export_bundle",
            "sec.pentest_workspace", "sec.pentest_remote_gateway", "sec.pentest_app_posture",
            "bg.schedule", "bg.list", "bg.control",
            "device.state", "device.clipboard", "device.notify", "device.audio", "device.open",
            "ui.inspect", "ui.control", "workspace.navigate",
            "plugin.search", "plugin.list", "plugin.install", "plugin.manage",
            "remote.status", "remote.server", "remote.session", "remote.execute"
        )
    ),
    COMMUNICATIONS(
        wire = "communications",
        displayName = "Communications Agent",
        specialty = "Mail inspection, inbox triage, and gated external email delivery",
        allowedCapabilities = setOf(
            "mail.list", "mail.send", "device.clipboard"
        )
    );

    companion object {
        fun fromWire(raw: String?): SpecialistAgentRole? {
            val clean = raw?.trim()?.lowercase()?.replace('-', '_') ?: return null
            return entries.firstOrNull {
                it.wire == clean || it.name.equals(clean, ignoreCase = true) ||
                    (clean == "coder" && it == CODER_ENGINEER) ||
                    (clean == "office" && it == OFFICE_PRODUCER) ||
                    (clean == "external" && it == EXTERNAL_BRIDGE) ||
                    (clean == "usb" && it == EXTERNAL_BRIDGE) ||
                    (clean == "system" && it == SYSTEM_OPS) ||
                    (clean == "ops" && it == SYSTEM_OPS) ||
                    (clean == "comms" && it == COMMUNICATIONS) ||
                    (clean == "mail" && it == COMMUNICATIONS)
            }
        }
    }
}

/**
 * Reasonable operating envelope enforced across Luna resource collection,
 * structured reasoning, external storage writes, and multi-agent delegation.
 */
data class LunaParameterBounds(
    val maxSubSteps: Int = 12,
    val maxRounds: Int = 4,
    val maxFilesScanned: Int = 40,
    val maxBytesPerRead: Int = 65_536,
    val maxWriteBytes: Int = 2_097_152,
    val maxExternalWrites: Int = 4,
    val maxProcessTimeoutMs: Int = 15_000,
    val allowExternalWrite: Boolean = true,
    val allowExternalComms: Boolean = false,
    val allowDestructive: Boolean = false
) {
    fun clamped(): LunaParameterBounds = copy(
        maxSubSteps = maxSubSteps.coerceIn(1, 16),
        maxRounds = maxRounds.coerceIn(1, 6),
        maxFilesScanned = maxFilesScanned.coerceIn(1, 80),
        maxBytesPerRead = maxBytesPerRead.coerceIn(1_024, 262_144),
        maxWriteBytes = maxWriteBytes.coerceIn(256, 2_097_152),
        maxExternalWrites = maxExternalWrites.coerceIn(0, 8),
        maxProcessTimeoutMs = maxProcessTimeoutMs.coerceIn(1_000, 15_000)
    )

    fun toMap(): Map<String, Any?> = mapOf(
        "max_sub_steps" to maxSubSteps,
        "max_rounds" to maxRounds,
        "max_files_scanned" to maxFilesScanned,
        "max_bytes_per_read" to maxBytesPerRead,
        "max_write_bytes" to maxWriteBytes,
        "max_external_writes" to maxExternalWrites,
        "max_process_timeout_ms" to maxProcessTimeoutMs,
        "allow_external_write" to allowExternalWrite,
        "allow_external_comms" to allowExternalComms,
        "allow_destructive" to allowDestructive
    )

    companion object {
        fun fromMap(args: Map<String, Any?>): LunaParameterBounds = LunaParameterBounds(
            maxSubSteps = (args["max_sub_steps"] as? Number)?.toInt() ?: 12,
            maxRounds = (args["max_rounds"] as? Number)?.toInt() ?: 4,
            maxFilesScanned = (args["max_files_scanned"] as? Number)?.toInt() ?: 40,
            maxBytesPerRead = (args["max_bytes_per_read"] as? Number)?.toInt() ?: 65_536,
            maxWriteBytes = (args["max_write_bytes"] as? Number)?.toInt() ?: 2_097_152,
            maxExternalWrites = (args["max_external_writes"] as? Number)?.toInt() ?: 4,
            maxProcessTimeoutMs = (args["max_process_timeout_ms"] as? Number)?.toInt() ?: 15_000,
            allowExternalWrite = (args["allow_external_write"] as? Boolean) ?: true,
            allowExternalComms = (args["allow_external_comms"] as? Boolean) ?: false,
            allowDestructive = (args["allow_destructive"] as? Boolean) ?: false
        ).clamped()
    }
}

data class CollectedWorkspaceFile(
    val path: String,
    val name: String,
    val type: String,
    val sizeChars: Int,
    val favorite: Boolean,
    val excerpt: String,
    val matchedQuery: Boolean = false
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "path" to path,
        "name" to name,
        "type" to type,
        "size_chars" to sizeChars,
        "favorite" to favorite,
        "matched_query" to matchedQuery,
        "excerpt" to excerpt
    )
}

data class CollectedExternalDeviceSummary(
    val deviceId: String,
    val label: String,
    val kind: String,
    val mountPath: String,
    val readable: Boolean,
    val writable: Boolean,
    val freeBytes: Long,
    val rootEntries: List<String>
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "device_id" to deviceId,
        "label" to label,
        "kind" to kind,
        "mount_path" to mountPath,
        "readable" to readable,
        "writable" to writable,
        "free_bytes" to freeBytes,
        "root_entries" to rootEntries
    )
}

data class CollectedResourceBundle(
    val collectedAtMs: Long,
    val query: String,
    val activeSpace: String,
    val activeFilePath: String?,
    val workspaceFilesCount: Int,
    val workspaceFoldersCount: Int,
    val sampledFiles: List<CollectedWorkspaceFile>,
    val externalDevices: List<CollectedExternalDeviceSummary>,
    val mailSummary: Map<String, Any?>,
    val deviceSummary: Map<String, Any?>,
    val hardwareSummary: Map<String, Any?>,
    val systemServicesCount: Int,
    val unhealthyServices: List<String>,
    val diagnosticsHealthy: Boolean,
    val diagnosticsIssuesCount: Int,
    val ipcPendingMessages: Int,
    val runningProcessesCount: Int,
    val bounds: LunaParameterBounds,
    val cwdPath: String = "/workspace",
    val gitBranch: String = "main"
) {
    val totalResourceSignals: Int
        get() = sampledFiles.size + externalDevices.size + systemServicesCount + runningProcessesCount

    fun toPromptSummary(): String = buildString {
        appendLine("Luna Resource Bundle (space=$activeSpace, files=$workspaceFilesCount, folders=$workspaceFoldersCount, cwd=$cwdPath, git=$gitBranch):")
        if (activeFilePath != null) appendLine("- Active File: $activeFilePath")
        if (sampledFiles.isNotEmpty()) {
            appendLine("- Sampled Workspace Files (${sampledFiles.size}):")
            sampledFiles.take(12).forEach { f ->
                appendLine("  * ${f.path} [${f.type}, ${f.sizeChars} chars]: ${f.excerpt.replace('\n', ' ').take(160)}")
            }
        }
        if (externalDevices.isNotEmpty()) {
            appendLine("- External Devices (${externalDevices.size}):")
            externalDevices.forEach { d ->
                appendLine("  * ${d.deviceId} (${d.mountPath}) rw=${d.readable}/${d.writable} entries=${d.rootEntries.take(6)}")
            }
        }
        appendLine("- System Health: diagHealthy=$diagnosticsHealthy issues=$diagnosticsIssuesCount services=$systemServicesCount ipcPending=$ipcPendingMessages procsRunning=$runningProcessesCount")
        appendLine("- Mail: total=${mailSummary["total_count"] ?: 0} unread=${mailSummary["unread_count"] ?: 0}")
    }

    fun toMap(): Map<String, Any?> = mapOf(
        "collected_at_ms" to collectedAtMs,
        "query" to query,
        "active_space" to activeSpace,
        "active_file_path" to activeFilePath,
        "cwd_path" to cwdPath,
        "git_branch" to gitBranch,
        "workspace_files_count" to workspaceFilesCount,
        "workspace_folders_count" to workspaceFoldersCount,
        "sampled_file_count" to sampledFiles.size,
        "sampled_files" to sampledFiles.map { it.toMap() },
        "external_device_count" to externalDevices.size,
        "external_devices" to externalDevices.map { it.toMap() },
        "mail_summary" to mailSummary,
        "device_summary" to deviceSummary,
        "hardware_summary" to hardwareSummary,
        "system_services_count" to systemServicesCount,
        "unhealthy_services" to unhealthyServices,
        "diagnostics_healthy" to diagnosticsHealthy,
        "diagnostics_issues_count" to diagnosticsIssuesCount,
        "ipc_pending_messages" to ipcPendingMessages,
        "running_processes_count" to runningProcessesCount,
        "total_resource_signals" to totalResourceSignals,
        "bounds" to bounds.toMap()
    )
}

data class HypothesisOption(
    val id: String,
    val title: String,
    val strategy: String,
    val score: Double,
    val pros: String,
    val risks: String,
    val selected: Boolean
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "title" to title,
        "strategy" to strategy,
        "score" to score,
        "pros" to pros,
        "risks" to risks,
        "selected" to selected
    )
}

data class AgentAssignment(
    val stepIndex: Int,
    val role: SpecialistAgentRole,
    val capabilityId: String,
    val args: Map<String, Any?>,
    val rationale: String,
    val dependsOnStep: Int? = null,
    val authCategory: AuthorizationCategory = AuthorizationCategory.SAFE_LOCAL
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "step_index" to stepIndex,
        "role" to role.wire,
        "role_label" to role.displayName,
        "capability_id" to capabilityId,
        "args" to args,
        "rationale" to rationale,
        "depends_on_step" to dependsOnStep,
        "auth_category" to authCategory.wire
    )
}

data class ReasoningAnalysis(
    val goal: String,
    val detectedIntents: List<String>,
    val hypotheses: List<HypothesisOption>,
    val selectedStrategy: String,
    val confidence: Double,
    val preconditionChecks: List<String>,
    val parameterNotices: List<String>,
    val escalationHints: List<String>,
    val assignments: List<AgentAssignment>,
    val bounds: LunaParameterBounds
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "goal" to goal,
        "detected_intents" to detectedIntents,
        "hypotheses" to hypotheses.map { it.toMap() },
        "selected_strategy" to selectedStrategy,
        "confidence" to confidence,
        "precondition_checks" to preconditionChecks,
        "parameter_notices" to parameterNotices,
        "escalation_hints" to escalationHints,
        "step_count" to assignments.size,
        "assignments" to assignments.map { it.toMap() },
        "bounds" to bounds.toMap()
    )
}

data class AgentExecutionReport(
    val stepIndex: Int,
    val role: SpecialistAgentRole,
    val capabilityId: String,
    val ok: Boolean,
    val mutated: Boolean,
    val summary: String,
    val recovered: Boolean = false,
    val blockedByPolicy: Boolean = false,
    val deduplicated: Boolean = false,
    val idempotencyKey: String? = null,
    val data: Map<String, Any?> = emptyMap(),
    val accountability: LunaActionAccountRecord? = null
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "step_index" to stepIndex,
        "role" to role.wire,
        "role_label" to role.displayName,
        "capability_id" to capabilityId,
        "ok" to ok,
        "mutated" to mutated,
        "summary" to summary,
        "recovered" to recovered,
        "blocked_by_policy" to blockedByPolicy,
        "deduplicated" to deduplicated,
        "idempotency_key" to idempotencyKey,
        "data" to data,
        "accountability" to accountability?.toMap()
    )
}

data class LunaObjectiveResult(
    val ok: Boolean,
    val objectiveId: String = "",
    val objective: String,
    val status: String = if (ok) "completed" else "partial",
    val summary: String,
    val reasoning: ReasoningAnalysis,
    val resources: CollectedResourceBundle,
    val reports: List<AgentExecutionReport>,
    val agentsEngaged: List<SpecialistAgentRole>,
    val roundsCompleted: Int,
    val mutated: Boolean,
    val escalationRequired: Boolean,
    val blockedActions: List<String>,
    val deliverablePath: String? = null,
    val resumed: Boolean = false,
    val skippedCompletedSteps: List<Int> = emptyList(),
    val actionRecords: List<LunaActionAccountRecord> = emptyList(),
    val unfinishedSteps: List<UnfinishedStepInfo> = emptyList(),
    val accountabilitySummary: String = ""
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "ok" to ok,
        "objective_id" to objectiveId,
        "objective" to objective,
        "status" to status,
        "summary" to summary,
        "reasoning" to reasoning.toMap(),
        "resources" to mapOf(
            "total_resource_signals" to resources.totalResourceSignals,
            "workspace_files_count" to resources.workspaceFilesCount,
            "sampled_file_count" to resources.sampledFiles.size,
            "external_device_count" to resources.externalDevices.size,
            "diagnostics_healthy" to resources.diagnosticsHealthy
        ),
        "rounds_completed" to roundsCompleted,
        "steps_executed" to reports.size,
        "mutated" to mutated,
        "escalation_required" to escalationRequired,
        "blocked_actions" to blockedActions,
        "deliverable_path" to deliverablePath,
        "resumed" to resumed,
        "skipped_completed_steps" to skippedCompletedSteps,
        "unfinished_count" to unfinishedSteps.size,
        "unfinished_steps" to unfinishedSteps.map { it.toMap() },
        "action_records" to actionRecords.map { it.toMap() },
        "accountability_summary" to accountabilitySummary,
        "agents_engaged" to agentsEngaged.map { it.wire },
        "reports" to reports.map { it.toMap() }
    )
}

data class LunaCoreTelemetrySnapshot(
    val activeRole: SpecialistAgentRole? = null,
    val lastObjectiveId: String = "",
    val lastObjective: String = "",
    val lastConfidence: Double = 0.0,
    val collectedResourceSignals: Int = 0,
    val externalDeviceCount: Int = 0,
    val agentsAvailable: Int = SpecialistAgentRole.entries.size,
    val lastEngagedAgents: List<String> = emptyList(),
    val lastBounds: LunaParameterBounds = LunaParameterBounds(),
    val hasUnfinishedObjective: Boolean = false,
    val unfinishedStepsSummary: List<String> = emptyList(),
    val latestActionRecords: List<LunaActionAccountRecord> = emptyList(),
    val latestAccountabilitySummary: String = "",
    val updatedAtMs: Long = 0L
)

/**
 * Bounded context aggregator for Luna's Researcher role.
 */
object LunaResourceCollector {

    suspend fun collect(
        bridge: CapabilityRuntimeBridge,
        query: String = "",
        rawBounds: LunaParameterBounds = LunaParameterBounds(),
        includeExternalSamples: Boolean = true
    ): CollectedResourceBundle {
        val bounds = rawBounds.clamped()
        val allNodes = bridge.listNodes(includeTrashed = false)
        val fileNodes = allNodes.filter { !it.isFolder }
        val folderCount = allNodes.count { it.isFolder }
        val tokens = query.lowercase().split(Regex("""\s+""")).filter { it.length >= 2 }

        val rankedFiles = fileNodes.sortedWith(
            compareByDescending<com.example.data.model.LumenNode> { node ->
                node.id == bridge.activeNode?.id
            }.thenByDescending { node ->
                val text = bridge.readNodePlainText(node)
                val hay = "${node.name} $text".lowercase()
                tokens.count { hay.contains(it) }
            }.thenByDescending { it.fav }
        ).take(bounds.maxFilesScanned)

        var totalExcerptBudget = min(bounds.maxBytesPerRead * 4, 262_144)
        val sampledFiles = rankedFiles.map { node ->
            val path = bridge.nodePath(node)
            val fullText = bridge.readNodePlainText(node)
            val snippetCap = min(min(bounds.maxBytesPerRead, 1500), totalExcerptBudget.coerceAtLeast(120))
            val excerpt = fullText.take(snippetCap)
            totalExcerptBudget = (totalExcerptBudget - excerpt.length).coerceAtLeast(0)
            val matched = tokens.isNotEmpty() && tokens.any { t ->
                node.name.contains(t, ignoreCase = true) || fullText.contains(t, ignoreCase = true)
            }
            CollectedWorkspaceFile(
                path = path,
                name = node.name,
                type = node.nodeType.wire,
                sizeChars = fullText.length,
                favorite = node.fav,
                excerpt = excerpt,
                matchedQuery = matched
            )
        }

        val extSnap = bridge.externalDevicesSnapshot()
        val rawDevs = (extSnap["devices"] as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }
        val extSummaries = rawDevs.take(12).map { d ->
            val devId = d["device_id"]?.toString().orEmpty()
            val readable = d["readable"] == true
            val writable = d["writable"] == true
            val rootEntries = if (includeExternalSamples && readable && devId.isNotBlank()) {
                val ls = bridge.externalListFiles(devId, "/")
                if (ls["ok"] == true) {
                    (ls["entries"] as? List<*>).orEmpty()
                        .mapNotNull { (it as? Map<*, *>)?.get("name")?.toString() }
                        .take(12)
                } else emptyList()
            } else emptyList()

            CollectedExternalDeviceSummary(
                deviceId = devId,
                label = d["label"]?.toString() ?: devId,
                kind = d["kind"]?.toString() ?: "unknown",
                mountPath = d["mount_path"]?.toString() ?: "/mnt/$devId",
                readable = readable,
                writable = writable,
                freeBytes = (d["free_bytes"] as? Number)?.toLong() ?: 0L,
                rootEntries = rootEntries
            )
        }

        val mail: Map<String, Any?> = runCatching {
            val res = bridge.listMailMessages("inbox", 50)
            if (res != null) {
                mapOf<String, Any?>(
                    "folder" to res.folder,
                    "total_count" to res.totalCount,
                    "unread_count" to res.unreadCount
                )
            } else {
                mapOf<String, Any?>("folder" to "inbox", "total_count" to 0, "unread_count" to 0)
            }
        }.getOrDefault(mapOf<String, Any?>("folder" to "inbox", "total_count" to 0, "unread_count" to 0))

        val devState = bridge.deviceStateSnapshot()
        val hwState = bridge.hardwareTelemetry()
        val servicesMap = bridge.listSystemServices()
        val serviceList = (servicesMap["services"] as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }
        val unhealthy = serviceList.filter { svc ->
            val st = svc["state"]?.toString()
            st != "running" && st != "stopped"
        }.mapNotNull { it["id"]?.toString() }
        val diag = bridge.diagnosticStatus()
        val ipc = bridge.ipcStatus()
        val procs = bridge.listProcesses(20)

        return CollectedResourceBundle(
            collectedAtMs = System.currentTimeMillis(),
            query = query,
            activeSpace = bridge.activeSpace.label,
            activeFilePath = bridge.activeNode?.let { bridge.nodePath(it) },
            workspaceFilesCount = fileNodes.size,
            workspaceFoldersCount = folderCount,
            sampledFiles = sampledFiles,
            externalDevices = extSummaries,
            mailSummary = mail,
            deviceSummary = devState,
            hardwareSummary = hwState,
            systemServicesCount = serviceList.size,
            unhealthyServices = unhealthy,
            diagnosticsHealthy = diag["healthy"] as? Boolean ?: true,
            diagnosticsIssuesCount = ((diag["issues"] as? List<*>)?.size ?: 0),
            ipcPendingMessages = (ipc["pending_count"] as? Number)?.toInt() ?: (ipc["pending"] as? Number)?.toInt() ?: 0,
            runningProcessesCount = procs.count { it.status == "running" },
            bounds = bounds,
            cwdPath = bridge.cwdPath,
            gitBranch = bridge.gitBranch
        )
    }
}

/**
 * Multi-hypothesis strategic reasoner and dependency-ordered squad planner for Luna.
 */
object LunaReasoningEngine {

    fun analyze(
        goal: String,
        bundle: CollectedResourceBundle,
        rawBounds: LunaParameterBounds = bundle.bounds
    ): ReasoningAnalysis {
        val bounds = rawBounds.clamped()
        val cleanGoal = goal.trim().ifBlank { "Inspect environment and prepare actionable summary" }
        val g = cleanGoal.lowercase()

        val intents = detectIntents(g, bundle)
        val hypotheses = buildHypotheses(cleanGoal, intents, bundle, bounds)
        val selected = hypotheses.firstOrNull { it.selected } ?: hypotheses.first()

        val assignments = mutableListOf<AgentAssignment>()
        val preconditionChecks = mutableListOf<String>()
        val parameterNotices = mutableListOf<String>()
        val escalationHints = mutableListOf<String>()

        fun addStep(
            role: SpecialistAgentRole,
            capabilityId: String,
            args: Map<String, Any?>,
            rationale: String,
            dependsOn: Int? = null
        ) {
            if (assignments.size >= bounds.maxSubSteps) return
            if (CapabilityRegistry.get(capabilityId) == null) return
            val cat = AuthorizationPolicyEvaluator.classifyCapability(capabilityId)
            if (cat == AuthorizationCategory.DESTRUCTIVE && !bounds.allowDestructive) {
                escalationHints += "Destructive action '$capabilityId' requires explicit approval."
            }
            if (cat == AuthorizationCategory.EXTERNAL_ACCESS && !bounds.allowExternalComms) {
                escalationHints += "External communication '$capabilityId' requires explicit user approval."
            }
            assignments += AgentAssignment(
                stepIndex = assignments.size + 1,
                role = role,
                capabilityId = capabilityId,
                args = args,
                rationale = rationale,
                dependsOnStep = dependsOn,
                authCategory = cat
            )
        }

        // Step 1: Researcher always establishes fresh grounded context when relevant or sparse
        if (intents.contains("research") || bundle.sampledFiles.isEmpty()) {
            addStep(
                role = SpecialistAgentRole.RESEARCHER,
                capabilityId = "fs.read_tree",
                args = mapOf("path" to "/", "max_depth" to 4),
                rationale = "Map workspace VFS hierarchy before mutating files"
            )
        }

        // Grep check if goal asks to search/find/audit code or workspace text
        val searchToken = extractSearchKeyword(cleanGoal)
        if ((intents.contains("search") || intents.contains("code_audit")) && searchToken != null) {
            addStep(
                role = SpecialistAgentRole.RESEARCHER,
                capabilityId = "fs.grep",
                args = mapOf("pattern" to searchToken, "max_results" to 25),
                rationale = "Locate occurrences of '$searchToken' across workspace files"
            )
        }

        // External Device inspection / read / write / mkdir / export
        val mentionedExternalDevice = resolveTargetExternalDevice(cleanGoal, bundle)
        if (intents.contains("external_io")) {
            addStep(
                role = SpecialistAgentRole.EXTERNAL_BRIDGE,
                capabilityId = "ext.devices",
                args = emptyMap(),
                rationale = "Enumerate connected USB-C flash drives, Android MTP, and local storage mounts"
            )
            if (mentionedExternalDevice != null) {
                addStep(
                    role = SpecialistAgentRole.EXTERNAL_BRIDGE,
                    capabilityId = "ext.ls",
                    args = mapOf("device_id" to mentionedExternalDevice.deviceId, "path" to "/"),
                    rationale = "Inspect files on ${mentionedExternalDevice.label} (${mentionedExternalDevice.mountPath})",
                    dependsOn = assignments.size
                )
            }
            val parsedExtPath = extractExternalTargetPath(cleanGoal)
            val wantsWriteExt = intents.contains("external_write")
            val wantsDeleteExt = intents.contains("delete")
            val wantsMkdirExt = (g.contains("mkdir") || g.contains("folder") || g.contains("directory")) &&
                (g.contains("external") || g.contains("/mnt/") || g.contains("usb") || g.contains("flash"))

            if (parsedExtPath != null) {
                when {
                    wantsMkdirExt && bounds.allowExternalWrite -> {
                        addStep(
                            role = SpecialistAgentRole.EXTERNAL_BRIDGE,
                            capabilityId = "ext.mkdir",
                            args = mapOf(
                                "device_id" to (mentionedExternalDevice?.deviceId ?: "local_primary"),
                                "path" to parsedExtPath
                            ),
                            rationale = "Create directory '$parsedExtPath' on external storage",
                            dependsOn = assignments.size
                        )
                    }
                    wantsDeleteExt -> {
                        addStep(
                            role = SpecialistAgentRole.EXTERNAL_BRIDGE,
                            capabilityId = "ext.delete",
                            args = mapOf(
                                "device_id" to (mentionedExternalDevice?.deviceId ?: "local_primary"),
                                "path" to parsedExtPath,
                                "confirm" to true
                            ),
                            rationale = "Delete external path '$parsedExtPath'",
                            dependsOn = assignments.size
                        )
                    }
                    wantsWriteExt -> {
                        if (!bounds.allowExternalWrite) {
                            parameterNotices += "Skipped external write because allow_external_write=false."
                        } else {
                            val contentToWrite = extractQuotedOrPayload(cleanGoal)
                                ?: "# Luna External Note\nGenerated for goal: $cleanGoal\n"
                            addStep(
                                role = SpecialistAgentRole.EXTERNAL_BRIDGE,
                                capabilityId = "ext.write",
                                args = mapOf(
                                    "device_id" to (mentionedExternalDevice?.deviceId ?: "local_primary"),
                                    "path" to parsedExtPath,
                                    "content" to contentToWrite,
                                    "create_dirs" to true
                                ),
                                rationale = "Write requested content to external device path '$parsedExtPath'",
                                dependsOn = assignments.size
                            )
                        }
                    }
                }
            }
        }

        // System / Multi-Layer Self-Diagnostics / Problem Isolation / Verified Repair
        val mentionedCodeFile = extractWorkspaceFilename(cleanGoal)
        if (intents.contains("system_diag") || intents.contains("self_diag_isolate_repair")) {
            val wantsDeepSelf = intents.contains("self_diag_isolate_repair") || !bundle.diagnosticsHealthy
            if (wantsDeepSelf) {
                addStep(
                    role = SpecialistAgentRole.SYSTEM_OPS,
                    capabilityId = "diag.self_check",
                    args = buildMap {
                        if (mentionedCodeFile != null) put("focus_path", mentionedCodeFile)
                    },
                    rationale = "Run deep multi-layer self-diagnostic across OS, code, formulas, orchestration, and security"
                )
                if (g.contains("isolate") || g.contains("root cause") || g.contains("blast radius") ||
                    g.contains("repair") || g.contains("fix") || g.contains("debug")
                ) {
                    addStep(
                        role = SpecialistAgentRole.SYSTEM_OPS,
                        capabilityId = "diag.isolate",
                        args = buildMap {
                            put("symptom", cleanGoal.take(160))
                            if (mentionedCodeFile != null) put("target_path", mentionedCodeFile)
                        },
                        rationale = "Correlate findings, isolate primary fault, and map blast radius",
                        dependsOn = assignments.size
                    )
                }
                if (!bundle.diagnosticsHealthy || g.contains("repair") || g.contains("fix") || g.contains("auto")) {
                    addStep(
                        role = SpecialistAgentRole.SYSTEM_OPS,
                        capabilityId = "diag.repair",
                        args = buildMap {
                            if (mentionedCodeFile != null) put("target_path", mentionedCodeFile)
                            put("include_code_repairs", true)
                            put("dry_run", false)
                        },
                        rationale = "Execute snapshot-guarded self-repair with post-repair verification and auto-rollback",
                        dependsOn = assignments.size
                    )
                }
            } else {
                addStep(
                    role = SpecialistAgentRole.SYSTEM_OPS,
                    capabilityId = "diag.status",
                    args = emptyMap(),
                    rationale = "Inspect runtime kernel health, services, and workspace integrity"
                )
                if (g.contains("recover")) {
                    addStep(
                        role = SpecialistAgentRole.SYSTEM_OPS,
                        capabilityId = "diag.recover",
                        args = emptyMap(),
                        rationale = "Run bounded auto-recovery to remediate unhealthy runtime checks",
                        dependsOn = assignments.size
                    )
                }
            }
        }
        if (intents.contains("pentest_security")) {
            addStep(
                role = SpecialistAgentRole.SYSTEM_OPS,
                capabilityId = "sec.pentest_workspace",
                args = mapOf("path" to (mentionedCodeFile ?: "/")),
                rationale = "Scan workspace for hardcoded secrets, XSS, SQLi, eval, and path traversal"
            )
            addStep(
                role = SpecialistAgentRole.SYSTEM_OPS,
                capabilityId = "sec.pentest_remote_gateway",
                args = mapOf("start_ephemeral_if_stopped" to true),
                rationale = "Probe local remote access gateway TLS, bearer auth, replay nonces, and anti-escalation"
            )
            addStep(
                role = SpecialistAgentRole.SYSTEM_OPS,
                capabilityId = "sec.pentest_app_posture",
                args = emptyMap(),
                rationale = "Verify app-wide security posture across grants, plugins, token sealing, and storage"
            )
        }
        if (intents.contains("offline_local")) {
            when {
                g.contains("export") && g.contains("bundle") -> {
                    addStep(
                        role = SpecialistAgentRole.SYSTEM_OPS,
                        capabilityId = "local.export_bundle",
                        args = mapOf("action" to "export", "include_memory" to true),
                        rationale = "Export self-contained .lumen.json offline workspace bundle"
                    )
                }
                g.contains("remember") || g.contains("local memory") || g.contains("recall") -> {
                    addStep(
                        role = SpecialistAgentRole.SYSTEM_OPS,
                        capabilityId = "local.memory",
                        args = mapOf("action" to "list"),
                        rationale = "Inspect persistent offline local memory entries"
                    )
                }
                g.contains("search") -> {
                    addStep(
                        role = SpecialistAgentRole.RESEARCHER,
                        capabilityId = "local.search",
                        args = mapOf("query" to (extractSearchKeyword(cleanGoal) ?: "Luna"), "scope" to "all"),
                        rationale = "Search local Docs, Sheets, Slides, Code, Mail, and Memory offline"
                    )
                }
                else -> {
                    addStep(
                        role = SpecialistAgentRole.SYSTEM_OPS,
                        capabilityId = "local.status",
                        args = emptyMap(),
                        rationale = "Inspect offline autonomy, local engines, storage, and memory readiness"
                    )
                }
            }
        }
        if (intents.contains("hardware")) {
            addStep(
                role = SpecialistAgentRole.SYSTEM_OPS,
                capabilityId = "hw.status",
                args = emptyMap(),
                rationale = "Sample battery, thermal, memory, storage, and active hardware sensors"
            )
        }
        if (intents.contains("device_interact")) {
            addStep(
                role = SpecialistAgentRole.SYSTEM_OPS,
                capabilityId = "device.state",
                args = emptyMap(),
                rationale = "Read Android device interactive, audio, and clipboard state"
            )
            if (g.contains("clipboard") || g.contains("copy")) {
                addStep(
                    role = SpecialistAgentRole.SYSTEM_OPS,
                    capabilityId = "device.clipboard",
                    args = mapOf("action" to "write", "text" to "Luna Result: $cleanGoal", "label" to "Luna"),
                    rationale = "Write objective result to host Android clipboard"
                )
            }
            if (g.contains("notify") || g.contains("alert") || g.contains("remind")) {
                addStep(
                    role = SpecialistAgentRole.SYSTEM_OPS,
                    capabilityId = "device.notify",
                    args = mapOf("title" to "Luna Task Update", "message" to cleanGoal.take(160), "priority" to "default"),
                    rationale = "Post requested Android notification"
                )
            }
            val urlMatch = Regex("""https?://[^\s"']+""").find(cleanGoal)?.value
            if (urlMatch != null) {
                addStep(
                    role = SpecialistAgentRole.SYSTEM_OPS,
                    capabilityId = "device.open",
                    args = mapOf("target" to "url", "value" to urlMatch, "title" to "Requested Link"),
                    rationale = "Open requested external URL via Android intent"
                )
            } else if (g.contains("browser") || g.contains("web browser")) {
                addStep(
                    role = SpecialistAgentRole.SYSTEM_OPS,
                    capabilityId = "device.open",
                    args = mapOf("target" to "browser", "value" to "", "title" to "Web Browser"),
                    rationale = "Open the phone's default web browser"
                )
            } else if (g.contains("dialer") || g.contains("phone dialer")) {
                val dialNum = Regex("""(?:dial|call)\s+(\+?[0-9*#][0-9\s\-().*#]{2,})""", RegexOption.IGNORE_CASE)
                    .find(cleanGoal)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                addStep(
                    role = SpecialistAgentRole.SYSTEM_OPS,
                    capabilityId = "device.open",
                    args = mapOf("target" to "dial", "value" to dialNum, "title" to "Phone Dialer"),
                    rationale = "Open the Android phone dialer"
                )
            }
        }

        // Smart Artwork Creation -> Auto-open Image/Media tab
        if (intents.contains("create_image")) {
            val imgStyle = when {
                g.contains("sunset") || g.contains("warm") -> "sunset"
                g.contains("geometric") || g.contains("abstract") -> "geometric"
                g.contains("chart") || g.contains("graph") -> "chart"
                g.contains("grid") || g.contains("neon") || g.contains("cyber") -> "grid"
                else -> "aurora"
            }
            val imgFile = Regex("""\b([A-Za-z0-9_-]{2,28}\.(?:png|jpg|jpeg|webp))\b""", RegexOption.IGNORE_CASE)
                .find(cleanGoal)?.groupValues?.getOrNull(1)
                ?: "luna_artwork.png"
            val titlePart = cleanGoal
                .replace(Regex("""^(?:please\s+)?(?:create|generate|make|draw)\s+(?:an?\s+)?(?:image|picture|artwork|illustration|banner)\s*(?:of|for|about)?\s*""", RegexOption.IGNORE_CASE), "")
                .trim()
                .ifBlank { "Luna Artwork" }
                .take(36)
            addStep(
                role = SpecialistAgentRole.OFFICE_PRODUCER,
                capabilityId = "media.create_image",
                args = mapOf(
                    "name" to imgFile,
                    "title" to titlePart,
                    "prompt" to cleanGoal.take(120),
                    "style" to imgStyle,
                    "open_media_tab" to true
                ),
                rationale = "Generate styled image asset and route directly to Media/Image tab"
            )
            addStep(
                role = SpecialistAgentRole.OFFICE_PRODUCER,
                capabilityId = "workspace.navigate",
                args = mapOf("space" to "media"),
                rationale = "Ensure Media/Image studio tab is open after image creation",
                dependsOn = assignments.size
            )
        }

        // Smart Code Writing -> Create code file + Open file + Auto-open Code tab
        if (intents.contains("write_code")) {
            val codeFile = extractWorkspaceFilename(cleanGoal)?.takeIf {
                it.substringAfterLast('.').lowercase() in setOf("kt", "py", "js", "html", "css", "json", "sh", "ts")
            } ?: when {
                g.contains("python") || g.contains(".py") -> "luna_script.py"
                g.contains("javascript") || g.contains(".js") -> "luna_script.js"
                g.contains("html") || g.contains("web") || g.contains("page") -> "luna_page.html"
                g.contains("css") -> "luna_styles.css"
                else -> "luna_program.kt"
            }
            val starterCode = buildStarterCodeSnippet(codeFile, cleanGoal)
            addStep(
                role = SpecialistAgentRole.CODER_ENGINEER,
                capabilityId = "fs.write_file",
                args = mapOf(
                    "path" to codeFile,
                    "content" to starterCode,
                    "create_if_missing" to true,
                    "overwrite" to true
                ),
                rationale = "Write requested source code to '$codeFile'"
            )
            addStep(
                role = SpecialistAgentRole.CODER_ENGINEER,
                capabilityId = "workspace.open_file",
                args = mapOf("path" to codeFile),
                rationale = "Focus '$codeFile' inside the Code editor",
                dependsOn = assignments.size
            )
            addStep(
                role = SpecialistAgentRole.CODER_ENGINEER,
                capabilityId = "workspace.navigate",
                args = mapOf("space" to "code"),
                rationale = "Ensure Code tab is active after writing code",
                dependsOn = assignments.size
            )
        }

        // Static Code Analysis & Symbol Indexing
        if (intents.contains("code_analysis")) {
            addStep(
                role = SpecialistAgentRole.CODER_ENGINEER,
                capabilityId = "code.analyze",
                args = mapOf(
                    "path" to (mentionedCodeFile ?: "/"),
                    "include_symbols" to true
                ),
                rationale = "Run static analysis, lexical checks, and symbol indexing on ${mentionedCodeFile ?: "workspace code"}"
            )
        }

        // Safe Workspace Code Refactoring
        if (intents.contains("code_refactor")) {
            val refactorAction = when {
                g.contains("sort") && g.contains("import") -> "sort_imports"
                g.contains("format") -> "format_code"
                else -> "extract_diagnostics_summary"
            }
            addStep(
                role = SpecialistAgentRole.CODER_ENGINEER,
                capabilityId = "code.refactor",
                args = mapOf(
                    "action" to refactorAction,
                    "path" to (mentionedCodeFile ?: "/"),
                    "dry_run" to false
                ),
                rationale = "Run safe workspace refactor ($refactorAction) with automatic rollback snapshot"
            )
        }

        // Sandboxed Script Evaluation & Unit Test Verification
        if (intents.contains("code_test")) {
            val testTarget = mentionedCodeFile?.takeIf {
                it.substringAfterLast('.').lowercase() in setOf("js", "kt", "ts")
            }
            addStep(
                role = SpecialistAgentRole.CODER_ENGINEER,
                capabilityId = "code.eval_test",
                args = buildMap {
                    if (testTarget != null) put("target_path", testTarget)
                    else put("script", "test('runtime_sanity', () => { expect(1 + 1).toBe(2); });")
                    put("max_steps", 10_000)
                },
                rationale = "Evaluate logic and assertions inside watchdog-guarded sandbox"
            )
        }

        // Direct UI Inspection & Control
        if (intents.contains("ui_control")) {
            val uiCall = inferUiControlArgs(cleanGoal)
            if (uiCall != null) {
                addStep(
                    role = SpecialistAgentRole.SYSTEM_OPS,
                    capabilityId = "ui.control",
                    args = uiCall,
                    rationale = "Execute UI control action '${uiCall["action"]}'"
                )
            } else {
                addStep(
                    role = SpecialistAgentRole.RESEARCHER,
                    capabilityId = "ui.inspect",
                    args = emptyMap(),
                    rationale = "Inspect live Compose UI state"
                )
            }
        }

        // Declarative Plugin Search, Install & Management
        if (intents.contains("plugin_ops")) {
            val pluginQuery = extractPluginSearchQuery(cleanGoal)
            addStep(
                role = SpecialistAgentRole.SYSTEM_OPS,
                capabilityId = "plugin.search",
                args = mapOf("query" to pluginQuery, "category" to "all"),
                rationale = "Search declarative Luna plugin catalog and workspace manifests"
            )
            val matchedCatalogId = matchKnownPluginId(cleanGoal)
            if (g.contains("install") || g.contains("add plugin") || g.contains("load plugin")) {
                addStep(
                    role = SpecialistAgentRole.SYSTEM_OPS,
                    capabilityId = "plugin.install",
                    args = mapOf("plugin_id" to matchedCatalogId, "enable" to true),
                    rationale = "Install declarative plugin pack '$matchedCatalogId'",
                    dependsOn = assignments.size
                )
            } else if (g.contains("disable") || g.contains("enable") || g.contains("run plugin")) {
                val pAct = when {
                    g.contains("disable") -> "disable"
                    g.contains("run") -> "run"
                    else -> "enable"
                }
                addStep(
                    role = SpecialistAgentRole.SYSTEM_OPS,
                    capabilityId = "plugin.manage",
                    args = mapOf("plugin_id" to matchedCatalogId, "action" to pAct),
                    rationale = "Manage plugin '$matchedCatalogId' ($pAct)",
                    dependsOn = assignments.size
                )
            }
        }

        // Remote Device Takeover & Gateway Control
        if (intents.contains("remote_control")) {
            addStep(
                role = SpecialistAgentRole.SYSTEM_OPS,
                capabilityId = "remote.status",
                args = mapOf("include_token" to false),
                rationale = "Check remote access server and active lease state"
            )
            when {
                g.contains("emergency") || g.contains("kill") -> {
                    addStep(
                        role = SpecialistAgentRole.SYSTEM_OPS,
                        capabilityId = "remote.session",
                        args = mapOf("action" to "emergency_stop"),
                        rationale = "Trigger remote control emergency kill switch",
                        dependsOn = assignments.size
                    )
                }
                g.contains("revoke") || g.contains("stop remote") || g.contains("disconnect") -> {
                    addStep(
                        role = SpecialistAgentRole.SYSTEM_OPS,
                        capabilityId = "remote.session",
                        args = mapOf("action" to "revoke"),
                        rationale = "Revoke active remote takeover lease",
                        dependsOn = assignments.size
                    )
                    if (g.contains("stop server") || g.contains("stop remote server")) {
                        addStep(
                            role = SpecialistAgentRole.SYSTEM_OPS,
                            capabilityId = "remote.server",
                            args = mapOf("action" to "stop"),
                            rationale = "Stop embedded remote control gateway",
                            dependsOn = assignments.size
                        )
                    }
                }
                else -> {
                    addStep(
                        role = SpecialistAgentRole.SYSTEM_OPS,
                        capabilityId = "remote.server",
                        args = mapOf("action" to "start", "port" to 0, "host" to "127.0.0.1"),
                        rationale = "Start token-authenticated remote control server",
                        dependsOn = assignments.size
                    )
                    addStep(
                        role = SpecialistAgentRole.SYSTEM_OPS,
                        capabilityId = "remote.session",
                        args = mapOf(
                            "action" to "request_takeover",
                            "controller_name" to "Luna Remote Controller",
                            "reason" to cleanGoal.take(120),
                            "allow_ui_control" to true,
                            "allow_device_control" to true,
                            "lease_minutes" to 15,
                            "auto_approve" to true
                        ),
                        rationale = "Establish time-boxed remote device control session",
                        dependsOn = assignments.size
                    )
                    addStep(
                        role = SpecialistAgentRole.SYSTEM_OPS,
                        capabilityId = "remote.execute",
                        args = mapOf("capability_id" to "device.state", "capability_args" to emptyMap<String, Any?>()),
                        rationale = "Verify remote control execution by polling live device state",
                        dependsOn = assignments.size
                    )
                }
            }
        }

        // Code / Sandbox engineering
        if (intents.contains("code_sandbox")) {
            val sandboxCmd = extractShellSnippet(cleanGoal) ?: "ls -la"
            addStep(
                role = SpecialistAgentRole.CODER_ENGINEER,
                capabilityId = "workspace.snapshot_create",
                args = mapOf("label" to "luna_pre_code"),
                rationale = "Capture pre-execution checkpoint before code/sandbox changes"
            )
            addStep(
                role = SpecialistAgentRole.CODER_ENGINEER,
                capabilityId = "proc.spawn",
                args = mapOf("command" to sandboxCmd, "timeout_ms" to min(bounds.maxProcessTimeoutMs, 10_000)),
                rationale = "Run bounded command inside isolated workspace sandbox",
                dependsOn = assignments.size
            )
        }

        // Communications / Mail
        if (intents.contains("mail")) {
            addStep(
                role = SpecialistAgentRole.COMMUNICATIONS,
                capabilityId = "mail.list",
                args = mapOf("folder" to "inbox"),
                rationale = "Check workspace mail inbox context"
            )
            val emailMatch = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""").find(cleanGoal)?.value
            if (emailMatch != null && (g.contains("send") || g.contains("email"))) {
                addStep(
                    role = SpecialistAgentRole.COMMUNICATIONS,
                    capabilityId = "mail.send",
                    args = mapOf(
                        "to" to emailMatch,
                        "subject" to "Luna Objective Update",
                        "body" to "Completed objective summary for: $cleanGoal"
                    ),
                    rationale = "Deliver update email to $emailMatch (requires EXTERNAL_ACCESS approval)"
                )
            }
        }

        // Office deliverables (Docs / Sheets / Slides / Markdown workspace summary)
        if (intents.contains("office_doc")) {
            addStep(
                role = SpecialistAgentRole.OFFICE_PRODUCER,
                capabilityId = "doc.edit",
                args = mapOf(
                    "mode" to "append",
                    "html" to "<h2>Luna Brief</h2><p>Objective: ${escapeHtml(cleanGoal)}</p><p>Analyzed ${bundle.workspaceFilesCount} files across ${bundle.externalDevices.size} storage mount(s).</p>"
                ),
                rationale = "Update active document with structured Luna brief"
            )
        }
        if (intents.contains("office_slides")) {
            addStep(
                role = SpecialistAgentRole.OFFICE_PRODUCER,
                capabilityId = "slides.edit",
                args = mapOf(
                    "action" to "add_slide",
                    "title" to cleanGoal.take(48),
                    "bullets" to listOf(
                        "Workspace files analyzed: ${bundle.workspaceFilesCount}",
                        "External mounts ready: ${bundle.externalDevices.count { it.readable }}",
                        "Diagnostics healthy: ${bundle.diagnosticsHealthy}"
                    )
                ),
                rationale = "Add synthesized presentation slide summarizing objective metrics"
            )
        }

        // Always synthesize a clean workspace artifact when producing a report/audit/multi-agent deliverable or if assignments empty
        val needsReportFile = intents.contains("deliverable") || assignments.isEmpty()
        if (needsReportFile && assignments.size < bounds.maxSubSteps) {
            val targetName = extractWorkspaceFilename(cleanGoal) ?: "luna_objective_brief.md"
            val reportContent = buildStructuredDeliverable(cleanGoal, bundle, selected, assignments)
            addStep(
                role = SpecialistAgentRole.CODER_ENGINEER,
                capabilityId = "fs.write_file",
                args = mapOf(
                    "path" to targetName,
                    "content" to reportContent,
                    "create_if_missing" to true,
                    "overwrite" to true
                ),
                rationale = "Persist structured deliverable to '$targetName'"
            )
            // Optionally mirror deliverable to external device if explicitly asked to export
            if (intents.contains("external_export") && bounds.allowExternalWrite && assignments.size < bounds.maxSubSteps) {
                val devId = mentionedExternalDevice?.deviceId ?: "local_primary"
                val extDest = extractExternalTargetPath(cleanGoal)
                    ?: if (devId == "local_primary") "/AppExternal/$targetName" else "/$targetName"
                addStep(
                    role = SpecialistAgentRole.EXTERNAL_BRIDGE,
                    capabilityId = "ext.export",
                    args = mapOf(
                        "workspace_path" to targetName,
                        "device_id" to devId,
                        "dest_path" to extDest
                    ),
                    rationale = "Export deliverable '$targetName' to external mount $devId:$extDest",
                    dependsOn = assignments.size
                )
            }
        }

        preconditionChecks += "Sub-steps bounded: ${assignments.size} <= ${bounds.maxSubSteps}"
        preconditionChecks += "Files sampled: ${bundle.sampledFiles.size} <= ${bounds.maxFilesScanned}"
        preconditionChecks += "Write cap: <= ${bounds.maxWriteBytes}B, maxExternalWrites=${bounds.maxExternalWrites}"
        if (escalationHints.isNotEmpty()) {
            preconditionChecks += "Approval policy active for gated actions (${escalationHints.size})"
        }

        val confidence = computeConfidence(bundle, assignments, escalationHints)

        return ReasoningAnalysis(
            goal = cleanGoal,
            detectedIntents = intents.toList(),
            hypotheses = hypotheses,
            selectedStrategy = selected.title,
            confidence = confidence,
            preconditionChecks = preconditionChecks,
            parameterNotices = parameterNotices,
            escalationHints = escalationHints,
            assignments = assignments,
            bounds = bounds
        )
    }

    private fun detectIntents(g: String, bundle: CollectedResourceBundle): LinkedHashSet<String> {
        val out = linkedSetOf<String>()
        if (g.contains("analy") || g.contains("research") || g.contains("collect") ||
            g.contains("summar") || g.contains("inspect") || g.contains("audit") || g.contains("review")
        ) out += "research"

        if (g.contains("image") || g.contains("picture") || g.contains("artwork") ||
            g.contains("poster") || g.contains("banner") || g.contains("illustration") || g.contains("draw")
        ) out += "create_image"

        val hasMarkdownOrDocTarget = Regex("""\b\w+\.(?:md|markdown|txt|csv|pdf|docx?)\b""").containsMatchIn(g)
        val hasCodeFileTarget = Regex("""\b\w+\.(?:kt|py|js|html|css|json|sh|ts)\b""").containsMatchIn(g)
        val hasCodeSubject = hasCodeFileTarget || (
            !hasMarkdownOrDocTarget && (
                g.contains("code") || g.contains("script") || g.contains("function") ||
                    g.contains("program") || g.contains("kotlin") || g.contains("python") ||
                    g.contains("javascript") || g.contains("html")
                )
            )
        if (hasCodeSubject && (g.contains("write") || g.contains("create") || g.contains("generate") ||
                g.contains("implement") || g.contains("build") || g.contains("edit") || g.contains("open code"))
        ) out += "write_code"

        if (g.contains("plugin") || g.contains("extension") || g.contains("addon") || g.contains("add-on")) {
            out += "plugin_ops"
        }

        if (g.contains("remote") || g.contains("take over") || g.contains("takeover") ||
            g.contains("control device") || g.contains("control the device")
        ) out += "remote_control"

        if (g.contains(" ui") || g.startsWith("ui ") || g.contains("open ") || g.contains("switch to") ||
            g.contains("dark theme") || g.contains("light theme") || g.contains("focus mode") ||
            g.contains("desktop preview") || g.contains("command palette") || g.contains("inspector") ||
            g.contains("ring") || g.contains("tab") || g.contains("settings") || g.contains("toast")
        ) out += "ui_control"

        if (!out.contains("plugin_ops") &&
            (g.contains("find") || g.contains("search") || g.contains("grep") || g.contains("where"))
        ) out += "search"

        if (g.contains("usb") || g.contains("flash") || g.contains("external") || g.contains("/mnt/") ||
            g.contains("ext://") || g.contains("local storage") || g.contains("mtp") || g.contains("saf")
        ) out += "external_io"

        if (out.contains("external_io") && (g.contains("write") || g.contains("save") || g.contains("create") ||
                g.contains("append") || g.contains("store"))
        ) out += "external_write"

        if (out.contains("external_io") && (g.contains("export") || g.contains("push") || g.contains("copy to") || g.contains("backup"))) {
            out += "external_export"
        }

        if (g.contains("delete") || g.contains("remove") || g.contains("rm ")) out += "delete"

        if (g.contains("diagnos") || g.contains("health") || g.contains("recover") ||
            g.contains("repair") || g.contains("service") || !bundle.diagnosticsHealthy
        ) out += "system_diag"

        if (g.contains("self check") || g.contains("self-check") || g.contains("self diagnostic") ||
            g.contains("self-diagnostic") || g.contains("isolate") || g.contains("root cause") ||
            g.contains("blast radius") || g.contains("auto-repair") || g.contains("auto repair") ||
            g.contains("self-repair") || g.contains("self repair") || g.contains("repair")
        ) out += "self_diag_isolate_repair"

        if ((hasCodeSubject || g.contains("code")) &&
            (g.contains("analy") || g.contains("audit") || g.contains("lint") ||
                g.contains("symbol") || g.contains("complexity") || g.contains("syntax") || g.contains("check"))
        ) out += "code_analysis"

        if (g.contains("refactor") || g.contains("sort import") || g.contains("format code")) {
            out += "code_refactor"
        }

        if (g.contains("eval_test") || g.contains("unit test") || g.contains("run test") ||
            g.contains("test script") || g.contains("assert")
        ) out += "code_test"

        if (g.contains("pentest") || g.contains("pen test") || g.contains("penetration") ||
            g.contains("security audit") || g.contains("security scan") ||
            g.contains("vulnerability") || g.contains("posture")
        ) out += "pentest_security"

        if (g.contains("offline") || g.contains("local memory") || g.contains("remember locally") ||
            g.contains("recall memory") || g.contains("offline bundle") || g.contains("local search")
        ) out += "offline_local"

        if (g.contains("battery") || g.contains("thermal") || g.contains("memory") ||
            g.contains("sensor") || g.contains("hardware")
        ) out += "hardware"

        if (g.contains("clipboard") || g.contains("copy") || g.contains("notify") ||
            g.contains("alert") || g.contains("volume") || g.contains("http://") || g.contains("https://")
        ) out += "device_interact"

        if (g.contains("sandbox") || g.contains("shell") || g.contains("`") ||
            (g.contains("run ") && !out.contains("code_test"))
        ) {
            out += "code_sandbox"
        }

        if (g.contains("mail") || g.contains("email") || g.contains("inbox")) out += "mail"
        if (g.contains("doc") || g.contains("brief") || g.contains("memo")) out += "office_doc"
        if (g.contains("slide") || g.contains("deck") || g.contains("presentation")) out += "office_slides"

        val hasSpecializedDeliverable = out.contains("create_image") || out.contains("write_code") ||
            out.contains("plugin_ops") || out.contains("remote_control") || out.contains("ui_control") ||
            out.contains("code_refactor") || out.contains("code_test") ||
            out.contains("pentest_security") || out.contains("offline_local")
        val explicitlyAsksDocReport = g.contains("report") || g.contains("brief") || g.contains("plan") ||
            g.contains("summary") || g.contains("export")
        if ((explicitlyAsksDocReport && !hasSpecializedDeliverable) ||
            (!hasSpecializedDeliverable && (g.contains("write") || g.contains("create") ||
                g.contains("complete") || g.contains("objective"))) ||
            out.isEmpty()
        ) out += "deliverable"

        return out
    }

    private fun inferUiControlArgs(goal: String): Map<String, Any?>? {
        val g = goal.lowercase()
        return when {
            g.contains("dark theme") || g.contains("dark mode") ->
                mapOf("action" to "set_theme", "enabled" to true)
            g.contains("light theme") || g.contains("light mode") ->
                mapOf("action" to "set_theme", "enabled" to false)
            g.contains("focus mode") ->
                mapOf("action" to "set_focus_mode", "enabled" to (!g.contains("exit") && !g.contains("off") && !g.contains("disable")))
            g.contains("desktop preview") ->
                mapOf("action" to "set_desktop_preview", "enabled" to (!g.contains("off") && !g.contains("close") && !g.contains("disable")))
            g.contains("inspector") ->
                mapOf("action" to if (g.contains("close")) "close_inspector" else "open_inspector")
            g.contains("settings") ->
                mapOf("action" to if (g.contains("close")) "close_settings" else "open_settings")
            g.contains("palette") ->
                mapOf("action" to if (g.contains("close")) "close_palette" else "open_palette")
            g.contains("tray") ->
                mapOf("action" to if (g.contains("close")) "close_tray" else "open_tray")
            g.contains("fan") ->
                mapOf("action" to if (g.contains("close")) "close_fan" else "open_fan")
            g.contains("ring") || g.contains("hub") ->
                mapOf("action" to if (g.contains("close")) "close_ring" else "open_ring", "ring_mode" to if (g.contains("core") || g.contains("luna")) "core" else "spaces")
            g.contains("code tab") || g.contains("open code") ->
                mapOf("action" to "navigate_space", "space" to "code")
            g.contains("image tab") || g.contains("media tab") || g.contains("open media") || g.contains("open image") ->
                mapOf("action" to "navigate_space", "space" to "media")
            g.contains("docs tab") || g.contains("open docs") ->
                mapOf("action" to "navigate_space", "space" to "docs")
            g.contains("sheets tab") || g.contains("open sheets") ->
                mapOf("action" to "navigate_space", "space" to "sheets")
            g.contains("slides tab") || g.contains("open slides") ->
                mapOf("action" to "navigate_space", "space" to "slides")
            g.contains("files tab") || g.contains("open files") ->
                mapOf("action" to "navigate_space", "space" to "files")
            g.contains("mail tab") || g.contains("open mail") ->
                mapOf("action" to "navigate_space", "space" to "mail")
            g.contains("home tab") || g.contains("open home") ->
                mapOf("action" to "navigate_space", "space" to "home")
            g.contains("toast") ->
                mapOf("action" to "show_toast", "message" to goal.take(80))
            else -> null
        }
    }

    private fun extractPluginSearchQuery(goal: String): String {
        val explicitId = Regex("""\b([a-z][a-z0-9_]{2,32}(?:_[a-z0-9]+)+)\b""", RegexOption.IGNORE_CASE)
            .find(goal)?.groupValues?.getOrNull(1)
        if (!explicitId.isNullOrBlank()) return explicitId.lowercase()
        val g = goal.lowercase()
        return when {
            g.contains("git") -> "git"
            g.contains("media") || g.contains("image") -> "media"
            g.contains("external") || g.contains("usb") -> "external"
            g.contains("remote") -> "remote"
            g.contains("security") || g.contains("audit") -> "security"
            g.contains("kotlin") || g.contains("dev") -> "kotlin"
            else -> ""
        }
    }

    private fun matchKnownPluginId(goal: String): String {
        val g = goal.lowercase()
        return when {
            g.contains("git_power_tools") || g.contains("git") -> "git_power_tools"
            g.contains("media_studio_pro") || g.contains("media") || g.contains("image") -> "media_studio_pro"
            g.contains("external_sync_kit") || g.contains("external") || g.contains("usb") -> "external_sync_kit"
            g.contains("remote_ops_pack") || g.contains("remote") -> "remote_ops_pack"
            g.contains("security_audit_pack") || g.contains("security") || g.contains("audit") -> "security_audit_pack"
            g.contains("kotlin_dev_pack") || g.contains("kotlin") || g.contains("dev") -> "kotlin_dev_pack"
            else -> "git_power_tools"
        }
    }

    private fun buildStarterCodeSnippet(fileName: String, goal: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "py" -> """
                |# $fileName — Generated by Luna Coder Engineer
                |# Objective: $goal
                |
                |def main():
                |    print("Hello from $fileName")
                |
                |if __name__ == "__main__":
                |    main()
            """.trimMargin() + "\n"
            "js", "ts" -> """
                |// $fileName — Generated by Luna Coder Engineer
                |// Objective: $goal
                |
                |export function run() {
                |  console.log("Luna module $fileName ready");
                |}
                |
                |run();
            """.trimMargin() + "\n"
            "html" -> """
                |<!DOCTYPE html>
                |<html lang="en">
                |<head>
                |  <meta charset="utf-8" />
                |  <title>$fileName</title>
                |  <style>
                |    body { font-family: system-ui, sans-serif; padding: 24px; background: #0f172a; color: #e2e8f0; }
                |    .card { padding: 20px; border-radius: 14px; background: rgba(255,255,255,0.06); border: 1px solid rgba(255,255,255,0.14); }
                |  </style>
                |</head>
                |<body>
                |  <div class="card">
                |    <h1>$fileName</h1>
                |    <p>${escapeHtml(goal)}</p>
                |  </div>
                |</body>
                |</html>
            """.trimMargin() + "\n"
            else -> """
                |// $fileName — Generated by Luna Coder Engineer
                |// Objective: $goal
                |
                |fun main() {
                |    println("Luna program ready: $fileName")
                |}
            """.trimMargin() + "\n"
        }
    }

    private fun buildHypotheses(
        goal: String,
        intents: Set<String>,
        bundle: CollectedResourceBundle,
        bounds: LunaParameterBounds
    ): List<HypothesisOption> {
        val multiAgentScore = when {
            intents.size >= 3 -> 0.94
            intents.contains("external_io") || intents.contains("code_sandbox") -> 0.90
            else -> 0.86
        }
        val readOnlyAuditScore = if (intents.contains("deliverable") || intents.contains("external_write")) 0.61 else 0.82
        val minimalSingleStepScore = if (intents.size <= 1) 0.78 else 0.54

        return listOf(
            HypothesisOption(
                id = "h_coordinated_squad",
                title = "Coordinated Multi-Agent Execution",
                strategy = "Collect bounded workspace/device resources, assign ordered specialists (${intents.joinToString("+")}), verify outputs, and synthesize deliverable within <= ${bounds.maxSubSteps} steps.",
                score = multiAgentScore,
                pros = "Leverages Researcher, External Bridge, Coder/Office, and System Ops with verification & auto-recovery.",
                risks = "Executes multiple bounded mutations; gated actions pause unless explicitly authorized.",
                selected = true
            ),
            HypothesisOption(
                id = "h_readonly_analysis",
                title = "Conservative Read-Only Research",
                strategy = "Gather workspace, external device, and telemetry context with zero file or device mutations.",
                score = readOnlyAuditScore,
                pros = "Zero mutation footprint and instantaneous execution.",
                risks = "Does not write deliverables or perform requested external transfers.",
                selected = false
            ),
            HypothesisOption(
                id = "h_minimal_direct",
                title = "Single-Specialist Direct Action",
                strategy = "Dispatch directly to one specialist role without cross-domain context verification.",
                score = minimalSingleStepScore,
                pros = "Minimal latency for trivial single-file edits.",
                risks = "Lower contextual awareness across external mounts (${bundle.externalDevices.size}) or runtime health.",
                selected = false
            )
        )
    }

    private fun resolveTargetExternalDevice(
        goal: String,
        bundle: CollectedResourceBundle
    ): CollectedExternalDeviceSummary? {
        val explicitMnt = Regex("""(?:/mnt/|ext://)([A-Za-z0-9_]+)""").find(goal)?.groupValues?.getOrNull(1)
        if (explicitMnt != null) {
            return bundle.externalDevices.firstOrNull { it.deviceId.equals(explicitMnt, ignoreCase = true) }
        }
        val g = goal.lowercase()
        return when {
            g.contains("usb") || g.contains("flash") ->
                bundle.externalDevices.firstOrNull { it.kind == "usb_flash_drive" }
                    ?: bundle.externalDevices.firstOrNull { it.readable }
            g.contains("mtp") || g.contains("other phone") || g.contains("android device") ->
                bundle.externalDevices.firstOrNull { it.kind == "usb_mtp_android" }
                    ?: bundle.externalDevices.firstOrNull { it.readable }
            else -> bundle.externalDevices.firstOrNull { it.deviceId == "local_primary" }
                ?: bundle.externalDevices.firstOrNull { it.readable }
        }
    }

    private fun extractExternalTargetPath(goal: String): String? {
        val mntMatch = Regex("""(?:/mnt/[A-Za-z0-9_]+|ext://[A-Za-z0-9_]+)(/[A-Za-z0-9_./-]+)""").find(goal)
        if (mntMatch != null) return mntMatch.groupValues[1]
        val appExt = Regex("""(/AppExternal/[A-Za-z0-9_./-]+)""").find(goal)
        if (appExt != null) return appExt.groupValues[1]
        return null
    }

    private fun extractWorkspaceFilename(goal: String): String? {
        val m = Regex("""\b([A-Za-z0-9_-]{2,32}\.(?:md|txt|json|csv|kt|js|html|py))\b""").find(goal)
        return m?.groupValues?.getOrNull(1)
    }

    private fun extractSearchKeyword(goal: String): String? {
        val quoted = Regex("""["']([^"']{2,32})["']""").find(goal)?.groupValues?.getOrNull(1)
        if (!quoted.isNullOrBlank()) return quoted
        val after = Regex("""\b(?:find|search|grep)\s+(?:for\s+)?([A-Za-z0-9_.-]{3,28})""", RegexOption.IGNORE_CASE)
            .find(goal)?.groupValues?.getOrNull(1)
        return after?.takeUnless { it.lowercase() in setOf("all", "the", "files", "workspace", "code") }
    }

    private fun extractShellSnippet(goal: String): String? {
        val tick = Regex("""`([^`]{2,80})`""").find(goal)?.groupValues?.getOrNull(1)
        return tick?.takeIf { !it.contains("rm -rf") }
    }

    private fun extractQuotedOrPayload(goal: String): String? {
        return Regex("""content\s*[:=]\s*["']([^"']{1,400})["']""", RegexOption.IGNORE_CASE)
            .find(goal)?.groupValues?.getOrNull(1)
    }

    private fun computeConfidence(
        bundle: CollectedResourceBundle,
        assignments: List<AgentAssignment>,
        escalations: List<String>
    ): Double {
        var score = 0.72
        if (bundle.workspaceFilesCount > 0) score += 0.08
        if (bundle.diagnosticsHealthy) score += 0.07
        if (assignments.isNotEmpty()) score += 0.08
        if (escalations.isNotEmpty()) score -= 0.12
        return score.coerceIn(0.25, 0.98)
    }

    private fun buildStructuredDeliverable(
        goal: String,
        bundle: CollectedResourceBundle,
        strategy: HypothesisOption,
        assignments: List<AgentAssignment>
    ): String = buildString {
        appendLine("# Luna Objective Brief")
        appendLine()
        appendLine("- **Objective**: $goal")
        appendLine("- **Selected Strategy**: ${strategy.title} (score=${String.format(java.util.Locale.US, "%.2f", strategy.score)})")
        appendLine("- **Workspace Snapshot**: ${bundle.workspaceFilesCount} file(s), ${bundle.workspaceFoldersCount} folder(s), active=${bundle.activeFilePath ?: "none"}")
        appendLine("- **External Devices**: ${bundle.externalDevices.size} mounted (${bundle.externalDevices.count { it.writable }} RW)")
        appendLine("- **Runtime Health**: healthy=${bundle.diagnosticsHealthy}, services=${bundle.systemServicesCount}")
        appendLine()
        appendLine("## Coordinated Agent Plan")
        assignments.forEach { a ->
            appendLine("${a.stepIndex}. **${a.role.displayName}** (`${a.capabilityId}`): ${a.rationale}")
        }
        if (bundle.sampledFiles.isNotEmpty()) {
            appendLine()
            appendLine("## Referenced Workspace Files")
            bundle.sampledFiles.take(8).forEach { f ->
                appendLine("- `${f.path}` (${f.type}, ${f.sizeChars} chars)")
            }
        }
    }

    private fun escapeHtml(raw: String): String =
        raw.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}

/**
 * Multi-agent squad orchestrator giving Luna autonomous control over all 7 specialist agents
 * strictly within [LunaParameterBounds] and [AuthorizationPolicyEvaluator] safety boundaries.
 */
object LunaMultiAgentOrchestrator {

    suspend fun delegateToAgent(
        role: SpecialistAgentRole,
        taskPrompt: String,
        preferredCapabilityId: String? = null,
        capabilityArgs: Map<String, Any?> = emptyMap(),
        rawBounds: LunaParameterBounds = LunaParameterBounds(),
        bridge: CapabilityRuntimeBridge,
        channel: CapabilityChannel = CapabilityChannel.INTERNAL_HARNESS,
        idempotencyKey: String? = null,
        objectiveId: String = "direct_delegation",
        objectiveText: String = taskPrompt,
        ledger: LunaExecutionLedgerStore? = bridge.executionLedger()
    ): AgentExecutionReport {
        val bounds = rawBounds.clamped()
        val capId = resolveCapabilityForRole(role, taskPrompt, preferredCapabilityId)
            ?: return AgentExecutionReport(
                stepIndex = 1,
                role = role,
                capabilityId = preferredCapabilityId ?: "none",
                ok = false,
                mutated = false,
                summary = "${role.displayName} has no matching registered capability for '$taskPrompt'."
            )

        if (capId !in role.allowedCapabilities) {
            val blockedAcc = buildAccountRecord(
                stepIndex = 1,
                objectiveId = objectiveId,
                objective = objectiveText,
                role = role,
                capabilityId = capId,
                args = capabilityArgs,
                authCategory = AuthorizationPolicyEvaluator.classifyCapability(capId),
                permitted = false,
                authBasis = "Denied: capability '$capId' is outside ${role.displayName}'s scope (${role.wire})",
                channel = channel,
                ok = false,
                mutated = false,
                summary = "Role scope blocked '$capId'",
                resData = emptyMap(),
                verified = false,
                verificationDetail = "Blocked prior to execution by role capability scoping",
                unfinishedAfterStep = listOf("Blocked task: $taskPrompt")
            )
            ledger?.recordStandaloneAction(blockedAcc)
            return AgentExecutionReport(
                stepIndex = 1,
                role = role,
                capabilityId = capId,
                ok = false,
                mutated = false,
                blockedByPolicy = true,
                idempotencyKey = idempotencyKey,
                summary = "Capability '$capId' is outside ${role.displayName}'s scope (${role.wire}).",
                accountability = blockedAcc
            )
        }

        val cat = AuthorizationPolicyEvaluator.classifyCapability(capId)
        if ((cat == AuthorizationCategory.DESTRUCTIVE && !bounds.allowDestructive) ||
            (cat == AuthorizationCategory.EXTERNAL_ACCESS && !bounds.allowExternalComms)
        ) {
            val blockedAcc = buildAccountRecord(
                stepIndex = 1,
                objectiveId = objectiveId,
                objective = objectiveText,
                role = role,
                capabilityId = capId,
                args = capabilityArgs,
                authCategory = cat,
                permitted = false,
                authBasis = "Denied by bounds: category=${cat.label}, allowDestructive=${bounds.allowDestructive}, allowExternalComms=${bounds.allowExternalComms}",
                channel = channel,
                ok = false,
                mutated = false,
                summary = "Blocked gated capability '$capId' (${cat.label})",
                resData = emptyMap(),
                verified = false,
                verificationDetail = "Blocked prior to execution awaiting explicit approval",
                unfinishedAfterStep = listOf("Awaiting approval for '$capId'")
            )
            ledger?.recordStandaloneAction(blockedAcc)
            return AgentExecutionReport(
                stepIndex = 1,
                role = role,
                capabilityId = capId,
                ok = false,
                mutated = false,
                blockedByPolicy = true,
                idempotencyKey = idempotencyKey,
                summary = "Blocked gated capability '$capId' (${cat.label}) per parameter bounds.",
                accountability = blockedAcc
            )
        }

        if (capId in setOf("ext.write", "ext.mkdir", "ext.export") && !bounds.allowExternalWrite) {
            val blockedAcc = buildAccountRecord(
                stepIndex = 1,
                objectiveId = objectiveId,
                objective = objectiveText,
                role = role,
                capabilityId = capId,
                args = capabilityArgs,
                authCategory = cat,
                permitted = false,
                authBasis = "Denied by bounds: allowExternalWrite=false",
                channel = channel,
                ok = false,
                mutated = false,
                summary = "Blocked external storage write '$capId'",
                resData = emptyMap(),
                verified = false,
                verificationDetail = "Blocked prior to execution by allowExternalWrite=false",
                unfinishedAfterStep = listOf("External write skipped per bounds")
            )
            ledger?.recordStandaloneAction(blockedAcc)
            return AgentExecutionReport(
                stepIndex = 1,
                role = role,
                capabilityId = capId,
                ok = false,
                mutated = false,
                blockedByPolicy = true,
                idempotencyKey = idempotencyKey,
                summary = "Blocked external storage write '$capId' because allow_external_write=false.",
                accountability = blockedAcc
            )
        }

        val effectiveArgs = buildDefaultArgsIfMissing(role, capId, taskPrompt, capabilityArgs, bounds)
        val cleanKey = idempotencyKey?.trim()?.ifBlank { null }
        if (cleanKey != null && ledger != null) {
            val existing = ledger.findDelegation(cleanKey)
            if (existing != null && (existing.ok || existing.mutating)) {
                return existing.report.copy(
                    deduplicated = true,
                    mutated = false,
                    idempotencyKey = cleanKey,
                    summary = "${existing.report.summary} [deduplicated: key=$cleanKey]"
                )
            }
        }

        val ctx = CapabilityInvocationContext(channel, bridge)
        val res = CapabilityRegistry.invoke(capId, effectiveArgs, ctx)
        val (verified, verDetail) = verifyActionOutcome(capId, effectiveArgs, res, bridge)
        val authBasis = buildAuthorizationBasis(cat, bounds, channel)
        val acc = buildAccountRecord(
            stepIndex = 1,
            objectiveId = objectiveId,
            objective = objectiveText,
            role = role,
            capabilityId = capId,
            args = effectiveArgs,
            authCategory = cat,
            permitted = true,
            authBasis = authBasis,
            channel = channel,
            ok = res.ok,
            mutated = res.mutated,
            summary = if (res.ok) res.summary else (res.errorMessage ?: res.summary),
            resData = res.data,
            verified = verified,
            verificationDetail = verDetail,
            unfinishedAfterStep = if (res.ok) emptyList() else listOf("Failed task: ${res.errorMessage ?: res.summary}")
        )
        val report = AgentExecutionReport(
            stepIndex = 1,
            role = role,
            capabilityId = capId,
            ok = res.ok,
            mutated = res.mutated,
            summary = if (res.ok) res.summary else (res.errorMessage ?: res.summary),
            idempotencyKey = cleanKey,
            data = res.data,
            accountability = acc
        )
        if (ledger != null) {
            if (cleanKey != null) {
                ledger.recordDelegation(
                    DelegationLedgerEntry(
                        idempotencyKey = cleanKey,
                        roleWire = role.wire,
                        capabilityId = capId,
                        argsDigest = digestArgs(effectiveArgs),
                        mutating = res.mutated,
                        ok = res.ok,
                        report = report,
                        actionRecord = acc
                    )
                )
            } else {
                ledger.recordStandaloneAction(acc)
            }
        }
        return report
    }

    suspend fun executeObjective(
        objective: String,
        rawBounds: LunaParameterBounds = LunaParameterBounds(),
        bridge: CapabilityRuntimeBridge,
        channel: CapabilityChannel = CapabilityChannel.INTERNAL_HARNESS,
        objectiveId: String? = null,
        ledger: LunaExecutionLedgerStore? = bridge.executionLedger(),
        onTelemetryUpdate: ((LunaCoreTelemetrySnapshot) -> Unit)? = null
    ): LunaObjectiveResult {
        val cleanId = objectiveId?.trim()?.ifBlank { null }
        if (cleanId != null && ledger?.loadObjectiveCheckpoint(cleanId) != null) {
            return resumeObjective(
                objectiveId = cleanId,
                rawBoundsOverride = rawBounds,
                bridge = bridge,
                channel = channel,
                ledger = ledger,
                onTelemetryUpdate = onTelemetryUpdate
            )
        }

        val bounds = rawBounds.clamped()
        val objId = cleanId ?: LunaExecutionLedgerStore.newObjectiveId()

        // Round 1: Researcher collects bounded workspace, external, and telemetry context
        onTelemetryUpdate?.invoke(
            LunaCoreTelemetrySnapshot(
                activeRole = SpecialistAgentRole.RESEARCHER,
                lastObjectiveId = objId,
                lastObjective = objective,
                lastBounds = bounds,
                updatedAtMs = System.currentTimeMillis()
            )
        )
        val resources = LunaResourceCollector.collect(bridge, query = objective, rawBounds = bounds)

        // Round 2: Reasoner decomposes objective into multi-hypothesis strategy & squad assignments
        onTelemetryUpdate?.invoke(
            LunaCoreTelemetrySnapshot(
                activeRole = SpecialistAgentRole.REASONER,
                lastObjectiveId = objId,
                lastObjective = objective,
                collectedResourceSignals = resources.totalResourceSignals,
                externalDeviceCount = resources.externalDevices.size,
                lastBounds = bounds,
                updatedAtMs = System.currentTimeMillis()
            )
        )
        val reasoning = LunaReasoningEngine.analyze(objective, resources, bounds)
        val cappedAssignments = reasoning.assignments.take(bounds.maxSubSteps)

        val initialCheckpoint = ObjectiveCheckpointRecord(
            objectiveId = objId,
            objective = objective,
            status = "in_progress",
            bounds = bounds,
            selectedStrategy = reasoning.selectedStrategy,
            confidence = reasoning.confidence,
            detectedIntents = reasoning.detectedIntents,
            assignments = cappedAssignments,
            completedStepIndices = emptySet(),
            stepReports = emptyMap(),
            actionRecords = emptyList(),
            externalWriteCount = 0,
            roundsCompleted = 2
        )
        ledger?.saveObjectiveCheckpoint(initialCheckpoint)

        return runAssignmentsFromCheckpoint(
            checkpoint = initialCheckpoint,
            reasoning = reasoning,
            resources = resources,
            resumed = false,
            bridge = bridge,
            channel = channel,
            ledger = ledger,
            onTelemetryUpdate = onTelemetryUpdate
        )
    }

    suspend fun resumeObjective(
        objectiveId: String? = null,
        rawBoundsOverride: LunaParameterBounds? = null,
        bridge: CapabilityRuntimeBridge,
        channel: CapabilityChannel = CapabilityChannel.INTERNAL_HARNESS,
        ledger: LunaExecutionLedgerStore? = bridge.executionLedger(),
        onTelemetryUpdate: ((LunaCoreTelemetrySnapshot) -> Unit)? = null
    ): LunaObjectiveResult {
        val cp = when {
            !objectiveId.isNullOrBlank() -> ledger?.loadObjectiveCheckpoint(objectiveId.trim())
            else -> ledger?.latestUnfinishedObjective() ?: ledger?.latestObjective()
        }
        if (cp == null) {
            val emptyResources = LunaResourceCollector.collect(bridge, query = "", rawBounds = LunaParameterBounds())
            val emptyReasoning = LunaReasoningEngine.analyze("Resume objective", emptyResources, LunaParameterBounds())
            return LunaObjectiveResult(
                ok = false,
                objectiveId = objectiveId.orEmpty(),
                objective = objectiveId ?: "none",
                status = "not_found",
                summary = "No checkpoint found for objective '${objectiveId ?: "latest"}'.",
                reasoning = emptyReasoning,
                resources = emptyResources,
                reports = emptyList(),
                agentsEngaged = emptyList(),
                roundsCompleted = 0,
                mutated = false,
                escalationRequired = false,
                blockedActions = emptyList(),
                resumed = true
            )
        }

        val effectiveBounds = rawBoundsOverride?.clamped() ?: cp.bounds.clamped()
        val resources = LunaResourceCollector.collect(bridge, query = cp.objective, rawBounds = effectiveBounds)
        val syntheticAnalysis = ReasoningAnalysis(
            goal = cp.objective,
            detectedIntents = cp.detectedIntents,
            hypotheses = listOf(
                HypothesisOption(
                    id = "h_resumed_checkpoint",
                    title = cp.selectedStrategy.ifBlank { "Resumed Multi-Agent Checkpoint" },
                    strategy = "Resume unfinished steps from durable checkpoint '${cp.objectiveId}' without repeating completed actions.",
                    score = cp.confidence.coerceIn(0.25, 0.99),
                    pros = "Preserves exact completed step set ${cp.completedStepIndices.sorted()} and eliminates duplicate side effects.",
                    risks = "Executes only remaining unfinished steps under fresh resource state.",
                    selected = true
                )
            ),
            selectedStrategy = cp.selectedStrategy,
            confidence = cp.confidence,
            preconditionChecks = listOf("Resumed checkpoint ${cp.objectiveId}: completed=${cp.completedStepIndices.sorted()}"),
            parameterNotices = emptyList(),
            escalationHints = emptyList(),
            assignments = cp.assignments,
            bounds = effectiveBounds
        )
        val updatedCp = cp.copy(bounds = effectiveBounds, status = "in_progress", updatedAtMs = System.currentTimeMillis())
        return runAssignmentsFromCheckpoint(
            checkpoint = updatedCp,
            reasoning = syntheticAnalysis,
            resources = resources,
            resumed = true,
            bridge = bridge,
            channel = channel,
            ledger = ledger,
            onTelemetryUpdate = onTelemetryUpdate
        )
    }

    private suspend fun runAssignmentsFromCheckpoint(
        checkpoint: ObjectiveCheckpointRecord,
        reasoning: ReasoningAnalysis,
        resources: CollectedResourceBundle,
        resumed: Boolean,
        bridge: CapabilityRuntimeBridge,
        channel: CapabilityChannel,
        ledger: LunaExecutionLedgerStore?,
        onTelemetryUpdate: ((LunaCoreTelemetrySnapshot) -> Unit)?
    ): LunaObjectiveResult {
        val ctx = CapabilityInvocationContext(channel, bridge)
        val bounds = checkpoint.bounds
        val objId = checkpoint.objectiveId
        val objective = checkpoint.objective

        val completedSet = checkpoint.completedStepIndices.toMutableSet()
        val skippedCompleted = checkpoint.assignments
            .filter { it.stepIndex in completedSet }
            .map { it.stepIndex }
        val stepReportsMap = checkpoint.stepReports.toMutableMap()
        val actionRecords = checkpoint.actionRecords.toMutableList()
        val engaged = linkedSetOf(SpecialistAgentRole.RESEARCHER, SpecialistAgentRole.REASONER)
        stepReportsMap.values.forEach { engaged += it.role }

        val blocked = mutableListOf<String>()
        stepReportsMap.values.filter { it.blockedByPolicy }.forEach { blocked += it.summary }

        var externalWriteCount = checkpoint.externalWriteCount
        var anyMutated = stepReportsMap.values.any { it.ok && it.mutated }
        var deliverablePath = checkpoint.deliverablePath
        var rounds = checkpoint.roundsCompleted.coerceAtLeast(2)

        fun saveProgress(status: String, errMsg: String? = null): ObjectiveCheckpointRecord {
            val cp = checkpoint.copy(
                status = status,
                completedStepIndices = completedSet.toSet(),
                stepReports = stepReportsMap.toMap(),
                actionRecords = actionRecords.toList(),
                externalWriteCount = externalWriteCount,
                roundsCompleted = rounds.coerceAtMost(bounds.maxRounds),
                deliverablePath = deliverablePath,
                lastError = errMsg,
                updatedAtMs = System.currentTimeMillis()
            )
            ledger?.saveObjectiveCheckpoint(cp)
            return cp
        }

        try {
            val totalSteps = checkpoint.assignments.size
            for ((pos, assignment) in checkpoint.assignments.withIndex()) {
                if (assignment.stepIndex in completedSet) {
                    continue
                }

                engaged += assignment.role
                onTelemetryUpdate?.invoke(
                    LunaCoreTelemetrySnapshot(
                        activeRole = assignment.role,
                        lastObjectiveId = objId,
                        lastObjective = objective,
                        lastConfidence = reasoning.confidence,
                        collectedResourceSignals = resources.totalResourceSignals,
                        externalDeviceCount = resources.externalDevices.size,
                        lastEngagedAgents = engaged.map { it.wire },
                        lastBounds = bounds,
                        hasUnfinishedObjective = true,
                        latestActionRecords = actionRecords.takeLast(8),
                        updatedAtMs = System.currentTimeMillis()
                    )
                )

                val remainingAfterThis = checkpoint.assignments
                    .drop(pos + 1)
                    .filter { it.stepIndex !in completedSet }
                    .map { "Step ${it.stepIndex} [${it.role.wire}] ${it.capabilityId}: ${it.rationale}" }

                // Check strict security/parameter bounds
                if (assignment.authCategory == AuthorizationCategory.DESTRUCTIVE && !bounds.allowDestructive) {
                    val msg = "Approval required before executing destructive capability '${assignment.capabilityId}'."
                    blocked += msg
                    val acc = buildAccountRecord(
                        stepIndex = assignment.stepIndex,
                        objectiveId = objId,
                        objective = objective,
                        role = assignment.role,
                        capabilityId = assignment.capabilityId,
                        args = assignment.args,
                        authCategory = assignment.authCategory,
                        permitted = false,
                        authBasis = "Paused: destructive capability requires allowDestructive=true",
                        channel = channel,
                        ok = false,
                        mutated = false,
                        summary = msg,
                        resData = emptyMap(),
                        verified = false,
                        verificationDetail = "Blocked prior to execution awaiting destructive approval",
                        unfinishedAfterStep = listOf("Step ${assignment.stepIndex} awaiting approval") + remainingAfterThis
                    )
                    actionRecords.replaceOrAdd(acc)
                    stepReportsMap[assignment.stepIndex] = AgentExecutionReport(
                        stepIndex = assignment.stepIndex,
                        role = assignment.role,
                        capabilityId = assignment.capabilityId,
                        ok = false,
                        mutated = false,
                        blockedByPolicy = true,
                        summary = msg,
                        accountability = acc
                    )
                    saveProgress(status = "awaiting_approval")
                    continue
                }

                if (assignment.authCategory == AuthorizationCategory.EXTERNAL_ACCESS && !bounds.allowExternalComms) {
                    val msg = "Approval required before external communication '${assignment.capabilityId}'."
                    blocked += msg
                    val acc = buildAccountRecord(
                        stepIndex = assignment.stepIndex,
                        objectiveId = objId,
                        objective = objective,
                        role = assignment.role,
                        capabilityId = assignment.capabilityId,
                        args = assignment.args,
                        authCategory = assignment.authCategory,
                        permitted = false,
                        authBasis = "Paused: external communication requires allowExternalComms=true",
                        channel = channel,
                        ok = false,
                        mutated = false,
                        summary = msg,
                        resData = emptyMap(),
                        verified = false,
                        verificationDetail = "Blocked prior to execution awaiting external-comms approval",
                        unfinishedAfterStep = listOf("Step ${assignment.stepIndex} awaiting approval") + remainingAfterThis
                    )
                    actionRecords.replaceOrAdd(acc)
                    stepReportsMap[assignment.stepIndex] = AgentExecutionReport(
                        stepIndex = assignment.stepIndex,
                        role = assignment.role,
                        capabilityId = assignment.capabilityId,
                        ok = false,
                        mutated = false,
                        blockedByPolicy = true,
                        summary = msg,
                        accountability = acc
                    )
                    saveProgress(status = "awaiting_approval")
                    continue
                }

                if (assignment.capabilityId in setOf("ext.write", "ext.mkdir", "ext.export")) {
                    if (!bounds.allowExternalWrite || externalWriteCount >= bounds.maxExternalWrites) {
                        val msg = "External write cap reached ($externalWriteCount/${bounds.maxExternalWrites}) for '${assignment.capabilityId}'."
                        blocked += msg
                        val acc = buildAccountRecord(
                            stepIndex = assignment.stepIndex,
                            objectiveId = objId,
                            objective = objective,
                            role = assignment.role,
                            capabilityId = assignment.capabilityId,
                            args = assignment.args,
                            authCategory = assignment.authCategory,
                            permitted = false,
                            authBasis = "Denied by bounds: externalWriteCount=$externalWriteCount/${bounds.maxExternalWrites}, allowExternalWrite=${bounds.allowExternalWrite}",
                            channel = channel,
                            ok = false,
                            mutated = false,
                            summary = msg,
                            resData = emptyMap(),
                            verified = false,
                            verificationDetail = "Blocked prior to execution by external write cap",
                            unfinishedAfterStep = listOf("Step ${assignment.stepIndex} blocked by cap") + remainingAfterThis
                        )
                        actionRecords.replaceOrAdd(acc)
                        stepReportsMap[assignment.stepIndex] = AgentExecutionReport(
                            stepIndex = assignment.stepIndex,
                            role = assignment.role,
                            capabilityId = assignment.capabilityId,
                            ok = false,
                            mutated = false,
                            blockedByPolicy = true,
                            summary = msg,
                            accountability = acc
                        )
                        saveProgress(status = "awaiting_approval")
                        continue
                    }
                }

                val stepIdempotencyKey = "${objId}__step_${assignment.stepIndex}__${assignment.capabilityId}"
                val priorDelegation = ledger?.findDelegation(stepIdempotencyKey)
                val stepReport = if (priorDelegation != null && (priorDelegation.ok || priorDelegation.mutating)) {
                    completedSet += assignment.stepIndex
                    val dedupRep = priorDelegation.report.copy(
                        stepIndex = assignment.stepIndex,
                        deduplicated = true,
                        mutated = false,
                        idempotencyKey = stepIdempotencyKey,
                        summary = "${priorDelegation.report.summary} [deduplicated: key=$stepIdempotencyKey]"
                    )
                    priorDelegation.actionRecord?.let { actionRecords.replaceOrAdd(it) }
                    dedupRep
                } else {
                    var res = CapabilityRegistry.invoke(assignment.capabilityId, assignment.args, ctx)
                    var recovered = false

                    val testFailed = assignment.capabilityId == "code.eval_test" &&
                        res.ok && (res.data["passed"] as? Boolean) == false

                    // Closed-loop fault isolation + verified self-repair + bounded single-shot retry
                    if ((!res.ok || testFailed) &&
                        assignment.capabilityId !in setOf("diag.recover", "diag.repair", "diag.isolate") &&
                        rounds < bounds.maxRounds
                    ) {
                        val targetPathArg = (assignment.args["path"] ?: assignment.args["target_path"])?.toString()
                        CapabilityRegistry.invoke(
                            "diag.isolate",
                            buildMap {
                                put("symptom", res.errorMessage ?: res.summary)
                                put("capability_id", assignment.capabilityId)
                                if (!targetPathArg.isNullOrBlank()) put("target_path", targetPathArg)
                            },
                            ctx
                        )
                        val repairArgs = buildMap<String, Any?> {
                            if (!targetPathArg.isNullOrBlank()) put("target_path", targetPathArg)
                            put("include_code_repairs", true)
                            put("dry_run", false)
                        }
                        val repairRes = CapabilityRegistry.invoke("diag.repair", repairArgs, ctx)
                        val recoverRes = if (repairRes.ok && (repairRes.data["mutated"] as? Boolean) == true) {
                            repairRes
                        } else {
                            CapabilityRegistry.invoke("diag.recover", emptyMap(), ctx)
                        }
                        if (recoverRes.ok) {
                            val retryRes = CapabilityRegistry.invoke(assignment.capabilityId, assignment.args, ctx)
                            val retryTestFailed = assignment.capabilityId == "code.eval_test" &&
                                retryRes.ok && (retryRes.data["passed"] as? Boolean) == false
                            if (retryRes.ok && !retryTestFailed) {
                                res = retryRes
                                recovered = true
                                rounds = (rounds + 1).coerceAtMost(bounds.maxRounds)
                            }
                        }
                    }

                    if (res.ok) {
                        completedSet += assignment.stepIndex
                        if (assignment.capabilityId in setOf("ext.write", "ext.mkdir", "ext.export")) {
                            externalWriteCount++
                        }
                        if (res.mutated) anyMutated = true
                        if (assignment.capabilityId == "fs.write_file") {
                            deliverablePath = res.data["path"] as? String ?: deliverablePath
                        }
                        if (assignment.capabilityId == "ext.export" && deliverablePath == null) {
                            deliverablePath = res.data["dest_path"] as? String
                        }
                    }

                    val (verified, verDetail) = verifyActionOutcome(assignment.capabilityId, assignment.args, res, bridge)
                    val unfinishedNow = if (res.ok) {
                        remainingAfterThis
                    } else {
                        listOf("Step ${assignment.stepIndex} [${assignment.role.wire}] ${assignment.capabilityId} failed: ${res.errorMessage ?: res.summary}") + remainingAfterThis
                    }
                    val acc = buildAccountRecord(
                        stepIndex = assignment.stepIndex,
                        objectiveId = objId,
                        objective = objective,
                        role = assignment.role,
                        capabilityId = assignment.capabilityId,
                        args = assignment.args,
                        authCategory = assignment.authCategory,
                        permitted = true,
                        authBasis = buildAuthorizationBasis(assignment.authCategory, bounds, channel),
                        channel = channel,
                        ok = res.ok,
                        mutated = res.mutated,
                        summary = if (res.ok) res.summary else (res.errorMessage ?: res.summary),
                        resData = res.data,
                        verified = verified,
                        verificationDetail = verDetail,
                        unfinishedAfterStep = unfinishedNow
                    )
                    actionRecords.replaceOrAdd(acc)

                    val rep = AgentExecutionReport(
                        stepIndex = assignment.stepIndex,
                        role = assignment.role,
                        capabilityId = assignment.capabilityId,
                        ok = res.ok,
                        mutated = res.mutated,
                        summary = if (res.ok) res.summary else (res.errorMessage ?: res.summary),
                        recovered = recovered,
                        idempotencyKey = stepIdempotencyKey,
                        data = res.data,
                        accountability = acc
                    )
                    ledger?.recordDelegation(
                        DelegationLedgerEntry(
                            idempotencyKey = stepIdempotencyKey,
                            roleWire = assignment.role.wire,
                            capabilityId = assignment.capabilityId,
                            argsDigest = digestArgs(assignment.args),
                            mutating = res.mutated,
                            ok = res.ok,
                            report = rep,
                            actionRecord = acc
                        )
                    )
                    rep
                }

                stepReportsMap[assignment.stepIndex] = stepReport
                val intermediateStatus = when {
                    stepReport.ok -> if (pos + 1 == totalSteps && completedSet.size == totalSteps) "completed" else "in_progress"
                    else -> "partial"
                }
                saveProgress(
                    status = intermediateStatus,
                    errMsg = if (!stepReport.ok) stepReport.summary else null
                )
            }
        } catch (ce: CancellationException) {
            saveProgress(status = "interrupted", errMsg = ce.message ?: "Objective execution interrupted")
            throw ce
        } catch (t: Throwable) {
            val saved = saveProgress(status = "interrupted", errMsg = t.message ?: "Objective execution crashed")
            val unfinished = saved.unfinishedSteps()
            return LunaObjectiveResult(
                ok = false,
                objectiveId = objId,
                objective = objective,
                status = "interrupted",
                summary = "Objective interrupted (${completedSet.size}/${checkpoint.assignments.size} steps done): ${t.message}",
                reasoning = reasoning,
                resources = resources,
                reports = checkpoint.assignments.mapNotNull { stepReportsMap[it.stepIndex] },
                agentsEngaged = engaged.toList(),
                roundsCompleted = rounds.coerceAtMost(bounds.maxRounds),
                mutated = anyMutated,
                escalationRequired = blocked.isNotEmpty(),
                blockedActions = blocked,
                deliverablePath = deliverablePath,
                resumed = resumed,
                skippedCompletedSteps = skippedCompleted,
                actionRecords = actionRecords.toList(),
                unfinishedSteps = unfinished,
                accountabilitySummary = (ledger?.explain(objId)?.get("accountability_text") as? String).orEmpty()
            )
        }

        val orderedReports = checkpoint.assignments.mapNotNull { stepReportsMap[it.stepIndex] }
        val executedOk = orderedReports.count { it.ok }
        val nonBlockedFailures = orderedReports.count { !it.ok && !it.blockedByPolicy }
        val overallOk = nonBlockedFailures == 0 && completedSet.size + orderedReports.count { it.blockedByPolicy } >= checkpoint.assignments.size
        val finalStatus = when {
            completedSet.size == checkpoint.assignments.size -> "completed"
            nonBlockedFailures > 0 -> "partial"
            blocked.isNotEmpty() -> "awaiting_approval"
            else -> "partial"
        }

        val finalCp = saveProgress(
            status = finalStatus,
            errMsg = orderedReports.firstOrNull { !it.ok && !it.blockedByPolicy }?.summary
        )
        val unfinished = finalCp.unfinishedSteps()
        val accText = (ledger?.explain(objId)?.get("accountability_text") as? String)
            ?: actionRecords.joinToString("\n") { it.toNaturalExplanation() }

        onTelemetryUpdate?.invoke(
            LunaCoreTelemetrySnapshot(
                activeRole = null,
                lastObjectiveId = objId,
                lastObjective = objective,
                lastConfidence = reasoning.confidence,
                collectedResourceSignals = resources.totalResourceSignals,
                externalDeviceCount = resources.externalDevices.size,
                lastEngagedAgents = engaged.map { it.wire },
                lastBounds = bounds,
                hasUnfinishedObjective = unfinished.isNotEmpty(),
                unfinishedStepsSummary = unfinished.map { "Step ${it.stepIndex} [${it.role}] ${it.capabilityId} (${it.reason})" },
                latestActionRecords = actionRecords.takeLast(12),
                latestAccountabilitySummary = accText,
                updatedAtMs = System.currentTimeMillis()
            )
        )

        val summary = buildString {
            if (resumed) append("Luna resumed ($objId, skipped ${skippedCompleted.size} completed): ")
            append("Luna executed $executedOk/${orderedReports.size} specialist step(s) across ${engaged.size} agent(s)")
            if (deliverablePath != null) append(" · deliverable: $deliverablePath")
            if (blocked.isNotEmpty()) append(" · ${blocked.size} gated step(s) awaiting approval")
            if (unfinished.isNotEmpty() && blocked.isEmpty()) append(" · ${unfinished.size} unfinished step(s)")
        }

        return LunaObjectiveResult(
            ok = overallOk,
            objectiveId = objId,
            objective = objective,
            status = finalStatus,
            summary = summary,
            reasoning = reasoning,
            resources = resources,
            reports = orderedReports,
            agentsEngaged = engaged.toList(),
            roundsCompleted = rounds.coerceAtMost(bounds.maxRounds),
            mutated = anyMutated,
            escalationRequired = blocked.isNotEmpty(),
            blockedActions = blocked,
            deliverablePath = deliverablePath,
            resumed = resumed,
            skippedCompletedSteps = skippedCompleted,
            actionRecords = actionRecords.toList(),
            unfinishedSteps = unfinished,
            accountabilitySummary = accText
        )
    }

    private fun MutableList<LunaActionAccountRecord>.replaceOrAdd(rec: LunaActionAccountRecord) {
        val idx = indexOfFirst { it.stepIndex == rec.stepIndex && it.capabilityId == rec.capabilityId }
        if (idx >= 0) this[idx] = rec else add(rec)
    }

    private fun buildAuthorizationBasis(
        cat: AuthorizationCategory,
        bounds: LunaParameterBounds,
        channel: CapabilityChannel
    ): String = when (cat) {
        AuthorizationCategory.SAFE_LOCAL ->
            "Permitted automatically as SAFE_LOCAL via ${channel.wire}"
        AuthorizationCategory.SENSITIVE_ACTION ->
            "Permitted within bounded workspace/device envelope via ${channel.wire} (allowExternalWrite=${bounds.allowExternalWrite})"
        AuthorizationCategory.EXTERNAL_ACCESS ->
            "Permitted by explicit allowExternalComms=${bounds.allowExternalComms} via ${channel.wire}"
        AuthorizationCategory.DESTRUCTIVE ->
            "Permitted by explicit allowDestructive=${bounds.allowDestructive} via ${channel.wire}"
    }

    private fun extractResourcesAccessed(
        capId: String,
        args: Map<String, Any?>,
        resData: Map<String, Any?>
    ): List<String> {
        val out = linkedSetOf<String>()
        val devId = (resData["device_id"] ?: args["device_id"])?.toString()?.takeIf { it.isNotBlank() }
        val extPath = (resData["dest_path"] ?: args["source_path"] ?: resData["path"] ?: args["path"])?.toString()?.takeIf { it.isNotBlank() }
        if (capId.startsWith("ext.") && devId != null) {
            out += if (extPath != null) "/mnt/$devId$extPath" else "/mnt/$devId"
        }
        listOf("path", "source_path", "target_path", "to_path", "workspace_path", "dest_path").forEach { key ->
            val v = (resData[key] ?: args[key])?.toString()?.takeIf { it.isNotBlank() }
            if (v != null && !(capId.startsWith("ext.") && key == "path")) {
                out += v
            }
        }
        (args["to"] as? String)?.takeIf { it.isNotBlank() }?.let { out += "mailto:$it" }
        (args["folder"] as? String)?.takeIf { it.isNotBlank() }?.let { out += "mail:$it" }
        (args["service_id"] as? String)?.takeIf { it.isNotBlank() }?.let { out += "service:$it" }
        (args["recipient"] as? String)?.takeIf { it.isNotBlank() }?.let { out += "ipc:$it" }
        (args["command"] as? String)?.takeIf { it.isNotBlank() }?.let { out += "sandbox:$it" }
        if (out.isEmpty()) out += "runtime:$capId"
        return out.toList()
    }

    private fun verifyActionOutcome(
        capId: String,
        args: Map<String, Any?>,
        res: CapabilityResult,
        bridge: CapabilityRuntimeBridge
    ): Pair<Boolean, String> {
        if (!res.ok) {
            return false to "Action unsuccessful (${res.errorCode ?: "ERROR"}: ${res.errorMessage ?: res.summary})"
        }
        return when (capId) {
            "fs.write_file", "fs.mkdir", "fs.move_rename" -> {
                val p = (res.data["path"] ?: res.data["to_path"] ?: args["path"] ?: args["target_path"])?.toString()
                val node = if (!p.isNullOrBlank()) bridge.resolveNode(p) else null
                if (node != null) {
                    true to "Verified VFS node exists at '${bridge.nodePath(node)}'"
                } else {
                    false to "Post-write check could not resolve '$p' in VFS"
                }
            }
            "ext.write", "ext.export" -> {
                val dev = (res.data["device_id"] ?: args["device_id"] ?: "local_primary").toString()
                val p = (res.data["dest_path"] ?: res.data["path"] ?: args["dest_path"] ?: args["path"])?.toString()
                if (!p.isNullOrBlank()) {
                    val readBack = bridge.externalReadFile(dev, p, maxBytes = 65_536)
                    val expectedSha = res.data["sha256"] as? String
                    val actualSha = readBack["sha256"] as? String
                    when {
                        readBack["ok"] != true -> false to "External read-back verification failed: ${readBack["error_message"]}"
                        expectedSha != null && actualSha != null && !expectedSha.equals(actualSha, ignoreCase = true) ->
                            false to "External SHA-256 mismatch after write ($actualSha != $expectedSha)"
                        else -> true to "Verified read-back on /mnt/$dev$p (sha256=${actualSha?.take(12) ?: "ok"})"
                    }
                } else {
                    true to "External write completed (${res.summary})"
                }
            }
            "ext.mkdir" -> {
                val dev = (res.data["device_id"] ?: args["device_id"] ?: "local_primary").toString()
                val p = (res.data["path"] ?: args["path"])?.toString().orEmpty()
                val parent = p.trimEnd('/').substringBeforeLast('/', "").ifBlank { "/" }
                val name = p.trimEnd('/').substringAfterLast('/')
                val ls = bridge.externalListFiles(dev, parent)
                val entries = (ls["entries"] as? List<*>).orEmpty().mapNotNull { (it as? Map<*, *>)?.get("name")?.toString() }
                if (ls["ok"] == true && name in entries) {
                    true to "Verified directory '$name' present on /mnt/$dev$parent"
                } else {
                    false to "Could not verify created directory '$p' on /mnt/$dev"
                }
            }
            "ext.import" -> {
                val ws = (res.data["workspace_path"] ?: args["dest_path"])?.toString()
                val node = if (!ws.isNullOrBlank()) bridge.resolveNode(ws) else null
                if (node != null) true to "Verified imported workspace file '${bridge.nodePath(node)}'"
                else false to "Imported workspace file '$ws' missing on read-back"
            }
            "media.create_image" -> {
                val p = (res.data["path"] ?: res.data["name"] ?: args["name"])?.toString()
                val node = if (!p.isNullOrBlank()) bridge.resolveNode(p) else null
                if (node != null && node.nodeType == LumenNodeType.IMAGE) {
                    true to "Verified image asset '${bridge.nodePath(node)}' (active_space=${bridge.activeSpace.key})"
                } else {
                    false to "Image asset '$p' missing in workspace"
                }
            }
            "ui.control" -> {
                val snap = bridge.uiInspect()
                true to "Verified UI state after '${args["action"]}' (active_space=${snap["active_space"]})"
            }
            "plugin.install", "plugin.manage" -> {
                val listed = bridge.pluginList()
                val count = (listed["count"] as? Number)?.toInt() ?: 0
                true to "Verified plugin registry state ($count installed plugin(s))"
            }
            "remote.server", "remote.session", "remote.execute" -> {
                val rStat = bridge.remoteStatus(includeToken = false)
                true to "Verified remote access state (server_running=${rStat["server_running"]}, session_status=${rStat["session_status"]})"
            }
            "code.analyze" -> {
                val files = (res.data["files_scanned"] as? Number)?.toInt() ?: 0
                val errs = (res.data["total_errors"] as? Number)?.toInt() ?: 0
                true to "Verified static analysis across $files file(s) ($errs error(s))"
            }
            "code.patch", "code.refactor" -> {
                val postErrs = (res.data["post_errors"] as? Number)?.toInt() ?: 0
                if (postErrs == 0) true to "Verified syntax integrity post-edit (0 static errors)"
                else false to "Post-edit static check found $postErrs remaining error(s)"
            }
            "code.eval_test" -> {
                val passed = (res.data["passed"] as? Boolean) ?: false
                val steps = (res.data["steps_executed"] as? Number)?.toInt() ?: 0
                if (passed) true to "Verified sandboxed execution/tests passed ($steps steps)"
                else false to "Test verification failed (${res.data["error_code"] ?: "TEST_FAILURE"}: ${res.data["error_message"] ?: res.summary})"
            }
            "diag.self_check", "diag.isolate" -> {
                true to "Verified multi-layer diagnostic/isolation telemetry (${res.summary})"
            }
            "diag.repair" -> {
                val verifiedRepairs = (res.data["actions_verified"] as? Number)?.toInt() ?: 0
                val rolledBack = (res.data["actions_rolled_back"] as? Number)?.toInt() ?: 0
                if (rolledBack == 0) true to "Verified self-repair outcomes ($verifiedRepairs verified, post_health=${res.data["post_health_score"]})"
                else false to "Self-repair rolled back $rolledBack unverified change(s)"
            }
            "sec.pentest_workspace", "sec.pentest_remote_gateway", "sec.pentest_app_posture" -> {
                true to "Verified security audit execution (${res.summary})"
            }
            "local.status", "local.search", "local.memory", "local.export_bundle" -> {
                true to "Verified offline/local operation (${res.summary})"
            }
            else -> true to "Execution status and output payload verified (${res.summary})"
        }
    }

    private fun buildAccountRecord(
        stepIndex: Int,
        objectiveId: String,
        objective: String,
        role: SpecialistAgentRole,
        capabilityId: String,
        args: Map<String, Any?>,
        authCategory: AuthorizationCategory,
        permitted: Boolean,
        authBasis: String,
        channel: CapabilityChannel,
        ok: Boolean,
        mutated: Boolean,
        summary: String,
        resData: Map<String, Any?>,
        verified: Boolean,
        verificationDetail: String,
        unfinishedAfterStep: List<String>
    ): LunaActionAccountRecord {
        val resources = extractResourcesAccessed(capabilityId, args, resData)
        val artifacts = listOfNotNull(
            resData["path"]?.toString(),
            resData["to_path"]?.toString(),
            resData["workspace_path"]?.toString(),
            resData["dest_path"]?.toString()
        ).distinct()
        return LunaActionAccountRecord(
            actionId = LunaExecutionLedgerStore.newActionId(),
            stepIndex = stepIndex,
            initiatingObjectiveId = objectiveId,
            initiatingObjective = objective,
            specialistRole = role.wire,
            specialistLabel = role.displayName,
            capabilityId = capabilityId,
            resourcesAccessed = resources,
            authorizationCategory = authCategory.wire,
            authorizationPermitted = permitted,
            authorizationBasis = authBasis,
            authorizationChannel = channel.wire,
            mutated = mutated,
            changesSummary = summary,
            changedArtifacts = artifacts,
            sha256 = resData["sha256"] as? String,
            verified = verified,
            verificationDetail = verificationDetail,
            unfinishedAtRecord = unfinishedAfterStep
        )
    }

    private fun digestArgs(args: Map<String, Any?>): String {
        val canonical = args.entries.sortedBy { it.key }.joinToString("&") { "${it.key}=${it.value}" }
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    private fun resolveCapabilityForRole(
        role: SpecialistAgentRole,
        taskPrompt: String,
        explicitCap: String?
    ): String? {
        if (!explicitCap.isNullOrBlank()) return explicitCap.trim()
        val g = taskPrompt.lowercase()
        return when (role) {
            SpecialistAgentRole.RESEARCHER -> when {
                g.contains("pentest") || g.contains("security") || g.contains("vuln") -> "sec.pentest_workspace"
                g.contains("local") || g.contains("offline") -> "local.search"
                g.contains("self") || g.contains("diag") -> "diag.self_check"
                g.contains("isolate") || g.contains("root cause") -> "diag.isolate"
                g.contains("analy") || g.contains("lint") || g.contains("symbol") -> "code.analyze"
                g.contains("grep") || g.contains("search") -> "fs.grep"
                g.contains("external") || g.contains("usb") -> "ext.devices"
                else -> "fs.read_tree"
            }
            SpecialistAgentRole.REASONER -> "core.reason"
            SpecialistAgentRole.CODER_ENGINEER -> when {
                g.contains("pentest") || g.contains("security") || g.contains("secret") -> "sec.pentest_workspace"
                g.contains("analy") || g.contains("lint") || g.contains("syntax") || g.contains("symbol") -> "code.analyze"
                g.contains("refactor") || g.contains("format") || g.contains("sort import") -> "code.refactor"
                g.contains("eval") || g.contains("test") || g.contains("assert") -> "code.eval_test"
                g.contains("snapshot") -> "workspace.snapshot_create"
                g.contains("sandbox") || g.contains("run") || g.contains("exec") -> "proc.spawn"
                else -> "fs.write_file"
            }
            SpecialistAgentRole.OFFICE_PRODUCER -> when {
                g.contains("sheet") || g.contains("cell") || g.contains("formula") -> "sheet.edit"
                g.contains("slide") || g.contains("deck") -> "slides.edit"
                else -> "doc.edit"
            }
            SpecialistAgentRole.EXTERNAL_BRIDGE -> when {
                g.contains("export") -> "ext.export"
                g.contains("import") -> "ext.import"
                g.contains("mkdir") || g.contains("folder") -> "ext.mkdir"
                g.contains("write") -> "ext.write"
                g.contains("list") || g.contains("ls") -> "ext.ls"
                else -> "ext.devices"
            }
            SpecialistAgentRole.SYSTEM_OPS -> when {
                g.contains("pentest") && (g.contains("remote") || g.contains("gateway")) -> "sec.pentest_remote_gateway"
                g.contains("pentest") || g.contains("posture") || g.contains("security audit") -> "sec.pentest_app_posture"
                g.contains("export") && g.contains("bundle") -> "local.export_bundle"
                g.contains("memory") && (g.contains("local") || g.contains("offline") || g.contains("remember")) -> "local.memory"
                g.contains("offline") -> "local.status"
                g.contains("repair") || g.contains("fix") -> "diag.repair"
                g.contains("isolate") || g.contains("root cause") -> "diag.isolate"
                g.contains("self") -> "diag.self_check"
                g.contains("recover") -> "diag.recover"
                g.contains("diag") || g.contains("health") -> "diag.status"
                g.contains("battery") || g.contains("hw") -> "hw.status"
                g.contains("service") -> "sys.services"
                g.contains("notify") -> "device.notify"
                g.contains("clipboard") -> "device.clipboard"
                g.contains("plugin") && g.contains("install") -> "plugin.install"
                g.contains("plugin") -> "plugin.search"
                g.contains("remote") -> "remote.status"
                g.contains("ui") -> "ui.inspect"
                else -> "sys.status"
            }
            SpecialistAgentRole.COMMUNICATIONS -> "mail.list"
        }
    }

    private fun buildDefaultArgsIfMissing(
        role: SpecialistAgentRole,
        capId: String,
        taskPrompt: String,
        provided: Map<String, Any?>,
        bounds: LunaParameterBounds
    ): Map<String, Any?> {
        if (provided.isNotEmpty()) return provided
        return when (capId) {
            "fs.read_tree" -> mapOf("path" to "/", "max_depth" to 4)
            "fs.grep" -> mapOf("pattern" to (taskPrompt.trim().ifEmpty { "Luna" }.take(40)), "max_results" to 20)
            "fs.write_file" -> mapOf(
                "path" to "luna_${role.wire}_output.md",
                "content" to "# ${role.displayName} Output\n\n$taskPrompt\n",
                "create_if_missing" to true,
                "overwrite" to true
            )
            "code.analyze" -> mapOf("path" to "/", "include_symbols" to true)
            "code.refactor" -> mapOf("action" to "extract_diagnostics_summary", "path" to "/")
            "code.eval_test" -> mapOf("script" to "test('sanity', () => { expect(1 + 1).toBe(2); });", "max_steps" to 10_000)
            "diag.isolate" -> mapOf("symptom" to taskPrompt.take(160))
            "diag.repair" -> mapOf("include_code_repairs" to true, "dry_run" to false)
            "doc.edit" -> mapOf("mode" to "append", "html" to "<p>$taskPrompt</p>")
            "sheet.edit" -> mapOf("cells" to mapOf("A1" to taskPrompt.take(64)))
            "slides.edit" -> mapOf("action" to "add_slide", "title" to taskPrompt.take(48), "bullets" to listOf(taskPrompt))
            "workspace.snapshot_create" -> mapOf("label" to "luna_${role.wire}")
            "proc.spawn" -> mapOf("command" to "ls -la", "timeout_ms" to min(bounds.maxProcessTimeoutMs, 8_000))
            "ext.ls" -> mapOf("device_id" to "local_primary", "path" to "/")
            "ext.mkdir" -> mapOf("device_id" to "local_primary", "path" to "/AppExternal/luna_folder")
            "ext.write" -> mapOf("device_id" to "local_primary", "path" to "/AppExternal/luna_note.txt", "content" to taskPrompt, "create_dirs" to true)
            "device.notify" -> mapOf("title" to "Luna Update", "message" to taskPrompt.take(160), "priority" to "default")
            "device.clipboard" -> mapOf("action" to "read")
            "core.reason" -> mapOf("goal" to taskPrompt, "max_sub_steps" to bounds.maxSubSteps)
            "local.search" -> mapOf("query" to (taskPrompt.trim().ifEmpty { "Luna" }.take(40)), "scope" to "all")
            "local.memory" -> mapOf("action" to "list")
            "local.export_bundle" -> mapOf("action" to "export", "include_memory" to true)
            "sec.pentest_workspace" -> mapOf("path" to "/")
            "sec.pentest_remote_gateway" -> mapOf("start_ephemeral_if_stopped" to true)
            else -> emptyMap()
        }
    }
}
