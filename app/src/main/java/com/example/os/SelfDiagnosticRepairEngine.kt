package com.example.os

import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.CapabilityRuntimeBridge
import com.example.data.model.LumenNodeType
import com.example.domain.CodeIntelligenceEngine
import com.example.domain.DiagnosticSeverity
import com.example.domain.FormulaEngine
import com.example.domain.LumenDefaults
import com.example.domain.ScriptTestEvaluator
import java.util.UUID

enum class DiagnosticLayer(val wire: String, val label: String) {
    RUNTIME_OS("runtime_os", "OS & Services"),
    WORKSPACE_CODE("workspace_code", "Workspace Code"),
    SPREADSHEET_FORMULAS("spreadsheet_formulas", "Sheet Formulas"),
    ORCHESTRATION("orchestration", "Director & Capabilities"),
    SECURITY("security", "Security & Auth");

    companion object {
        fun fromWire(raw: String?): DiagnosticLayer? =
            entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) }
    }
}

data class DiagnosticFinding(
    val id: String,
    val layer: DiagnosticLayer,
    val severity: DiagnosticSeverity,
    val component: String,
    val rule: String,
    val summary: String,
    val evidence: String,
    val line: Int? = null,
    val repairable: Boolean = false,
    val repairStrategy: String? = null
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "layer" to layer.wire,
        "severity" to severity.wire,
        "component" to component,
        "rule" to rule,
        "summary" to summary,
        "evidence" to evidence,
        "line" to line,
        "repairable" to repairable,
        "repair_strategy" to repairStrategy
    )
}

data class SelfDiagnosticReport(
    val reportId: String,
    val checkedAtMs: Long,
    val overallHealthy: Boolean,
    val healthScore: Int,
    val findingsCount: Int,
    val autoRepairableCount: Int,
    val findingsByLayer: Map<String, Int>,
    val findings: List<DiagnosticFinding>,
    val summary: String
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "report_id" to reportId,
        "checked_at_ms" to checkedAtMs,
        "healthy" to overallHealthy,
        "health_score" to healthScore,
        "findings_count" to findingsCount,
        "auto_repairable_count" to autoRepairableCount,
        "findings_by_layer" to findingsByLayer,
        "findings" to findings.map { it.toMap() },
        "summary" to summary
    )
}

data class ProblemIsolationReport(
    val isolated: Boolean,
    val primaryComponent: String,
    val primaryLayer: String,
    val rootCause: String,
    val confidence: Double,
    val reproductionEvidence: List<String>,
    val blastRadius: List<String>,
    val matchedFindings: List<DiagnosticFinding>,
    val recommendedRepairs: List<Map<String, Any?>>,
    val summary: String
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "isolated" to isolated,
        "primary_component" to primaryComponent,
        "primary_layer" to primaryLayer,
        "root_cause" to rootCause,
        "confidence" to confidence,
        "reproduction_evidence" to reproductionEvidence,
        "blast_radius" to blastRadius,
        "matched_findings" to matchedFindings.map { it.toMap() },
        "recommended_repairs" to recommendedRepairs,
        "summary" to summary
    )
}

data class RepairActionRecord(
    val findingId: String,
    val component: String,
    val strategy: String,
    val applied: Boolean,
    val verified: Boolean,
    val rolledBack: Boolean,
    val detail: String
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "finding_id" to findingId,
        "component" to component,
        "strategy" to strategy,
        "applied" to applied,
        "verified" to verified,
        "rolled_back" to rolledBack,
        "detail" to detail
    )
}

data class SelfRepairReport(
    val ok: Boolean,
    val dryRun: Boolean,
    val mutated: Boolean,
    val snapshotId: String?,
    val actionsAttempted: Int,
    val actionsVerified: Int,
    val actionsRolledBack: Int,
    val osRecoveryApplied: Boolean,
    val postHealthScore: Int,
    val postHealthy: Boolean,
    val actions: List<RepairActionRecord>,
    val summary: String
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "ok" to ok,
        "dry_run" to dryRun,
        "mutated" to mutated,
        "snapshot_id" to snapshotId,
        "actions_attempted" to actionsAttempted,
        "actions_verified" to actionsVerified,
        "actions_rolled_back" to actionsRolledBack,
        "os_recovery_applied" to osRecoveryApplied,
        "post_health_score" to postHealthScore,
        "post_healthy" to postHealthy,
        "actions" to actions.map { it.toMap() },
        "summary" to summary
    )
}

/**
 * Multi-layer self-diagnostic, fault isolation, and verified closed-loop repair engine
 * for Director & Luna Core across OS services, storage, workspace code, sheets, and orchestration.
 */
object SelfDiagnosticRepairEngine {

    fun runSelfDiagnostic(
        bridge: CapabilityRuntimeBridge,
        focusPath: String? = null
    ): SelfDiagnosticReport {
        val findings = mutableListOf<DiagnosticFinding>()
        var seq = 0
        fun nextId(prefix: String): String = "${prefix}_${++seq}"

        // 1. Security / Emergency Revocation Layer
        if (UnifiedAuthorizationAuthority.isEmergencyRevoked()) {
            findings += DiagnosticFinding(
                id = nextId("sec"),
                layer = DiagnosticLayer.SECURITY,
                severity = DiagnosticSeverity.ERROR,
                component = "UnifiedAuthorizationAuthority",
                rule = "emergency_revocation_active",
                summary = "Global emergency revocation is active across all channels",
                evidence = "UnifiedAuthorizationAuthority.isEmergencyRevoked() == true",
                repairable = false,
                repairStrategy = "Reset remote/emergency kill switch explicitly in OS Inspector"
            )
        }

        // 2. Runtime OS, Storage, Services, IPC, Sandboxes Layer
        val osSnap = bridge.diagnosticStatus()
        val corruptFiles = (osSnap["corrupt_files"] as? Number)?.toInt() ?: 0
        val orphanTmp = (osSnap["orphan_temp_files"] as? Number)?.toInt() ?: 0
        val orphanSandboxes = (osSnap["orphan_sandbox_dirs"] as? Number)?.toInt() ?: 0
        val ipcDead = (osSnap["ipc_dead_letters"] as? Number)?.toInt() ?: 0
        val staleDaemon = (osSnap["stale_daemon_flag"] as? Boolean) ?: false
        val degradedServices = (osSnap["degraded_services"] as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
        val crashesCount = (osSnap["crash_breadcrumbs"] as? Number)?.toInt() ?: 0

        if (corruptFiles > 0) {
            findings += DiagnosticFinding(
                id = nextId("os"),
                layer = DiagnosticLayer.RUNTIME_OS,
                severity = DiagnosticSeverity.ERROR,
                component = "AtomicFileStore",
                rule = "corrupt_storage_files",
                summary = "$corruptFiles corrupt storage file(s) detected",
                evidence = "diag.status reports corrupt_files=$corruptFiles",
                repairable = true,
                repairStrategy = "restore_atomic_backups"
            )
        }
        if (orphanTmp > 0) {
            findings += DiagnosticFinding(
                id = nextId("os"),
                layer = DiagnosticLayer.RUNTIME_OS,
                severity = DiagnosticSeverity.WARNING,
                component = "AtomicFileStore",
                rule = "orphan_temp_files",
                summary = "$orphanTmp orphan .tmp file(s) left in storage directories",
                evidence = "orphan_temp_files=$orphanTmp",
                repairable = true,
                repairStrategy = "clean_orphan_temp_files"
            )
        }
        if (orphanSandboxes > 0) {
            findings += DiagnosticFinding(
                id = nextId("os"),
                layer = DiagnosticLayer.RUNTIME_OS,
                severity = DiagnosticSeverity.WARNING,
                component = "SandboxedProcessManager",
                rule = "orphan_sandbox_dirs",
                summary = "$orphanSandboxes orphan sandbox jail directory(ies) detected",
                evidence = "orphan_sandbox_dirs=$orphanSandboxes",
                repairable = true,
                repairStrategy = "reap_orphan_sandboxes"
            )
        }
        if (degradedServices.isNotEmpty()) {
            findings += DiagnosticFinding(
                id = nextId("os"),
                layer = DiagnosticLayer.RUNTIME_OS,
                severity = DiagnosticSeverity.ERROR,
                component = degradedServices.joinToString(", "),
                rule = "degraded_system_service",
                summary = "System service(s) unhealthy: ${degradedServices.joinToString(", ")}",
                evidence = "degraded_services=$degradedServices",
                repairable = true,
                repairStrategy = "restart_degraded_services"
            )
        }
        if (ipcDead > 0) {
            findings += DiagnosticFinding(
                id = nextId("os"),
                layer = DiagnosticLayer.RUNTIME_OS,
                severity = DiagnosticSeverity.WARNING,
                component = "LunaIpcBus",
                rule = "ipc_dead_letters",
                summary = "$ipcDead dead-letter IPC envelope(s) pending recovery",
                evidence = "ipc_dead_letters=$ipcDead",
                repairable = true,
                repairStrategy = "recover_ipc_dead_letters"
            )
        }
        if (staleDaemon) {
            findings += DiagnosticFinding(
                id = nextId("os"),
                layer = DiagnosticLayer.RUNTIME_OS,
                severity = DiagnosticSeverity.WARNING,
                component = "BackgroundDaemon",
                rule = "stale_daemon_flag",
                summary = "Stale background daemon flag without active process",
                evidence = "stale_daemon_flag=true",
                repairable = true,
                repairStrategy = "clear_stale_daemon_flag"
            )
        }
        if (crashesCount > 0) {
            val latestCrash = (osSnap["crashes"] as? List<*>)?.firstOrNull() as? Map<*, *>
            val detail = latestCrash?.let { "${it["exception"]}: ${it["message"]}" } ?: "$crashesCount crash breadcrumb(s)"
            findings += DiagnosticFinding(
                id = nextId("os"),
                layer = DiagnosticLayer.RUNTIME_OS,
                severity = DiagnosticSeverity.INFO,
                component = "CrashJournal",
                rule = "crash_breadcrumbs_recorded",
                summary = "Crash breadcrumb journal contains $crashesCount entry(ies)",
                evidence = detail,
                repairable = false
            )
        }

        // 3. Workspace Code Analysis Layer
        val wsCode = CodeIntelligenceEngine.analyzeWorkspace(
            bridge = bridge,
            pathFilter = focusPath,
            includeSymbols = false,
            maxFiles = 60
        )
        wsCode.reports.forEach { fileReport ->
            fileReport.issues.filter { it.severity != DiagnosticSeverity.INFO }.forEach { issue ->
                findings += DiagnosticFinding(
                    id = nextId("code"),
                    layer = DiagnosticLayer.WORKSPACE_CODE,
                    severity = issue.severity,
                    component = fileReport.path,
                    rule = issue.rule,
                    summary = issue.message,
                    evidence = "${fileReport.path}:${issue.line}:${issue.column} [${fileReport.language}] ${issue.rule}",
                    line = issue.line,
                    repairable = issue.repairable,
                    repairStrategy = if (issue.repairable) issue.repairHint ?: "auto_fix_syntax" else null
                )
            }
        }

        // 4. Spreadsheet Formula Integrity Layer
        val sheetNodes = bridge.listNodes(includeTrashed = false)
            .filter { !it.isFolder && it.nodeType == LumenNodeType.SHEET }
            .filter { n ->
                focusPath.isNullOrBlank() ||
                    bridge.nodePath(n).contains(focusPath.trim(), ignoreCase = true)
            }
        for (sheet in sheetNodes) {
            val path = bridge.nodePath(sheet)
            val cells = LumenDefaults.mapToCells(bridge.readNodeContent(sheet))
            if (cells.isNotEmpty()) {
                val eval = FormulaEngine.SheetDependencyGraph(cells).values()
                eval.entries.filter { (_, v) ->
                    v is String && v.startsWith("#") && (v.endsWith("!") || v.endsWith("?"))
                }.forEach { (cellRef, errVal) ->
                    val errCode = errVal as String
                    findings += DiagnosticFinding(
                        id = nextId("sheet"),
                        layer = DiagnosticLayer.SPREADSHEET_FORMULAS,
                        severity = DiagnosticSeverity.ERROR,
                        component = "$path!$cellRef",
                        rule = "sheet_formula_${errCode.trim('#', '!', '?').lowercase()}",
                        summary = "Cell $cellRef in '$path' failed with $errCode",
                        evidence = "Formula='${cells[cellRef]?.v.orEmpty()}' -> $errCode",
                        repairable = false,
                        repairStrategy = "Inspect cell formula references via sheet.edit"
                    )
                }
            }
        }

        // 5. Director & Capability Orchestration Layer
        val activePlan = bridge.currentPlan()
        if (activePlan != null && activePlan.phase == "recovery_needed") {
            val failedStep = activePlan.steps.firstOrNull { it.status == "FAILED" }
            findings += DiagnosticFinding(
                id = nextId("dir"),
                layer = DiagnosticLayer.ORCHESTRATION,
                severity = DiagnosticSeverity.ERROR,
                component = failedStep?.capabilityId ?: "DirectorCoordinator",
                rule = "director_recovery_needed",
                summary = "Director plan '${activePlan.summary}' paused in recovery_needed",
                evidence = failedStep?.lastError ?: activePlan.executionLog.lastOrNull().orEmpty(),
                repairable = false,
                repairStrategy = "Use plan.revise or diag.isolate to diagnose failing step"
            )
        }
        val recentEvents = CapabilityRegistry.eventsFlow.value
        val recentFailures = recentEvents
            .filter { !it.ok && it.capabilityId !in setOf("diag.self_check", "diag.isolate") }
            .take(3)
        recentFailures.forEach { ev ->
            findings += DiagnosticFinding(
                id = nextId("cap"),
                layer = DiagnosticLayer.ORCHESTRATION,
                severity = DiagnosticSeverity.WARNING,
                component = ev.capabilityId,
                rule = ev.errorCode ?: "capability_failure",
                summary = "Recent failed capability '${ev.capabilityId}': ${ev.summary}",
                evidence = "channel=${ev.channel.wire} error=${ev.errorCode ?: "unknown"} args=${ev.argsSummary}",
                repairable = false
            )
        }

        val errWeight = findings.count { it.severity == DiagnosticSeverity.ERROR } * 18
        val warnWeight = findings.count { it.severity == DiagnosticSeverity.WARNING } * 7
        val infoWeight = findings.count { it.severity == DiagnosticSeverity.INFO } * 2
        val healthScore = (100 - errWeight - warnWeight - infoWeight).coerceIn(0, 100)
        val blockingCount = findings.count {
            it.severity == DiagnosticSeverity.ERROR || it.severity == DiagnosticSeverity.WARNING
        }
        val healthy = blockingCount == 0
        val byLayer = DiagnosticLayer.entries.associate { layer ->
            layer.wire to findings.count { it.layer == layer }
        }
        val repairableCount = findings.count { it.repairable }
        val summary = if (healthy) {
            "Self-diagnostic clean across OS, services, ${wsCode.filesScanned} code file(s), and ${sheetNodes.size} sheet(s) (score=$healthScore/100)."
        } else {
            "Self-diagnostic found $blockingCount issue(s) (score=$healthScore/100, auto_repairable=$repairableCount): " +
                findings.filter { it.severity != DiagnosticSeverity.INFO }.take(3).joinToString("; ") { it.summary }
        }

        return SelfDiagnosticReport(
            reportId = "sdiag_${UUID.randomUUID().toString().take(8)}",
            checkedAtMs = System.currentTimeMillis(),
            overallHealthy = healthy,
            healthScore = healthScore,
            findingsCount = findings.size,
            autoRepairableCount = repairableCount,
            findingsByLayer = byLayer,
            findings = findings,
            summary = summary
        )
    }

    fun isolateProblem(
        bridge: CapabilityRuntimeBridge,
        symptom: String? = null,
        targetPath: String? = null,
        capabilityId: String? = null,
        layerFilter: String? = null
    ): ProblemIsolationReport {
        val fullDiag = runSelfDiagnostic(bridge, focusPath = targetPath)
        val cleanSymptom = symptom?.trim()?.lowercase().orEmpty()
        val cleanPath = targetPath?.trim().orEmpty()
        val cleanCap = capabilityId?.trim().orEmpty()
        val parsedLayer = DiagnosticLayer.fromWire(layerFilter)

        val symptomTokens = cleanSymptom.split(Regex("""[^a-z0-9_./]+"""))
            .filter { it.length >= 3 }
            .toSet()

        val scored = fullDiag.findings.map { f ->
            var score = when (f.severity) {
                DiagnosticSeverity.ERROR -> 30
                DiagnosticSeverity.WARNING -> 15
                DiagnosticSeverity.INFO -> 5
            }
            if (parsedLayer != null && f.layer == parsedLayer) score += 40
            if (cleanPath.isNotEmpty() && f.component.contains(cleanPath, ignoreCase = true)) score += 60
            if (cleanCap.isNotEmpty() && f.component.equals(cleanCap, ignoreCase = true)) score += 60
            if (symptomTokens.isNotEmpty()) {
                val hay = "${f.component} ${f.rule} ${f.summary} ${f.evidence}".lowercase()
                val hits = symptomTokens.count { hay.contains(it) }
                score += hits * 20
            }
            f to score
        }.sortedByDescending { it.second }

        val topMatches = scored.filter { it.second >= 30 }.map { it.first }
            .ifEmpty { scored.take(3).map { it.first } }
        val primary = topMatches.firstOrNull()

        if (primary == null) {
            return ProblemIsolationReport(
                isolated = false,
                primaryComponent = cleanPath.ifBlank { cleanCap.ifBlank { "workspace" } },
                primaryLayer = parsedLayer?.wire ?: DiagnosticLayer.RUNTIME_OS.wire,
                rootCause = if (cleanSymptom.isNotBlank()) {
                    "No active OS, code, or formula fault matched '$symptom'; runtime subsystems are healthy."
                } else {
                    "No active faults detected across any subsystem."
                },
                confidence = 0.85,
                reproductionEvidence = listOf("Health score: ${fullDiag.healthScore}/100"),
                blastRadius = emptyList(),
                matchedFindings = emptyList(),
                recommendedRepairs = emptyList(),
                summary = "No active problem isolated (health=${fullDiag.healthScore}/100)."
            )
        }

        val evidence = mutableListOf<String>()
        topMatches.take(5).forEach { evidence += "[${it.layer.wire}] ${it.evidence}" }

        // Blast radius analysis: search workspace references to a failing file or symbol
        val blastRadius = mutableListOf<String>()
        blastRadius += "${primary.layer.label}: ${primary.component}"
        if (primary.layer == DiagnosticLayer.WORKSPACE_CODE) {
            val baseName = primary.component.substringAfterLast('/').substringBeforeLast('.')
            if (baseName.length >= 2) {
                val refs = bridge.grepWorkspace(pattern = baseName, maxResults = 15)
                    .map { it.path }
                    .distinct()
                    .filter { it != primary.component }
                refs.forEach { blastRadius += "Referenced by file: $it" }
            }
        } else if (primary.layer == DiagnosticLayer.RUNTIME_OS) {
            val procs = bridge.listProcesses(limit = 10, statusFilter = "running")
            if (procs.isNotEmpty()) {
                blastRadius += "${procs.size} running sandbox process(es) potentially impacted"
            }
        }

        val recommendedRepairs = mutableListOf<Map<String, Any?>>()
        if (topMatches.any { it.repairable && it.layer == DiagnosticLayer.WORKSPACE_CODE }) {
            recommendedRepairs += mapOf(
                "capability" to "diag.repair",
                "args" to buildMap<String, Any?> {
                    if (primary.layer == DiagnosticLayer.WORKSPACE_CODE) put("target_path", primary.component)
                    put("include_code_repairs", true)
                },
                "rationale" to "Apply snapshot-guarded auto-repair & static re-verification on '${primary.component}'"
            )
        }
        if (topMatches.any { it.layer == DiagnosticLayer.RUNTIME_OS && it.repairable }) {
            recommendedRepairs += mapOf(
                "capability" to "diag.repair",
                "args" to mapOf("include_code_repairs" to false),
                "rationale" to "Run atomic storage, sandbox, IPC, and service recovery"
            )
        }
        if (primary.layer == DiagnosticLayer.WORKSPACE_CODE) {
            recommendedRepairs += mapOf(
                "capability" to "code.patch",
                "args" to mapOf("path" to primary.component, "dry_run" to true),
                "rationale" to "Inspect targeted line ${primary.line ?: 1} and apply contextual patch"
            )
        }

        val confidence = when {
            topMatches.size == 1 && primary.severity == DiagnosticSeverity.ERROR -> 0.94
            cleanPath.isNotEmpty() && primary.component.contains(cleanPath, ignoreCase = true) -> 0.92
            symptomTokens.isNotEmpty() -> 0.86
            else -> 0.78
        }

        val summary = "Isolated root cause in [${primary.layer.wire}] '${primary.component}'" +
            "${primary.line?.let { " (line $it)" } ?: ""}: ${primary.summary}"

        return ProblemIsolationReport(
            isolated = true,
            primaryComponent = primary.component,
            primaryLayer = primary.layer.wire,
            rootCause = primary.summary,
            confidence = confidence,
            reproductionEvidence = evidence.distinct(),
            blastRadius = blastRadius.distinct(),
            matchedFindings = topMatches,
            recommendedRepairs = recommendedRepairs,
            summary = summary
        )
    }

    suspend fun performVerifiedRepair(
        bridge: CapabilityRuntimeBridge,
        targetPath: String? = null,
        findingId: String? = null,
        includeCodeRepairs: Boolean = true,
        verifyScript: String? = null,
        dryRun: Boolean = false
    ): SelfRepairReport {
        val beforeDiag = runSelfDiagnostic(bridge, focusPath = targetPath)
        val filteredFindings = beforeDiag.findings.filter { f ->
            (findingId.isNullOrBlank() || f.id == findingId) &&
                (targetPath.isNullOrBlank() || f.component.contains(targetPath.trim(), ignoreCase = true))
        }

        val needsOsRecovery = filteredFindings.any { it.layer == DiagnosticLayer.RUNTIME_OS && it.repairable } ||
            (findingId.isNullOrBlank() && targetPath.isNullOrBlank() &&
                beforeDiag.findings.any { it.layer == DiagnosticLayer.RUNTIME_OS && it.repairable })

        val codeComponents = if (includeCodeRepairs) {
            filteredFindings
                .filter { it.layer == DiagnosticLayer.WORKSPACE_CODE && it.repairable }
                .map { it.component }
                .distinct()
        } else emptyList()

        if (!needsOsRecovery && codeComponents.isEmpty()) {
            return SelfRepairReport(
                ok = true,
                dryRun = dryRun,
                mutated = false,
                snapshotId = null,
                actionsAttempted = 0,
                actionsVerified = 0,
                actionsRolledBack = 0,
                osRecoveryApplied = false,
                postHealthScore = beforeDiag.healthScore,
                postHealthy = beforeDiag.overallHealthy,
                actions = emptyList(),
                summary = if (beforeDiag.overallHealthy) {
                    "System & workspace already healthy (${beforeDiag.healthScore}/100); no repairs required."
                } else {
                    "No auto-repairable issues matched filters; manual review or code.patch advised."
                }
            )
        }

        if (dryRun) {
            val planned = mutableListOf<RepairActionRecord>()
            if (needsOsRecovery) {
                planned += RepairActionRecord(
                    findingId = "os_recovery",
                    component = "LunaOsRuntime",
                    strategy = "perform_os_auto_recovery",
                    applied = false,
                    verified = true,
                    rolledBack = false,
                    detail = "Would run atomic backup restoration, temp/sandbox reaping, IPC recovery, and service restart."
                )
            }
            codeComponents.forEach { path ->
                val finding = filteredFindings.first { it.component == path }
                planned += RepairActionRecord(
                    findingId = finding.id,
                    component = path,
                    strategy = finding.repairStrategy ?: "auto_fix_syntax",
                    applied = false,
                    verified = true,
                    rolledBack = false,
                    detail = "Would apply verified repair to '$path' (${finding.rule})."
                )
            }
            return SelfRepairReport(
                ok = true,
                dryRun = true,
                mutated = false,
                snapshotId = null,
                actionsAttempted = planned.size,
                actionsVerified = planned.size,
                actionsRolledBack = 0,
                osRecoveryApplied = false,
                postHealthScore = beforeDiag.healthScore,
                postHealthy = beforeDiag.overallHealthy,
                actions = planned,
                summary = "Dry-run repair plan ready: ${planned.size} repair action(s)."
            )
        }

        val checkpointId = bridge.createWorkspaceSnapshot(
            label = "pre_self_repair",
            channel = CapabilityChannel.INTERNAL_HARNESS,
            materialize = false
        ).snapshotId

        val actions = mutableListOf<RepairActionRecord>()
        var anyMutated = false
        var osRecovered = false

        // 1. OS Runtime recovery
        if (needsOsRecovery) {
            val osOutcome = bridge.performAutoRecovery()
            osRecovered = true
            val osOk = (osOutcome["post_check_healthy"] as? Boolean) ?: true
            actions += RepairActionRecord(
                findingId = "os_recovery",
                component = "LunaOsRuntime",
                strategy = "perform_os_auto_recovery",
                applied = true,
                verified = osOk,
                rolledBack = false,
                detail = (osOutcome["summary"] as? String) ?: "Executed OS runtime recovery"
            )
        }

        // 2. Deterministic Verified Workspace Code Repairs
        for (path in codeComponents) {
            val node = bridge.resolveNode(path) ?: continue
            val beforeText = bridge.readNodePlainText(node)
            val langHint = bridge.readNodeContent(node)["lang"] as? String
            val beforeReport = CodeIntelligenceEngine.analyzeFile(path, beforeText, langHint)
            val relatedFinding = filteredFindings.first { it.component == path }

            val candidate = synthesizeDeterministicRepair(
                content = beforeText,
                language = beforeReport.language,
                issues = beforeReport.issues
            )
            if (candidate == null || candidate == beforeText) {
                actions += RepairActionRecord(
                    findingId = relatedFinding.id,
                    component = path,
                    strategy = relatedFinding.repairStrategy ?: "auto_fix_syntax",
                    applied = false,
                    verified = false,
                    rolledBack = false,
                    detail = "Could not synthesize a safe deterministic fix for '$path'."
                )
                continue
            }

            bridge.writeFile(
                rawPath = path,
                contentText = candidate,
                createIfMissing = false,
                overwrite = true,
                append = false
            )

            // Post-repair static & optional dynamic test verification
            val afterReport = CodeIntelligenceEngine.analyzeFile(path, candidate, langHint)
            val improvedStatic = afterReport.errorCount < beforeReport.errorCount && afterReport.errorCount == 0
            val scriptOk = if (improvedStatic && !verifyScript.isNullOrBlank()) {
                val combined = if (afterReport.language == "js" || afterReport.language == "kt") {
                    "$candidate\n$verifyScript"
                } else {
                    verifyScript
                }
                ScriptTestEvaluator.evaluate(combined).ok
            } else true

            if (improvedStatic && scriptOk) {
                anyMutated = true
                actions += RepairActionRecord(
                    findingId = relatedFinding.id,
                    component = path,
                    strategy = relatedFinding.repairStrategy ?: "auto_fix_syntax",
                    applied = true,
                    verified = true,
                    rolledBack = false,
                    detail = "Repaired '$path' (errors ${beforeReport.errorCount} -> ${afterReport.errorCount}, verified=${if (verifyScript.isNullOrBlank()) "static" else "static+tests"})."
                )
            } else {
                // Verification failed or did not clear errors — restore pre-repair content immediately!
                bridge.writeFile(
                    rawPath = path,
                    contentText = beforeText,
                    createIfMissing = false,
                    overwrite = true,
                    append = false
                )
                actions += RepairActionRecord(
                    findingId = relatedFinding.id,
                    component = path,
                    strategy = relatedFinding.repairStrategy ?: "auto_fix_syntax",
                    applied = false,
                    verified = false,
                    rolledBack = true,
                    detail = "Verification failed after repair on '$path' (errors=${afterReport.errorCount}, testsOk=$scriptOk); rolled back to pre-repair state."
                )
            }
        }

        val afterDiag = runSelfDiagnostic(bridge, focusPath = targetPath)
        val verifiedCount = actions.count { it.verified }
        val rolledBackCount = actions.count { it.rolledBack }
        val overallOk = rolledBackCount == 0 && (afterDiag.overallHealthy || verifiedCount > 0)

        val summary = "Self-repair finished: $verifiedCount/${actions.size} verified" +
            (if (rolledBackCount > 0) ", $rolledBackCount rolled back" else "") +
            " · health ${beforeDiag.healthScore} -> ${afterDiag.healthScore}/100"

        return SelfRepairReport(
            ok = overallOk,
            dryRun = false,
            mutated = anyMutated || osRecovered,
            snapshotId = checkpointId,
            actionsAttempted = actions.size,
            actionsVerified = verifiedCount,
            actionsRolledBack = rolledBackCount,
            osRecoveryApplied = osRecovered,
            postHealthScore = afterDiag.healthScore,
            postHealthy = afterDiag.overallHealthy,
            actions = actions,
            summary = summary
        )
    }

    /**
     * Synthesizes a conservative, deterministic repair for well-known structural syntax issues.
     * Any synthesized candidate is always gated by post-repair static + test verification before keeping.
     */
    internal fun synthesizeDeterministicRepair(
        content: String,
        language: String,
        issues: List<com.example.domain.CodeDiagnosticIssue>
    ): String? {
        var working = content.replace("\r\n", "\n")
        var changed = false

        // 1. JSON trailing comma cleanup
        if (language == "json" && issues.any { it.rule == "json_trailing_comma" }) {
            val fixedJson = working.replace(Regex(""",(\s*[}\]])"""), "$1")
            if (fixedJson != working) {
                working = fixedJson
                changed = true
            }
        }

        // 2. Python mixed tabs/spaces normalization
        if (language == "py" && issues.any { it.rule == "py_mixed_indentation" }) {
            val fixedIndent = working.lines().joinToString("\n") { line ->
                val leading = line.takeWhile { it == ' ' || it == '\t' }
                if (leading.contains('\t')) {
                    leading.replace("\t", "    ") + line.drop(leading.length)
                } else line
            }
            if (fixedIndent != working) {
                working = fixedIndent
                changed = true
            }
        }

        // 3. Unclosed delimiters ('{', '(', '[') — append missing closers in LIFO order
        val unclosedDelimiters = issues.filter { it.rule == "unclosed_delimiter" }
        if (unclosedDelimiters.isNotEmpty() && issues.none { it.rule == "mismatched_delimiter" }) {
            val suffix = unclosedDelimiters
                .reversed()
                .mapNotNull { issue ->
                    when {
                        issue.message.contains("missing ')'") -> ")"
                        issue.message.contains("missing ']'") -> "]"
                        issue.message.contains("missing '}'") -> "}"
                        else -> null
                    }
                }
                .joinToString("")
            if (suffix.isNotEmpty()) {
                val sep = if (working.endsWith("\n")) "" else "\n"
                working = "$working$sep$suffix"
                changed = true
            }
        }

        // 4. HTML unclosed tags — append missing closing tags in LIFO order
        val htmlUnclosed = issues.filter { it.rule == "html_unclosed_tag" }
        if (language == "html" && htmlUnclosed.isNotEmpty()) {
            val tagsSuffix = htmlUnclosed
                .reversed()
                .mapNotNull { Regex("""<([A-Za-z][A-Za-z0-9:-]*)>""").find(it.message)?.groupValues?.get(1) }
                .joinToString("") { "</$it>" }
            if (tagsSuffix.isNotEmpty()) {
                val sep = if (working.endsWith("\n")) "" else "\n"
                working = "$working$sep$tagsSuffix"
                changed = true
            }
        }

        // 5. Pretty-format repaired JSON so structure stays clean
        if (changed && language == "json") {
            working = CodeIntelligenceEngine.formatSource(working, "json")
        }

        return if (changed) working else null
    }
}
