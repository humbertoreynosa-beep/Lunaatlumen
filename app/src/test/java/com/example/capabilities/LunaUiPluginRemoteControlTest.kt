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
import com.example.domain.CoreOrchestrationState
import com.example.domain.LunaMultiAgentOrchestrator
import com.example.domain.TerminalSessionState
import com.example.domain.TerminalWorkspaceSnapshot
import com.example.domain.WorkspaceTerminalEngine
import com.example.os.RemoteSessionStatus
import com.example.os.UnifiedAuthorizationAuthority
import com.example.ui.LumenViewModel
import com.example.ui.RingMode
import com.example.ui.UiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class LunaUiPluginRemoteControlTest {

    private lateinit var context: Context
    private lateinit var tempDir: File
    private var activeVm: LumenViewModel? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(System.getProperty("java.io.tmpdir"), "luna_ctrl_test_${UUID.randomUUID()}").apply {
            mkdirs()
        }
        CapabilityRegistry.clearEvents()
        UnifiedAuthorizationAuthority.resetState()
    }

    @After
    fun tearDown() {
        runCatching { activeVm?.stopRemoteServer() }
        UnifiedAuthorizationAuthority.resetState()
        tempDir.deleteRecursively()
    }

    private suspend fun createHarness(userId: String = "ctrl_u1"): Pair<LumenViewModel, LocalWorkspaceRepository> {
        val repo = LocalWorkspaceRepository(storageDir = File(tempDir, "repo"))
        val profile = LocalUserProfileService()
        val prefs = LumenPreferences(context)
        val envStore = OsEnvironmentStore(storageDir = File(tempDir, "env"))
        val bgMgr = BackgroundOperationManager.getInstance(context)
        bgMgr.syncSessionContext(userId, "Ctrl Tester", "ctrl@example.com", isLocalMode = true)
        profile.ensureProfileAndAssignLumenAddress(userId, "Ctrl Tester", "ctrl@example.com")
        repo.ensureWorkspaceAndSeed(userId, "Ctrl Tester")

        val vm = LumenViewModel(
            repository = repo,
            profileService = profile,
            aiRepository = LumenAiRepository(),
            preferences = prefs,
            currentUserId = userId,
            currentUserDisplayName = "Ctrl Tester",
            currentUserEmail = "ctrl@example.com",
            sandboxRootDir = File(tempDir, "sandbox"),
            directorJournalDir = File(tempDir, "director"),
            osEnvStore = envStore,
            backgroundManager = null
        )
        activeVm = vm
        vm.nodesState.first { it is UiState.Success }
        vm.contactsState.first { it is UiState.Success }
        vm.messagesState.first { it is UiState.Success }
        return vm to repo
    }

    @Test
    fun uiInspectAndControlDrivesSpacesOverlaysThemeAndSelections(): Unit = runBlocking {
        val (vm, _) = createHarness()

        val initialInspect = vm.invokeCapabilityForInspector("ui.inspect", emptyMap())
        assertTrue(initialInspect.summary, initialInspect.ok)

        val navSlides = vm.invokeCapabilityForInspector(
            "ui.control",
            mapOf("action" to "navigate_space", "space" to "slides")
        )
        assertTrue(navSlides.summary, navSlides.ok)
        assertEquals(LumenSpace.SLIDES, vm.currentSpace.value)

        val ringOpen = vm.invokeCapabilityForInspector(
            "ui.control",
            mapOf("action" to "open_ring", "ring_mode" to "core")
        )
        assertTrue(ringOpen.summary, ringOpen.ok)
        assertEquals(RingMode.CORE, vm.ringMode.value)

        val ringClose = vm.invokeCapabilityForInspector("ui.control", mapOf("action" to "close_ring"))
        assertTrue(ringClose.summary, ringClose.ok)
        assertEquals(null, vm.ringMode.value)

        val inspOpen = vm.invokeCapabilityForInspector(
            "ui.control",
            mapOf("action" to "open_inspector", "message" to "OS")
        )
        assertTrue(inspOpen.summary, inspOpen.ok)
        assertTrue(vm.capabilityInspectorOpen.value)
        assertEquals("OS", vm.capabilityInspectorTab.value)

        val inspClose = vm.invokeCapabilityForInspector("ui.control", mapOf("action" to "close_inspector"))
        assertTrue(inspClose.summary, inspClose.ok)
        assertFalse(vm.capabilityInspectorOpen.value)

        val themeLight = vm.invokeCapabilityForInspector(
            "ui.control",
            mapOf("action" to "set_theme", "enabled" to false)
        )
        assertTrue(themeLight.summary, themeLight.ok)
        val updatedPrefs = withTimeout(3000L) { vm.prefs.first { !it.darkTheme } }
        assertFalse(updatedPrefs.darkTheme)

        val toastRes = vm.invokeCapabilityForInspector(
            "ui.control",
            mapOf("action" to "show_toast", "message" to "UI Driven By Luna")
        )
        assertTrue(toastRes.summary, toastRes.ok)
        assertEquals("UI Driven By Luna", vm.toastMessage.value)

        val navSheets = vm.invokeCapabilityForInspector(
            "ui.control",
            mapOf("action" to "navigate_space", "space" to "sheets")
        )
        assertTrue(navSheets.ok)
        val selectCell = vm.invokeCapabilityForInspector(
            "ui.control",
            mapOf("action" to "select_cell", "cell_ref" to "B4")
        )
        assertTrue(selectCell.summary, selectCell.ok)
        assertEquals("B4", vm.sheetSel.value.label)

        val liveSnap = vm.invokeCapabilityForInspector("ui.inspect", emptyMap())
        assertEquals("sheets", liveSnap.data["active_space"])
        assertEquals(false, liveSnap.data["dark_theme"])
    }

    @Test
    fun lunaAutomaticallyOpensImageTabAfterCreatingImageAndCodeTabAfterWritingCode(): Unit = runBlocking {
        val (vm, _) = createHarness()

        // 1. Start on DOCS; create an image via capability -> opens MEDIA
        vm.navigateTo(LumenSpace.DOCS)
        val imgCapRes = vm.invokeCapabilityForInspector(
            "media.create_image",
            mapOf("name" to "NebulaHero.png", "title" to "Nebula Hero", "style" to "aurora", "open_media_tab" to true)
        )
        assertTrue(imgCapRes.summary, imgCapRes.ok)
        assertEquals(LumenSpace.MEDIA, vm.currentSpace.value)
        assertTrue(
            vm.buildCapabilityBridge().listNodes().any { it.name == "NebulaHero.png" && it.nodeType == LumenNodeType.IMAGE }
        )

        // 2. Ask Luna to write code via AI operation -> creates/updates CODE and opens CODE tab
        vm.navigateTo(LumenSpace.HOME)
        val singleCodePlan = AiAgentPlan(
            summary = "Write Kotlin snippet",
            reply = "Wrote Kotlin snippet",
            operations = listOf(
                AiScreenOperation.CodeUpdate(
                    text = "fun greetLuna(): String = \"Ready\"",
                    lang = "kotlin"
                )
            )
        )
        vm.routeAgentPlanThroughCore("Write a Kotlin greet function", singleCodePlan, activeNode = null)
        assertEquals(LumenSpace.CODE, vm.currentSpace.value)

        // Multi-step FileCreate("code", "parser.kt") + CodeUpdate -> pause for approval -> approve -> CODE tab active & parser.kt created
        vm.navigateTo(LumenSpace.HOME)
        val codePlan = AiAgentPlan(
            summary = "Write Kotlin parser script",
            reply = "Created code module",
            operations = listOf(
                AiScreenOperation.FileCreate(fileType = "code", name = "parser.kt"),
                AiScreenOperation.CodeUpdate(
                    text = "fun parseLuna(input: String): List<String> = input.split(\",\")",
                    lang = "kotlin"
                )
            )
        )
        vm.routeAgentPlanThroughCore("Write a Kotlin parser script", codePlan, activeNode = null)
        assertTrue(vm.coreState.value is CoreOrchestrationState.AwaitingApproval)
        vm.approveCorePlan()
        withTimeout(5000L) {
            vm.coreState.first { it is CoreOrchestrationState.Completed }
        }
        assertEquals(LumenSpace.CODE, vm.currentSpace.value)
        assertTrue(
            vm.buildCapabilityBridge().listNodes().any { it.name == "parser.kt" && it.nodeType == LumenNodeType.CODE }
        )

        // 3. Multi-agent LunaMultiAgentOrchestrator reasoning + execution: create image prompt opens MEDIA; write code prompt opens CODE
        vm.navigateTo(LumenSpace.HOME)
        val imageObjectiveRes = LunaMultiAgentOrchestrator.executeObjective(
            objective = "Create a vibrant aurora image poster named SkylineGlow.png",
            bridge = vm.buildCapabilityBridge()
        )
        assertTrue(
            "${imageObjectiveRes.summary} | reports=${imageObjectiveRes.reports.joinToString { "${it.capabilityId}:ok=${it.ok}:${it.summary}" }} | unfinished=${imageObjectiveRes.unfinishedSteps}",
            imageObjectiveRes.ok
        )
        assertEquals(LumenSpace.MEDIA, vm.currentSpace.value)

        vm.navigateTo(LumenSpace.HOME)
        val codeObjectiveRes = LunaMultiAgentOrchestrator.executeObjective(
            objective = "Write kotlin code helper utils.kt",
            bridge = vm.buildCapabilityBridge()
        )
        assertTrue(
            "${codeObjectiveRes.summary} | reports=${codeObjectiveRes.reports.joinToString { "${it.capabilityId}:ok=${it.ok}:${it.summary}" }} | unfinished=${codeObjectiveRes.unfinishedSteps}",
            codeObjectiveRes.ok
        )
        assertEquals(LumenSpace.CODE, vm.currentSpace.value)
    }

    @Test
    fun pluginsSearchInstallVerifyManifestRejectBinaryAndExecuteAliasesMacrosWorkflows(): Unit = runBlocking {
        val (vm, _) = createHarness()

        // 1. Search catalog
        val searchRes = vm.invokeCapabilityForInspector(
            "plugin.search",
            mapOf("query" to "kotlin")
        )
        assertTrue(searchRes.summary, searchRes.ok)
        assertTrue(((searchRes.data["total"] as? Int) ?: 0) >= 1)

        // 2. Reject executable / binary Play-prohibited plugin payloads
        val badManifest = """{"id":"bad_bin","name":"Bad Binary","dex_url":"https://evil.example.com/payload.dex"}"""
        val rejected = vm.invokeCapabilityForInspector(
            "plugin.install",
            mapOf("manifest_json" to badManifest)
        )
        assertFalse(rejected.ok)
        assertEquals("PLUGIN_POLICY_REJECTED", rejected.errorCode)

        // 3. Install declarative catalog plugin
        val installRes = vm.invokeCapabilityForInspector(
            "plugin.install",
            mapOf("plugin_id" to "kotlin-compose-pack", "enable" to true)
        )
        assertTrue(installRes.summary, installRes.ok)
        assertTrue(vm.installedPluginsFlow.value.installed.any { it.manifest.id == "kotlin-compose-pack" })

        // 4. Install workspace JSON plugin manifest
        val customManifest = """
            {
              "id": "luna_custom_pack",
              "name": "Luna Custom Pack",
              "version": "1.0.0",
              "category": "automation",
              "author": "Workspace Author",
              "description": "Custom workspace declarative plugin",
              "aliases": { "lping": "echo LUNA_PLUGIN_ALIAS_OK" },
              "macros": { "check_ui": "ui inspect" },
              "workflows": [
                { "capability": "ui.control", "args": { "action": "show_toast", "message": "Workflow Toast" } }
              ]
            }
        """.trimIndent()
        val wsWrite = vm.invokeCapabilityForInspector(
            "fs.write_file",
            mapOf("path" to "custom.luna-plugin.json", "content" to customManifest, "create_if_missing" to true)
        )
        assertTrue(wsWrite.ok)

        val wsSearch = vm.invokeCapabilityForInspector("plugin.search", mapOf("query" to "luna_custom_pack"))
        assertTrue(wsSearch.ok)
        @Suppress("UNCHECKED_CAST")
        val foundPlugins = (wsSearch.data["plugins"] as List<Map<String, Any?>>)
        assertTrue(foundPlugins.any { it["id"] == "luna_custom_pack" })

        val installCustom = vm.invokeCapabilityForInspector(
            "plugin.install",
            mapOf("workspace_path" to "custom.luna-plugin.json", "enable" to true)
        )
        assertTrue(installCustom.summary, installCustom.ok)

        // 5. Execute plugin workflow
        val runWorkflow = vm.invokeCapabilityForInspector(
            "plugin.manage",
            mapOf("plugin_id" to "luna_custom_pack", "action" to "run")
        )
        assertTrue(runWorkflow.summary, runWorkflow.ok)
        assertEquals("Workflow Toast", vm.toastMessage.value)

        // 6. Execute plugin-provided CLI alias & macro
        val snap = TerminalWorkspaceSnapshot(
            userDisplayName = "Ctrl Tester",
            userEmail = "ctrl@example.com",
            activeSpaceLabel = "Code",
            activeCodeNode = null,
            nodes = vm.buildCapabilityBridge().listNodes(),
            contentProvider = { it.content },
            isDarkTheme = true
        )
        var tState = TerminalSessionState()
        val bridge = vm.buildCapabilityBridge()
        tState = WorkspaceTerminalEngine.execute("lping", tState, snap, null, bridge)
        assertTrue(tState.lines.any { it.text.contains("LUNA_PLUGIN_ALIAS_OK") })

        tState = WorkspaceTerminalEngine.execute("macro run check_ui", tState, snap, null, bridge)
        assertTrue(tState.lines.any { it.text.contains("UI active_space=") })

        // 7. Disable & uninstall
        val disableRes = vm.invokeCapabilityForInspector(
            "plugin.manage",
            mapOf("plugin_id" to "luna_custom_pack", "action" to "disable")
        )
        assertTrue(disableRes.ok)

        val uninstallRes = vm.invokeCapabilityForInspector(
            "plugin.manage",
            mapOf("plugin_id" to "luna_custom_pack", "action" to "uninstall", "confirm" to true)
        )
        assertTrue(uninstallRes.ok)
        assertFalse(vm.installedPluginsFlow.value.installed.any { it.manifest.id == "luna_custom_pack" })
    }

    @Test
    fun remoteAccessHttpAndMcpTakeoverRespectsTokensApprovalScopeAndKillSwitch(): Unit = runBlocking {
        val (vm, _) = createHarness()

        // 1. Start ephemeral loopback server
        val startRes = vm.invokeCapabilityForInspector(
            "remote.server",
            mapOf("action" to "start", "port" to 0, "host" to "127.0.0.1")
        )
        assertTrue(startRes.summary, startRes.ok)
        val baseUrl = startRes.data["bind_url"] as String
        val token = startRes.data["pairing_token"] as String
        assertTrue(baseUrl.startsWith("https://127.0.0.1:"))
        assertTrue(token.isNotBlank())

        // 2. Reject invalid bearer token (401)
        val unauthResp = postJson("$baseUrl/remote/takeover", """{"controller_name":"Rogue"}""", token = "wrong-token", vm = vm)
        assertEquals(401, unauthResp.first)

        // 3. Valid token requests takeover -> PENDING_APPROVAL
        val takeoverResp = postJson(
            "$baseUrl/remote/takeover",
            """{"controller_name":"Workstation Mac","reason":"Inspect and switch UI to Media","lease_minutes":10}""",
            token = token,
            vm = vm
        )
        assertEquals(202, takeoverResp.first)
        assertEquals(RemoteSessionStatus.PENDING_APPROVAL, vm.remoteAccessFlow.value.activeSession?.effectiveStatus())

        // 4. Remote command is blocked (403) before explicit approval
        val blockedBeforeApprove = postJson(
            "$baseUrl/remote/command",
            """{"capability":"ui.control","args":{"action":"navigate_space","space":"media"}}""",
            token = token,
            vm = vm
        )
        assertEquals(403, blockedBeforeApprove.first)

        // 5. User approves takeover -> ACTIVE
        val sessionId = vm.remoteAccessFlow.value.activeSession?.sessionId
        val approveRes = vm.invokeCapabilityForInspector(
            "remote.session",
            mapOf("action" to "approve", "session_id" to sessionId)
        )
        assertTrue(approveRes.summary, approveRes.ok)
        assertEquals(RemoteSessionStatus.ACTIVE, vm.remoteAccessFlow.value.activeSession?.effectiveStatus())

        // 6. Remote HTTP command navigates UI to MEDIA
        val remoteUiCmd = postJson(
            "$baseUrl/remote/command",
            """{"capability":"ui.control","args":{"action":"navigate_space","space":"media"}}""",
            token = token,
            vm = vm
        )
        assertEquals(200, remoteUiCmd.first)
        assertEquals(LumenSpace.MEDIA, vm.currentSpace.value)

        // 7. Remote MCP tools/call works under active takeover lease
        val mcpPayload = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", 55)
            put("method", "tools/call")
            put(
                "params",
                JSONObject().apply {
                    put("name", "ui.control")
                    put("arguments", JSONObject().apply {
                        put("action", "navigate_space")
                        put("space", "code")
                    })
                }
            )
        }.toString()
        val mcpResp = postJson("$baseUrl/mcp", mcpPayload, token = token, vm = vm)
        assertEquals(200, mcpResp.first)
        assertEquals(LumenSpace.CODE, vm.currentSpace.value)

        // 8. Remote self-escalation of remote.server/remote.session is blocked (403)
        val selfEscalate = postJson(
            "$baseUrl/remote/command",
            """{"capability":"remote.server","args":{"action":"rotate_token"}}""",
            token = token,
            vm = vm
        )
        assertEquals(403, selfEscalate.first)

        // 9. Emergency kill switch immediately blocks further remote commands
        val killRes = vm.invokeCapabilityForInspector(
            "remote.session",
            mapOf("action" to "emergency_stop")
        )
        assertTrue(killRes.summary, killRes.ok)
        assertTrue(vm.remoteAccessFlow.value.emergencyStopped)

        val blockedAfterKill = postJson(
            "$baseUrl/remote/command",
            """{"capability":"ui.inspect","args":{}}""",
            token = token,
            vm = vm
        )
        assertEquals(403, blockedAfterKill.first)
        assertNotNull(vm.remoteAccessFlow.value.recentAudit.firstOrNull())

        vm.stopRemoteServer()
    }

    private fun postJson(
        urlStr: String,
        body: String,
        token: String,
        vm: LumenViewModel? = activeVm
    ): Pair<Int, String> {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            if (this is HttpsURLConnection && vm != null) {
                sslSocketFactory = vm.remoteAccessManager().createPinnedSslContext().socketFactory
                hostnameVerifier = vm.remoteAccessManager().pinnedHostnameVerifier()
            }
            requestMethod = "POST"
            connectTimeout = 4000
            readTimeout = 4000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("X-Luna-Timestamp", System.currentTimeMillis().toString())
            setRequestProperty("X-Luna-Nonce", UUID.randomUUID().toString())
        }
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code >= 400) conn.errorStream else conn.inputStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        return code to text
    }
}
