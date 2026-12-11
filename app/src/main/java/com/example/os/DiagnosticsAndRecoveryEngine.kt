package com.example.os

import com.example.background.BackgroundOperationStore
import com.example.capabilities.SandboxedProcessManager
import com.example.data.persistence.AtomicFileStore
import com.example.data.persistence.StorageIntegrityReport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class CrashBreadcrumb(
    val id: String,
    val timestampMs: Long,
    val threadName: String,
    val exceptionType: String,
    val message: String,
    val stackSummary: String
) {
    fun toCapabilityMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "timestamp_ms" to timestampMs,
        "thread" to threadName,
        "exception" to exceptionType,
        "message" to message,
        "stack_summary" to stackSummary
    )
}

data class DiagnosticEvent(
    val id: String,
    val timestampMs: Long,
    val severity: String, // info | warn | error | recovered
    val subsystem: String,
    val message: String
)

data class DiagnosticHealthReport(
    val overallHealthy: Boolean,
    val checkedAtMs: Long,
    val storageReports: List<StorageIntegrityReport> = emptyList(),
    val corruptFileCount: Int = 0,
    val orphanTempCount: Int = 0,
    val orphanSandboxDirCount: Int = 0,
    val degradedServices: List<String> = emptyList(),
    val ipcDeadLetterCount: Int = 0,
    val ipcPendingCount: Int = 0,
    val crashBreadcrumbsCount: Int = 0,
    val staleDaemonFlag: Boolean = false,
    val issues: List<String> = emptyList(),
    val recentCrashes: List<CrashBreadcrumb> = emptyList(),
    val recentEvents: List<DiagnosticEvent> = emptyList()
) {
    fun toCapabilityMap(): Map<String, Any?> = mapOf(
        "healthy" to overallHealthy,
        "checked_at_ms" to checkedAtMs,
        "corrupt_files" to corruptFileCount,
        "orphan_temp_files" to orphanTempCount,
        "orphan_sandbox_dirs" to orphanSandboxDirCount,
        "degraded_services" to degradedServices,
        "ipc_dead_letters" to ipcDeadLetterCount,
        "ipc_pending" to ipcPendingCount,
        "crash_breadcrumbs" to crashBreadcrumbsCount,
        "stale_daemon_flag" to staleDaemonFlag,
        "issues" to issues,
        "crashes" to recentCrashes.take(5).map { it.toCapabilityMap() },
        "events" to recentEvents.take(15).map {
            mapOf(
                "id" to it.id,
                "timestamp_ms" to it.timestampMs,
                "severity" to it.severity,
                "subsystem" to it.subsystem,
                "message" to it.message
            )
        }
    )
}

data class RecoveryActionReport(
    val recoveredFilesFromBackup: Int,
    val orphanTempCleaned: Int,
    val orphanSandboxesReaped: Int,
    val ipcEnvelopesRecovered: Int,
    val servicesRestarted: Int,
    val staleFlagsFixed: Int,
    val postCheckHealthy: Boolean,
    val summary: String
) {
    fun toCapabilityMap(): Map<String, Any?> = mapOf(
        "recovered_files_from_backup" to recoveredFilesFromBackup,
        "orphan_temp_cleaned" to orphanTempCleaned,
        "orphan_sandboxes_reaped" to orphanSandboxesReaped,
        "ipc_envelopes_recovered" to ipcEnvelopesRecovered,
        "services_restarted" to servicesRestarted,
        "stale_flags_fixed" to staleFlagsFixed,
        "post_check_healthy" to postCheckHealthy,
        "summary" to summary
    )
}

/**
 * Diagnostics, crash breadcrumb journaling, storage integrity verification,
 * and automated recovery coordinator across all Luna.OsX subsystems.
 */
class DiagnosticsAndRecoveryEngine(
    private val storageDirsProvider: () -> List<File>,
    private val diagDir: File,
    private val supervisor: SystemServiceSupervisor,
    private val ipcBus: LunaIpcBus,
    private val processManager: SandboxedProcessManager,
    private val backgroundStore: BackgroundOperationStore,
    private val daemonAliveProbe: () -> Boolean = { false }
) {
    private val lock = Any()
    private val events = mutableListOf<DiagnosticEvent>()
    private val crashes = mutableListOf<CrashBreadcrumb>()
    private var crashHandlerInstalled = false

    private val _healthFlow = MutableStateFlow(
        DiagnosticHealthReport(overallHealthy = true, checkedAtMs = System.currentTimeMillis())
    )
    val healthFlow: StateFlow<DiagnosticHealthReport> = _healthFlow.asStateFlow()

    init {
        loadCrashJournal()
    }

    fun installUncaughtExceptionHandler() {
        synchronized(lock) {
            if (crashHandlerInstalled) return
            crashHandlerInstalled = true
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching { recordCrash(thread.name, throwable) }
                previous?.uncaughtException(thread, throwable)
            }
        }
    }

    fun recordCrash(threadName: String, throwable: Throwable) {
        val stack = throwable.stackTrace.take(6).joinToString(" <- ") {
            "${it.className.substringAfterLast('.')}:${it.lineNumber}"
        }
        val crumb = CrashBreadcrumb(
            id = "crash_${UUID.randomUUID().toString().take(8)}",
            timestampMs = System.currentTimeMillis(),
            threadName = threadName,
            exceptionType = throwable.javaClass.simpleName,
            message = (throwable.message ?: "Uncaught exception").take(220),
            stackSummary = stack.take(320)
        )
        synchronized(lock) {
            crashes.add(0, crumb)
            if (crashes.size > 20) crashes.removeAt(crashes.lastIndex)
            persistCrashJournalLocked()
        }
        recordEvent("error", "crash_handler", "${crumb.exceptionType}: ${crumb.message}")
    }

    fun recordEvent(severity: String, subsystem: String, message: String) {
        synchronized(lock) {
            events.add(
                0,
                DiagnosticEvent(
                    id = "diag_${UUID.randomUUID().toString().take(8)}",
                    timestampMs = System.currentTimeMillis(),
                    severity = severity,
                    subsystem = subsystem,
                    message = message.take(240)
                )
            )
            if (events.size > 60) events.removeAt(events.lastIndex)
        }
    }

    fun clearCrashJournal() {
        synchronized(lock) {
            crashes.clear()
            AtomicFileStore.deleteAll(File(diagDir, CRASH_JOURNAL_FILE))
        }
        recordEvent("info", "diagnostics", "Cleared crash journal")
    }

    fun runDiagnosticHealthCheck(): DiagnosticHealthReport {
        val dirs = storageDirsProvider().distinctBy { it.absolutePath }
        val storageReports = dirs.map { AtomicFileStore.auditDirectory(it, repairIfPossible = false) }
        val corruptFiles = storageReports.sumOf { it.corruptFiles }
        val orphanTemp = storageReports.sumOf { it.orphanTempFiles }

        val sandboxHealth = processManager.auditSandboxHealth()
        val orphanSandboxDirs = (sandboxHealth["orphan_dirs"] as? Int) ?: 0

        val services = supervisor.listServices()
        val degradedServices = services
            .filter { it.state == ServiceLifecycleState.DEGRADED || it.state == ServiceLifecycleState.FAILED }
            .map { "${it.id}(${it.state.wire})" }

        val ipcSnap = ipcBus.statusSnapshot()
        val staleDaemon = backgroundStore.currentSnapshot().daemonRunning && !daemonAliveProbe()

        val issues = mutableListOf<String>()
        storageReports.forEach { r -> issues.addAll(r.issues) }
        if (orphanSandboxDirs > 0) issues += "$orphanSandboxDirs orphan sandbox dir(s)"
        if (degradedServices.isNotEmpty()) issues += "Unhealthy service(s): ${degradedServices.joinToString(", ")}"
        if (ipcSnap.deadLetterCount > 0) issues += "${ipcSnap.deadLetterCount} IPC dead-letter envelope(s)"
        if (staleDaemon) issues += "Stale daemonRunning=true without live daemon process"

        val healthy = corruptFiles == 0 &&
            orphanTemp == 0 &&
            orphanSandboxDirs == 0 &&
            degradedServices.isEmpty() &&
            !staleDaemon

        val report = synchronized(lock) {
            DiagnosticHealthReport(
                overallHealthy = healthy,
                checkedAtMs = System.currentTimeMillis(),
                storageReports = storageReports,
                corruptFileCount = corruptFiles,
                orphanTempCount = orphanTemp,
                orphanSandboxDirCount = orphanSandboxDirs,
                degradedServices = degradedServices,
                ipcDeadLetterCount = ipcSnap.deadLetterCount,
                ipcPendingCount = ipcSnap.pendingCount,
                crashBreadcrumbsCount = crashes.size,
                staleDaemonFlag = staleDaemon,
                issues = issues,
                recentCrashes = crashes.toList(),
                recentEvents = events.toList()
            )
        }
        _healthFlow.value = report
        return report
    }

    suspend fun performAutoRecovery(): RecoveryActionReport {
        val dirs = storageDirsProvider().distinctBy { it.absolutePath }
        var recoveredFromBak = 0
        var tmpCleaned = 0

        for (dir in dirs) {
            val cleanedBefore = dir.listFiles()?.count { it.isFile && it.name.endsWith(".tmp") } ?: 0
            val report = AtomicFileStore.auditDirectory(dir, repairIfPossible = true)
            recoveredFromBak += report.recoveredFromBackup
            tmpCleaned += cleanedBefore
        }

        val reapedSandboxes = processManager.reapOrphanSandboxes()
        val ipcRecovered = ipcBus.sweepAndRecover()

        var staleFixed = 0
        val curBg = backgroundStore.currentSnapshot()
        if (curBg.daemonRunning && !daemonAliveProbe()) {
            backgroundStore.updateRuntimeFlags(daemonRunning = false)
            staleFixed++
        }

        var restartedServices = 0
        for (svc in supervisor.listServices()) {
            if (svc.state == ServiceLifecycleState.DEGRADED || svc.state == ServiceLifecycleState.FAILED) {
                supervisor.restartService(svc.id)
                restartedServices++
            }
        }
        supervisor.probeAllServices(autoHeal = false)

        val post = runDiagnosticHealthCheck()
        val summary = "Recovered files=$recoveredFromBak, tmp=$tmpCleaned, sandboxes=$reapedSandboxes, " +
            "ipc=$ipcRecovered, services=$restartedServices, staleFlags=$staleFixed · healthy=${post.overallHealthy}"
        recordEvent("recovered", "auto_recovery", summary)

        return RecoveryActionReport(
            recoveredFilesFromBackup = recoveredFromBak,
            orphanTempCleaned = tmpCleaned,
            orphanSandboxesReaped = reapedSandboxes,
            ipcEnvelopesRecovered = ipcRecovered,
            servicesRestarted = restartedServices,
            staleFlagsFixed = staleFixed,
            postCheckHealthy = post.overallHealthy,
            summary = summary
        )
    }

    private fun loadCrashJournal() {
        val file = File(diagDir, CRASH_JOURNAL_FILE)
        val raw = AtomicFileStore.readTextOrNull(file) ?: return
        runCatching {
            val arr = JSONArray(raw)
            synchronized(lock) {
                crashes.clear()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    crashes += CrashBreadcrumb(
                        id = o.optString("id", "crash_$i"),
                        timestampMs = o.optLong("timestampMs", 0L),
                        threadName = o.optString("threadName", "main"),
                        exceptionType = o.optString("exceptionType", "Throwable"),
                        message = o.optString("message", ""),
                        stackSummary = o.optString("stackSummary", "")
                    )
                }
            }
        }
    }

    private fun persistCrashJournalLocked() {
        runCatching {
            val arr = JSONArray()
            crashes.forEach { c ->
                arr.put(
                    JSONObject().apply {
                        put("id", c.id)
                        put("timestampMs", c.timestampMs)
                        put("threadName", c.threadName)
                        put("exceptionType", c.exceptionType)
                        put("message", c.message)
                        put("stackSummary", c.stackSummary)
                    }
                )
            }
            AtomicFileStore.writeTextAtomic(File(diagDir, CRASH_JOURNAL_FILE), arr.toString())
        }
    }

    companion object {
        private const val CRASH_JOURNAL_FILE = "luna_crash_journal.json"
    }
}
