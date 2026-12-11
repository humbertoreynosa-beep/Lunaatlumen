package com.example.background

import com.example.data.persistence.AtomicFileStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Atomic JSON store for persistent background jobs, runtime config, session identity,
 * and execution history so WorkManager workers & daemon services survive process restarts.
 */
class BackgroundOperationStore(
    private val baseDir: File
) {
    private val ioLock = Any()
    private val _state = MutableStateFlow(BackgroundRuntimeSnapshot())
    val state: StateFlow<BackgroundRuntimeSnapshot> = _state.asStateFlow()

    @Volatile
    private var sessionContext: BackgroundSessionContext = BackgroundSessionContext()

    init {
        loadFromDisk()
    }

    fun currentSnapshot(): BackgroundRuntimeSnapshot = _state.value

    fun currentSession(): BackgroundSessionContext = sessionContext

    fun saveSession(session: BackgroundSessionContext) {
        synchronized(ioLock) {
            sessionContext = session
            runCatching {
                baseDir.mkdirs()
                val obj = JSONObject().apply {
                    put("userId", session.userId)
                    session.displayName?.let { put("displayName", it) }
                    session.email?.let { put("email", it) }
                    put("isLocalMode", session.isLocalMode)
                }
                atomicWrite(File(baseDir, SESSION_FILE), obj.toString())
            }
        }
    }

    fun updateConfig(transform: (BackgroundRuntimeConfig) -> BackgroundRuntimeConfig): BackgroundRuntimeSnapshot {
        return synchronized(ioLock) {
            val cur = _state.value
            val nextCfg = transform(cur.config).let { cfg ->
                cfg.copy(intervalMinutes = cfg.intervalMinutes.coerceIn(15, 720))
            }
            val next = cur.copy(config = nextCfg)
            _state.value = next
            persistSnapshotLocked(next)
            next
        }
    }

    fun updateRuntimeFlags(
        daemonRunning: Boolean? = null,
        workScheduled: Boolean? = null
    ): BackgroundRuntimeSnapshot {
        return synchronized(ioLock) {
            val cur = _state.value
            val next = cur.copy(
                daemonRunning = daemonRunning ?: cur.daemonRunning,
                workScheduled = workScheduled ?: cur.workScheduled
            )
            _state.value = next
            persistSnapshotLocked(next)
            next
        }
    }

    fun recordDaemonHeartbeat(nowMs: Long = System.currentTimeMillis()): BackgroundRuntimeSnapshot {
        return synchronized(ioLock) {
            val cur = _state.value
            val next = cur.copy(
                daemonRunning = true,
                lastDaemonHeartbeatMs = nowMs
            )
            _state.value = next
            persistSnapshotLocked(next)
            next
        }
    }

    fun recordWorkerFailure(error: String): BackgroundRuntimeSnapshot {
        return synchronized(ioLock) {
            val cur = _state.value
            val next = cur.copy(
                failureStreak = cur.failureStreak + 1,
                lastError = error.take(240)
            )
            _state.value = next
            persistSnapshotLocked(next)
            next
        }
    }

    fun clearFailureStreak(): BackgroundRuntimeSnapshot {
        return synchronized(ioLock) {
            val cur = _state.value
            if (cur.failureStreak == 0 && cur.lastError == null) return@synchronized cur
            val next = cur.copy(failureStreak = 0, lastError = null)
            _state.value = next
            persistSnapshotLocked(next)
            next
        }
    }

    fun addOrUpdateJob(
        capabilityId: String,
        args: Map<String, Any?>,
        intervalMinutes: Int,
        label: String
    ): BackgroundJobRecord {
        return synchronized(ioLock) {
            val now = System.currentTimeMillis()
            val clampedInterval = intervalMinutes.coerceIn(1, 1440)
            val id = "bgjob_${UUID.randomUUID().toString().take(8)}"
            val cleanLabel = label.trim().ifEmpty { "$capabilityId (every ${clampedInterval}m)" }
            val record = BackgroundJobRecord(
                id = id,
                label = cleanLabel,
                capabilityId = capabilityId,
                args = args,
                intervalMinutes = clampedInterval,
                enabled = true,
                createdAtMs = now,
                nextRunMs = now
            )
            val cur = _state.value
            val next = cur.copy(jobs = (listOf(record) + cur.jobs).take(30))
            _state.value = next
            persistSnapshotLocked(next)
            record
        }
    }

    fun removeJob(jobId: String): Boolean {
        return synchronized(ioLock) {
            val cur = _state.value
            val filtered = cur.jobs.filterNot { it.id == jobId }
            if (filtered.size == cur.jobs.size) return false
            val next = cur.copy(jobs = filtered)
            _state.value = next
            persistSnapshotLocked(next)
            true
        }
    }

    fun toggleJob(jobId: String, enabled: Boolean? = null): BackgroundJobRecord? {
        return synchronized(ioLock) {
            val cur = _state.value
            var updatedRecord: BackgroundJobRecord? = null
            val nextJobs = cur.jobs.map { job ->
                if (job.id != jobId) job
                else {
                    val targetEnabled = enabled ?: !job.enabled
                    job.copy(
                        enabled = targetEnabled,
                        lastStatus = if (targetEnabled) "scheduled" else "paused"
                    ).also { updatedRecord = it }
                }
            }
            if (updatedRecord != null) {
                val next = cur.copy(jobs = nextJobs)
                _state.value = next
                persistSnapshotLocked(next)
            }
            updatedRecord
        }
    }

    fun recordJobOutcome(
        jobId: String,
        ok: Boolean,
        summary: String,
        nowMs: Long = System.currentTimeMillis()
    ) {
        synchronized(ioLock) {
            val cur = _state.value
            val nextJobs = cur.jobs.map { job ->
                if (job.id != jobId) job
                else job.copy(
                    lastRunMs = nowMs,
                    nextRunMs = nowMs + job.intervalMinutes * 60_000L,
                    lastStatus = if (ok) "completed" else "failed",
                    lastSummary = summary.take(240),
                    runCount = job.runCount + 1
                )
            }
            val next = cur.copy(jobs = nextJobs)
            _state.value = next
            persistSnapshotLocked(next)
        }
    }

    fun appendExecution(
        source: String,
        capabilityId: String,
        ok: Boolean,
        summary: String,
        durationMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ) {
        synchronized(ioLock) {
            val cur = _state.value
            val entry = BackgroundExecutionRecord(
                id = "bgexec_${UUID.randomUUID().toString().take(8)}",
                timestampMs = nowMs,
                source = source,
                capabilityId = capabilityId,
                ok = ok,
                summary = summary.take(240),
                durationMs = durationMs.coerceAtLeast(0L)
            )
            val next = cur.copy(executions = (listOf(entry) + cur.executions).take(60))
            _state.value = next
            persistSnapshotLocked(next)
        }
    }

    fun recordSweepSummary(
        summary: String,
        recoverableDirectorTasks: Int,
        recoverableAutonomousMissions: Int,
        nowMs: Long = System.currentTimeMillis()
    ): BackgroundRuntimeSnapshot {
        return synchronized(ioLock) {
            val cur = _state.value
            val next = cur.copy(
                lastSweepAtMs = nowMs,
                lastSweepSummary = summary.take(300),
                sweepCount = cur.sweepCount + 1,
                recoverableDirectorTasks = recoverableDirectorTasks,
                recoverableAutonomousMissions = recoverableAutonomousMissions
            )
            _state.value = next
            persistSnapshotLocked(next)
            next
        }
    }

    private fun loadFromDisk() {
        synchronized(ioLock) {
            runCatching {
                val sessFile = File(baseDir, SESSION_FILE)
                AtomicFileStore.readTextOrNull(sessFile)?.let { sessText ->
                    val sObj = JSONObject(sessText)
                    sessionContext = BackgroundSessionContext(
                        userId = sObj.optString("userId", "local"),
                        displayName = sObj.optString("displayName").takeIf { it.isNotEmpty() },
                        email = sObj.optString("email").takeIf { it.isNotEmpty() },
                        isLocalMode = sObj.optBoolean("isLocalMode", true)
                    )
                }

                val stateFile = File(baseDir, STATE_FILE)
                val stateText = AtomicFileStore.readTextOrNull(stateFile) ?: return
                val obj = JSONObject(stateText)
                val cfgObj = obj.optJSONObject("config")
                val cfg = if (cfgObj != null) {
                    BackgroundRuntimeConfig(
                        persistentEnabled = cfgObj.optBoolean("persistentEnabled", false),
                        daemonEnabled = cfgObj.optBoolean("daemonEnabled", false),
                        intervalMinutes = cfgObj.optInt("intervalMinutes", 15).coerceIn(15, 720),
                        watchdogSnapshotEnabled = cfgObj.optBoolean("watchdogSnapshotEnabled", true),
                        watchdogCodeAuditEnabled = cfgObj.optBoolean("watchdogCodeAuditEnabled", true),
                        autoCheckpointRecoveryCheck = cfgObj.optBoolean("autoCheckpointRecoveryCheck", true)
                    )
                } else BackgroundRuntimeConfig()

                val jobsArr = obj.optJSONArray("jobs")
                val jobs = if (jobsArr != null) {
                    (0 until jobsArr.length()).mapNotNull { idx ->
                        val jo = jobsArr.optJSONObject(idx) ?: return@mapNotNull null
                        val argsObj = jo.optJSONObject("args")
                        BackgroundJobRecord(
                            id = jo.optString("id", ""),
                            label = jo.optString("label", ""),
                            capabilityId = jo.optString("capabilityId", ""),
                            args = jsonObjectToMap(argsObj),
                            intervalMinutes = jo.optInt("intervalMinutes", 15).coerceIn(1, 1440),
                            enabled = jo.optBoolean("enabled", true),
                            createdAtMs = jo.optLong("createdAtMs", System.currentTimeMillis()),
                            lastRunMs = if (jo.has("lastRunMs") && !jo.isNull("lastRunMs")) jo.optLong("lastRunMs") else null,
                            nextRunMs = jo.optLong("nextRunMs", System.currentTimeMillis()),
                            lastStatus = jo.optString("lastStatus", "scheduled"),
                            lastSummary = jo.optString("lastSummary", "Queued"),
                            runCount = jo.optInt("runCount", 0)
                        )
                    }
                } else emptyList()

                val execArr = obj.optJSONArray("executions")
                val executions = if (execArr != null) {
                    (0 until execArr.length()).mapNotNull { idx ->
                        val eo = execArr.optJSONObject(idx) ?: return@mapNotNull null
                        BackgroundExecutionRecord(
                            id = eo.optString("id", ""),
                            timestampMs = eo.optLong("timestampMs", 0L),
                            source = eo.optString("source", "workmanager"),
                            capabilityId = eo.optString("capabilityId", ""),
                            ok = eo.optBoolean("ok", true),
                            summary = eo.optString("summary", ""),
                            durationMs = eo.optLong("durationMs", 0L)
                        )
                    }
                } else emptyList()

                _state.value = BackgroundRuntimeSnapshot(
                    config = cfg,
                    daemonRunning = obj.optBoolean("daemonRunning", false),
                    workScheduled = obj.optBoolean("workScheduled", false),
                    lastSweepAtMs = if (obj.has("lastSweepAtMs") && !obj.isNull("lastSweepAtMs")) obj.optLong("lastSweepAtMs") else null,
                    lastSweepSummary = obj.optString("lastSweepSummary", "Background OS idle"),
                    sweepCount = obj.optInt("sweepCount", 0),
                    recoverableDirectorTasks = obj.optInt("recoverableDirectorTasks", 0),
                    recoverableAutonomousMissions = obj.optInt("recoverableAutonomousMissions", 0),
                    jobs = jobs,
                    executions = executions,
                    lastDaemonHeartbeatMs = if (obj.has("lastDaemonHeartbeatMs") && !obj.isNull("lastDaemonHeartbeatMs")) obj.optLong("lastDaemonHeartbeatMs") else null,
                    failureStreak = obj.optInt("failureStreak", 0),
                    lastError = obj.optString("lastError").takeIf { it.isNotEmpty() }
                )
            }
        }
    }

    private fun persistSnapshotLocked(snapshot: BackgroundRuntimeSnapshot) {
        runCatching {
            baseDir.mkdirs()
            val cfgObj = JSONObject().apply {
                put("persistentEnabled", snapshot.config.persistentEnabled)
                put("daemonEnabled", snapshot.config.daemonEnabled)
                put("intervalMinutes", snapshot.config.intervalMinutes)
                put("watchdogSnapshotEnabled", snapshot.config.watchdogSnapshotEnabled)
                put("watchdogCodeAuditEnabled", snapshot.config.watchdogCodeAuditEnabled)
                put("autoCheckpointRecoveryCheck", snapshot.config.autoCheckpointRecoveryCheck)
            }
            val jobsArr = JSONArray()
            snapshot.jobs.forEach { j ->
                jobsArr.put(
                    JSONObject().apply {
                        put("id", j.id)
                        put("label", j.label)
                        put("capabilityId", j.capabilityId)
                        put("args", mapToJsonObject(j.args))
                        put("intervalMinutes", j.intervalMinutes)
                        put("enabled", j.enabled)
                        put("createdAtMs", j.createdAtMs)
                        if (j.lastRunMs != null) put("lastRunMs", j.lastRunMs)
                        put("nextRunMs", j.nextRunMs)
                        put("lastStatus", j.lastStatus)
                        put("lastSummary", j.lastSummary)
                        put("runCount", j.runCount)
                    }
                )
            }
            val execArr = JSONArray()
            snapshot.executions.forEach { e ->
                execArr.put(
                    JSONObject().apply {
                        put("id", e.id)
                        put("timestampMs", e.timestampMs)
                        put("source", e.source)
                        put("capabilityId", e.capabilityId)
                        put("ok", e.ok)
                        put("summary", e.summary)
                        put("durationMs", e.durationMs)
                    }
                )
            }
            val root = JSONObject().apply {
                put("config", cfgObj)
                put("daemonRunning", snapshot.daemonRunning)
                put("workScheduled", snapshot.workScheduled)
                if (snapshot.lastSweepAtMs != null) put("lastSweepAtMs", snapshot.lastSweepAtMs)
                put("lastSweepSummary", snapshot.lastSweepSummary)
                put("sweepCount", snapshot.sweepCount)
                put("recoverableDirectorTasks", snapshot.recoverableDirectorTasks)
                put("recoverableAutonomousMissions", snapshot.recoverableAutonomousMissions)
                if (snapshot.lastDaemonHeartbeatMs != null) put("lastDaemonHeartbeatMs", snapshot.lastDaemonHeartbeatMs)
                put("failureStreak", snapshot.failureStreak)
                snapshot.lastError?.let { put("lastError", it) }
                put("jobs", jobsArr)
                put("executions", execArr)
            }
            atomicWrite(File(baseDir, STATE_FILE), root.toString())
        }
    }

    private fun atomicWrite(target: File, text: String) {
        AtomicFileStore.writeTextAtomic(target, text)
    }

    private fun mapToJsonObject(map: Map<*, *>?): JSONObject = JSONObject().apply {
        map?.forEach { (k, v) ->
            if (k != null) put(k.toString(), toJsonAny(v))
        }
    }

    private fun toJsonAny(value: Any?): Any = when (value) {
        null -> JSONObject.NULL
        is JSONObject, is JSONArray -> value
        is Boolean, is Int, is Long, is Double, is Float, is String -> value
        is Map<*, *> -> mapToJsonObject(value)
        is Iterable<*> -> JSONArray().apply { value.forEach { put(toJsonAny(it)) } }
        else -> value.toString()
    }

    private fun fromJsonAny(value: Any?): Any? = when (value) {
        null, JSONObject.NULL -> null
        is JSONObject -> jsonObjectToMap(value)
        is JSONArray -> (0 until value.length()).map { fromJsonAny(value.opt(it)) }
        else -> value
    }

    private fun jsonObjectToMap(obj: JSONObject?): Map<String, Any?> {
        if (obj == null) return emptyMap()
        val out = linkedMapOf<String, Any?>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            out[k] = fromJsonAny(obj.opt(k))
        }
        return out
    }

    companion object {
        private const val STATE_FILE = "bg_state.json"
        private const val SESSION_FILE = "bg_session.json"
    }
}
