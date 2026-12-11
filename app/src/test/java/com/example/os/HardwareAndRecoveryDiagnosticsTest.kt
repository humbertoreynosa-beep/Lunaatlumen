package com.example.os

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.background.BackgroundOperationManager
import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityInvocationContext
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.McpCapabilityServer
import com.example.data.model.LumenNode
import com.example.data.persistence.AtomicFileStore
import com.example.data.repository.LocalWorkspaceRepository
import com.example.domain.TerminalOutputLine
import com.example.domain.TerminalSessionState
import com.example.domain.TerminalWorkspaceSnapshot
import com.example.domain.WorkspaceTerminalEngine
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HardwareAndRecoveryDiagnosticsTest {

    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(System.getProperty("java.io.tmpdir"), "luna_hw_diag_${UUID.randomUUID()}").apply {
            mkdirs()
        }
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        CapabilityRegistry.clearEvents()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun hardwareMonitorReadsRealSystemMetricsAndSafelySamplesSensors() = runBlocking {
        val monitor = DeviceHardwareMonitor(context)
        monitor.startMonitoring()
        val snap = monitor.refresh()

        assertTrue(snap.displayCount >= 1)
        assertTrue(snap.internalTotalMb >= 0L)
        assertTrue(snap.ramTotalMb >= 0L)
        val sensors = monitor.availableSensors()
        val samples = monitor.sampleLiveSensors(timeoutMs = 80L)
        assertNotNullOrThrow(sensors)
        assertNotNullOrThrow(samples)
        monitor.triggerHaptic("tick")
        monitor.stopMonitoring()
    }

    @Test
    fun diagnosticsEngineJournalsCrashesDetectsFaultsAndAutoRecovers() = runBlocking {
        val mgr = BackgroundOperationManager.getInstance(context)
        val diagDir = File(tempDir, "diag_custom").apply { mkdirs() }
        val customStoreDir = File(tempDir, "store_custom").apply { mkdirs() }
        val customSandbox = File(tempDir, "sandbox_custom").apply { mkdirs() }

        // Prepare healthy backup then corrupt primary
        val sampleFile = File(customStoreDir, "sample.json")
        AtomicFileStore.writeTextAtomic(sampleFile, """{"ok":1}""")
        AtomicFileStore.writeTextAtomic(sampleFile, """{"ok":2}""")
        sampleFile.writeText("{BROKEN", Charsets.UTF_8)

        // Create orphan tmp and orphan proc_* dir
        File(customStoreDir, "temp_leftover.json.tmp").writeText("partial")
        File(customSandbox, "proc_777").mkdirs()

        val procMgr = com.example.capabilities.SandboxedProcessManager(sandboxBaseDir = customSandbox)
        // Re-create orphan after procMgr init to simulate stale mid-run artifact
        File(customSandbox, "proc_778").mkdirs()

        val sup = SystemServiceSupervisor()
        sup.registerService("test.svc", "TestSvc", "System", restartPolicy = ServiceRestartPolicy.ALWAYS)
        sup.updateObservedState("test.svc", ServiceLifecycleState.DEGRADED, "Simulated fault", "fault")

        val ipc = LunaIpcBus(File(tempDir, "ipc_diag"))
        val engine = DiagnosticsAndRecoveryEngine(
            storageDirsProvider = { listOf(customStoreDir, diagDir) },
            diagDir = diagDir,
            supervisor = sup,
            ipcBus = ipc,
            processManager = procMgr,
            backgroundStore = mgr.store,
            daemonAliveProbe = { false }
        )

        engine.recordCrash("TestThread", IllegalStateException("Crash breadcrumb test"))
        val healthBefore = engine.runDiagnosticHealthCheck()
        assertFalse(healthBefore.overallHealthy)
        assertEquals(1, healthBefore.corruptFileCount)
        assertEquals(1, healthBefore.orphanTempCount)
        assertEquals(1, healthBefore.orphanSandboxDirCount)
        assertEquals(1, healthBefore.crashBreadcrumbsCount)
        assertTrue(healthBefore.degradedServices.contains("test.svc(degraded)"))

        // Perform full auto-recovery
        val rec = engine.performAutoRecovery()
        assertEquals(1, rec.recoveredFilesFromBackup)
        assertEquals(1, rec.orphanTempCleaned)
        assertEquals(1, rec.orphanSandboxesReaped)
        assertEquals(1, rec.servicesRestarted)
        assertTrue(rec.postCheckHealthy)
        assertEquals("""{"ok":1}""", AtomicFileStore.readTextOrNull(sampleFile))

        procMgr.shutdown()
    }

    @Test
    fun allSystemOsCapabilitiesAndTerminalCommandsShareSingleRegistry() = runBlocking {
        val mgr = BackgroundOperationManager.getInstance(context)
        val repo = LocalWorkspaceRepository(storageDir = File(tempDir, "term_repo"))
        repo.ensureWorkspaceAndSeed("u1", "Tester")

        // Ensure services booted
        mgr.serviceSupervisor.bootCoreServices()

        val bridge = com.example.background.HeadlessCapabilityBridge(
            repository = repo,
            userId = "u1",
            userDisplayName = "Tester",
            userEmail = "tester@luna.osx",
            snapshotStore = mgr.snapshotStore,
            processManager = mgr.processManager,
            osEnvStore = mgr.osEnvStore,
            backgroundStore = mgr.store,
            directorJournalStore = com.example.domain.DirectorJournalStore(mgr.journalDir),
            autonomousJournalStore = com.example.domain.AutonomousJournalStore(mgr.journalDir),
            serviceSupervisor = mgr.serviceSupervisor,
            ipcBus = mgr.ipcBus,
            hardwareMonitor = mgr.hardwareMonitor,
            diagnosticsEngine = mgr.diagnosticsEngine
        ).apply { refreshWorkspaceCache() }

        // Check MCP tools/list includes all new capabilities
        val toolsJson = McpCapabilityServer.buildToolsListJsonRpc(42).toString()
        listOf(
            "sys.services", "sys.service_control", "ipc.send", "ipc.poll",
            "ipc.status", "hw.status", "hw.sensors", "hw.haptics", "diag.status", "diag.recover"
        ).forEach { mcpName ->
            assertTrue("Missing $mcpName in MCP manifest", toolsJson.contains(mcpName))
        }

        // Invoke through Terminal commands using CapabilityChannel.CLI
        val termSnap = TerminalWorkspaceSnapshot(
            userDisplayName = "Tester",
            userEmail = "tester@luna.osx",
            activeSpaceLabel = "Code",
            activeCodeNode = null,
            nodes = emptyList<LumenNode>(),
            contentProvider = { emptyMap() }
        )
        var session = TerminalSessionState()
        session = WorkspaceTerminalEngine.execute("services list", session, termSnap, capabilityBridge = bridge)
        session = WorkspaceTerminalEngine.execute("ipc send daemon cli.ping hello", session, termSnap, capabilityBridge = bridge)
        session = WorkspaceTerminalEngine.execute("ipc poll daemon", session, termSnap, capabilityBridge = bridge)
        session = WorkspaceTerminalEngine.execute("hw", session, termSnap, capabilityBridge = bridge)
        session = WorkspaceTerminalEngine.execute("sensors", session, termSnap, capabilityBridge = bridge)
        session = WorkspaceTerminalEngine.execute("diag", session, termSnap, capabilityBridge = bridge)
        session = WorkspaceTerminalEngine.execute("recover", session, termSnap, capabilityBridge = bridge)

        val combinedOut = session.lines.joinToString("\n") { it.text }
        assertTrue(combinedOut.contains("vfs.persistence"))
        assertTrue(combinedOut.contains("cli.ping"))
        assertTrue(combinedOut.contains("Battery:"))
        assertTrue(combinedOut.contains("Diagnostics:") || combinedOut.contains("Recovered"))

        val cliEvents = CapabilityRegistry.recentEvents(limit = 30, channel = CapabilityChannel.CLI)
        assertTrue(cliEvents.any { it.capabilityId == "sys.services" && it.ok })
        assertTrue(cliEvents.any { it.capabilityId == "ipc.send" && it.ok })
        assertTrue(cliEvents.any { it.capabilityId == "hw.status" && it.ok })
        assertTrue(cliEvents.any { it.capabilityId == "diag.recover" && it.ok })

        // Verify direct invoke works too
        val directRes = CapabilityRegistry.invoke(
            "hw.haptics",
            mapOf("pattern" to "confirm"),
            CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, bridge)
        )
        assertTrue(directRes.ok)
    }

    private fun assertNotNullOrThrow(value: Any?) {
        org.junit.Assert.assertNotNull(value)
    }
}
