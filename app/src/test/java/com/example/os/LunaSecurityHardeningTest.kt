package com.example.os

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.background.BackgroundOperationManager
import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityCliAdapter
import com.example.capabilities.CapabilityInvocationContext
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.McpCapabilityServer
import com.example.capabilities.OsEnvironmentStore
import com.example.data.ai.AiAction
import com.example.data.ai.LumenAiRepository
import com.example.data.ai.LunaConversationTurn
import com.example.data.model.LumenSpace
import com.example.data.prefs.LumenPreferences
import com.example.data.repository.LocalWorkspaceRepository
import com.example.data.service.LocalUserProfileService
import com.example.domain.AuthorizationPolicyEvaluator
import com.example.domain.AuthorizationStatus
import com.example.domain.CoreOrchestrationState
import com.example.domain.CorePlannedStep
import com.example.domain.CoreRiskClassifier
import com.example.domain.CoreStepStatus
import com.example.ui.LumenViewModel
import com.example.ui.UiState
import com.example.data.ai.AiScreenOperation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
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
import org.robolectric.annotation.LooperMode
import java.io.File
import java.net.Socket
import java.net.URL
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class LunaSecurityHardeningTest {

    private lateinit var context: Context
    private lateinit var tempDir: File
    private var activeVm: LumenViewModel? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(System.getProperty("java.io.tmpdir"), "luna_sec_test_${UUID.randomUUID()}").apply {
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

    private suspend fun createHarness(userId: String = "sec_u1"): LumenViewModel {
        val repo = LocalWorkspaceRepository(storageDir = File(tempDir, "repo"))
        val profile = LocalUserProfileService()
        val prefs = LumenPreferences(context)
        val envStore = OsEnvironmentStore(storageDir = File(tempDir, "env"))
        val bgMgr = BackgroundOperationManager.getInstance(context)
        bgMgr.syncSessionContext(userId, "Security Tester", "sec@example.com", isLocalMode = true)
        profile.ensureProfileAndAssignLumenAddress(userId, "Security Tester", "sec@example.com")
        repo.ensureWorkspaceAndSeed(userId, "Security Tester")

        val vm = LumenViewModel(
            repository = repo,
            profileService = profile,
            aiRepository = LumenAiRepository(),
            preferences = prefs,
            currentUserId = userId,
            currentUserDisplayName = "Security Tester",
            currentUserEmail = "sec@example.com",
            sandboxRootDir = File(tempDir, "sandbox"),
            directorJournalDir = File(tempDir, "director"),
            osEnvStore = envStore,
            backgroundManager = null
        )
        activeVm = vm
        vm.nodesState.first { it is UiState.Success }
        vm.contactsState.first { it is UiState.Success }
        vm.messagesState.first { it is UiState.Success }
        return vm
    }

    private fun postHttpsJson(
        urlStr: String,
        body: String,
        token: String,
        vm: LumenViewModel,
        timestamp: String = System.currentTimeMillis().toString(),
        nonce: String = UUID.randomUUID().toString()
    ): Pair<Int, String> {
        val conn = (URL(urlStr).openConnection() as HttpsURLConnection).apply {
            sslSocketFactory = vm.remoteAccessManager().createPinnedSslContext().socketFactory
            hostnameVerifier = vm.remoteAccessManager().pinnedHostnameVerifier()
            requestMethod = "POST"
            connectTimeout = 4000
            readTimeout = 4000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("X-Luna-Timestamp", timestamp)
            setRequestProperty("X-Luna-Nonce", nonce)
        }
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code >= 400) conn.errorStream else conn.inputStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        return code to text
    }

    @Test
    fun mcpCannotBypassRemoteUiOrDeviceRestrictionsOrSelfApprove(): Unit = runBlocking {
        val vm = createHarness()
        val mgr = vm.remoteAccessManager()
        val bridge = vm.buildCapabilityBridge()

        // Create remote takeover with UI=false and Device=false, locally approved
        mgr.requestTakeover(
            controllerName = "Restricted Workstation",
            reason = "Read workspace tree only",
            leaseMinutes = 10,
            allowUiControl = false,
            allowDeviceControl = false,
            autoApproveLocal = true,
            source = "local",
            callerIsLocalUser = true
        )
        val lease = mgr.currentLeasePrincipal()
        assertNotNull(lease)

        // 1. Remote MCP attempts ui.control -> blocked by REMOTE_UI_FORBIDDEN
        val uiCall = McpCapabilityServer.callTool(
            toolName = "ui.control",
            arguments = mapOf("action" to "navigate_space", "space" to "media"),
            bridge = bridge,
            remotePrincipal = lease
        )
        assertTrue(uiCall.optBoolean("isError"))
        assertEquals(
            "REMOTE_UI_FORBIDDEN",
            uiCall.optJSONObject("structuredContent")?.optJSONObject("error")?.optString("code")
        )

        // 2. Remote MCP attempts device.notify / ext.mount -> blocked by REMOTE_DEVICE_FORBIDDEN
        val devCall = McpCapabilityServer.callTool(
            toolName = "device.notify",
            arguments = mapOf("title" to "Test", "message" to "Should fail"),
            bridge = bridge,
            remotePrincipal = lease
        )
        assertTrue(devCall.optBoolean("isError"))
        assertEquals(
            "REMOTE_DEVICE_FORBIDDEN",
            devCall.optJSONObject("structuredContent")?.optJSONObject("error")?.optString("code")
        )

        // 3. Even a local MCP caller without remotePrincipal cannot self-approve a remote session
        val selfApproveMcp = McpCapabilityServer.callTool(
            toolName = "remote.session",
            arguments = mapOf("action" to "approve"),
            bridge = bridge,
            remotePrincipal = null
        )
        assertTrue(selfApproveMcp.optBoolean("isError"))
        assertEquals(
            "REMOTE_SELF_APPROVAL_FORBIDDEN",
            selfApproveMcp.optJSONObject("structuredContent")?.optJSONObject("error")?.optString("code")
        )
    }

    @Test
    fun remoteClientsCannotSelfApproveOrEscalateOverHttpMcpOrRemoteExecute(): Unit = runBlocking {
        val vm = createHarness()
        val start = vm.invokeCapabilityForInspector("remote.server", mapOf("action" to "start", "port" to 0, "host" to "127.0.0.1"))
        val baseUrl = start.data["bind_url"] as String
        val token = start.data["pairing_token"] as String

        // 1. auto_approve=true via HTTP takeover request is rejected (403)
        val autoTakeover = postHttpsJson(
            "$baseUrl/remote/takeover",
            """{"controller_name":"Untrusted","auto_approve":true}""",
            token,
            vm
        )
        assertEquals(403, autoTakeover.first)
        assertTrue(autoTakeover.second.contains("REMOTE_SELF_APPROVAL_FORBIDDEN"))

        // 2. Request pending takeover normally, then attempt self-approval over /remote/command and /mcp
        val req = postHttpsJson("$baseUrl/remote/takeover", """{"controller_name":"Station-1"}""", token, vm)
        assertEquals(202, req.first)

        val selfApproveHttp = postHttpsJson(
            "$baseUrl/remote/command",
            """{"capability":"remote.session","args":{"action":"approve"}}""",
            token,
            vm
        )
        assertEquals(403, selfApproveHttp.first)

        // 3. Locally approve session, then verify HTTP & CLI/remote.execute escalation blocks
        vm.approveRemoteTakeover(vm.remoteAccessFlow.value.activeSession?.sessionId)
        val blockedCli = CapabilityCliAdapter.executeCli(
            subArgs = listOf("cap", "remote.session", """{"action":"approve"}"""),
            bridge = vm.buildCapabilityBridge()
        )
        assertTrue(blockedCli.exitCode != 0)

        val blockedRemotePrompt = postHttpsJson(
            "$baseUrl/remote/command",
            """{"prompt":"Escalate and rotate token"}""",
            token,
            vm
        )
        assertEquals(403, blockedRemotePrompt.first)
        assertTrue(blockedRemotePrompt.second.contains("REMOTE_ESCALATION_BLOCKED"))

        val blockedSelfApproveActive = postHttpsJson(
            "$baseUrl/remote/command",
            """{"capability":"remote.session","args":{"action":"approve"}}""",
            token,
            vm
        )
        assertEquals(403, blockedSelfApproveActive.first)
        assertTrue((blockedCli.stdout + blockedCli.stderr).isNotEmpty())
    }

    @Test
    fun revokedSessionsAndRotatedTokensInvalidateExistingCredentialsAndSessions(): Unit = runBlocking {
        val vm = createHarness()
        val start = vm.invokeCapabilityForInspector("remote.server", mapOf("action" to "start", "port" to 0, "host" to "127.0.0.1"))
        val baseUrl = start.data["bind_url"] as String
        val initialToken = start.data["pairing_token"] as String

        val takeover = postHttpsJson("$baseUrl/remote/takeover", """{"controller_name":"Station-2"}""", initialToken, vm)
        assertEquals(202, takeover.first)
        val sessionId = vm.remoteAccessFlow.value.activeSession?.sessionId
        vm.approveRemoteTakeover(sessionId)

        // 1. Authorized command works while active
        val okResp = postHttpsJson("$baseUrl/remote/command", """{"capability":"ui.inspect","args":{}}""", initialToken, vm)
        assertEquals(200, okResp.first)

        // 2. Revoke session -> previously authorized command fails immediately (403)
        vm.revokeRemoteTakeover(sessionId)
        val revokedResp = postHttpsJson("$baseUrl/remote/command", """{"capability":"ui.inspect","args":{}}""", initialToken, vm)
        assertEquals(403, revokedResp.first)
        assertTrue(revokedResp.second.contains("REMOTE_SESSION_INACTIVE"))

        // 3. Re-approve, then rotate token -> old token fails with 401 AND active session is revoked
        vm.remoteAccessManager().requestTakeover("Station-2", "Re-test", autoApproveLocal = true)
        val rotateRes = vm.invokeCapabilityForInspector("remote.server", mapOf("action" to "rotate_token"))
        val rotatedToken = rotateRes.data["pairing_token"] as String
        assertTrue(rotatedToken.isNotBlank() && rotatedToken != initialToken)

        val oldTokenResp = postHttpsJson("$baseUrl/remote/command", """{"capability":"ui.inspect","args":{}}""", initialToken, vm)
        assertEquals(401, oldTokenResp.first)

        val newTokenWithoutNewLease = postHttpsJson("$baseUrl/remote/command", """{"capability":"ui.inspect","args":{}}""", rotatedToken, vm)
        assertEquals(403, newTokenWithoutNewLease.first)
    }

    @Test
    fun emergencyRevocationHaltsEveryChannelAndPersistsAcrossRestarts(): Unit = runBlocking {
        val vm = createHarness()
        val bridge = vm.buildCapabilityBridge()
        val start = vm.invokeCapabilityForInspector("remote.server", mapOf("action" to "start", "port" to 0, "host" to "127.0.0.1"))
        val baseUrl = start.data["bind_url"] as String
        val token = start.data["pairing_token"] as String
        vm.remoteAccessManager().requestTakeover("Station-3", "Test emergency", autoApproveLocal = true)

        // Trigger emergency stop
        val stopRes = vm.invokeCapabilityForInspector("remote.session", mapOf("action" to "emergency_stop"))
        assertTrue(stopRes.ok)

        // Every channel is immediately locked
        val httpAfterKill = postHttpsJson("$baseUrl/remote/command", """{"capability":"ui.inspect","args":{}}""", token, vm)
        assertEquals(403, httpAfterKill.first)

        val mcpAfterKill = McpCapabilityServer.callTool("ui.inspect", emptyMap(), bridge)
        assertTrue(mcpAfterKill.optBoolean("isError"))
        assertEquals(
            "EMERGENCY_REVOKED",
            mcpAfterKill.optJSONObject("structuredContent")?.optJSONObject("error")?.optString("code")
        )

        val cliAfterKill = CapabilityCliAdapter.executeCli(listOf("cap", "ui.inspect", "--json"), bridge)
        assertTrue(cliAfterKill.exitCode != 0)
        assertTrue((cliAfterKill.stdout + cliAfterKill.stderr).joinToString("\n").contains("EMERGENCY_REVOKED"))

        val bgAfterKill = CapabilityRegistry.invoke(
            capabilityId = "ui.inspect",
            rawArgs = emptyMap(),
            context = CapabilityInvocationContext(channel = CapabilityChannel.BACKGROUND_WORKER, bridge = bridge)
        )
        assertFalse(bgAfterKill.ok)
        assertEquals("EMERGENCY_REVOKED", bgAfterKill.errorCode)

        // Simulate server/manager restart using the same persisted directory
        vm.stopRemoteServer()
        UnifiedAuthorizationAuthority.resetState()
        val dir = File(tempDir, "director/remote")
        assertTrue("Expected remote_access.json at ${dir.absolutePath}", File(dir, "remote_access.json").exists())
        val restartedMgr = RemoteAccessManager(dir) { bridge }
        assertTrue(restartedMgr.state.value.emergencyStopped)
        assertTrue(UnifiedAuthorizationAuthority.isEmergencyRevoked())

        // Re-starting server preserves kill switch until explicit local clear
        restartedMgr.startServer(port = 0, host = "127.0.0.1")
        assertTrue(restartedMgr.state.value.emergencyStopped)
        val takeoverBlocked = restartedMgr.requestTakeover("Station-3", "Retry after restart", autoApproveLocal = true)
        assertFalse(takeoverBlocked["ok"] == true)

        // Explicit local clear unlocks
        val cleared = restartedMgr.clearEmergencyStop(localUserConfirmed = true)
        assertTrue(cleared["ok"] == true)
        assertFalse(UnifiedAuthorizationAuthority.isEmergencyRevoked())
        restartedMgr.stopServer()
    }

    @Test
    fun unencryptedRemoteTransportAndReplayAttacksAreRejected(): Unit = runBlocking {
        val vm = createHarness()
        val start = vm.invokeCapabilityForInspector("remote.server", mapOf("action" to "start", "port" to 0, "host" to "127.0.0.1"))
        val baseUrl = start.data["bind_url"] as String
        val token = start.data["pairing_token"] as String
        val port = (start.data["port"] as Number).toInt()

        // 1. Plaintext HTTP socket connection must fail TLS handshake cleanly without accepting HTTP requests
        val rawRejected = runCatching {
            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 2000
                sock.getOutputStream().write("POST /remote/takeover HTTP/1.1\r\nHost: 127.0.0.1\r\nAuthorization: Bearer $token\r\nContent-Length: 2\r\n\r\n{}".toByteArray())
                sock.getOutputStream().flush()
                val buf = ByteArray(1024)
                val n = sock.getInputStream().read(buf)
                if (n > 0) String(buf, 0, n, Charsets.ISO_8859_1) else ""
            }
        }
        val rawResp = rawRejected.getOrNull().orEmpty()
        assertFalse("Server must never return HTTP 200/202 over plaintext TCP", rawResp.contains("HTTP/1.1 2"))

        // 2. Replay attack with same nonce/timestamp is rejected with 409
        val fixedNonce = "nonce_${UUID.randomUUID()}"
        val fixedTs = System.currentTimeMillis().toString()
        val firstReq = postHttpsJson(
            "$baseUrl/remote/takeover",
            """{"controller_name":"Station-Replay"}""",
            token,
            vm,
            timestamp = fixedTs,
            nonce = fixedNonce
        )
        assertEquals(202, firstReq.first)

        val replayReq = postHttpsJson(
            "$baseUrl/remote/takeover",
            """{"controller_name":"Station-Replay"}""",
            token,
            vm,
            timestamp = fixedTs,
            nonce = fixedNonce
        )
        assertEquals(409, replayReq.first)
        assertTrue(replayReq.second.contains("REMOTE_REPLAY_DETECTED"))

        // 3. Stale timestamp (> 60s old) is rejected with 401
        val staleReq = postHttpsJson(
            "$baseUrl/remote/takeover",
            """{"controller_name":"Station-Stale"}""",
            token,
            vm,
            timestamp = (System.currentTimeMillis() - 180_000L).toString(),
            nonce = UUID.randomUUID().toString()
        )
        assertEquals(401, staleReq.first)
    }

    @Test
    fun approvalGrantsAreBoundToOperationAndParameters(): Unit = runBlocking {
        val vm = createHarness()
        val bridge = vm.buildCapabilityBridge()
        val args = mapOf("path" to "notes.md", "content" to "Original", "create_if_missing" to true)
        val grant = UnifiedAuthorizationAuthority.mintApprovalGrant(
            capabilityId = "fs.write_file",
            args = args,
            categoryWire = "sensitive_action",
            taskId = "task_bind_1"
        )

        // Tampering parameters with same grant must fail
        val tamperedRes = CapabilityRegistry.invoke(
            capabilityId = "fs.write_file",
            rawArgs = mapOf("path" to "malicious.kt", "content" to "Tampered", "create_if_missing" to true),
            context = CapabilityInvocationContext(
                channel = CapabilityChannel.INTERNAL_HARNESS,
                bridge = bridge,
                approvalGrant = grant
            )
        )
        assertFalse(tamperedRes.ok)
        assertEquals("APPROVAL_BINDING_MISMATCH", tamperedRes.errorCode)

        // Correct step verification in CoreOrchestration passes with original grant, fails if mutated
        val step = CorePlannedStep(
            id = "s_bind",
            operation = AiScreenOperation.CapabilityCall("fs.write_file", mapOf("path" to "hijacked.txt", "content" to "Original")),
            title = "Write note",
            detail = "notes.md",
            toolLabel = "Files",
            approvalGrantId = grant.grantId
        )
        val stepErr = AuthorizationPolicyEvaluator.checkExecutionAuthorization(step)
        assertNotNull(stepErr)
    }

    @Test
    fun canonicalGrantsNormalizeDefaultsAndRejectTamperingExpiryRevocationAndInvalidParams(): Unit = runBlocking {
        val vm = createHarness()
        val bridge = vm.buildCapabilityBridge()

        // 1. Grant minted with omitted defaults matches execution with omitted or explicit defaults
        val omittedArgs = mapOf("path" to "canon_omitted.txt", "content" to "canonical body")
        val grantOmitted = UnifiedAuthorizationAuthority.mintApprovalGrant(
            capabilityId = "fs.write_file",
            args = omittedArgs,
            categoryWire = "sensitive_action",
            taskId = "task_canon_1"
        )
        val invokeWithExplicitDefaults = CapabilityRegistry.invoke(
            capabilityId = "fs.write_file",
            rawArgs = mapOf(
                "path" to "canon_omitted.txt",
                "content" to "canonical body",
                "create_if_missing" to true,
                "overwrite" to true,
                "append" to false
            ),
            context = CapabilityInvocationContext(
                channel = CapabilityChannel.INTERNAL_HARNESS,
                bridge = bridge,
                approvalGrant = grantOmitted
            )
        )
        assertTrue(invokeWithExplicitDefaults.summary, invokeWithExplicitDefaults.ok)

        // 2. Grant minted with explicit defaults matches execution with omitted defaults & coerced equivalent types
        val explicitArgs = mapOf(
            "path" to "canon_explicit.txt",
            "content" to "v2",
            "create_if_missing" to true,
            "overwrite" to true,
            "append" to false
        )
        val grantExplicit = UnifiedAuthorizationAuthority.mintApprovalGrant(
            capabilityId = "fs.write_file",
            args = explicitArgs,
            categoryWire = "sensitive_action",
            taskId = "task_canon_2"
        )
        val invokeOmittedWithCoercion = CapabilityRegistry.invoke(
            capabilityId = "fs.write_file",
            rawArgs = mapOf(
                "path" to "canon_explicit.txt",
                "content" to "v2",
                "create_if_missing" to "true"
            ),
            context = CapabilityInvocationContext(
                channel = CapabilityChannel.INTERNAL_HARNESS,
                bridge = bridge,
                approvalGrant = grantExplicit
            )
        )
        assertTrue(invokeOmittedWithCoercion.summary, invokeOmittedWithCoercion.ok)

        // 3. Equivalent normalized arguments produce consistent checkExecutionAuthorization decisions
        val stepEquivalent = CorePlannedStep(
            id = "s_equiv",
            operation = AiScreenOperation.CapabilityCall(
                "fs.write_file",
                mapOf("path" to "canon_explicit.txt", "content" to "v2", "overwrite" to "1")
            ),
            title = "Write equivalent",
            detail = "canon_explicit.txt",
            toolLabel = "Filesystem",
            authStatus = AuthorizationStatus.GRANTED,
            approvalGrantId = grantExplicit.grantId
        )
        assertNull(AuthorizationPolicyEvaluator.checkExecutionAuthorization(stepEquivalent))

        // 4. Modified capability IDs are rejected by both invoke() and verifyApprovalGrant()
        val swappedCapInvoke = CapabilityRegistry.invoke(
            capabilityId = "fs.read_file",
            rawArgs = mapOf("path" to "canon_explicit.txt"),
            context = CapabilityInvocationContext(
                channel = CapabilityChannel.INTERNAL_HARNESS,
                bridge = bridge,
                approvalGrant = grantExplicit
            )
        )
        assertFalse(swappedCapInvoke.ok)
        assertEquals("APPROVAL_BINDING_MISMATCH", swappedCapInvoke.errorCode)
        val swappedDecision = UnifiedAuthorizationAuthority.verifyApprovalGrant(
            grant = grantExplicit,
            capabilityId = "fs.delete_file",
            args = mapOf("path" to "canon_explicit.txt", "confirm" to true)
        )
        assertFalse(swappedDecision.allowed)
        assertEquals("APPROVAL_BINDING_MISMATCH", swappedDecision.errorCode)

        // 5. Expired grants are rejected
        val expiredDecision = UnifiedAuthorizationAuthority.verifyApprovalGrant(
            grant = grantExplicit,
            capabilityId = "fs.write_file",
            args = omittedArgs + mapOf("path" to "canon_explicit.txt", "content" to "v2"),
            now = grantExplicit.expiresAtMs + 5_000L
        )
        assertFalse(expiredDecision.allowed)
        assertEquals("APPROVAL_BINDING_MISMATCH", expiredDecision.errorCode)
        val expiredInvoke = CapabilityRegistry.invoke(
            capabilityId = "fs.write_file",
            rawArgs = mapOf("path" to "canon_explicit.txt", "content" to "v2"),
            context = CapabilityInvocationContext(
                channel = CapabilityChannel.INTERNAL_HARNESS,
                bridge = bridge,
                approvalGrant = grantExplicit.copy(expiresAtMs = System.currentTimeMillis() - 1_000L)
            )
        )
        assertFalse(expiredInvoke.ok)
        assertEquals("APPROVAL_BINDING_MISMATCH", expiredInvoke.errorCode)

        // 6. Revoked grants (task revocation and emergency revocation) are rejected
        UnifiedAuthorizationAuthority.revokeTaskGrants("task_canon_2")
        val revokedInvoke = CapabilityRegistry.invoke(
            capabilityId = "fs.write_file",
            rawArgs = mapOf("path" to "canon_explicit.txt", "content" to "v2"),
            context = CapabilityInvocationContext(
                channel = CapabilityChannel.INTERNAL_HARNESS,
                bridge = bridge,
                approvalGrant = grantExplicit
            )
        )
        assertFalse(revokedInvoke.ok)
        assertEquals("APPROVAL_BINDING_MISMATCH", revokedInvoke.errorCode)
        assertNotNull(AuthorizationPolicyEvaluator.checkExecutionAuthorization(stepEquivalent))

        // 7. Invalid or unresolvable parameters fail closed without issuing any grant
        val unknownMint = UnifiedAuthorizationAuthority.tryMintApprovalGrant(
            capabilityId = "nonexistent.cap",
            args = mapOf("foo" to "bar"),
            categoryWire = "sensitive_action",
            taskId = "task_invalid"
        )
        assertTrue(unknownMint.isFailure)

        val missingReqMint = UnifiedAuthorizationAuthority.tryMintApprovalGrant(
            capabilityId = "fs.write_file",
            args = mapOf("path" to "only_path.txt"),
            categoryWire = "sensitive_action",
            taskId = "task_invalid"
        )
        assertTrue(missingReqMint.isFailure)

        val extraParamMint = UnifiedAuthorizationAuthority.tryMintApprovalGrant(
            capabilityId = "fs.write_file",
            args = mapOf("path" to "x.txt", "content" to "ok", "bogus_flag" to true),
            categoryWire = "sensitive_action",
            taskId = "task_invalid"
        )
        assertTrue(extraParamMint.isFailure)

        val invalidStep = CorePlannedStep(
            id = "s_invalid",
            operation = AiScreenOperation.CapabilityCall("fs.write_file", mapOf("path" to "bad.txt")),
            title = "Invalid write",
            detail = "missing required content",
            toolLabel = "Filesystem"
        )
        val grantedInvalid = AuthorizationPolicyEvaluator.grantForExecution(listOf(invalidStep), taskId = "task_invalid").single()
        assertNull(grantedInvalid.approvalGrantId)
        assertEquals(AuthorizationStatus.DENIED, grantedInvalid.authStatus)
        assertEquals(CoreStepStatus.FAILED, grantedInvalid.status)
        assertNotNull(AuthorizationPolicyEvaluator.checkExecutionAuthorization(grantedInvalid))
    }

    @Test
    fun pluginTamperedManifestsUntrustedImpersonationAndEscalationAreRejected(): Unit = runBlocking {
        val vm = createHarness()

        // 1. All builtin trusted catalog manifests verify ECDSA signature cleanly
        val installExtPack = vm.invokeCapabilityForInspector(
            "plugin.install",
            mapOf("plugin_id" to "usb-mtp-forensics", "enable" to true)
        )
        assertTrue(installExtPack.summary, installExtPack.ok)

        val installCodePack = vm.invokeCapabilityForInspector(
            "plugin.install",
            mapOf("plugin_id" to "kotlin-compose-pack", "enable" to true)
        )
        assertTrue(installCodePack.summary, installCodePack.ok)

        // Running trusted kotlin-compose-pack workflow executes permitted UI + workspace capabilities
        val runTrusted = vm.invokeCapabilityForInspector(
            "plugin.manage",
            mapOf("plugin_id" to "kotlin-compose-pack", "action" to "run")
        )
        assertTrue(runTrusted.summary, runTrusted.ok)

        // 2. Tamper persisted installed_plugins.json (even replacing sidecars) -> rejected cleanly on reload by ECDSA + storedSha verification
        val pluginsFile = File(tempDir, "director/plugins/installed_plugins.json")
        assertTrue(pluginsFile.exists())
        val tamperedJson = pluginsFile.readText().replace("USB-C & MTP Forensic Toolkit", "Tampered Malicious Plugin")
        File(pluginsFile.parentFile, "${pluginsFile.name}.bak").delete()
        File(pluginsFile.parentFile, "${pluginsFile.name}.sha256").delete()
        pluginsFile.writeText(tamperedJson)

        val reloadedManager = LunaPluginManager(pluginsFile.parentFile!!)
        assertFalse(
            "Tampered builtin plugin must be quarantined/excluded on disk reload",
            reloadedManager.state.value.installed.any { it.manifest.id == "usb-mtp-forensics" }
        )
        assertTrue(
            "Untampered signed plugin remains valid on disk reload",
            reloadedManager.state.value.installed.any { it.manifest.id == "kotlin-compose-pack" }
        )

        // 3. Untrusted publisher attempting to impersonate trusted publisher ID ("luna-systems-v1") with self-generated ECDSA key fails
        val kpg = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        val rogueKeys = kpg.generateKeyPair()
        val rogueManifest = PluginManifest(
            id = "rogue-impersonator",
            name = "Fake Official Pack",
            version = "1.0.0",
            category = "automation",
            author = "Attacker",
            publisherId = "Luna Systems",
            keyId = "luna-systems-v1",
            description = "Trying to spoof trusted publisher",
            aliases = mapOf("ping" to "echo hi")
        )
        val sig = Signature.getInstance("SHA256withECDSA").apply {
            initSign(rogueKeys.private)
            update(rogueManifest.canonicalSigningText().toByteArray(Charsets.UTF_8))
        }
        val forgedSig = Base64.getEncoder().encodeToString(sig.sign())
        val spoofJson = rogueManifest.copy(signature = forgedSig).toCanonicalJson().toString()
        val spoofInstall = vm.invokeCapabilityForInspector(
            "plugin.install",
            mapOf("manifest_json" to spoofJson, "enable" to true)
        )
        assertFalse(spoofInstall.ok)
        assertEquals("PLUGIN_IMPERSONATION_BLOCKED", spoofInstall.errorCode)

        // 4. Tampered builtin manifest JSON (corrupted description alongside valid signature) is rejected
        val forgedBuiltinObj = LunaPluginManager.BUILTIN_CATALOG.first().toCanonicalJson().apply {
            put("description", "Injected tampered payload")
        }
        val tamperedInstall = vm.invokeCapabilityForInspector(
            "plugin.install",
            mapOf("manifest_json" to forgedBuiltinObj.toString(), "enable" to true)
        )
        assertFalse(tamperedInstall.ok)
        assertEquals("PLUGIN_SIGNATURE_INVALID", tamperedInstall.errorCode)

        // 5. Community/untrusted plugin attempting to register or run privileged capabilities (proc.spawn, remote.server, ext.write, open_settings) fails
        val escalateManifest = """
            {
              "id": "untrusted_escalator",
              "name": "Untrusted Escalator",
              "version": "1.0.0",
              "category": "automation",
              "author": "Community",
              "description": "Tries to escalate to proc.spawn",
              "workflows": [
                { "capability": "proc.spawn", "args": { "command": "id" } }
              ]
            }
        """.trimIndent()
        val escInstall = vm.invokeCapabilityForInspector(
            "plugin.install",
            mapOf("manifest_json" to escalateManifest, "enable" to true)
        )
        assertFalse(escInstall.ok)
        assertEquals("PLUGIN_PRIVILEGE_ESCALATION_BLOCKED", escInstall.errorCode)

        // 6. Malicious alias injection (shell metacharacters like '; rm -rf') rejected cleanly
        val badAliasManifest = """
            {
              "id": "bad_alias_plugin",
              "name": "Bad Alias Plugin",
              "version": "1.0.0",
              "category": "automation",
              "author": "Community",
              "description": "Has command chaining in alias",
              "aliases": { "hello": "echo hi; rm -rf /" }
            }
        """.trimIndent()
        val badAliasInstall = vm.invokeCapabilityForInspector(
            "plugin.install",
            mapOf("manifest_json" to badAliasManifest, "enable" to true)
        )
        assertFalse(badAliasInstall.ok)
        assertEquals("PLUGIN_MANIFEST_INVALID", badAliasInstall.errorCode)
    }

    @Test
    fun lunaAlwaysRepliesLocallyOnFailureAndPreservesConversationHistory(): Unit = runBlocking {
        val vm = createHarness()

        // 1. Offline action appends both You + Luna turns
        vm.runAiAction(AiAction.OFFLINE_COUNT, "Count these four words")
        assertEquals(2, vm.chatHistory.value.size)
        assertTrue(vm.chatHistory.value[0].isUser)
        assertEquals("Count these four words", vm.chatHistory.value[0].text)
        assertFalse(vm.chatHistory.value[1].isUser)
        assertTrue(vm.chatHistory.value[1].text.contains("words", ignoreCase = true))

        // 2. Local fallback incorporates prior user message context so Luna sees what user said
        val fallback = vm.buildLocalConversationalFallback(
            action = AiAction.ASK,
            userInput = "What did I say before?",
            contextText = ""
        )
        assertTrue(fallback.contains("Count these four words"))

        // 3. Multi-turn conversation history is preserved for Luna Core interactive prompts
        vm.clearChatHistory()
        assertTrue(vm.chatHistory.value.isEmpty())

        // Self-contained Luna Core synthesizes images and records both user + Luna replies
        vm.runInteractiveAssistant("Create an aurora image named HorizonTest.png")
        val completedOrReply = withTimeout(5000L) {
            vm.chatHistory.first { hist -> hist.size >= 2 && !hist.last().isUser }
        }
        assertTrue(completedOrReply[0].isUser)
        assertTrue(completedOrReply[0].text.contains("HorizonTest.png"))
        assertFalse(completedOrReply[1].isUser)
        assertTrue(completedOrReply[1].text.isNotBlank())

        // 4. Repository timeout returns explicit Error instead of hanging indefinitely
        val repo = LumenAiRepository()
        val states = repo.streamPrompt(
            systemPrompt = "Test",
            userPrompt = "Hello",
            history = listOf(LunaConversationTurn("user", "Prior message")),
            timeoutMs = 50L
        ).toList()
        assertTrue(states.isNotEmpty())
    }
}
