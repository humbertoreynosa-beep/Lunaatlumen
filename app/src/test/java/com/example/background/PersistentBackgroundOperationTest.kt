package com.example.background

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.OsEnvironmentStore
import com.example.data.model.LumenNodeType
import com.example.data.repository.LocalWorkspaceRepository
import com.example.domain.DirectorJournalStore
import com.example.domain.JournalPhase
import com.example.domain.PersistedDirectorTask
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class PersistentBackgroundOperationTest {

    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(System.getProperty("java.io.tmpdir"), "luna_bg_test_${UUID.randomUUID()}").apply {
            mkdirs()
        }
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        CapabilityRegistry.clearEvents()
    }

    @After
    fun tearDown() {
        runCatching { WorkManager.getInstance(context).cancelAllWork() }
        tempDir.deleteRecursively()
    }

    @Test
    fun localWorkspaceRepositoryPersistsNodesContentAndMailAcrossRestarts(): Unit = runBlocking {
        val repoDir = File(tempDir, "local_repo")
        val repo1 = LocalWorkspaceRepository(storageDir = repoDir)
        repo1.ensureWorkspaceAndSeed("local_u1", "Ada")

        val createdNode = repo1.createFile(
            userId = "local_u1",
            type = LumenNodeType.CODE,
            name = "persistent_script.js",
            content = mapOf("text" to "console.log('persisted across restart');", "lang" to "js"),
            parent = "root"
        )
        repo1.sendEmail(
            senderUserId = "local_u1",
            senderLumenEmail = "ada@lumen.com",
            rawTo = "team@lumen.com",
            subject = "Persistent Note",
            body = "Still here after restart"
        )

        // New instance simulating cold process restart from same storageDir
        val repo2 = LocalWorkspaceRepository(storageDir = repoDir)
        val reloadedNodes = repo2.getNodesOnce("local_u1")
        val reloadedFile = reloadedNodes.firstOrNull { it.id == createdNode.id }
        assertNotNull(reloadedFile)
        assertEquals("persistent_script.js", reloadedFile!!.name)

        val reloadedContent = repo2.getNodeContentOnce("local_u1", createdNode.id)
        assertEquals("console.log('persisted across restart');", reloadedContent["text"])

        // Verify workspace seed metadata and messages survived
        val ws = repo2.getWorkspaceOnce("local_u1")
        assertNotNull(ws)
        assertEquals("Ada", ws!!.displayName)
        val reloadedMessages = repo2.observeMessages("local_u1").first()
        assertTrue(reloadedMessages.any { it.subject == "Persistent Note" })
    }

    @Test
    fun osEnvironmentStorePersistsProtectsCoreKeysAndFiltersSandboxEnv() {
        val envDir = File(tempDir, "env_store")
        val store1 = OsEnvironmentStore(storageDir = envDir)
        store1.set("APP_MODE", "autonomous")
        store1.set("PATH", "/evil/override")
        store1.set("LD_PRELOAD", "/tmp/libbad.so")
        store1.set("TMPDIR", "/evil/tmp")
        store1.unset("OS")
        store1.unset("SHELL")
        store1.unset("HOME")

        // Protected keys must not be unset
        assertEquals("Luna.OsX 3.0", store1["OS"])
        assertEquals("/bin/lsh", store1["SHELL"])
        assertEquals("/", store1["HOME"])

        // Safe subprocess env strips PATH, LD_*, HOME, TMPDIR
        val safeEnv = store1.safeSubprocessEnv()
        assertEquals("autonomous", safeEnv["APP_MODE"])
        assertFalse(safeEnv.containsKey("PATH"))
        assertFalse(safeEnv.containsKey("LD_PRELOAD"))
        assertFalse(safeEnv.containsKey("TMPDIR"))
        assertFalse(safeEnv.containsKey("HOME"))

        // Reload from disk in a second instance
        val store2 = OsEnvironmentStore(storageDir = envDir)
        assertEquals("autonomous", store2["APP_MODE"])
    }

    @Test
    fun backgroundOperationStoreAndManagerRunWorkManagerSweepAndScheduledJobs(): Unit = runBlocking {
        val mgr = BackgroundOperationManager.getInstance(context)
        mgr.syncSessionContext("bg_tester", "BG Tester", "bg@example.com", isLocalMode = true)

        val snapshotAfterEnable = mgr.setPersistentBackgroundEnabled(
            enabled = true,
            intervalMinutes = 30,
            startDaemon = false
        )
        assertTrue(snapshotAfterEnable.config.persistentEnabled)
        assertEquals(30, snapshotAfterEnable.config.intervalMinutes)
        assertTrue(snapshotAfterEnable.workScheduled)

        val wm = WorkManager.getInstance(context)
        val infos = wm.getWorkInfosForUniqueWork(BackgroundOperationManager.PERIODIC_WORK_NAME).get()
        assertFalse(infos.isEmpty())
        assertTrue(
            infos.first().state == WorkInfo.State.ENQUEUED ||
                infos.first().state == WorkInfo.State.RUNNING
        )

        // Seed a recoverable Director checkpoint on disk
        val directorStore = DirectorJournalStore(mgr.journalDir)
        directorStore.save(
            PersistedDirectorTask(
                taskId = "task_bg_check",
                userId = "bg_tester",
                intent = "Pending migration",
                summary = "Paused task",
                phase = JournalPhase.RECOVERY_NEEDED,
                revisionCount = 0,
                cycle = 1,
                activeIndex = 0,
                failedStepIndex = 0,
                baselineSnapshotId = null,
                failureReason = "Process stopped",
                approvalReason = null,
                steps = emptyList(),
                executionLog = listOf("Paused"),
                updatedAtMs = System.currentTimeMillis()
            )
        )

        // Schedule a custom capability job due immediately
        val job = mgr.scheduleCapabilityJob(
            capabilityId = "sys.status",
            args = emptyMap(),
            intervalMinutes = 15,
            label = "Heartbeat telemetry"
        )
        assertEquals("sys.status", job.capabilityId)

        // Execute Worker directly using WorkManager TestListenableWorkerBuilder
        val worker = TestListenableWorkerBuilder<LunaBackgroundWorker>(context)
            .setInputData(workDataOf(LunaBackgroundWorker.KEY_SOURCE to "workmanager"))
            .build()
        val workerResult = worker.startWork().get()
        assertEquals(ListenableWorker.Result.success(), workerResult)

        val afterSweep = mgr.state.value
        assertTrue(afterSweep.sweepCount >= 1)
        assertTrue(afterSweep.recoverableDirectorTasks >= 1)
        val updatedJob = afterSweep.jobs.firstOrNull { it.id == job.id }
        assertNotNull(updatedJob)
        assertTrue(updatedJob!!.runCount >= 1)
        assertEquals("completed", updatedJob.lastStatus)

        // Verify WorkManager worker published to unified CapabilityRegistry bus
        val bgEvents = CapabilityRegistry.recentEvents(limit = 30, channel = CapabilityChannel.BACKGROUND_WORKER)
        assertTrue(bgEvents.any { it.capabilityId == "workspace.snapshot_create" && it.ok })
        assertTrue(bgEvents.any { it.capabilityId == "sys.status" && it.ok })

        // Test job persistence on reload via BackgroundOperationStore directly
        val storeDir = File(tempDir, "bg_store_reload")
        val s1 = BackgroundOperationStore(storeDir)
        s1.updateConfig { it.copy(persistentEnabled = true, intervalMinutes = 45) }
        val j1 = s1.addOrUpdateJob("fs.read_tree", mapOf("path" to "/"), 20, "Tree watch")
        val s2 = BackgroundOperationStore(storeDir)
        assertTrue(s2.currentSnapshot().config.persistentEnabled)
        assertEquals(45, s2.currentSnapshot().config.intervalMinutes)
        assertNotNull(s2.currentSnapshot().jobs.firstOrNull { it.id == j1.id })

        // Clean up job and disable background persistence
        assertTrue(mgr.cancelCapabilityJob(job.id))
        assertNull(mgr.state.value.jobs.firstOrNull { it.id == job.id })
        val afterDisable = mgr.setPersistentBackgroundEnabled(enabled = false)
        assertFalse(afterDisable.config.persistentEnabled)
        assertFalse(afterDisable.workScheduled)
    }
}
