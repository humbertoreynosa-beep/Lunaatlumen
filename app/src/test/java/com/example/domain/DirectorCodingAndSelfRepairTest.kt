package com.example.domain

import android.content.Context
import androidx.test.core.app.ApplicationProvider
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
import com.example.data.repository.LocalWorkspaceRepository
import com.example.os.ExternalStorageBridge
import com.example.os.PluginTrustPrincipal
import com.example.os.UnifiedAuthorizationAuthority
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
class DirectorCodingAndSelfRepairTest {

    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(System.getProperty("java.io.tmpdir"), "director_coding_diag_${UUID.randomUUID()}").apply {
            mkdirs()
        }
        UnifiedAuthorizationAuthority.resetState()
        CapabilityRegistry.clearEvents()
    }

    @After
    fun tearDown() {
        UnifiedAuthorizationAuthority.resetState()
        tempDir.deleteRecursively()
    }

    private suspend fun createHarness(): Pair<LocalWorkspaceRepository, HeadlessCapabilityBridge> {
        val repo = LocalWorkspaceRepository(storageDir = File(tempDir, "repo"))
        val userId = "coder_diag_u1"
        repo.ensureWorkspaceAndSeed(userId, "Coder Tester")
        val bridge = HeadlessCapabilityBridge(
            repository = repo,
            userId = userId,
            userDisplayName = "Coder Tester",
            userEmail = "coder@example.com",
            snapshotStore = WorkspaceSnapshotStore(File(tempDir, "snaps")),
            processManager = SandboxedProcessManager(File(tempDir, "proc")),
            osEnvStore = OsEnvironmentStore(File(tempDir, "env")),
            backgroundStore = BackgroundOperationStore(File(tempDir, "bg")),
            directorJournalStore = DirectorJournalStore(File(tempDir, "dir")),
            autonomousJournalStore = AutonomousJournalStore(File(tempDir, "auto")),
            sandboxRootDir = File(tempDir, "sandbox"),
            externalStorageBridge = ExternalStorageBridge(context, storageDir = File(tempDir, "ext"))
        )
        return repo to bridge
    }

    @Test
    fun codeAnalyzeDetectsDelimitersIgnoresStringCommentsAndExtractsSymbols(): Unit = runBlocking {
        val (_, bridge) = createHarness()
        val ctx = CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, bridge)

        bridge.writeFile(
            rawPath = "clean.js",
            contentText = """
                // comment with unmatched { brace
                /* block comment with [ { ( */
                function greet(name) {
                  const template = "ignored { [ ( delimiters";
                  return "Hello " + name;
                }
            """.trimIndent(),
            createIfMissing = true,
            overwrite = true,
            append = false
        )
        bridge.writeFile(
            rawPath = "broken.js",
            contentText = "function broken() {\n  return 42;\n",
            createIfMissing = true,
            overwrite = true,
            append = false
        )
        bridge.writeFile(
            rawPath = "bad.json",
            contentText = "{\n  \"enabled\": true,\n}",
            createIfMissing = true,
            overwrite = true,
            append = false
        )
        bridge.writeFile(
            rawPath = "broken.html",
            contentText = "<div><span>hello</div>",
            createIfMissing = true,
            overwrite = true,
            append = false
        )

        val cleanRes = CapabilityRegistry.invoke("code.analyze", mapOf("path" to "clean.js", "include_symbols" to true), ctx)
        assertTrue(cleanRes.summary, cleanRes.ok)
        assertEquals(0, (cleanRes.data["total_errors"] as Number).toInt())
        @Suppress("UNCHECKED_CAST")
        val cleanFiles = cleanRes.data["files"] as List<Map<String, Any?>>
        @Suppress("UNCHECKED_CAST")
        val symbols = cleanFiles.first()["symbols"] as List<Map<String, Any?>>
        assertTrue("Expected greet symbol indexed: $symbols", symbols.any { it["name"] == "greet" })

        val wsRes = CapabilityRegistry.invoke("code.analyze", mapOf("path" to "/"), ctx)
        assertTrue(wsRes.summary, wsRes.ok)
        assertFalse(wsRes.data["overall_healthy"] as Boolean)
        @Suppress("UNCHECKED_CAST")
        val allFiles = wsRes.data["files"] as List<Map<String, Any?>>

        val brokenJs = allFiles.first { (it["path"] as String).endsWith("broken.js") }
        assertTrue((brokenJs["error_count"] as Number).toInt() >= 1)

        val badJson = allFiles.first { (it["path"] as String).endsWith("bad.json") }
        @Suppress("UNCHECKED_CAST")
        val jsonIssues = badJson["issues"] as List<Map<String, Any?>>
        assertTrue("Expected json_trailing_comma in $jsonIssues", jsonIssues.any { it["rule"] == "json_trailing_comma" })

        val brokenHtml = allFiles.first { (it["path"] as String).endsWith("broken.html") }
        assertTrue((brokenHtml["error_count"] as Number).toInt() >= 1)
    }

    @Test
    fun codePatchSupportsMultiHunkLineRangeDryRunSnapshotAndMissHints(): Unit = runBlocking {
        val (_, bridge) = createHarness()
        val ctx = CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, bridge)

        bridge.writeFile(
            rawPath = "calc.js",
            contentText = "function add(a, b) {\n  return a - b;\n}\nconst VERSION = 1;\n",
            createIfMissing = true,
            overwrite = true,
            append = false
        )

        // Dry run should produce diff without mutating workspace
        val dryRes = CapabilityRegistry.invoke(
            "code.patch",
            mapOf(
                "path" to "calc.js",
                "find" to "return a - b;",
                "replace" to "return a + b;",
                "dry_run" to true
            ),
            ctx
        )
        assertTrue(dryRes.summary, dryRes.ok)
        assertEquals(false, dryRes.mutated)
        assertEquals(true, dryRes.data["dry_run"])
        assertTrue((dryRes.data["diff"] as String).contains("+  return a + b;"))
        assertTrue(bridge.readNodePlainText(bridge.resolveNode("calc.js")!!).contains("return a - b;"))

        // Multi-hunk edit: find/replace + line-range edit
        val patchRes = CapabilityRegistry.invoke(
            "code.patch",
            mapOf(
                "path" to "calc.js",
                "edits" to listOf(
                    mapOf("find" to "return a - b;", "replace" to "return a + b;"),
                    mapOf("start_line" to 4, "end_line" to 4, "replacement" to "const VERSION = 2;")
                ),
                "create_snapshot" to true
            ),
            ctx
        )
        assertTrue(patchRes.summary, patchRes.ok)
        assertTrue(patchRes.mutated)
        assertEquals(2, (patchRes.data["applied_hunks"] as Number).toInt())
        assertNotNull(patchRes.data["snapshot_id"])
        val updated = bridge.readNodePlainText(bridge.resolveNode("calc.js")!!)
        assertTrue(updated.contains("return a + b;"))
        assertTrue(updated.contains("const VERSION = 2;"))

        // Missing hunk yields diagnostic error with closest line hint
        val missRes = CapabilityRegistry.invoke(
            "code.patch",
            mapOf(
                "path" to "calc.js",
                "find" to "const VERSION = 999;",
                "replace" to "const VERSION = 3;"
            ),
            ctx
        )
        assertFalse(missRes.ok)
        assertTrue((missRes.errorMessage ?: "").contains("Closest line"))
    }

    @Test
    fun codeRefactorHandlesRenameCollisionSortImportsAndFormatting(): Unit = runBlocking {
        val (_, bridge) = createHarness()
        val ctx = CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, bridge)

        bridge.writeFile(
            rawPath = "math_utils.js",
            contentText = """
                import { zeta } from 'z';
                import { alpha } from 'a';
                function computeTotal(x, y) {
                  const tag = "computeTotal";
                  return x + y;
                }
                function existingHelper() { return 1; }
            """.trimIndent(),
            createIfMissing = true,
            overwrite = true,
            append = false
        )
        bridge.writeFile(
            rawPath = "consumer.js",
            contentText = "const out = computeTotal(4, 5);\n",
            createIfMissing = true,
            overwrite = true,
            append = false
        )

        // Collision check prevents renaming onto existing symbol
        val collisionRes = CapabilityRegistry.invoke(
            "code.refactor",
            mapOf(
                "action" to "rename_symbol",
                "old_name" to "computeTotal",
                "new_name" to "existingHelper"
            ),
            ctx
        )
        assertFalse(collisionRes.ok)
        assertEquals("SYMBOL_COLLISION", collisionRes.errorCode)

        // Safe multi-file rename preserves string literals
        val renameRes = CapabilityRegistry.invoke(
            "code.refactor",
            mapOf(
                "action" to "rename_symbol",
                "old_name" to "computeTotal",
                "new_name" to "sumValues"
            ),
            ctx
        )
        assertTrue(renameRes.summary, renameRes.ok)
        assertTrue(renameRes.mutated)
        val mathUpdated = bridge.readNodePlainText(bridge.resolveNode("math_utils.js")!!)
        val consumerUpdated = bridge.readNodePlainText(bridge.resolveNode("consumer.js")!!)
        assertTrue(mathUpdated.contains("function sumValues(x, y)"))
        assertTrue("String literal must remain untouched:\n$mathUpdated", mathUpdated.contains("\"computeTotal\""))
        assertTrue(consumerUpdated.contains("sumValues(4, 5)"))

        // Sort imports
        val sortRes = CapabilityRegistry.invoke(
            "code.refactor",
            mapOf("action" to "sort_imports", "path" to "math_utils.js"),
            ctx
        )
        assertTrue(sortRes.summary, sortRes.ok)
        val sortedText = bridge.readNodePlainText(bridge.resolveNode("math_utils.js")!!)
        assertTrue(sortedText.indexOf("'a'") < sortedText.indexOf("'z'"))
    }

    @Test
    fun codeEvalTestExecutesSuitesAndEnforcesWatchdogLimits(): Unit = runBlocking {
        val (_, bridge) = createHarness()
        val ctx = CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, bridge)

        bridge.writeFile(
            rawPath = "logic.js",
            contentText = "function multiply(a, b) { return a * b; }\nfunction makeAdder(n) { return (x) => n + x; }\n",
            createIfMissing = true,
            overwrite = true,
            append = false
        )

        // Passing suite against workspace file
        val passRes = CapabilityRegistry.invoke(
            "code.eval_test",
            mapOf(
                "target_path" to "logic.js",
                "tests_script" to """
                    test('multiply works', () => {
                      expect(multiply(6, 7)).toBe(42);
                    });
                    test('closure adder works', () => {
                      const add5 = makeAdder(5);
                      assertEqual(add5(10), 15);
                    });
                """.trimIndent()
            ),
            ctx
        )
        assertTrue(passRes.summary, passRes.ok)
        assertEquals(true, passRes.data["passed"])
        assertEquals(2, (passRes.data["passed_count"] as Number).toInt())
        assertEquals(0, (passRes.data["failed_count"] as Number).toInt())

        // Failing assertion reports structured failure
        val failRes = CapabilityRegistry.invoke(
            "code.eval_test",
            mapOf(
                "target_path" to "logic.js",
                "tests_script" to "test('bad math', () => { expect(multiply(2, 3)).toBe(99); });"
            ),
            ctx
        )
        assertTrue(failRes.ok)
        assertEquals(false, failRes.data["passed"])
        assertEquals(1, (failRes.data["failed_count"] as Number).toInt())

        // Runaway infinite loop is stopped by watchdog step limit
        val runawayRes = CapabilityRegistry.invoke(
            "code.eval_test",
            mapOf(
                "script" to "let count = 0; while (true) { count = count + 1; }",
                "max_steps" to 400
            ),
            ctx
        )
        assertTrue(runawayRes.ok)
        assertEquals(false, runawayRes.data["passed"])
        assertEquals("WATCHDOG_STEP_LIMIT_EXCEEDED", runawayRes.data["error_code"])
        assertTrue((runawayRes.data["steps_executed"] as Number).toInt() in 400..410)
    }

    @Test
    fun diagSelfCheckIsolateAndVerifiedRepairWithAutoRollbackWorkEndToEnd(): Unit = runBlocking {
        val (_, bridge) = createHarness()
        val ctx = CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, bridge)

        // Seed broken JSON + broken JS syntax
        bridge.writeFile(
            rawPath = "settings.json",
            contentText = "{\n  \"mode\": \"auto\",\n}",
            createIfMissing = true,
            overwrite = true,
            append = false
        )
        val initialBrokenJs = "function compute() {\n  return 7 * 6;\n"
        bridge.writeFile(
            rawPath = "module.js",
            contentText = initialBrokenJs,
            createIfMissing = true,
            overwrite = true,
            append = false
        )
        bridge.writeFile(
            rawPath = "caller.js",
            contentText = "// imports module.js\nconst val = compute();\n",
            createIfMissing = true,
            overwrite = true,
            append = false
        )

        // 1. Multi-layer self check
        val checkRes = CapabilityRegistry.invoke("diag.self_check", emptyMap(), ctx)
        assertTrue(checkRes.summary, checkRes.ok)
        assertEquals(false, checkRes.data["healthy"])
        assertTrue((checkRes.data["findings_count"] as Number).toInt() >= 2)
        assertTrue((checkRes.data["auto_repairable_count"] as Number).toInt() >= 2)

        // 2. Isolate fault & blast radius
        val isoRes = CapabilityRegistry.invoke(
            "diag.isolate",
            mapOf("symptom" to "Unclosed brace in module.js", "target_path" to "module.js"),
            ctx
        )
        assertTrue(isoRes.summary, isoRes.ok)
        assertEquals(true, isoRes.data["isolated"])
        assertTrue((isoRes.data["primary_component"] as String).endsWith("module.js"))
        @Suppress("UNCHECKED_CAST")
        val blast = isoRes.data["blast_radius"] as List<String>
        assertTrue("Expected caller.js in blast radius: $blast", blast.any { it.contains("caller.js") })

        // 3. Verified repair with failing verify_script MUST roll back cleanly!
        val rollbackRes = CapabilityRegistry.invoke(
            "diag.repair",
            mapOf(
                "target_path" to "module.js",
                "include_code_repairs" to true,
                "verify_script" to "expect(compute()).toBe(999);"
            ),
            ctx
        )
        assertTrue(rollbackRes.summary, rollbackRes.ok)
        assertTrue((rollbackRes.data["actions_rolled_back"] as Number).toInt() >= 1)
        assertEquals(initialBrokenJs, bridge.readNodePlainText(bridge.resolveNode("module.js")!!))

        // 4. Verified repair with passing verify_script repairs both module.js and settings.json cleanly
        val verifyPassRes = CapabilityRegistry.invoke(
            "diag.repair",
            mapOf(
                "target_path" to "module.js",
                "include_code_repairs" to true,
                "verify_script" to "expect(compute()).toBe(42);"
            ),
            ctx
        )
        assertTrue(verifyPassRes.summary, verifyPassRes.ok)
        assertEquals(0, (verifyPassRes.data["actions_rolled_back"] as Number).toInt())
        assertTrue((verifyPassRes.data["actions_verified"] as Number).toInt() >= 1)

        val repairAllRes = CapabilityRegistry.invoke(
            "diag.repair",
            mapOf("include_code_repairs" to true),
            ctx
        )
        assertTrue(repairAllRes.summary, repairAllRes.ok)
        assertEquals(true, repairAllRes.data["post_healthy"])
        assertEquals(100, (repairAllRes.data["post_health_score"] as Number).toInt())
        assertTrue(bridge.readNodePlainText(bridge.resolveNode("module.js")!!).contains("}"))
        // settings.json parses cleanly without trailing comma
        val parsedJson = JSONObject(bridge.readNodePlainText(bridge.resolveNode("settings.json")!!))
        assertEquals("auto", parsedJson.getString("mode"))
    }

    @Test
    fun directorCoreExecutionCliMcpAndAuthBoundariesWorkProperly(): Unit = runBlocking {
        val (_, bridge) = createHarness()
        val ctx = CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, bridge)

        bridge.writeFile(
            rawPath = "app.js",
            contentText = "function start() {\n  return 'ok';\n",
            createIfMissing = true,
            overwrite = true,
            append = false
        )

        // Core orchestration executes self-diagnostic, isolation, code analysis, and verified repair
        val coreRes = CapabilityRegistry.invoke(
            "core.execute_objective",
            mapOf(
                "objective" to "Run self-check diagnostics on app.js, isolate root cause, analyze code, and auto-repair",
                "max_sub_steps" to 8,
                "max_rounds" to 3
            ),
            ctx
        )
        assertTrue(coreRes.summary, coreRes.ok)
        @Suppress("UNCHECKED_CAST")
        val engaged = coreRes.data["agents_engaged"] as List<*>
        assertTrue("Expected system_ops or coder_engineer engaged: $engaged", engaged.isNotEmpty())

        val postAnalyze = CapabilityRegistry.invoke("code.analyze", mapOf("path" to "app.js"), ctx)
        assertEquals(0, (postAnalyze.data["total_errors"] as Number).toInt())

        // CLI & MCP expose and invoke the new capabilities identically
        val cliDiag = CapabilityCliAdapter.executeCli(listOf("cap", "diag.self_check", "--json"), bridge)
        assertEquals(0, cliDiag.exitCode)
        assertTrue(cliDiag.stdout.joinToString("\n").contains("health_score"))

        val mcpReq = JSONObject(
            mapOf(
                "jsonrpc" to "2.0",
                "id" to 77,
                "method" to "tools/call",
                "params" to mapOf(
                    "name" to "code.analyze",
                    "arguments" to mapOf("path" to "app.js")
                )
            )
        ).toString()
        val mcpResp = McpCapabilityServer.handleJsonRpc(mcpReq, bridge)
        assertTrue(mcpResp.contains("total_errors"))

        // Untrusted plugin channel is strictly blocked from mutating code/repair capabilities
        val untrustedPlugin = PluginTrustPrincipal(
            pluginId = "third_party_plugin",
            publisherId = "untrusted_pub",
            trustedPublisher = false,
            sha256 = "0000",
            source = "third_party"
        )
        val pluginCtx = CapabilityInvocationContext(
            channel = CapabilityChannel.MCP,
            bridge = bridge,
            pluginPrincipal = untrustedPlugin
        )
        val patchDecision = CapabilityRegistry.invoke(
            "code.patch",
            mapOf("path" to "app.js", "find" to "ok", "replace" to "bad"),
            pluginCtx
        )
        assertFalse(patchDecision.ok)
        assertEquals("PLUGIN_PRIVILEGE_ESCALATION_BLOCKED", patchDecision.errorCode)

        val repairDecision = CapabilityRegistry.invoke(
            "diag.repair",
            mapOf("target_path" to "app.js"),
            pluginCtx
        )
        assertFalse(repairDecision.ok)
        assertEquals("PLUGIN_PRIVILEGE_ESCALATION_BLOCKED", repairDecision.errorCode)
    }
}
