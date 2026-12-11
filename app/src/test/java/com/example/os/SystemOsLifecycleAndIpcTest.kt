package com.example.os

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.background.BackgroundOperationManager
import com.example.background.BackgroundOperationStore
import com.example.background.LunaDaemonService
import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.SandboxedProcessManager
import com.example.capabilities.WorkspaceSnapshotStore
import com.example.data.persistence.AtomicFileStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SystemOsLifecycleAndIpcTest {

    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(System.getProperty("java.io.tmpdir"), "luna_os_test_${UUID.randomUUID()}").apply {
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
    fun atomicFileStoreRecoversFromBackupWhenPrimaryCorruptedAndCleansTmp() {
        val dir = File(tempDir, "atomic_store").apply { mkdirs() }
        val target = File(dir, "state.json")

        AtomicFileStore.writeTextAtomic(target, """{"version":1,"status":"initial"}""")
        AtomicFileStore.writeTextAtomic(target, """{"version":2,"status":"good_backup"}""")

        // Verify sidecars exist
        assertTrue(File(dir, "state.json.bak").exists())
        assertTrue(File(dir, "state.json.sha256").exists())

        // Corrupt primary and drop an orphan .tmp file
        target.writeText("{BROKEN_JSON_CORRUPTION!!!", Charsets.UTF_8)
        val orphanTmp = File(dir, "other.json.tmp").apply { writeText("partial", Charsets.UTF_8) }

        val auditBefore = AtomicFileStore.auditDirectory(dir, repairIfPossible = false)
        assertEquals(1, auditBefore.corruptFiles)
        assertEquals(1, auditBefore.orphanTempFiles)

        val recovery = AtomicFileStore.readTextWithRecovery(target, validateJson = true)
        assertTrue(recovery.recoveredFromBackup)
        assertNotNull(recovery.quarantinedCorruptFile)
        assertEquals("""{"version":1,"status":"initial"}""", recovery.text)
        assertTrue(dir.listFiles()?.any { ".corrupt." in it.name } == true)

        assertEquals(1, AtomicFileStore.cleanupOrphanTempFiles(dir))
        assertFalse(orphanTmp.exists())
    }

    @Test
    fun sandboxedProcessManagerReapsOrphanDirectoriesOnStartup() {
        val sandboxDir = File(tempDir, "sandbox_reap").apply { mkdirs() }
        val orphan1 = File(sandboxDir, "proc_901").apply { mkdirs() }
        File(orphan1, "leftover.txt").writeText("stale")
        val orphan2 = File(sandboxDir, "proc_902").apply { mkdirs() }

        val mgr = SandboxedProcessManager(
            sandboxBaseDir = sandboxDir,
            snapshotStore = WorkspaceSnapshotStore(sandboxDir)
        )
        assertFalse(orphan1.exists())
        assertFalse(orphan2.exists())

        val health = mgr.auditSandboxHealth()
        assertEquals(0, health["orphan_dirs"])
        assertEquals(0, health["active_pids"])
        mgr.shutdown()
    }

    @Test
    fun systemServiceSupervisorEnforcesDependenciesAndAutoHealsDegradedServices() = runBlocking {
        val sup = SystemServiceSupervisor()
        val bootOrder = mutableListOf<String>()
        var failCheck = false

        sup.registerService(
            id = "dep.storage",
            title = "Storage",
            category = "Storage",
            restartPolicy = ServiceRestartPolicy.ALWAYS,
            handlers = object : ManagedOsServiceHandlers {
                override suspend fun onStart(): ServiceHealthOutcome {
                    bootOrder += "dep.storage"
                    return ServiceHealthOutcome(true, "Mounted")
                }
            }
        )
        sup.registerService(
            id = "svc.bus",
            title = "Bus",
            category = "IPC",
            dependencies = listOf("dep.storage"),
            restartPolicy = ServiceRestartPolicy.ALWAYS,
            handlers = object : ManagedOsServiceHandlers {
                override suspend fun onStart(): ServiceHealthOutcome {
                    bootOrder += "svc.bus"
                    failCheck = false
                    return ServiceHealthOutcome(true, "Connected")
                }

                override suspend fun healthCheck(): ServiceHealthOutcome =
                    if (failCheck) ServiceHealthOutcome(false, "Simulated drop") else ServiceHealthOutcome(true, "Healthy")
            }
        )

        // Starting child starts dependency first
        val busRec = sup.startService("svc.bus")
        assertNotNull(busRec)
        assertEquals(listOf("dep.storage", "svc.bus"), bootOrder)
        assertEquals(ServiceLifecycleState.RUNNING, sup.getService("dep.storage")?.state)
        assertEquals(ServiceLifecycleState.RUNNING, busRec!!.state)

        // Induce failure -> probe with autoHeal restarts svc.bus cleanly
        failCheck = true
        sup.probeAllServices(autoHeal = true)
        val healed = sup.getService("svc.bus")!!
        assertEquals(ServiceLifecycleState.RUNNING, healed.state)
        assertEquals(1, healed.restartCount)
    }

    @Test
    fun lunaIpcBusPersistsEnvelopesAcksAndHandlesDeadLetters() {
        val ipcDir = File(tempDir, "ipc_store")
        val bus1 = LunaIpcBus(storageDir = ipcDir)

        val e1 = bus1.send("ui", "daemon", "task.run", """{"cmd":"sweep"}""", correlationId = "c_1")
        val e2 = bus1.send("worker", "ui", "sync.fail", """{}""", maxAttempts = 2)

        assertEquals(1L, e1.seq)
        assertEquals(2L, e2.seq)

        // Poll delivers to daemon
        val polled = bus1.poll(recipient = "daemon", markDelivered = true)
        assertEquals(1, polled.size)
        assertEquals(IpcDeliveryStatus.DELIVERED, polled.first().status)

        // Ack marks acknowledged
        val acked = bus1.ack(e1.id, "daemon")
        assertNotNull(acked)
        assertEquals(IpcDeliveryStatus.ACKNOWLEDGED, acked!!.status)

        // Two failed attempts send e2 to dead-letter
        bus1.nack(e2.id, "consumer offline 1")
        val dl = bus1.nack(e2.id, "consumer offline 2")
        assertEquals(IpcDeliveryStatus.DEAD_LETTER, dl?.status)

        // Cold restart reloads from AtomicFileStore
        val bus2 = LunaIpcBus(storageDir = ipcDir)
        val snap = bus2.statusSnapshot()
        assertEquals(2, snap.totalEnvelopes)
        assertEquals(1, snap.acknowledgedCount)
        assertEquals(1, snap.deadLetterCount)
        assertEquals(3L, snap.nextSeq)
    }

    @Test
    fun backgroundManagerReconcilesStaleDaemonAndDaemonHandlesApi34Timeout() {
        val controller = Robolectric.buildService(LunaDaemonService::class.java).create()
        val service = controller.get()
        val mgr = BackgroundOperationManager.getInstance(context)

        // Simulate FGS quota timeout (Android 14+ dataSync limit)
        mgr.store.updateConfig { it.copy(persistentEnabled = true, daemonEnabled = true) }
        mgr.store.updateRuntimeFlags(daemonRunning = true)

        service.onTimeout(startId = 1, fgsType = 1)
        assertFalse(mgr.state.value.daemonRunning)
        assertFalse(mgr.state.value.config.daemonEnabled)
        assertFalse(LunaDaemonService.isInstanceAlive)
    }
}
