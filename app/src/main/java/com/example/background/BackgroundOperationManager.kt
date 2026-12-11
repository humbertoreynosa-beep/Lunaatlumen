package com.example.background

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityInvocationContext
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.OsEnvironmentStore
import com.example.capabilities.SandboxedProcessManager
import com.example.capabilities.WorkspaceSnapshotStore
import com.example.data.ai.LumenAiRepository
import com.example.data.ai.createFirebaseBackend
import com.example.data.ai.provider.ByoModelConfigStore
import com.example.data.ai.provider.RoutedInferenceBackend
import com.example.data.model.LumenNodeType
import com.example.data.persistence.AtomicFileStore
import com.example.data.repository.LocalWorkspaceRepository
import com.example.data.repository.LumenRepository
import com.example.data.repository.WorkspaceRepository
import com.example.domain.AutonomousJournalStore
import com.example.domain.AutonomyPolicy
import com.example.domain.DirectorJournalStore
import com.example.os.BoundIpcClient
import com.example.os.DeviceHardwareMonitor
import com.example.os.DeviceInteractionEngine
import com.example.os.DiagnosticsAndRecoveryEngine
import com.example.os.ExternalStorageBridge
import com.example.os.LunaIpcBus
import com.example.os.LunaIpcService
import com.example.os.LumenOrderCoordinator
import com.example.os.LumenOrderRecord
import com.example.os.ManagedOsServiceHandlers
import com.example.os.ServiceHealthOutcome
import com.example.os.ServiceLifecycleState
import com.example.os.ServiceRestartPolicy
import com.example.os.SystemServiceSupervisor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Central coordinator for persistent background execution and OS subsystems in Luna.OsX.
 *
 * Manages:
 * - [WorkManager] periodic maintenance work (`luna_os_persistent_bg`)
 * - Immediate one-shot sweep requests (`luna_os_manual_sweep`)
 * - [LunaDaemonService] dataSync foreground service lifecycle
 * - [SystemServiceSupervisor], [LunaIpcBus], [DeviceHardwareMonitor], [DiagnosticsAndRecoveryEngine]
 * - Headless capability execution for scheduled background jobs & autonomous watchdogs
 */
class BackgroundOperationManager private constructor(
    context: Context
) {
    private val appContext = context.applicationContext
    private val osScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val bgDir = File(appContext.filesDir, "luna_background").apply { mkdirs() }
    val localWorkspaceDir = File(appContext.filesDir, "luna_local_workspace").apply { mkdirs() }
    val envDir = File(appContext.filesDir, "luna_env").apply { mkdirs() }
    val journalDir = File(appContext.filesDir, "luna_director_journal").apply { mkdirs() }
    val ipcDir = File(appContext.filesDir, "luna_ipc").apply { mkdirs() }
    val diagDir = File(appContext.filesDir, "luna_diagnostics").apply { mkdirs() }
    val ordersDir = File(appContext.filesDir, "luna_orders").apply { mkdirs() }
    val extMountsDir = File(appContext.filesDir, "luna_external_mounts").apply { mkdirs() }
    val ledgerDir = File(appContext.filesDir, "luna_ledger").apply { mkdirs() }
    val pluginsDir = File(appContext.filesDir, "luna_plugins").apply { mkdirs() }
    val remoteDir = File(appContext.filesDir, "luna_remote").apply { mkdirs() }
    val localMemoryDir = File(appContext.filesDir, "luna_local_memory").apply { mkdirs() }
    val sandboxDir = File(appContext.cacheDir, "luna_sandbox_bg").apply { mkdirs() }

    val localMemoryStore = com.example.os.LocalMemoryStore(localMemoryDir)
    val sharedLocalRepository = LocalWorkspaceRepository(storageDir = localWorkspaceDir)

    val store: BackgroundOperationStore = BackgroundOperationStore(bgDir)
    val state: StateFlow<BackgroundRuntimeSnapshot> = store.state

    val osEnvStore = OsEnvironmentStore(envDir)
    val snapshotStore = WorkspaceSnapshotStore(defaultMaterializeRoot = sandboxDir)
    val processManager = SandboxedProcessManager(
        sandboxBaseDir = sandboxDir,
        snapshotStore = snapshotStore,
        envStore = osEnvStore
    )

    val serviceSupervisor = SystemServiceSupervisor()
    val ipcBus = LunaIpcBus(storageDir = ipcDir)
    val hardwareMonitor = DeviceHardwareMonitor(appContext)
    val deviceInteractionEngine = DeviceInteractionEngine(appContext)
    val externalStorageBridge = ExternalStorageBridge(appContext, extMountsDir)
    val pluginManager = com.example.os.LunaPluginManager(pluginsDir)
    @Volatile
    private var liveUiBridgeProvider: (() -> com.example.capabilities.CapabilityRuntimeBridge?)? = null

    fun setLiveUiBridgeProvider(provider: (() -> com.example.capabilities.CapabilityRuntimeBridge?)?) {
        liveUiBridgeProvider = provider
    }

    val remoteAccessManager = com.example.os.RemoteAccessManager(remoteDir) {
        liveUiBridgeProvider?.invoke() ?: buildHeadlessBridge()
    }
    val orderCoordinator = LumenOrderCoordinator(
        ordersDir = ordersDir,
        deviceInteractionEngine = deviceInteractionEngine,
        ipcBus = ipcBus,
        snapshotStore = snapshotStore
    )
    val diagnosticsEngine = DiagnosticsAndRecoveryEngine(
        storageDirsProvider = { listOf(bgDir, localWorkspaceDir, envDir, journalDir, ipcDir, diagDir, ordersDir, ledgerDir, pluginsDir, remoteDir, localMemoryDir) },
        diagDir = diagDir,
        supervisor = serviceSupervisor,
        ipcBus = ipcBus,
        processManager = processManager,
        backgroundStore = store,
        daemonAliveProbe = { LunaDaemonService.isInstanceAlive }
    )

    @Volatile
    private var boundIpcClient: BoundIpcClient? = null
    private val sweepMutex = Mutex()
    private val bgConfigLock = Any()

    init {
        reconcileRuntimeStateOnStartup()
    }

    private fun reconcileRuntimeStateOnStartup() {
        diagnosticsEngine.installUncaughtExceptionHandler()

        // Reconcile stale daemonRunning flag if OS killed service process before onDestroy
        val snap = store.currentSnapshot()
        if (snap.daemonRunning && !LunaDaemonService.isInstanceAlive) {
            store.updateRuntimeFlags(daemonRunning = false)
            diagnosticsEngine.recordEvent(
                "recovered",
                "lifecycle",
                "Reconciled stale daemonRunning=true after process restart"
            )
        }

        registerCoreOsServices()
        osScope.launch {
            hardwareMonitor.startMonitoring()
            listOf(bgDir, localWorkspaceDir, envDir, journalDir, ipcDir, diagDir, ordersDir, extMountsDir, ledgerDir, pluginsDir, remoteDir).forEach {
                AtomicFileStore.cleanupOrphanTempFiles(it)
            }
            processManager.reapOrphanSandboxes()
            serviceSupervisor.bootCoreServices()
            diagnosticsEngine.runDiagnosticHealthCheck()
            if (orderCoordinator.hasPendingWork()) {
                processPendingOrders(source = "startup_recovery")
            }
        }

        runCatching {
            boundIpcClient = LunaIpcService.bindClient(appContext, ipcBus)
        }
    }

    private fun registerCoreOsServices() {
        serviceSupervisor.registerService(
            id = SystemServiceSupervisor.SVC_VFS_PERSISTENCE,
            title = "VFS Persistence Engine",
            category = "Storage",
            restartPolicy = ServiceRestartPolicy.ALWAYS,
            handlers = object : ManagedOsServiceHandlers {
                override suspend fun onStart(): ServiceHealthOutcome {
                    val dirs = listOf(bgDir, localWorkspaceDir, envDir, journalDir)
                    val ok = dirs.all { it.exists() || it.mkdirs() }
                    return ServiceHealthOutcome(ok, if (ok) "AtomicFileStore ready" else "Storage dir inaccessible")
                }

                override suspend fun healthCheck(): ServiceHealthOutcome {
                    val report = AtomicFileStore.auditDirectory(localWorkspaceDir, repairIfPossible = true)
                    return ServiceHealthOutcome(
                        report.corruptFiles == 0,
                        "files=${report.checkedFiles}, healthy=${report.healthyFiles}"
                    )
                }
            }
        )

        serviceSupervisor.registerService(
            id = SystemServiceSupervisor.SVC_IPC_BUS,
            title = "Reliable IPC Bus",
            category = "Messaging",
            dependencies = listOf(SystemServiceSupervisor.SVC_VFS_PERSISTENCE),
            restartPolicy = ServiceRestartPolicy.ALWAYS,
            handlers = object : ManagedOsServiceHandlers {
                override suspend fun onStart(): ServiceHealthOutcome {
                    ipcBus.sweepAndRecover()
                    return ServiceHealthOutcome(true, "IPC seq=${ipcBus.statusSnapshot().nextSeq}")
                }

                override suspend fun healthCheck(): ServiceHealthOutcome {
                    val st = ipcBus.statusSnapshot()
                    return ServiceHealthOutcome(
                        st.deadLetterCount < 25,
                        "pending=${st.pendingCount}, ack=${st.acknowledgedCount}, dead=${st.deadLetterCount}"
                    )
                }
            }
        )

        serviceSupervisor.registerService(
            id = SystemServiceSupervisor.SVC_HARDWARE_MONITOR,
            title = "Hardware Telemetry Monitor",
            category = "Device",
            restartPolicy = ServiceRestartPolicy.ALWAYS,
            handlers = object : ManagedOsServiceHandlers {
                override suspend fun onStart(): ServiceHealthOutcome {
                    hardwareMonitor.startMonitoring()
                    val hw = hardwareMonitor.refresh()
                    return ServiceHealthOutcome(true, "net=${hw.networkTransport}, bat=${hw.batteryLevelPct}%")
                }

                override suspend fun onStop() {
                    hardwareMonitor.stopMonitoring()
                }

                override suspend fun healthCheck(): ServiceHealthOutcome {
                    val hw = hardwareMonitor.refresh()
                    return ServiceHealthOutcome(true, "bat=${hw.batteryLevelPct}%, thermal=${hw.thermalStatus}")
                }
            }
        )

        serviceSupervisor.registerService(
            id = SystemServiceSupervisor.SVC_RECOVERY_WATCHDOG,
            title = "Diagnostics & Recovery",
            category = "Watchdog",
            dependencies = listOf(
                SystemServiceSupervisor.SVC_VFS_PERSISTENCE,
                SystemServiceSupervisor.SVC_IPC_BUS
            ),
            restartPolicy = ServiceRestartPolicy.ALWAYS,
            handlers = object : ManagedOsServiceHandlers {
                override suspend fun onStart(): ServiceHealthOutcome {
                    val rep = diagnosticsEngine.runDiagnosticHealthCheck()
                    return ServiceHealthOutcome(rep.overallHealthy, "issues=${rep.issues.size}")
                }

                override suspend fun healthCheck(): ServiceHealthOutcome {
                    val rep = diagnosticsEngine.runDiagnosticHealthCheck()
                    return ServiceHealthOutcome(rep.overallHealthy, "issues=${rep.issues.size}")
                }
            }
        )

        serviceSupervisor.registerService(
            id = SystemServiceSupervisor.SVC_WORKMANAGER_SCHEDULER,
            title = "WorkManager Scheduler",
            category = "Background",
            dependencies = listOf(SystemServiceSupervisor.SVC_VFS_PERSISTENCE),
            restartPolicy = ServiceRestartPolicy.ON_FAILURE,
            initialState = if (store.currentSnapshot().workScheduled) ServiceLifecycleState.RUNNING else ServiceLifecycleState.STOPPED,
            initialDetail = if (store.currentSnapshot().workScheduled) "Periodic work queued" else "Idle",
            handlers = object : ManagedOsServiceHandlers {
                override suspend fun onStart(): ServiceHealthOutcome {
                    val currentCfg = synchronized(bgConfigLock) { store.currentSnapshot().config }
                    if (currentCfg.persistentEnabled) {
                        setPersistentBackgroundEnabled(true)
                    }
                    val latestCfg = store.currentSnapshot().config
                    return ServiceHealthOutcome(true, "Interval=${latestCfg.intervalMinutes}m")
                }

                override suspend fun onStop() {
                    setPersistentBackgroundEnabled(false)
                }

                override suspend fun healthCheck(): ServiceHealthOutcome {
                    val cur = store.currentSnapshot()
                    return ServiceHealthOutcome(cur.failureStreak < 3, "sweeps=${cur.sweepCount}, streak=${cur.failureStreak}")
                }
            }
        )

        serviceSupervisor.registerService(
            id = SystemServiceSupervisor.SVC_DAEMON_FOREGROUND,
            title = "Foreground Daemon Service",
            category = "Background",
            dependencies = listOf(SystemServiceSupervisor.SVC_IPC_BUS),
            restartPolicy = ServiceRestartPolicy.MANUAL,
            initialState = if (LunaDaemonService.isInstanceAlive) ServiceLifecycleState.RUNNING else ServiceLifecycleState.STOPPED,
            initialDetail = if (LunaDaemonService.isInstanceAlive) "Active dataSync FGS" else "Stopped",
            handlers = object : ManagedOsServiceHandlers {
                override suspend fun onStart(): ServiceHealthOutcome {
                    setDaemonEnabled(true)
                    return ServiceHealthOutcome(true, "Daemon start requested")
                }

                override suspend fun onStop() {
                    setDaemonEnabled(false)
                }

                override suspend fun healthCheck(): ServiceHealthOutcome {
                    val cur = store.currentSnapshot()
                    val mismatch = cur.daemonRunning && !LunaDaemonService.isInstanceAlive
                    return ServiceHealthOutcome(!mismatch, if (LunaDaemonService.isInstanceAlive) "FGS alive" else "Stopped")
                }
            }
        )

        serviceSupervisor.registerService(
            id = SystemServiceSupervisor.SVC_DESKTOP_COMPOSITOR,
            title = "Desktop Compositor",
            category = "UI Shell",
            dependencies = listOf(SystemServiceSupervisor.SVC_HARDWARE_MONITOR),
            restartPolicy = ServiceRestartPolicy.ALWAYS,
            handlers = object : ManagedOsServiceHandlers {
                override suspend fun onStart(): ServiceHealthOutcome {
                    val ext = hardwareMonitor.telemetry.value.externalDisplayConnected
                    return ServiceHealthOutcome(true, if (ext) "External display active" else "Handheld/Preview ready")
                }

                override suspend fun healthCheck(): ServiceHealthOutcome {
                    val disp = hardwareMonitor.refresh().displayCount
                    return ServiceHealthOutcome(true, "displays=$disp")
                }
            }
        )

        serviceSupervisor.registerService(
            id = SystemServiceSupervisor.SVC_DEVICE_INTERACTION,
            title = "Device Interaction Bridge",
            category = "Device",
            dependencies = listOf(SystemServiceSupervisor.SVC_IPC_BUS),
            restartPolicy = ServiceRestartPolicy.ALWAYS,
            handlers = object : ManagedOsServiceHandlers {
                override suspend fun onStart(): ServiceHealthOutcome {
                    val dev = deviceInteractionEngine.inspectDeviceState()
                    return ServiceHealthOutcome(true, "notif=${dev.notificationsEnabled}, tts=${dev.ttsReady}")
                }

                override suspend fun healthCheck(): ServiceHealthOutcome {
                    val dev = deviceInteractionEngine.inspectDeviceState()
                    return ServiceHealthOutcome(
                        true,
                        "locked=${dev.isKeyguardLocked}, notif=${dev.notificationsEnabled}, orders=${orderCoordinator.listOrders().size}"
                    )
                }
            }
        )

        serviceSupervisor.registerService(
            id = SystemServiceSupervisor.SVC_EXTERNAL_STORAGE,
            title = "USB-C & External Storage Bridge",
            category = "Device",
            dependencies = listOf(SystemServiceSupervisor.SVC_HARDWARE_MONITOR),
            restartPolicy = ServiceRestartPolicy.ALWAYS,
            handlers = object : ManagedOsServiceHandlers {
                override suspend fun onStart(): ServiceHealthOutcome {
                    val list = externalStorageBridge.refreshDevices()
                    return ServiceHealthOutcome(true, "${list.size} mount(s) (${list.count { it.readable }} readable)")
                }

                override suspend fun onStop() {
                    externalStorageBridge.shutdown()
                }

                override suspend fun healthCheck(): ServiceHealthOutcome {
                    val list = externalStorageBridge.refreshDevices()
                    return ServiceHealthOutcome(true, "mounts=${list.size}, readable=${list.count { it.readable }}")
                }
            }
        )
    }

    fun syncSessionContext(
        userId: String,
        displayName: String?,
        email: String?,
        isLocalMode: Boolean
    ) {
        store.saveSession(
            BackgroundSessionContext(
                userId = userId,
                displayName = displayName,
                email = email,
                isLocalMode = isLocalMode
            )
        )
    }

    fun setPersistentBackgroundEnabled(
        enabled: Boolean,
        intervalMinutes: Int? = null,
        startDaemon: Boolean? = null
    ): BackgroundRuntimeSnapshot = synchronized(bgConfigLock) {
        val currentCfg = store.currentSnapshot().config
        val resolvedInterval = (intervalMinutes ?: currentCfg.intervalMinutes).coerceIn(15, 720)
        val resolvedDaemon = startDaemon ?: currentCfg.daemonEnabled
        store.updateConfig { cur ->
            cur.copy(
                persistentEnabled = enabled,
                intervalMinutes = resolvedInterval,
                daemonEnabled = if (enabled) resolvedDaemon else false
            )
        }
        val wm = runCatching { WorkManager.getInstance(appContext) }.getOrNull()
        if (enabled) {
            val req = PeriodicWorkRequestBuilder<LunaBackgroundWorker>(
                resolvedInterval.toLong(),
                TimeUnit.MINUTES
            )
                .setInputData(workDataOf(LunaBackgroundWorker.KEY_SOURCE to "workmanager"))
                .addTag(WORK_TAG)
                .build()
            wm?.enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                req
            )
            store.updateRuntimeFlags(workScheduled = wm != null)
            serviceSupervisor.updateObservedState(
                SystemServiceSupervisor.SVC_WORKMANAGER_SCHEDULER,
                if (wm != null) ServiceLifecycleState.RUNNING else ServiceLifecycleState.DEGRADED,
                if (wm != null) "Scheduled every ${resolvedInterval}m" else "WorkManager unavailable"
            )
            if (resolvedDaemon) {
                LunaDaemonService.start(appContext)
            } else {
                LunaDaemonService.stop(appContext)
            }
        } else {
            wm?.cancelUniqueWork(PERIODIC_WORK_NAME)
            store.updateRuntimeFlags(workScheduled = false, daemonRunning = false)
            serviceSupervisor.updateObservedState(
                SystemServiceSupervisor.SVC_WORKMANAGER_SCHEDULER,
                ServiceLifecycleState.STOPPED,
                "Work cancelled"
            )
            LunaDaemonService.stop(appContext)
        }
        store.currentSnapshot()
    }

    fun setDaemonEnabled(enabled: Boolean): BackgroundRuntimeSnapshot {
        val cur = store.currentSnapshot().config
        return setPersistentBackgroundEnabled(
            enabled = if (enabled) true else cur.persistentEnabled,
            intervalMinutes = cur.intervalMinutes,
            startDaemon = enabled
        )
    }

    fun setWatchdogOptions(
        snapshotEnabled: Boolean? = null,
        codeAuditEnabled: Boolean? = null,
        checkpointRecoveryEnabled: Boolean? = null
    ): BackgroundRuntimeSnapshot {
        return store.updateConfig { cur ->
            cur.copy(
                watchdogSnapshotEnabled = snapshotEnabled ?: cur.watchdogSnapshotEnabled,
                watchdogCodeAuditEnabled = codeAuditEnabled ?: cur.watchdogCodeAuditEnabled,
                autoCheckpointRecoveryCheck = checkpointRecoveryEnabled ?: cur.autoCheckpointRecoveryCheck
            )
        }
    }

    fun enqueueImmediateWorkManagerSweep(): BackgroundRuntimeSnapshot {
        val wm = runCatching { WorkManager.getInstance(appContext) }.getOrNull()
        val req = OneTimeWorkRequestBuilder<LunaBackgroundWorker>()
            .setInputData(workDataOf(LunaBackgroundWorker.KEY_SOURCE to "workmanager_oneshot"))
            .addTag(WORK_TAG)
            .build()
        wm?.enqueueUniqueWork(ONESHOT_WORK_NAME, ExistingWorkPolicy.REPLACE, req)
        return store.currentSnapshot()
    }

    fun scheduleCapabilityJob(
        capabilityId: String,
        args: Map<String, Any?> = emptyMap(),
        intervalMinutes: Int = 15,
        label: String = ""
    ): BackgroundJobRecord {
        val job = store.addOrUpdateJob(capabilityId, args, intervalMinutes, label)
        if (!store.currentSnapshot().config.persistentEnabled) {
            setPersistentBackgroundEnabled(enabled = true, intervalMinutes = intervalMinutes.coerceAtLeast(15))
        }
        return job
    }

    fun cancelCapabilityJob(jobId: String): Boolean = store.removeJob(jobId)

    fun toggleCapabilityJob(jobId: String, enabled: Boolean? = null): BackgroundJobRecord? =
        store.toggleJob(jobId, enabled)

    fun sendIpcTestPing(sender: String = "ui", recipient: String = "daemon"): Map<String, Any?> {
        val env = ipcBus.send(
            sender = sender,
            recipient = recipient,
            topic = "os.ping",
            payloadJson = """{"ts":${System.currentTimeMillis()}}"""
        )
        boundIpcClient?.sendViaMessenger(sender, recipient, "os.ping.messenger", env.payloadJson)
        return env.toCapabilityMap()
    }

    fun systemOsStatusSnapshot(): Map<String, Any?> = mapOf(
        "services" to serviceSupervisor.summaryMap(),
        "ipc" to ipcBus.statusSnapshot().toCapabilityMap(),
        "hardware" to hardwareMonitor.refresh().toCapabilityMap(),
        "diagnostics" to diagnosticsEngine.runDiagnosticHealthCheck().toCapabilityMap()
    )

    fun submitOrder(
        prompt: String,
        source: String = "ui",
        policyWire: String = AutonomyPolicy.BOUNDED_WORKSPACE.wire,
        preAuthorizedExternal: Boolean = false,
        notifyOnComplete: Boolean = true,
        speakOnComplete: Boolean = false,
        maxRounds: Int = 5
    ): LumenOrderRecord {
        val record = orderCoordinator.submitOrder(
            prompt = prompt,
            source = source,
            policyWire = policyWire,
            preAuthorizedExternal = preAuthorizedExternal,
            notifyOnComplete = notifyOnComplete,
            speakOnComplete = speakOnComplete,
            maxRounds = maxRounds
        )
        triggerOrderExecution("order_$source")
        return record
    }

    fun approveOrder(orderId: String): LumenOrderRecord? =
        orderCoordinator.approveOrder(orderId)?.also {
            triggerOrderExecution("order_approved")
        }

    fun cancelOrder(orderId: String, reason: String = "Cancelled by user"): LumenOrderRecord? =
        orderCoordinator.cancelOrder(orderId, reason)

    fun retryOrder(orderId: String): LumenOrderRecord? =
        orderCoordinator.retryOrder(orderId)?.also {
            triggerOrderExecution("order_retry")
        }

    fun triggerOrderExecution(source: String = "order_runner") {
        enqueueOrderRunnerWork(source)
        osScope.launch {
            processPendingOrders(source = source)
        }
    }

    fun enqueueOrderRunnerWork(source: String = "order_runner") {
        val wm = runCatching { WorkManager.getInstance(appContext) }.getOrNull() ?: return
        val req = OneTimeWorkRequestBuilder<LunaBackgroundWorker>()
            .setInputData(workDataOf(LunaBackgroundWorker.KEY_SOURCE to source))
            .addTag(WORK_TAG)
            .build()
        wm.enqueueUniqueWork(ORDER_WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, req)
    }

    suspend fun processPendingOrders(
        source: String = "order_runner",
        repositoryOverride: WorkspaceRepository? = null
    ): Int {
        if (!orderCoordinator.hasPendingWork()) return 0
        return orderCoordinator.processPendingOrders(
            source = source,
            bridgeProvider = {
                buildHeadlessBridge(
                    repositoryOverride = repositoryOverride,
                    allowSynchronousDrain = false
                ).apply { refreshWorkspaceCache() }
            },
            aiRepository = LumenAiRepository(
                backendOverride = RoutedInferenceBackend(ByoModelConfigStore(File(appContext.filesDir, "luna_models/provider.json"))) { createFirebaseBackend() }
            )
        )
    }

    fun buildHeadlessBridge(
        repositoryOverride: WorkspaceRepository? = null,
        allowSynchronousDrain: Boolean = true
    ): HeadlessCapabilityBridge {
        val session = store.currentSession()
        val directorStore = DirectorJournalStore(journalDir)
        val autonomousStore = AutonomousJournalStore(journalDir)
        val repo = repositoryOverride ?: resolveRepository(session)
        return HeadlessCapabilityBridge(
            repository = repo,
            userId = session.userId,
            userDisplayName = session.displayName,
            userEmail = session.email,
            snapshotStore = snapshotStore,
            processManager = processManager,
            osEnvStore = osEnvStore,
            backgroundStore = store,
            directorJournalStore = directorStore,
            autonomousJournalStore = autonomousStore,
            sandboxRootDir = sandboxDir,
            serviceSupervisor = serviceSupervisor,
            ipcBus = ipcBus,
            hardwareMonitor = hardwareMonitor,
            diagnosticsEngine = diagnosticsEngine,
            deviceInteractionEngine = deviceInteractionEngine,
            orderCoordinator = orderCoordinator,
            onTriggerOrderDrain = { triggerOrderExecution("capability_order") },
            onRunPendingOrdersNow = if (allowSynchronousDrain) {
                { processPendingOrders(source = "order_run_pending", repositoryOverride = repositoryOverride) }
            } else null,
            externalStorageBridge = externalStorageBridge,
            onControlBackground = { action, jobId, interval, daemonEnabled, _ ->
                controlFromCapability(action, jobId, interval, daemonEnabled)
            },
            executionLedgerStore = com.example.domain.LunaExecutionLedgerStore(ledgerDir),
            pluginManager = pluginManager,
            remoteAccessManager = remoteAccessManager,
            localMemoryStore = localMemoryStore
        )
    }

    /**
     * Executes one full maintenance sweep (recoverable checkpoint scan, watchdog capabilities,
     * service health probe, IPC sweep, hardware refresh, due scheduled capability jobs, and pending orders)
     * through [CapabilityRegistry.invoke] on [CapabilityChannel.BACKGROUND_WORKER].
     */
    suspend fun executeMaintenanceSweep(
        source: String = "workmanager",
        repositoryOverride: WorkspaceRepository? = null,
        nowMs: Long = System.currentTimeMillis()
    ): BackgroundRuntimeSnapshot = sweepMutex.withLock {
        val session = store.currentSession()
        val directorStore = DirectorJournalStore(journalDir)
        val autonomousStore = AutonomousJournalStore(journalDir)
        val bridge = buildHeadlessBridge(
            repositoryOverride = repositoryOverride,
            allowSynchronousDrain = false
        )
        bridge.refreshWorkspaceCache()
        val ctx = CapabilityInvocationContext(
            channel = CapabilityChannel.BACKGROUND_WORKER,
            bridge = bridge
        )

        val snap = store.currentSnapshot()
        val notes = mutableListOf<String>()
        var executedJobs = 0

        hardwareMonitor.refresh()
        ipcBus.sweepAndRecover()
        serviceSupervisor.probeAllServices(autoHeal = true)

        if (snap.config.watchdogSnapshotEnabled) {
            val t0 = System.currentTimeMillis()
            val res = CapabilityRegistry.invoke(
                capabilityId = "workspace.snapshot_create",
                rawArgs = mapOf("label" to "bg_$source"),
                context = ctx
            )
            store.appendExecution(
                source = source,
                capabilityId = "workspace.snapshot_create",
                ok = res.ok,
                summary = res.summary,
                durationMs = System.currentTimeMillis() - t0,
                nowMs = nowMs
            )
            notes += if (res.ok) "Snapshot OK" else "Snapshot failed"
        }

        if (snap.config.watchdogCodeAuditEnabled) {
            val t0 = System.currentTimeMillis()
            val codeFiles = bridge.listNodes(false).filter { it.nodeType == LumenNodeType.CODE }
            val braceWarn = codeFiles.count { n ->
                val txt = bridge.readNodePlainText(n)
                txt.count { it == '{' } != txt.count { it == '}' }
            }
            val statusRes = CapabilityRegistry.invoke(
                capabilityId = "sys.status",
                rawArgs = emptyMap(),
                context = ctx
            )
            val summary = "${statusRes.summary}; code=${codeFiles.size}, brace_warn=$braceWarn"
            store.appendExecution(
                source = source,
                capabilityId = "sys.status",
                ok = statusRes.ok,
                summary = summary,
                durationMs = System.currentTimeMillis() - t0,
                nowMs = nowMs
            )
            notes += "Audit:${codeFiles.size}c/${braceWarn}w"
        }

        val dirTask = if (snap.config.autoCheckpointRecoveryCheck) directorStore.loadRestorableState(session.userId) else null
        val autoMission = if (snap.config.autoCheckpointRecoveryCheck) autonomousStore.loadRestorable(session.userId) else null
        val dirCount = if (dirTask != null) 1 else 0
        val autoCount = if (
            autoMission != null && (
                autoMission.phase.isActiveLoop ||
                    autoMission.phase == com.example.domain.AutonomyPhase.PAUSED_FOR_APPROVAL ||
                    autoMission.phase == com.example.domain.AutonomyPhase.PAUSED_BY_USER
                )
        ) 1 else 0
        if (dirCount > 0 || autoCount > 0) {
            notes += "Checkpoints(dir=$dirCount,auto=$autoCount)"
        }

        val dueJobs = store.currentSnapshot().jobs.filter { it.enabled && it.nextRunMs <= nowMs }
        for (job in dueJobs) {
            val t0 = System.currentTimeMillis()
            val res = CapabilityRegistry.invoke(job.capabilityId, job.args, ctx)
            val dur = System.currentTimeMillis() - t0
            store.recordJobOutcome(job.id, res.ok, res.summary, nowMs)
            store.appendExecution(
                source = source,
                capabilityId = job.capabilityId,
                ok = res.ok,
                summary = "[${job.label}] ${res.summary}",
                durationMs = dur,
                nowMs = nowMs
            )
            executedJobs++
        }

        val ordersProcessed = if (orderCoordinator.hasPendingWork()) {
            orderCoordinator.processPendingOrders(
                source = source,
                bridgeProvider = {
                    bridge.refreshWorkspaceCache()
                    bridge
                },
                aiRepository = LumenAiRepository(
                backendOverride = RoutedInferenceBackend(ByoModelConfigStore(File(appContext.filesDir, "luna_models/provider.json"))) { createFirebaseBackend() }
            )
            )
        } else 0
        if (ordersProcessed > 0) {
            notes += "Orders:$ordersProcessed"
        }

        val summary = buildString {
            append("[$source] ")
            if (notes.isNotEmpty()) append(notes.joinToString(" · "))
            if (executedJobs > 0) append(" · Ran $executedJobs job(s)")
        }.trim()

        diagnosticsEngine.runDiagnosticHealthCheck()
        store.recordSweepSummary(
            summary = summary,
            recoverableDirectorTasks = dirCount,
            recoverableAutonomousMissions = autoCount,
            nowMs = nowMs
        )
    }

    suspend fun controlFromCapability(
        action: String,
        jobId: String? = null,
        intervalMinutes: Int? = null,
        daemonEnabled: Boolean? = null
    ): Map<String, Any?> {
        when (action.lowercase()) {
            "enable_persistent" -> setPersistentBackgroundEnabled(
                enabled = true,
                intervalMinutes = intervalMinutes ?: store.currentSnapshot().config.intervalMinutes,
                startDaemon = daemonEnabled ?: store.currentSnapshot().config.daemonEnabled
            )
            "disable_persistent" -> setPersistentBackgroundEnabled(enabled = false)
            "start_daemon" -> setDaemonEnabled(true)
            "stop_daemon" -> setDaemonEnabled(false)
            "run_sweep_now" -> executeMaintenanceSweep(source = "manual")
            "enqueue_workmanager" -> enqueueImmediateWorkManagerSweep()
            "cancel_job" -> if (!jobId.isNullOrBlank()) cancelCapabilityJob(jobId)
            "toggle_job" -> if (!jobId.isNullOrBlank()) toggleCapabilityJob(jobId)
        }
        return store.currentSnapshot().toCapabilityMap()
    }

    private fun resolveRepository(session: BackgroundSessionContext): WorkspaceRepository {
        if (!session.isLocalMode) {
            runCatching {
                return LumenRepository(appContext)
            }
        }
        return sharedLocalRepository
    }

    companion object {
        const val PERIODIC_WORK_NAME = "luna_os_persistent_bg"
        const val ONESHOT_WORK_NAME = "luna_os_manual_sweep"
        const val ORDER_WORK_NAME = "luna_os_order_runner"
        const val WORK_TAG = "luna_os_bg"

        @Volatile
        private var INSTANCE: BackgroundOperationManager? = null

        fun peekInstance(): BackgroundOperationManager? = INSTANCE

        fun getInstance(context: Context): BackgroundOperationManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: BackgroundOperationManager(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
