package com.example.background

/**
 * Domain models for persistent background execution in Luna.OsX
 * (WorkManager periodic maintenance + optional dataSync foreground daemon).
 */
data class BackgroundSessionContext(
    val userId: String = "local",
    val displayName: String? = "Luna User",
    val email: String? = null,
    val isLocalMode: Boolean = true
)

data class BackgroundRuntimeConfig(
    val persistentEnabled: Boolean = false,
    val daemonEnabled: Boolean = false,
    val intervalMinutes: Int = 15,
    val watchdogSnapshotEnabled: Boolean = true,
    val watchdogCodeAuditEnabled: Boolean = true,
    val autoCheckpointRecoveryCheck: Boolean = true
)

data class BackgroundJobRecord(
    val id: String,
    val label: String,
    val capabilityId: String,
    val args: Map<String, Any?> = emptyMap(),
    val intervalMinutes: Int = 15,
    val enabled: Boolean = true,
    val createdAtMs: Long = System.currentTimeMillis(),
    val lastRunMs: Long? = null,
    val nextRunMs: Long = System.currentTimeMillis(),
    val lastStatus: String = "scheduled",
    val lastSummary: String = "Queued",
    val runCount: Int = 0
)

data class BackgroundExecutionRecord(
    val id: String,
    val timestampMs: Long,
    val source: String, // workmanager | daemon | manual | capability
    val capabilityId: String,
    val ok: Boolean,
    val summary: String,
    val durationMs: Long
)

data class BackgroundRuntimeSnapshot(
    val config: BackgroundRuntimeConfig = BackgroundRuntimeConfig(),
    val daemonRunning: Boolean = false,
    val workScheduled: Boolean = false,
    val lastSweepAtMs: Long? = null,
    val lastSweepSummary: String = "Background OS idle",
    val sweepCount: Int = 0,
    val recoverableDirectorTasks: Int = 0,
    val recoverableAutonomousMissions: Int = 0,
    val jobs: List<BackgroundJobRecord> = emptyList(),
    val executions: List<BackgroundExecutionRecord> = emptyList(),
    val lastDaemonHeartbeatMs: Long? = null,
    val failureStreak: Int = 0,
    val lastError: String? = null
) {
    fun toCapabilityMap(): Map<String, Any?> = mapOf(
        "enabled" to config.persistentEnabled,
        "daemon_enabled" to config.daemonEnabled,
        "daemon_running" to daemonRunning,
        "work_scheduled" to workScheduled,
        "interval_minutes" to config.intervalMinutes,
        "watchdog_snapshot" to config.watchdogSnapshotEnabled,
        "watchdog_code_audit" to config.watchdogCodeAuditEnabled,
        "last_sweep_ms" to lastSweepAtMs,
        "last_sweep_summary" to lastSweepSummary,
        "sweep_count" to sweepCount,
        "last_daemon_heartbeat_ms" to lastDaemonHeartbeatMs,
        "failure_streak" to failureStreak,
        "last_error" to lastError,
        "recoverable_director_tasks" to recoverableDirectorTasks,
        "recoverable_autonomous_missions" to recoverableAutonomousMissions,
        "job_count" to jobs.size,
        "jobs" to jobs.map { j ->
            mapOf(
                "id" to j.id,
                "label" to j.label,
                "capability" to j.capabilityId,
                "interval_minutes" to j.intervalMinutes,
                "enabled" to j.enabled,
                "run_count" to j.runCount,
                "last_run_ms" to j.lastRunMs,
                "next_run_ms" to j.nextRunMs,
                "last_status" to j.lastStatus,
                "last_summary" to j.lastSummary
            )
        },
        "executions" to executions.take(20).map { e ->
            mapOf(
                "id" to e.id,
                "timestamp_ms" to e.timestampMs,
                "source" to e.source,
                "capability" to e.capabilityId,
                "ok" to e.ok,
                "summary" to e.summary,
                "duration_ms" to e.durationMs
            )
        }
    )
}
