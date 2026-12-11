package com.example.capabilities

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.background.BackgroundOperationManager
import com.example.data.ai.AiAgentPlan
import com.example.data.ai.AiScreenOperation
import com.example.data.ai.LumenAiRepository
import com.example.data.model.LumenNodeType
import com.example.data.model.LumenSpace
import com.example.data.prefs.LumenPreferences
import com.example.data.repository.LocalWorkspaceRepository
import com.example.data.service.LocalUserProfileService
import com.example.domain.AuthorizationCategory
import com.example.domain.AuthorizationPolicyEvaluator
import com.example.domain.TerminalSessionState
import com.example.domain.WorkspaceTerminalEngine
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
class UnifiedOsCapabilitiesTest {

    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(System.getProperty("java.io.tmpdir"), "luna_unified_os_${UUID.randomUUID()}").apply {
            mkdirs()
        }
        CapabilityRegistry.clearEvents()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private suspend fun createViewModelHarness(userId: String = "unified_u1"): Triple<LumenViewModel, LocalWorkspaceRepository, BackgroundOperationManager> {
        val repo = LocalWorkspaceRepository(storageDir = File(tempDir, "repo"))
        val profile = LocalUserProfileService()
        val prefs = LumenPreferences(context)
        val envStore = OsEnvironmentStore(storageDir = File(tempDir, "env"))
        val bgMgr = BackgroundOperationManager.getInstance(context)
        bgMgr.syncSessionContext(userId, "Unified Tester", "unified@example.com", isLocalMode = true)

        profile.ensureProfileAndAssignLumenAddress(userId, "Unified Tester", "unified@example.com")
        repo.ensureWorkspaceAndSeed(userId, "Unified Tester")

        val vm = LumenViewModel(
            repository = repo,
            profileService = profile,
            aiRepository = LumenAiRepository(),
            preferences = prefs,
            currentUserId = userId,
            currentUserDisplayName = "Unified Tester",
            currentUserEmail = "unified@example.com",
            sandboxRootDir = File(tempDir, "sandbox"),
            directorJournalDir = File(tempDir, "director"),
            osEnvStore = envStore,
            backgroundManager = bgMgr
        )
        vm.nodesState.first { it is UiState.Success }
        vm.contactsState.first { it is UiState.Success }
        vm.messagesState.first { it is UiState.Success }
        return Triple(vm, repo, bgMgr)
    }

    @Test
    fun registryContainsAll111GeneralPurposeCapabilitiesAndClassifiesPolicy() {
        val all = CapabilityRegistry.all()
        assertEquals(114, all.size)

        val expectedNew = listOf(
            "fs.mkdir",
            "fs.move_rename",
            "fs.toggle_favorite",
            "fs.grep",
            "doc.edit",
            "sheet.edit",
            "slides.edit",
            "mail.list",
            "mail.send",
            "bg.schedule",
            "bg.list",
            "bg.control",
            "sys.status",
            "sys.services",
            "sys.service_control",
            "ipc.send",
            "ipc.poll",
            "ipc.status",
            "hw.status",
            "hw.sensors",
            "hw.haptics",
            "diag.status",
            "diag.recover",
            "device.state",
            "device.clipboard",
            "device.notify",
            "device.audio",
            "device.open",
            "order.submit",
            "order.list",
            "order.control",
            "ext.devices",
            "ext.ls",
            "ext.read",
            "ext.write",
            "ext.mkdir",
            "ext.delete",
            "ext.mount",
            "ext.import",
            "ext.export",
            "core.collect_resources",
            "core.reason",
            "core.delegate_agent",
            "core.execute_objective",
            "core.resume_objective",
            "core.explain",
            "core.agent_status",
            "ui.inspect",
            "ui.control",
            "media.create_image",
            "plugin.search",
            "plugin.list",
            "plugin.install",
            "plugin.manage",
            "remote.status",
            "remote.server",
            "remote.session",
            "remote.execute",
            "code.analyze",
            "code.patch",
            "code.refactor",
            "code.eval_test",
            "diag.self_check",
            "diag.isolate",
            "diag.repair",
            "local.status",
            "local.search",
            "local.memory",
            "local.export_bundle",
            "sec.pentest_workspace",
            "sec.pentest_remote_gateway",
            "sec.pentest_app_posture"
        )
        expectedNew.forEach { id ->
            val def = CapabilityRegistry.get(id)
            assertNotNull("Missing capability $id", def)
            assertTrue(def!!.summary.isNotBlank())
        }

        assertEquals(AuthorizationCategory.SAFE_LOCAL, AuthorizationPolicyEvaluator.classifyCapability("mail.list"))
        assertEquals(AuthorizationCategory.EXTERNAL_ACCESS, AuthorizationPolicyEvaluator.classifyCapability("mail.send"))
        assertEquals(AuthorizationCategory.SENSITIVE_ACTION, AuthorizationPolicyEvaluator.classifyCapability("fs.move_rename"))
        assertEquals(AuthorizationCategory.SAFE_LOCAL, AuthorizationPolicyEvaluator.classifyCapability("device.state"))
        assertEquals(AuthorizationCategory.SAFE_LOCAL, AuthorizationPolicyEvaluator.classifyCapability("order.submit"))
        assertEquals(AuthorizationCategory.SENSITIVE_ACTION, AuthorizationPolicyEvaluator.classifyCapability("device.clipboard"))
        assertEquals(AuthorizationCategory.EXTERNAL_ACCESS, AuthorizationPolicyEvaluator.classifyCapability("device.open"))
        assertEquals(AuthorizationCategory.SAFE_LOCAL, AuthorizationPolicyEvaluator.classifyCapability("ext.devices"))
        assertEquals(AuthorizationCategory.SAFE_LOCAL, AuthorizationPolicyEvaluator.classifyCapability("ext.ls"))
        assertEquals(AuthorizationCategory.SAFE_LOCAL, AuthorizationPolicyEvaluator.classifyCapability("ext.read"))
        assertEquals(AuthorizationCategory.SENSITIVE_ACTION, AuthorizationPolicyEvaluator.classifyCapability("ext.write"))
        assertEquals(AuthorizationCategory.SENSITIVE_ACTION, AuthorizationPolicyEvaluator.classifyCapability("ext.mkdir"))
        assertEquals(AuthorizationCategory.DESTRUCTIVE, AuthorizationPolicyEvaluator.classifyCapability("ext.delete"))
        assertEquals(AuthorizationCategory.SENSITIVE_ACTION, AuthorizationPolicyEvaluator.classifyCapability("ext.mount"))
        assertEquals(AuthorizationCategory.SENSITIVE_ACTION, AuthorizationPolicyEvaluator.classifyCapability("ext.import"))
        assertEquals(AuthorizationCategory.SENSITIVE_ACTION, AuthorizationPolicyEvaluator.classifyCapability("ext.export"))
        assertEquals(AuthorizationCategory.SAFE_LOCAL, AuthorizationPolicyEvaluator.classifyCapability("core.collect_resources"))
        assertEquals(AuthorizationCategory.SAFE_LOCAL, AuthorizationPolicyEvaluator.classifyCapability("core.reason"))
        assertEquals(AuthorizationCategory.SAFE_LOCAL, AuthorizationPolicyEvaluator.classifyCapability("core.agent_status"))
        assertEquals(AuthorizationCategory.SENSITIVE_ACTION, AuthorizationPolicyEvaluator.classifyCapability("core.delegate_agent"))
        assertEquals(AuthorizationCategory.SENSITIVE_ACTION, AuthorizationPolicyEvaluator.classifyCapability("core.execute_objective"))
        assertEquals(AuthorizationCategory.SENSITIVE_ACTION, AuthorizationPolicyEvaluator.classifyCapability("core.resume_objective"))
        assertEquals(AuthorizationCategory.SAFE_LOCAL, AuthorizationPolicyEvaluator.classifyCapability("core.explain"))
        assertEquals(AuthorizationCategory.SAFE_LOCAL, AuthorizationPolicyEvaluator.classifyCapability("ui.inspect"))
        assertEquals(AuthorizationCategory.SAFE_LOCAL, AuthorizationPolicyEvaluator.classifyCapability("ui.control"))
        assertEquals(AuthorizationCategory.SAFE_LOCAL, AuthorizationPolicyEvaluator.classifyCapability("media.create_image"))
        assertEquals(AuthorizationCategory.SAFE_LOCAL, AuthorizationPolicyEvaluator.classifyCapability("plugin.search"))
        assertEquals(AuthorizationCategory.SAFE_LOCAL, AuthorizationPolicyEvaluator.classifyCapability("plugin.list"))
        assertEquals(AuthorizationCategory.SENSITIVE_ACTION, AuthorizationPolicyEvaluator.classifyCapability("plugin.install"))
        assertEquals(AuthorizationCategory.SAFE_LOCAL, AuthorizationPolicyEvaluator.classifyCapability("plugin.manage"))
        assertEquals(AuthorizationCategory.SAFE_LOCAL, AuthorizationPolicyEvaluator.classifyCapability("remote.status"))
        assertEquals(AuthorizationCategory.SENSITIVE_ACTION, AuthorizationPolicyEvaluator.classifyCapability("remote.server"))
        assertEquals(AuthorizationCategory.SENSITIVE_ACTION, AuthorizationPolicyEvaluator.classifyCapability("remote.session"))
        assertEquals(AuthorizationCategory.SENSITIVE_ACTION, AuthorizationPolicyEvaluator.classifyCapability("remote.execute"))
    }

    @Test
    fun all13ExtendedCapabilitiesExecuteAndValidatePreconditionsThroughRegistry(): Unit = runBlocking {
        val (vm, _, _) = createViewModelHarness()

        // 1. fs.mkdir
        val mkdirFail = vm.invokeCapabilityForInspector("fs.mkdir", mapOf("path" to "/"))
        assertFalse(mkdirFail.ok)
        assertEquals("PRECONDITION_FAILED", mkdirFail.errorCode)

        val mkdirOk = vm.invokeCapabilityForInspector("fs.mkdir", mapOf("path" to "lab_dir"))
        assertTrue(mkdirOk.summary, mkdirOk.ok)
        assertEquals(true, mkdirOk.data["created"])

        // 2. fs.write_file + fs.move_rename (into folder and back to root '/')
        val writeOk = vm.invokeCapabilityForInspector(
            "fs.write_file",
            mapOf("path" to "notes.js", "content" to "const marker = 'UNIFIED_BUS_42';", "create_if_missing" to true)
        )
        assertTrue(writeOk.summary, writeOk.ok)

        val moveIntoFolder = vm.invokeCapabilityForInspector(
            "fs.move_rename",
            mapOf("source_path" to "notes.js", "target_path" to "lab_dir")
        )
        assertTrue(moveIntoFolder.summary, moveIntoFolder.ok)
        assertEquals("lab_dir/notes.js", moveIntoFolder.data["to_path"])

        val moveBackToRoot = vm.invokeCapabilityForInspector(
            "fs.move_rename",
            mapOf("source_path" to "lab_dir/notes.js", "target_path" to "/")
        )
        assertTrue(moveBackToRoot.summary, moveBackToRoot.ok)
        assertEquals("notes.js", moveBackToRoot.data["to_path"])

        // 3. fs.toggle_favorite
        val favRes = vm.invokeCapabilityForInspector(
            "fs.toggle_favorite",
            mapOf("path" to "notes.js", "favorite" to true)
        )
        assertTrue(favRes.summary, favRes.ok)
        assertEquals(true, favRes.data["favorite"])

        // 4. fs.grep
        val grepRes = vm.invokeCapabilityForInspector(
            "fs.grep",
            mapOf("pattern" to "UNIFIED_BUS_42")
        )
        assertTrue(grepRes.summary, grepRes.ok)
        assertEquals(1, grepRes.data["match_count"])

        // 5. doc.edit, 6. sheet.edit, 7. slides.edit
        val docRes = vm.invokeCapabilityForInspector(
            "doc.edit",
            mapOf("mode" to "append", "html" to "<p>General Purpose OS section</p>")
        )
        assertTrue(docRes.summary, docRes.ok)

        val sheetRes = vm.invokeCapabilityForInspector(
            "sheet.edit",
            mapOf("cells" to mapOf("A1" to "10", "A2" to "32", "A3" to "=SUM(A1:A2)"))
        )
        assertTrue(sheetRes.summary, sheetRes.ok)
        @Suppress("UNCHECKED_CAST")
        val evalMap = sheetRes.data["evaluated"] as Map<String, Any?>
        assertEquals(42.0, (evalMap["A3"] as Number).toDouble(), 0.001)

        val slidesRes = vm.invokeCapabilityForInspector(
            "slides.edit",
            mapOf("action" to "add_slide", "title" to "Architecture", "bullets" to listOf("Single Source", "Background OS"))
        )
        assertTrue(slidesRes.summary, slidesRes.ok)

        // 8. mail.send + 9. mail.list
        val sendRes = vm.invokeCapabilityForInspector(
            "mail.send",
            mapOf("to" to "alex@lumen.com", "subject" to "Capabilities Online", "body" to "Verified mail capability")
        )
        assertTrue(sendRes.summary, sendRes.ok)

        val mailListRes = vm.invokeCapabilityForInspector(
            "mail.list",
            mapOf("folder" to "all", "limit" to 10)
        )
        assertTrue(mailListRes.summary, mailListRes.ok)
        assertTrue(((mailListRes.data["total_count"] as? Int) ?: 0) >= 1)

        // 10. bg.schedule + 11. bg.list + 12. bg.control
        val schedRes = vm.invokeCapabilityForInspector(
            "bg.schedule",
            mapOf("capability" to "sys.status", "interval_minutes" to 15, "label" to "OS Probe")
        )
        assertTrue(schedRes.summary, schedRes.ok)
        val createdJobId = schedRes.data["created_job_id"] as String

        val listBgRes = vm.invokeCapabilityForInspector("bg.list", emptyMap())
        assertTrue(listBgRes.summary, listBgRes.ok)
        assertTrue(((listBgRes.data["job_count"] as? Int) ?: 0) >= 1)

        val ctrlRes = vm.invokeCapabilityForInspector(
            "bg.control",
            mapOf("action" to "cancel_job", "job_id" to createdJobId)
        )
        assertTrue(ctrlRes.summary, ctrlRes.ok)

        // 13. sys.status
        val sysRes = vm.invokeCapabilityForInspector("sys.status", emptyMap())
        assertTrue(sysRes.summary, sysRes.ok)
        assertNotNull(sysRes.data["os"])
        assertNotNull(sysRes.data["env"])
    }

    @Test
    fun appCliDirectorMcpAndBackgroundWorkerAllPublishToUnifiedCapabilityBus(): Unit = runBlocking {
        val (vm, _, bgMgr) = createViewModelHarness()
        CapabilityRegistry.clearEvents()

        // 1. APP channel: normal UI actions in LumenViewModel route through CapabilityRegistry
        vm.navigateTo(LumenSpace.FILES)
        vm.createFolder("AppFolder", "root")
        delay(250L)

        // 2. CLI channel: terminal commands invoke capabilities on CapabilityChannel.CLI
        var termState = TerminalSessionState()
        val termBridge = vm.buildCapabilityBridge()
        val snap = com.example.domain.TerminalWorkspaceSnapshot(
            userDisplayName = "Unified Tester",
            userEmail = "unified@example.com",
            activeSpaceLabel = "Code",
            activeCodeNode = null,
            nodes = emptyList(),
            contentProvider = { it.content },
            isDarkTheme = true
        )
        termState = WorkspaceTerminalEngine.execute(
            rawInput = "mkdir term_folder",
            state = termState,
            snapshot = snap,
            actions = null,
            capabilityBridge = termBridge
        )
        termState = WorkspaceTerminalEngine.execute(
            rawInput = "export KERNEL_TAG=luna3 && sys",
            state = termState,
            snapshot = snap,
            actions = null,
            capabilityBridge = termBridge
        )
        assertEquals("luna3", vm.osEnvironment.value["KERNEL_TAG"])
        assertTrue(termState.lines.any { it.text.contains("Luna.OsX") })

        // 3. INTERNAL_HARNESS channel: Director plan execution
        val plan = AiAgentPlan(
            summary = "Create doc and verify via harness",
            reply = "Executing harness",
            operations = listOf(
                AiScreenOperation.CapabilityCall("sys.status", emptyMap())
            )
        )
        vm.routeAgentPlanThroughCore("Inspect system status via harness", plan, activeNode = null)
        delay(250L)

        // 4. MCP channel: external agent JSON-RPC tools/call
        val rpcReq = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", 99)
            put("method", "tools/call")
            put(
                "params",
                JSONObject().apply {
                    put("name", "fs.read_tree")
                    put("arguments", JSONObject().apply { put("path", "/") })
                }
            )
        }.toString()
        val rpcResp = JSONObject(vm.executeMcpForInspector(rpcReq))
        assertFalse(rpcResp.getJSONObject("result").getBoolean("isError"))

        // 5. BACKGROUND_WORKER channel: persistent background sweep
        bgMgr.executeMaintenanceSweep(source = "test_bus")

        // Verify ALL 5 channels appear in CapabilityRegistry.eventsFlow
        val recordedChannels = CapabilityRegistry.eventsFlow.value.map { it.channel }.toSet()
        assertTrue("Expected APP channel event in $recordedChannels", CapabilityChannel.APP in recordedChannels)
        assertTrue("Expected CLI channel event in $recordedChannels", CapabilityChannel.CLI in recordedChannels)
        assertTrue("Expected INTERNAL_HARNESS channel event in $recordedChannels", CapabilityChannel.INTERNAL_HARNESS in recordedChannels)
        assertTrue("Expected MCP channel event in $recordedChannels", CapabilityChannel.MCP in recordedChannels)
        assertTrue("Expected BACKGROUND_WORKER channel event in $recordedChannels", CapabilityChannel.BACKGROUND_WORKER in recordedChannels)

        // Clean up background persistence state
        bgMgr.setPersistentBackgroundEnabled(false)
    }
}
