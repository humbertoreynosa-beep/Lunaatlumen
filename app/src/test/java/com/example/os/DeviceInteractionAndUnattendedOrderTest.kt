package com.example.os

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.background.BackgroundOperationManager
import com.example.background.BackgroundOperationStore
import com.example.background.HeadlessCapabilityBridge
import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.McpCapabilityServer
import com.example.capabilities.OsEnvironmentStore
import com.example.capabilities.SandboxedProcessManager
import com.example.capabilities.WorkspaceSnapshotStore
import com.example.data.persistence.AtomicFileStore
import com.example.data.repository.LocalWorkspaceRepository
import com.example.domain.AutonomousJournalStore
import com.example.domain.DirectorJournalStore
import com.example.domain.TerminalSessionState
import com.example.domain.TerminalWorkspaceSnapshot
import com.example.domain.WorkspaceTerminalEngine
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class DeviceInteractionAndUnattendedOrderTest {

    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(System.getProperty("java.io.tmpdir"), "luna_device_orders_${UUID.randomUUID()}").apply {
            mkdirs()
        }
        CapabilityRegistry.clearEvents()
        Shadows.shadowOf(context.applicationContext as Application)
            .grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private suspend fun buildStandaloneHeadlessEnv(
        userId: String = "unattended_u1"
    ): Triple<LumenOrderCoordinator, LocalWorkspaceRepository, Pair<HeadlessCapabilityBridge, LunaIpcBus>> {
        val repoDir = File(tempDir, "shared_repo").apply { mkdirs() }
        val repo = LocalWorkspaceRepository(storageDir = repoDir)
        repo.ensureWorkspaceAndSeed(userId, "Unattended Tester")

        val snapStore = WorkspaceSnapshotStore(defaultMaterializeRoot = File(tempDir, "snaps"))
        val envStore = OsEnvironmentStore(File(tempDir, "env"))
        val procMgr = SandboxedProcessManager(
            sandboxBaseDir = File(tempDir, "sandbox"),
            snapshotStore = snapStore,
            envStore = envStore
        )
        val bgStore = BackgroundOperationStore(File(tempDir, "bg"))
        val dirStore = DirectorJournalStore(File(tempDir, "dir"))
        val autoStore = AutonomousJournalStore(File(tempDir, "dir"))
        val ipcBus = LunaIpcBus(File(tempDir, "ipc"))
        val devEngine = DeviceInteractionEngine(context)
        val orderCoord = LumenOrderCoordinator(
            ordersDir = File(tempDir, "orders"),
            deviceInteractionEngine = devEngine,
            ipcBus = ipcBus,
            snapshotStore = snapStore
        )
        val bridge = HeadlessCapabilityBridge(
            repository = repo,
            userId = userId,
            userDisplayName = "Unattended Tester",
            userEmail = null,
            snapshotStore = snapStore,
            processManager = procMgr,
            osEnvStore = envStore,
            backgroundStore = bgStore,
            directorJournalStore = dirStore,
            autonomousJournalStore = autoStore,
            sandboxRootDir = File(tempDir, "sandbox"),
            ipcBus = ipcBus,
            deviceInteractionEngine = devEngine,
            orderCoordinator = orderCoord
        )
        bridge.refreshWorkspaceCache()
        return Triple(orderCoord, repo, bridge to ipcBus)
    }

    @Test
    fun deviceInteractionEngineSupportsClipboardNotificationsAudioAndSafeIntentAllowlist() {
        val engine = DeviceInteractionEngine(context)

        val clipWrite = engine.writeClipboard("Luna clipboard payload", "TestLabel")
        assertTrue(clipWrite.summary, clipWrite.ok)
        val clipRead = engine.readClipboard()
        assertTrue(clipRead.summary, clipRead.ok)
        assertEquals("Luna clipboard payload", clipRead.data["text"])

        val notif = engine.postNotification("Luna Test", "Notification ready", "high")
        assertTrue(notif.summary, notif.ok)
        assertEquals(true, notif.data["posted"])

        val vol = engine.setStreamVolumePct("music", 60)
        assertTrue(vol.summary, vol.ok)
        val audio = engine.getAudioStatus()
        assertTrue(audio.ok)

        val badJs = engine.openDeviceTarget("url", "javascript:alert(1)")
        assertFalse(badJs.ok)
        assertEquals("UNSAFE_INTENT_TARGET", badJs.errorCode)

        val badFile = engine.openDeviceTarget("url", "file:///etc/passwd")
        assertFalse(badFile.ok)
        assertEquals("UNSAFE_INTENT_TARGET", badFile.errorCode)

        // When locked / backgrounded, valid Settings intent defers cleanly to notification
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        Shadows.shadowOf(km).setKeyguardLocked(true)
        val deferredSettings = engine.openDeviceTarget("settings", "wifi", "Wi-Fi Panel")
        assertTrue(deferredSettings.summary, deferredSettings.ok)
        assertEquals(true, deferredSettings.data["deferred_via_notification"])
        assertEquals(true, deferredSettings.data["notification_posted"])
        Shadows.shadowOf(km).setKeyguardLocked(false)

        // Expanded Android Intents: browser, domain auto-https, search, empty & numbered dialer, camera, maps, and app launch
        val browserIntent = engine.buildValidatedIntent("browser", "", "")
        assertNotNull("Expected browser Intent to build without error", browserIntent)

        val domainIntent = engine.buildValidatedIntent("url", "wikipedia.org", "")
        assertEquals("https://wikipedia.org", domainIntent?.dataString)

        val searchIntent = engine.buildValidatedIntent("search", "luna kotlin", "")
        assertTrue(searchIntent?.dataString?.contains("google.com/search") == true)

        val emptyDial = engine.buildValidatedIntent("dial", "", "")
        assertEquals(android.content.Intent.ACTION_DIAL, emptyDial?.action)

        val numberedDial = engine.buildValidatedIntent("dial", "+1 555-0199", "")
        assertEquals(android.content.Intent.ACTION_DIAL, numberedDial?.action)
        assertTrue(numberedDial?.dataString?.startsWith("tel:") == true)
        assertTrue(numberedDial?.dataString?.contains("555") == true)

        val camIntent = engine.buildValidatedIntent("camera", "", "")
        assertNotNull(camIntent)

        val missingApp = engine.openDeviceTarget("app", "nonexistent_app_package_xyz")
        assertFalse(missingApp.ok)
        assertEquals("APP_NOT_FOUND", missingApp.errorCode)

        // Direct command routing maps plain English phone commands directly to device.open
        val openBrowserPlan = com.example.data.ai.LunaCoreIntelligence.tryPlanDirectDeviceCommand("Open my web browser")
        assertNotNull(openBrowserPlan)
        val openBrowserOp = openBrowserPlan!!.operations.single() as com.example.data.ai.AiScreenOperation.CapabilityCall
        assertEquals("device.open", openBrowserOp.capabilityId)
        assertEquals("browser", openBrowserOp.args["target"])

        val dialPlan = com.example.data.ai.LunaCoreIntelligence.tryPlanDirectDeviceCommand("Call 555-0199")
        assertNotNull(dialPlan)
        val dialOp = dialPlan!!.operations.single() as com.example.data.ai.AiScreenOperation.CapabilityCall
        assertEquals("device.open", dialOp.capabilityId)
        assertEquals("dial", dialOp.args["target"])
        assertEquals("555-0199", dialOp.args["value"])
    }

    @Test
    fun unattendedOrderCompletesHeadlesslyWithoutViewModelAndWritesToSharedWorkspace(): Unit = runBlocking {
        val (coord, repo, pair) = buildStandaloneHeadlessEnv()
        val (bridge, ipcBus) = pair

        // Submit an order completely without LumenViewModel alive
        val order = coord.submitOrder(
            prompt = "Inspect workspace and write a summary report to disk",
            source = "cli",
            notifyOnComplete = true,
            speakOnComplete = false
        )
        assertEquals(OrderStatus.QUEUED, order.status)

        val processed = coord.processPendingOrders(
            source = "test_worker",
            bridgeProvider = {
                bridge.refreshWorkspaceCache()
                bridge
            }
        )
        assertEquals(1, processed)

        val completed = coord.getOrder(order.orderId)
        assertNotNull(completed)
        assertEquals(OrderStatus.COMPLETED, completed!!.status)
        assertNotNull(completed.baselineSnapshotId)
        assertNotNull(completed.finalSnapshotId)
        assertNotNull(completed.deliverablePath)
        assertTrue(completed.operationsExecuted >= 2)

        // Verify deliverable actually landed in shared LocalWorkspaceRepository
        val nodes = repo.getNodesOnce("unattended_u1")
        assertTrue(
            "Expected deliverable ${completed.deliverablePath} in shared repo nodes: ${nodes.map { it.name }}",
            nodes.any { it.name == completed.deliverablePath && !it.trashed }
        )

        // Verify IPC envelopes and BACKGROUND_WORKER capability bus events
        val envelopes = ipcBus.poll(topic = "order.completed", limit = 10)
        assertTrue(envelopes.isNotEmpty())
        val workerEvents = CapabilityRegistry.eventsFlow.value.filter { it.channel == CapabilityChannel.BACKGROUND_WORKER }
        assertTrue(workerEvents.any { it.capabilityId == "device.state" })
        assertTrue(workerEvents.any { it.capabilityId == "fs.write_file" })
    }

    @Test
    fun interruptedOrderRecoveryAfterProcessRestartAutoResumesToCompletion(): Unit = runBlocking {
        val ordersDir = File(tempDir, "restart_orders").apply { mkdirs() }
        val inFlightJson = JSONArray().put(
            LumenOrderRecord(
                orderId = "ord_restarted1",
                prompt = "Create an audit report after process restart",
                source = "ui",
                status = OrderStatus.RUNNING,
                round = 0,
                maxRounds = 4
            ).toJsonObject()
        ).toString(2)
        AtomicFileStore.writeTextAtomic(File(ordersDir, "lumen_orders.json"), inFlightJson)

        val repoDir = File(tempDir, "restart_repo").apply { mkdirs() }
        val repo = LocalWorkspaceRepository(storageDir = repoDir)
        repo.ensureWorkspaceAndSeed("restart_u1", "Restart Tester")
        val snapStore = WorkspaceSnapshotStore(defaultMaterializeRoot = File(tempDir, "restart_snaps"))
        val envStore = OsEnvironmentStore(File(tempDir, "restart_env"))
        val procMgr = SandboxedProcessManager(File(tempDir, "restart_sb"), snapStore, envStore)
        val bgStore = BackgroundOperationStore(File(tempDir, "restart_bg"))
        val dirStore = DirectorJournalStore(File(tempDir, "restart_dir"))
        val autoStore = AutonomousJournalStore(File(tempDir, "restart_dir"))
        val ipcBus = LunaIpcBus(File(tempDir, "restart_ipc"))
        val devEngine = DeviceInteractionEngine(context)

        // Recreate LumenOrderCoordinator simulating process restart
        val restartedCoord = LumenOrderCoordinator(ordersDir, devEngine, ipcBus, snapStore)
        val reconciled = restartedCoord.getOrder("ord_restarted1")
        assertNotNull(reconciled)
        assertEquals(OrderStatus.QUEUED, reconciled!!.status)
        assertTrue(reconciled.stepsLog.any { it.contains("restart", ignoreCase = true) })
        assertTrue(ipcBus.poll(topic = "order.reconciled", limit = 5).isNotEmpty())

        val bridge = HeadlessCapabilityBridge(
            repository = repo,
            userId = "restart_u1",
            userDisplayName = "Restart Tester",
            userEmail = null,
            snapshotStore = snapStore,
            processManager = procMgr,
            osEnvStore = envStore,
            backgroundStore = bgStore,
            directorJournalStore = dirStore,
            autonomousJournalStore = autoStore,
            ipcBus = ipcBus,
            deviceInteractionEngine = devEngine,
            orderCoordinator = restartedCoord
        )
        bridge.refreshWorkspaceCache()

        val processed = restartedCoord.processPendingOrders("startup_recovery", { bridge })
        assertEquals(1, processed)
        val finalOrder = restartedCoord.getOrder("ord_restarted1")
        assertEquals(OrderStatus.COMPLETED, finalOrder?.status)
    }

    @Test
    fun securityBoundaryPausesExternalDeviceOpenUntilUserApprovesAndCliMcpWork(): Unit = runBlocking {
        val (coord, _, pair) = buildStandaloneHeadlessEnv()
        val (bridge, _) = pair

        // 1. Order requiring device.open without preAuthorizedExternal must pause at AWAITING_APPROVAL
        val order = coord.submitOrder(
            prompt = "Open wifi settings and confirm ready",
            source = "ui",
            preAuthorizedExternal = false
        )
        coord.processPendingOrders("worker_guard", { bridge })
        val paused = coord.getOrder(order.orderId)
        assertEquals(OrderStatus.AWAITING_APPROVAL, paused?.status)
        assertFalse(paused?.pendingApprovalReason.isNullOrBlank())

        // Approve escalation and re-run
        val approved = coord.approveOrder(order.orderId)
        assertEquals(OrderStatus.QUEUED, approved?.status)
        assertEquals(true, approved?.preAuthorizedExternal)

        coord.processPendingOrders("worker_approved", { bridge })
        val done = coord.getOrder(order.orderId)
        assertEquals(OrderStatus.COMPLETED, done?.status)

        // 2. Verify CLI & MCP interoperability across the single CapabilityRegistry
        var termState = TerminalSessionState()
        val snap = TerminalWorkspaceSnapshot(
            userDisplayName = "Unattended Tester",
            userEmail = "test@lumen.com",
            activeSpaceLabel = "Code",
            activeCodeNode = null,
            nodes = emptyList(),
            contentProvider = { it.content }
        )
        termState = WorkspaceTerminalEngine.execute(
            rawInput = "device state",
            state = termState,
            snapshot = snap,
            actions = null,
            capabilityBridge = bridge
        )
        assertTrue(termState.lines.any { it.text.contains("Device:") })

        termState = WorkspaceTerminalEngine.execute(
            rawInput = "order list",
            state = termState,
            snapshot = snap,
            actions = null,
            capabilityBridge = bridge
        )
        assertTrue(termState.lines.any { it.text.contains(order.orderId) })

        val toolsList = JSONObject(
            McpCapabilityServer.handleJsonRpc("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""", bridge)
        )
        val toolsArr = toolsList.getJSONObject("result").getJSONArray("tools")
        val toolNames = (0 until toolsArr.length()).map { toolsArr.getJSONObject(it).getString("name") }.toSet()
        assertTrue("device.state" in toolNames)
        assertTrue("device.open" in toolNames)
        assertTrue("order.submit" in toolNames)
        assertTrue("order.control" in toolNames)

        val bgMgr = BackgroundOperationManager.getInstance(context)
        assertTrue(bgMgr.sharedLocalRepository === bgMgr.sharedLocalRepository)
    }
}
