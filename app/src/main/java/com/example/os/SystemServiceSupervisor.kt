package com.example.os

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

enum class ServiceLifecycleState(val wire: String) {
    STOPPED("stopped"),
    STARTING("starting"),
    RUNNING("running"),
    DEGRADED("degraded"),
    STOPPING("stopping"),
    FAILED("failed")
}

enum class ServiceRestartPolicy(val wire: String) {
    ALWAYS("always"),
    ON_FAILURE("on_failure"),
    MANUAL("manual")
}

data class ServiceHealthOutcome(
    val healthy: Boolean,
    val detail: String = "OK"
)

data class ManagedServiceRecord(
    val id: String,
    val title: String,
    val category: String,
    val dependencies: List<String> = emptyList(),
    val restartPolicy: ServiceRestartPolicy = ServiceRestartPolicy.ON_FAILURE,
    val state: ServiceLifecycleState = ServiceLifecycleState.STOPPED,
    val restartCount: Int = 0,
    val startedAtMs: Long? = null,
    val lastHeartbeatMs: Long? = null,
    val lastHealthDetail: String = "Initialized",
    val lastError: String? = null
) {
    fun toCapabilityMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "title" to title,
        "category" to category,
        "dependencies" to dependencies,
        "restart_policy" to restartPolicy.wire,
        "state" to state.wire,
        "restart_count" to restartCount,
        "started_at_ms" to startedAtMs,
        "last_heartbeat_ms" to lastHeartbeatMs,
        "last_health_detail" to lastHealthDetail,
        "last_error" to lastError
    )
}

interface ManagedOsServiceHandlers {
    suspend fun onStart(): ServiceHealthOutcome = ServiceHealthOutcome(true, "Started")
    suspend fun onStop(): Unit = Unit
    suspend fun healthCheck(): ServiceHealthOutcome = ServiceHealthOutcome(true, "Healthy")
}

/**
 * Dependency-aware System Service Supervisor for Luna.OsX core subsystems.
 *
 * Manages start/stop/restart lifecycles, dependency ordering, health probes,
 * and automatic recovery for failed or degraded OS services.
 */
class SystemServiceSupervisor {

    private class RegisteredEntry(
        val id: String,
        val title: String,
        val category: String,
        val dependencies: List<String>,
        val restartPolicy: ServiceRestartPolicy,
        val handlers: ManagedOsServiceHandlers,
        @Volatile var record: ManagedServiceRecord
    )

    private val entries = ConcurrentHashMap<String, RegisteredEntry>()
    private val registrationOrder = mutableListOf<String>()
    private val lock = Any()

    private val _servicesFlow = MutableStateFlow<List<ManagedServiceRecord>>(emptyList())
    val servicesFlow: StateFlow<List<ManagedServiceRecord>> = _servicesFlow.asStateFlow()

    fun registerService(
        id: String,
        title: String,
        category: String,
        dependencies: List<String> = emptyList(),
        restartPolicy: ServiceRestartPolicy = ServiceRestartPolicy.ON_FAILURE,
        initialState: ServiceLifecycleState = ServiceLifecycleState.STOPPED,
        initialDetail: String = "Registered",
        handlers: ManagedOsServiceHandlers = object : ManagedOsServiceHandlers {}
    ) {
        synchronized(lock) {
            val existing = entries[id]
            val now = System.currentTimeMillis()
            val record = ManagedServiceRecord(
                id = id,
                title = title,
                category = category,
                dependencies = dependencies,
                restartPolicy = restartPolicy,
                state = initialState,
                restartCount = existing?.record?.restartCount ?: 0,
                startedAtMs = if (initialState == ServiceLifecycleState.RUNNING) now else existing?.record?.startedAtMs,
                lastHeartbeatMs = if (initialState == ServiceLifecycleState.RUNNING) now else existing?.record?.lastHeartbeatMs,
                lastHealthDetail = initialDetail
            )
            entries[id] = RegisteredEntry(id, title, category, dependencies, restartPolicy, handlers, record)
            if (id !in registrationOrder) {
                registrationOrder += id
            }
            publishLocked()
        }
    }

    fun updateObservedState(
        id: String,
        state: ServiceLifecycleState,
        detail: String,
        error: String? = null
    ) {
        synchronized(lock) {
            val entry = entries[id] ?: return
            val now = System.currentTimeMillis()
            entry.record = entry.record.copy(
                state = state,
                startedAtMs = if (state == ServiceLifecycleState.RUNNING && entry.record.startedAtMs == null) now else entry.record.startedAtMs,
                lastHeartbeatMs = now,
                lastHealthDetail = detail.take(200),
                lastError = error?.take(200)
            )
            publishLocked()
        }
    }

    suspend fun startService(id: String, visited: MutableSet<String> = linkedSetOf()): ManagedServiceRecord? {
        val entry = entries[id] ?: return null
        if (!visited.add(id)) return entry.record // Cycle guard

        for (depId in entry.dependencies) {
            val dep = entries[depId] ?: continue
            if (dep.record.state != ServiceLifecycleState.RUNNING) {
                startService(depId, visited)
            }
        }

        val now = System.currentTimeMillis()
        updateObservedState(id, ServiceLifecycleState.STARTING, "Starting...")
        return try {
            val outcome = entry.handlers.onStart()
            synchronized(lock) {
                entry.record = entry.record.copy(
                    state = if (outcome.healthy) ServiceLifecycleState.RUNNING else ServiceLifecycleState.DEGRADED,
                    startedAtMs = now,
                    lastHeartbeatMs = now,
                    lastHealthDetail = outcome.detail.take(200),
                    lastError = if (outcome.healthy) null else outcome.detail.take(200)
                )
                publishLocked()
                entry.record
            }
        } catch (t: Throwable) {
            synchronized(lock) {
                entry.record = entry.record.copy(
                    state = ServiceLifecycleState.FAILED,
                    lastHeartbeatMs = now,
                    lastHealthDetail = "Start failed",
                    lastError = (t.message ?: t.javaClass.simpleName).take(200)
                )
                publishLocked()
                entry.record
            }
        }
    }

    suspend fun stopService(id: String): ManagedServiceRecord? {
        val entry = entries[id] ?: return null
        updateObservedState(id, ServiceLifecycleState.STOPPING, "Stopping...")
        runCatching { entry.handlers.onStop() }
        synchronized(lock) {
            entry.record = entry.record.copy(
                state = ServiceLifecycleState.STOPPED,
                lastHeartbeatMs = System.currentTimeMillis(),
                lastHealthDetail = "Stopped cleanly",
                lastError = null
            )
            publishLocked()
            return entry.record
        }
    }

    suspend fun restartService(id: String): ManagedServiceRecord? {
        val entry = entries[id] ?: return null
        stopService(id)
        synchronized(lock) {
            entry.record = entry.record.copy(restartCount = entry.record.restartCount + 1)
            publishLocked()
        }
        return startService(id)
    }

    suspend fun bootCoreServices(): List<ManagedServiceRecord> {
        val ids = synchronized(lock) { registrationOrder.toList() }
        for (id in ids) {
            val entry = entries[id] ?: continue
            if (entry.restartPolicy != ServiceRestartPolicy.MANUAL &&
                entry.record.state != ServiceLifecycleState.RUNNING
            ) {
                startService(id)
            }
        }
        return listServices()
    }

    suspend fun probeAllServices(autoHeal: Boolean = false): List<ManagedServiceRecord> {
        val ids = synchronized(lock) { registrationOrder.toList() }
        for (id in ids) {
            val entry = entries[id] ?: continue
            val current = entry.record
            if (current.state == ServiceLifecycleState.STOPPED && entry.restartPolicy != ServiceRestartPolicy.ALWAYS) {
                continue
            }
            val now = System.currentTimeMillis()
            val health = runCatching { entry.handlers.healthCheck() }.getOrElse {
                ServiceHealthOutcome(false, it.message ?: "Probe exception")
            }
            if (health.healthy) {
                synchronized(lock) {
                    entry.record = entry.record.copy(
                        state = ServiceLifecycleState.RUNNING,
                        lastHeartbeatMs = now,
                        lastHealthDetail = health.detail.take(200),
                        lastError = null
                    )
                    publishLocked()
                }
            } else {
                synchronized(lock) {
                    entry.record = entry.record.copy(
                        state = ServiceLifecycleState.DEGRADED,
                        lastHeartbeatMs = now,
                        lastHealthDetail = health.detail.take(200),
                        lastError = health.detail.take(200)
                    )
                    publishLocked()
                }
                if (autoHeal && entry.restartPolicy != ServiceRestartPolicy.MANUAL) {
                    restartService(id)
                }
            }
        }
        return listServices()
    }

    fun getService(id: String): ManagedServiceRecord? = entries[id]?.record

    fun listServices(): List<ManagedServiceRecord> = synchronized(lock) {
        registrationOrder.mapNotNull { entries[it]?.record }
    }

    fun summaryMap(): Map<String, Any?> {
        val all = listServices()
        return mapOf(
            "total" to all.size,
            "running" to all.count { it.state == ServiceLifecycleState.RUNNING },
            "degraded" to all.count { it.state == ServiceLifecycleState.DEGRADED },
            "failed" to all.count { it.state == ServiceLifecycleState.FAILED },
            "stopped" to all.count { it.state == ServiceLifecycleState.STOPPED },
            "services" to all.map { it.toCapabilityMap() }
        )
    }

    private fun publishLocked() {
        _servicesFlow.value = registrationOrder.mapNotNull { entries[it]?.record }
    }

    companion object {
        const val SVC_VFS_PERSISTENCE = "vfs.persistence"
        const val SVC_IPC_BUS = "ipc.bus"
        const val SVC_HARDWARE_MONITOR = "hardware.monitor"
        const val SVC_RECOVERY_WATCHDOG = "recovery.watchdog"
        const val SVC_WORKMANAGER_SCHEDULER = "workmanager.scheduler"
        const val SVC_DAEMON_FOREGROUND = "daemon.foreground"
        const val SVC_DESKTOP_COMPOSITOR = "desktop.compositor"
        const val SVC_DEVICE_INTERACTION = "device.interaction"
        const val SVC_EXTERNAL_STORAGE = "external.storage"
    }
}
