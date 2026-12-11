package com.example.domain

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.background.BackgroundOperationManager
import com.example.background.BackgroundOperationStore
import com.example.background.HeadlessCapabilityBridge
import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityCliAdapter
import com.example.capabilities.CapabilityInvocationContext
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.McpCapabilityServer
import com.example.capabilities.OsEnvironmentStore
import com.example.capabilities.SandboxedProcessManager
import com.example.capabilities.WorkspaceSnapshotStore
import com.example.data.ai.LumenAiRepository
import com.example.data.prefs.LumenPreferences
import com.example.data.repository.LocalWorkspaceRepository
import com.example.data.service.LocalUserProfileService
import com.example.os.ExternalDeviceKind
import com.example.os.ExternalStorageBridge
import com.example.ui.LumenViewModel
import com.example.ui.UiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class LunaCoreMultiAgentTest {

    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(System.getProperty("java.io.tmpdir"), "luna_core_agents_${UUID.randomUUID()}").apply {
            mkdirs()
        }
        CapabilityRegistry.clearEvents()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private suspend fun createHeadlessHarness(
        extBridge: ExternalStorageBridge = ExternalStorageBridge(context, storageDir = File(tempDir, "ext_mounts"))
    ): Triple<LocalWorkspaceRepository, HeadlessCapabilityBridge, ExternalStorageBridge> {
        val repo = LocalWorkspaceRepository(storageDir = File(tempDir, "repo"))
        val userId = "luna_core_u1"
        repo.ensureWorkspaceAndSeed(userId, "Luna Tester")
        val bridge = HeadlessCapabilityBridge(
            repository = repo,
            userId = userId,
            userDisplayName = "Luna Tester",
            userEmail = "luna@example.com",
            snapshotStore = WorkspaceSnapshotStore(File(tempDir, "snaps")),
            processManager = SandboxedProcessManager(File(tempDir, "proc")),
            osEnvStore = OsEnvironmentStore(File(tempDir, "env")),
            backgroundStore = BackgroundOperationStore(File(tempDir, "bg")),
            directorJournalStore = DirectorJournalStore(File(tempDir, "dir")),
            autonomousJournalStore = AutonomousJournalStore(File(tempDir, "auto")),
            sandboxRootDir = File(tempDir, "sandbox"),
            externalStorageBridge = extBridge
        )
        return Triple(repo, bridge, extBridge)
    }

    @Test
    fun resourceCollectionReasoningAndSpecialistDelegationWorkWithinBounds(): Unit = runBlocking {
        val (_, bridge, extBridge) = createHeadlessHarness()
        val extDir = File(tempDir, "usb_drive").apply { mkdirs() }
        File(extDir, "sensor_log.csv").writeText("ts,temp\n1,23.5\n2,24.1\n")
        extBridge.mountVirtualDirectory(
            deviceId = "usb_sensor_1",
            label = "USB Sensor Stick",
            kind = ExternalDeviceKind.USB_FLASH_DRIVE,
            directory = extDir
        )

        val ctx = CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, bridge)

        // 1. core.agent_status lists all 7 specialists + default bounds
        val statusRes = CapabilityRegistry.invoke("core.agent_status", emptyMap(), ctx)
        assertTrue(statusRes.summary, statusRes.ok)
        assertEquals(7, statusRes.data["agent_count"])

        // 2. core.collect_resources gathers bounded workspace + external + telemetry signals
        val collectRes = CapabilityRegistry.invoke(
            "core.collect_resources",
            mapOf("query" to "sensor", "max_files_scanned" to 999, "max_bytes_per_read" to 999_999),
            ctx
        )
        assertTrue(collectRes.summary, collectRes.ok)
        assertTrue(((collectRes.data["workspace_files_count"] as? Number)?.toInt() ?: 0) >= 1)
        assertTrue(((collectRes.data["external_device_count"] as? Number)?.toInt() ?: 0) >= 1)
        @Suppress("UNCHECKED_CAST")
        val clampedBounds = collectRes.data["bounds"] as Map<String, Any?>
        // Clamped strictly to reasonable ceiling <= 80 files and <= 262144 bytes
        assertEquals(80, (clampedBounds["max_files_scanned"] as Number).toInt())
        assertEquals(262_144, (clampedBounds["max_bytes_per_read"] as Number).toInt())

        // 3. core.reason produces multi-hypothesis scoring and ordered assignments
        val reasonRes = CapabilityRegistry.invoke(
            "core.reason",
            mapOf(
                "goal" to "Audit workspace files, inspect usb_sensor_1 external storage, check diagnostics health, and write audit_summary.md",
                "max_sub_steps" to 10
            ),
            ctx
        )
        assertTrue(reasonRes.summary, reasonRes.ok)
        @Suppress("UNCHECKED_CAST")
        val hypotheses = reasonRes.data["hypotheses"] as List<*>
        assertTrue("Expected multiple reasoning hypotheses", hypotheses.size >= 2)
        val confidence = (reasonRes.data["confidence"] as Number).toDouble()
        assertTrue("Expected meaningful confidence score ($confidence)", confidence in 0.5..1.0)
        @Suppress("UNCHECKED_CAST")
        val assignments = reasonRes.data["assignments"] as List<Map<String, Any?>>
        assertTrue("Expected multi-step assignments", assignments.size >= 3)

        // 4. core.delegate_agent works across specialist roles and blocks out-of-scope / gated calls
        val researcherRep = CapabilityRegistry.invoke(
            "core.delegate_agent",
            mapOf("role" to "researcher", "task" to "Search workspace files"),
            ctx
        )
        assertTrue(researcherRep.summary, researcherRep.ok)

        val sysOpsRep = CapabilityRegistry.invoke(
            "core.delegate_agent",
            mapOf("role" to "system_ops", "task" to "Check diagnostics health"),
            ctx
        )
        assertTrue(sysOpsRep.summary, sysOpsRep.ok)

        // Out-of-scope check: communications role cannot execute fs.write_file
        val outOfScopeRep = CapabilityRegistry.invoke(
            "core.delegate_agent",
            mapOf(
                "role" to "communications",
                "task" to "Write unauthorized file",
                "capability_id" to "fs.write_file",
                "capability_args" to mapOf("path" to "hack.txt", "content" to "nope")
            ),
            ctx
        )
        assertFalse(outOfScopeRep.ok)
        assertEquals("POLICY_BLOCKED", outOfScopeRep.errorCode)

        // Policy gate check: destructive ext.delete blocked when allow_destructive=false
        val gatedDestructiveRep = CapabilityRegistry.invoke(
            "core.delegate_agent",
            mapOf(
                "role" to "external_bridge",
                "task" to "Delete external sensor log",
                "capability_id" to "ext.delete",
                "capability_args" to mapOf("device_id" to "usb_sensor_1", "path" to "/sensor_log.csv", "confirm" to true),
                "allow_destructive" to false
            ),
            ctx
        )
        assertFalse(gatedDestructiveRep.ok)
        assertEquals("POLICY_BLOCKED", gatedDestructiveRep.errorCode)
    }

    @Test
    fun coreExecuteObjectiveCompletesCrossDomainTaskAndRespectsApprovalBoundaries(): Unit = runBlocking {
        val (repo, bridge, extBridge) = createHeadlessHarness()
        val extDir = File(tempDir, "usb_export_target").apply { mkdirs() }
        extBridge.mountVirtualDirectory(
            deviceId = "usb_export_1",
            label = "USB Target",
            kind = ExternalDeviceKind.USB_FLASH_DRIVE,
            directory = extDir
        )

        val ctx = CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, bridge)

        // Execute multi-agent objective that writes a deliverable + exports to external device,
        // while requesting an email send with allow_external_comms=false -> non-blocked steps finish, mail gated.
        val res = CapabilityRegistry.invoke(
            "core.execute_objective",
            mapOf(
                "objective" to "Research workspace, audit code health, write luna_audit.md, export to usb_export_1, and email report to alex@lumen.com",
                "max_sub_steps" to 10,
                "max_rounds" to 3,
                "allow_external_write" to true,
                "allow_external_comms" to false
            ),
            ctx
        )
        assertTrue(res.summary, res.ok)
        @Suppress("UNCHECKED_CAST")
        val engaged = res.data["agents_engaged"] as List<*>
        assertTrue("Expected multiple specialist agents engaged: $engaged", engaged.size >= 3)
        assertEquals(true, res.data["escalation_required"])
        @Suppress("UNCHECKED_CAST")
        val blocked = res.data["blocked_actions"] as List<*>
        assertTrue("Expected gated mail step in blocked_actions: $blocked", blocked.isNotEmpty())

        // Verify deliverable created in workspace
        val nodes = repo.observeNodes("luna_core_u1").first()
        assertNotNull(nodes.firstOrNull { it.name.endsWith(".md") && it.name.contains("luna", ignoreCase = true) })
    }

    @Test
    fun viewModelInteractiveLunaOfflineFallbackAndTerminalCoreCommandsWorkEndToEnd(): Unit = runBlocking {
        val repo = LocalWorkspaceRepository(storageDir = File(tempDir, "vm_repo"))
        val profile = LocalUserProfileService()
        val prefs = LumenPreferences(context)
        val envStore = OsEnvironmentStore(storageDir = File(tempDir, "vm_env"))
        val bgMgr = BackgroundOperationManager.getInstance(context)
        val userId = "luna_vm_u1"
        bgMgr.syncSessionContext(userId, "VM Tester", "vm@example.com", isLocalMode = true)
        profile.ensureProfileAndAssignLumenAddress(userId, "VM Tester", "vm@example.com")
        repo.ensureWorkspaceAndSeed(userId, "VM Tester")

        val vm = LumenViewModel(
            repository = repo,
            profileService = profile,
            aiRepository = LumenAiRepository(),
            preferences = prefs,
            currentUserId = userId,
            currentUserDisplayName = "VM Tester",
            currentUserEmail = "vm@example.com",
            sandboxRootDir = File(tempDir, "vm_sandbox"),
            directorJournalDir = File(tempDir, "vm_dir"),
            osEnvStore = envStore,
            backgroundManager = bgMgr
        )
        vm.nodesState.first { it is UiState.Success }

        // Deep objective helper updates telemetry and completes cleanly without needing Firebase cloud AI
        vm.runLunaDeepObjective("Inspect system diagnostics, audit workspace files, and write luna_health_report.md")
        delay(600L)

        val telemetry = vm.coreTelemetry.value
        assertTrue("Expected resource signals > 0, got ${telemetry.collectedResourceSignals}", telemetry.collectedResourceSignals > 0)
        assertTrue("Expected confidence > 0, got ${telemetry.lastConfidence}", telemetry.lastConfidence > 0.0)
        assertTrue("Expected engaged agents, got ${telemetry.lastEngagedAgents}", telemetry.lastEngagedAgents.size >= 2)
        assertTrue("Expected CoreOrchestrationState.Completed, got ${vm.coreState.value}", vm.coreState.value is CoreOrchestrationState.Completed)

        // Terminal CLI `luna ...` and `core ...` commands + MCP `core.agent_status`
        val snap = TerminalWorkspaceSnapshot(
            userDisplayName = "VM Tester",
            userEmail = "vm@example.com",
            activeSpaceLabel = "Code",
            activeCodeNode = null,
            nodes = vm.nodesState.first { it is UiState.Success }.let { (it as UiState.Success).data },
            contentProvider = { it.content },
            isDarkTheme = true
        )
        val termBridge = vm.buildCapabilityBridge()
        var st = TerminalSessionState()
        st = WorkspaceTerminalEngine.execute("core status", st, snap, capabilityBridge = termBridge)
        st = WorkspaceTerminalEngine.execute("luna collect", st, snap, capabilityBridge = termBridge)
        st = WorkspaceTerminalEngine.execute("luna reason Audit workspace and generate report", st, snap, capabilityBridge = termBridge)
        st = WorkspaceTerminalEngine.execute("core run Check system health and write status.md", st, snap, capabilityBridge = termBridge)

        val log = st.lines.joinToString("\n") { it.text }
        assertTrue("Expected 7 specialists in core status:\n$log", log.contains("7 specialists"))
        assertTrue("Expected signals in luna collect:\n$log", log.contains("signals"))
        assertTrue("Expected Reasoned output in luna reason:\n$log", log.contains("Reasoned"))
        assertTrue("Expected Luna executed output in core run:\n$log", log.contains("Luna executed"))

        val cliAgent = CapabilityCliAdapter.executeCli(listOf("cap", "core.agent_status", "--json"), termBridge)
        assertEquals(0, cliAgent.exitCode)
        assertTrue(cliAgent.stdout.joinToString("\n").contains("coder_engineer"))

        val mcpReq = JSONObject(
            mapOf(
                "jsonrpc" to "2.0",
                "id" to 105,
                "method" to "tools/call",
                "params" to mapOf(
                    "name" to "core.collect_resources",
                    "arguments" to mapOf("query" to "luna")
                )
            )
        ).toString()
        val mcpResp = McpCapabilityServer.handleJsonRpc(mcpReq, termBridge)
        assertTrue(mcpResp.contains("workspace_files_count"))
    }
}
