package com.example.capabilities

import com.example.data.ai.AiAgentPlan
import com.example.data.ai.AiScreenOperation
import com.example.data.model.LumenNode
import com.example.data.model.LumenNodeType
import com.example.data.model.LumenSpace
import com.example.domain.CoreRiskClassifier
import com.example.domain.CoreRiskLevel
import com.example.domain.TerminalSessionState
import com.example.domain.TerminalWorkspaceActions
import com.example.domain.TerminalWorkspaceSnapshot
import com.example.domain.WorkspaceTerminalEngine
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CapabilitiesArchitectureTest {

    private class FakeRuntimeHarness {
        private var idSeq = 0
        val tempRoot: File = File(
            System.getProperty("java.io.tmpdir"),
            "luna_cap_test_${UUID.randomUUID()}"
        ).apply { mkdirs() }

        val snapshotStore = WorkspaceSnapshotStore(
            defaultMaterializeRoot = File(tempRoot, "snapshots")
        )
        val processManager = SandboxedProcessManager(
            sandboxBaseDir = File(tempRoot, "processes"),
            snapshotStore = snapshotStore
        )

        val nodes = mutableListOf(
            LumenNode(
                id = "dir_src",
                kind = "folder",
                type = "folder",
                name = "src",
                parent = "root"
            ),
            LumenNode(
                id = "code_main",
                kind = "file",
                type = "code",
                name = "main.js",
                parent = "dir_src",
                content = mapOf("text" to "console.log('luna');", "lang" to "js")
            ),
            LumenNode(
                id = "doc_readme",
                kind = "file",
                type = "doc",
                name = "README.doc",
                parent = "root",
                content = mapOf("html" to "<p>Luna.OsX workspace guide</p>\n<p>Line two</p>\n")
            )
        )

        var activePlan: DirectorPlanSnapshot? = DirectorPlanSnapshot(
            intent = "Audit codebase",
            summary = "Initial 1-step audit",
            phase = "awaiting_approval",
            revisionCount = 0,
            steps = listOf(
                PlanStepSnapshot(
                    id = "step_0",
                    capabilityId = "fs.read_tree",
                    title = "Read workspace tree",
                    detail = "path=/",
                    riskLevel = "Safe Local",
                    selected = true,
                    status = "pending"
                )
            )
        )
        var currentSpace: LumenSpace = LumenSpace.CODE
        var darkTheme: Boolean = true

        fun cleanup() {
            processManager.shutdown()
            tempRoot.deleteRecursively()
        }

        fun snapshot(): TerminalWorkspaceSnapshot = TerminalWorkspaceSnapshot(
            userDisplayName = "Director",
            userEmail = "director@luna.osx",
            activeSpaceLabel = currentSpace.label,
            activeCodeNode = nodes.firstOrNull { it.id == "code_main" },
            nodes = nodes.toList(),
            contentProvider = { it.content },
            isDarkTheme = darkTheme
        )

        val terminalActions = object : TerminalWorkspaceActions {
            override suspend fun createFile(
                type: LumenNodeType,
                parentId: String,
                name: String,
                content: Map<String, Any?>
            ): LumenNode {
                val created = LumenNode(
                    id = "n_${++idSeq}",
                    kind = "file",
                    type = type.wire,
                    name = name,
                    parent = parentId,
                    content = content
                )
                nodes.add(created)
                return created
            }

            override suspend fun createFolder(parentId: String, name: String): LumenNode {
                val f = LumenNode(id = "d_${++idSeq}", kind = "folder", type = "folder", name = name, parent = parentId)
                nodes.add(f)
                return f
            }

            override suspend fun updateFileText(node: LumenNode, newText: String, langOverride: String?) {
                val idx = nodes.indexOfFirst { it.id == node.id }
                if (idx >= 0) {
                    val m = nodes[idx].content.toMutableMap()
                    m["text"] = newText
                    if (langOverride != null) m["lang"] = langOverride
                    nodes[idx] = nodes[idx].copy(content = m)
                }
            }

            override suspend fun renameOrMoveNode(node: LumenNode, targetParentId: String, newName: String) {}
            override suspend fun trashNode(node: LumenNode) {
                val idx = nodes.indexOfFirst { it.id == node.id }
                if (idx >= 0) nodes[idx] = nodes[idx].copy(trashed = true)
            }
            override fun openNode(node: LumenNode) {}
            override fun openHtmlPreview(node: LumenNode) {}
            override fun runCorePrompt(prompt: String) {}
        }

        val bridge: CapabilityRuntimeBridge = object : CapabilityRuntimeBridge {
            override val activeSpace: LumenSpace get() = currentSpace
            override val activeNode: LumenNode? get() = nodes.firstOrNull { it.id == "code_main" }
            override val isDarkTheme: Boolean get() = darkTheme
            override val focusMode: Boolean = false
            override val liteMode: Boolean = false
            override val desktopModeActive: Boolean = false
            override val gitBranch: String = "main"
            override val cwdFolderId: String = "root"
            override val cwdPath: String = "~"

            override fun listNodes(includeTrashed: Boolean): List<LumenNode> =
                if (includeTrashed) nodes.toList() else nodes.filter { !it.trashed }

            override fun readNodeContent(node: LumenNode): Map<String, Any?> = node.content
            override fun readNodePlainText(node: LumenNode): String =
                (node.content["text"] as? String) ?: (node.content["html"] as? String).orEmpty()

            override fun nodePath(node: LumenNode): String {
                val byId = nodes.associateBy { it.id }
                val parts = mutableListOf<String>()
                var cur: LumenNode? = node
                while (cur != null) {
                    parts.add(0, cur.name)
                    cur = if (cur.parent == "root") null else byId[cur.parent]
                }
                return parts.joinToString("/")
            }

            override fun resolveNode(rawPath: String): LumenNode? {
                val clean = rawPath.trim().removePrefix("~/").removePrefix("/")
                return nodes.firstOrNull { !it.trashed && (nodePath(it) == clean || it.name == clean || it.id == clean) }
            }

            override fun resolveFolderId(rawPath: String?): String? {
                val clean = rawPath?.trim().orEmpty()
                if (clean.isEmpty() || clean == "/" || clean == "~" || clean == ".") return "root"
                return resolveNode(clean)?.takeIf { it.isFolder }?.id
            }

            override suspend fun writeFile(
                rawPath: String,
                contentText: String,
                createIfMissing: Boolean,
                overwrite: Boolean,
                append: Boolean
            ): WriteFileOutcome {
                val existing = resolveNode(rawPath)
                if (existing != null) {
                    val next = if (append) "${readNodePlainText(existing)}\n$contentText" else contentText
                    terminalActions.updateFileText(existing, next, inferLangForFileName(existing.name))
                    return WriteFileOutcome(existing, nodePath(existing), created = false, bytesWritten = next.length)
                }
                val fileName = rawPath.substringAfterLast('/')
                val parentPart = rawPath.substringBeforeLast('/', "")
                val parentId = if (parentPart.isNotEmpty() && parentPart != rawPath) resolveFolderId(parentPart) ?: "root" else "root"
                val type = inferTypeForFileName(fileName)
                val created = terminalActions.createFile(
                    type,
                    parentId,
                    fileName,
                    WorkspaceTerminalEngine.contentMapForText(type, contentText, inferLangForFileName(fileName))
                ) ?: error("Failed to create file $rawPath")
                return WriteFileOutcome(created, nodePath(created), created = true, bytesWritten = contentText.length)
            }

            override suspend fun trashNode(node: LumenNode): Boolean {
                terminalActions.trashNode(node)
                return true
            }

            override suspend fun spawnCommand(
                command: String,
                cwdPath: String?,
                timeoutMs: Int,
                maxStdoutBytes: Int,
                maxStderrBytes: Int,
                maxOutputLines: Int,
                background: Boolean,
                syncBack: Boolean
            ): SpawnedProcessRecord {
                return processManager.spawn(
                    bridge = this,
                    command = command,
                    cwdPath = cwdPath,
                    channel = CapabilityChannel.INTERNAL_HARNESS,
                    limits = SandboxResourceLimits(
                        timeoutMs = timeoutMs,
                        maxStdoutBytes = maxStdoutBytes,
                        maxStderrBytes = maxStderrBytes,
                        maxOutputLines = maxOutputLines
                    ),
                    wait = !background,
                    syncBack = syncBack
                )
            }

            override fun getProcessStatus(pid: Int): SpawnedProcessRecord? =
                processManager.getStatus(pid)

            override suspend fun cancelProcess(pid: Int, force: Boolean, reason: String): SpawnedProcessRecord? =
                processManager.cancel(pid, force, reason)

            override fun listProcesses(limit: Int, statusFilter: String?): List<SpawnedProcessRecord> =
                processManager.list(limit, statusFilter)

            override suspend fun createWorkspaceSnapshot(
                label: String,
                channel: CapabilityChannel,
                materialize: Boolean
            ): WorkspaceSnapshot = snapshotStore.capture(
                bridge = this,
                label = label,
                channel = channel
            )

            override fun listWorkspaceSnapshots(limit: Int): List<WorkspaceSnapshot> =
                snapshotStore.list(limit)

            override fun diffWorkspaceSnapshot(fromSnapshotId: String, toSnapshotId: String?): SnapshotDiffResult? =
                snapshotStore.diff(fromSnapshotId, toSnapshotId, this)

            override suspend fun restoreWorkspaceSnapshot(snapshotId: String): SnapshotRestoreOutcome? =
                snapshotStore.restore(snapshotId, this, CapabilityChannel.INTERNAL_HARNESS)

            override fun currentPlan(): DirectorPlanSnapshot? = activePlan

            override fun createPlan(
                intent: String,
                summary: String,
                actions: List<PlanRevisionAction>
            ): DirectorPlanSnapshot {
                val createdSteps = actions.mapIndexed { idx, act ->
                    val cid = act.capabilityId ?: "workspace.context"
                    val def = CapabilityRegistry.get(cid)
                    val authCat = com.example.domain.AuthorizationPolicyEvaluator.classifyCapability(cid)
                    PlanStepSnapshot(
                        id = act.stepId ?: "plan_step_$idx",
                        capabilityId = cid,
                        title = act.title ?: (def?.annotations?.title ?: cid),
                        detail = act.detail ?: "",
                        riskLevel = if (authCat == com.example.domain.AuthorizationCategory.SAFE_LOCAL) "Safe Local" else "Needs Permission",
                        selected = act.selected ?: true,
                        status = "pending",
                        args = act.args,
                        authCategory = authCat.wire,
                        authStatus = if (authCat == com.example.domain.AuthorizationCategory.SAFE_LOCAL) "not_required" else "pending"
                    )
                }
                val created = DirectorPlanSnapshot(
                    taskId = "task_test_${++idSeq}",
                    intent = intent,
                    summary = summary,
                    phase = "awaiting_approval",
                    revisionCount = 0,
                    cycle = 1,
                    steps = createdSteps,
                    executionLog = listOf("Created test plan: $summary")
                )
                activePlan = created
                return created
            }

            override fun revisePlan(reason: String, newSummary: String?, actions: List<PlanRevisionAction>): DirectorPlanSnapshot? {
                val cur = activePlan ?: return null
                val working = cur.steps.toMutableList()
                actions.forEachIndexed { idx, act ->
                    when (act.action) {
                        "add" -> {
                            val cid = act.capabilityId ?: "workspace.context"
                            val authCat = com.example.domain.AuthorizationPolicyEvaluator.classifyCapability(cid)
                            working += PlanStepSnapshot(
                                id = act.stepId ?: "rev_step_$idx",
                                capabilityId = cid,
                                title = act.title ?: "Added $cid",
                                detail = act.detail ?: reason,
                                riskLevel = if (authCat == com.example.domain.AuthorizationCategory.SAFE_LOCAL) "Safe Local" else "Needs Permission",
                                selected = act.selected ?: true,
                                status = "pending",
                                args = act.args,
                                authCategory = authCat.wire,
                                authStatus = if (authCat == com.example.domain.AuthorizationCategory.SAFE_LOCAL) "not_required" else "pending"
                            )
                        }
                        "remove" -> working.removeAll { it.id == act.stepId }
                        "toggle" -> {
                            val pos = working.indexOfFirst { it.id == act.stepId }
                            if (pos >= 0) working[pos] = working[pos].copy(selected = act.selected ?: !working[pos].selected)
                        }
                        "retry_failed" -> {
                            working.forEachIndexed { i, step ->
                                if (step.status == "failed") working[i] = step.copy(status = "pending", lastError = null)
                            }
                        }
                    }
                }
                activePlan = cur.copy(
                    summary = newSummary ?: cur.summary,
                    revisionCount = cur.revisionCount + 1,
                    cycle = cur.cycle + 1,
                    steps = working,
                    executionLog = cur.executionLog + "Revised: $reason"
                )
                return activePlan
            }

            override suspend fun setWorkspaceSetting(setting: String, enabled: Boolean?): String {
                if (setting == "dark_theme") darkTheme = enabled ?: !darkTheme
                return "$setting=${if (setting == "dark_theme") darkTheme else true}"
            }

            override suspend fun navigateSpace(spaceKey: String): Boolean {
                currentSpace = LumenSpace.entries.first { it.key == spaceKey }
                return true
            }

            override suspend fun openNode(node: LumenNode) {}

            private var testAutoPhase = "idle"
            private var testAutoGoal = ""
            private var testAutoPolicy = "bounded_workspace"
            private var testWatchers = setOf<String>()

            override fun autonomousStatus(): Map<String, Any?> = mapOf(
                "phase" to testAutoPhase,
                "goal" to testAutoGoal,
                "policy" to testAutoPolicy,
                "current_round" to if (testAutoPhase == "idle") 0 else 1,
                "operations_executed" to if (testAutoPhase == "idle") 0 else 2,
                "enabled_watchers" to testWatchers.sorted(),
                "mission_log" to listOf("phase=$testAutoPhase")
            )

            override suspend fun startAutonomousMission(
                goal: String,
                policyWire: String,
                maxRounds: Int,
                maxOperations: Int
            ): Map<String, Any?> {
                testAutoGoal = goal
                testAutoPolicy = policyWire
                testAutoPhase = "running"
                return autonomousStatus() + mapOf("mission_id" to "auto_test_1")
            }

            override suspend fun controlAutonomousMission(
                action: String,
                watcherId: String?,
                reason: String?
            ): Map<String, Any?> {
                when (action) {
                    "pause" -> testAutoPhase = "paused_by_user"
                    "resume" -> testAutoPhase = "running"
                    "stop", "emergency_kill" -> testAutoPhase = "stopped"
                    "toggle_watcher" -> {
                        val wid = watcherId ?: "snapshot_guard"
                        testWatchers = if (wid in testWatchers) testWatchers - wid else testWatchers + wid
                    }
                }
                return autonomousStatus()
            }
        }
    }

    private fun withHarness(block: suspend (FakeRuntimeHarness) -> Unit) = runBlocking {
        val harness = FakeRuntimeHarness()
        try {
            block(harness)
        } finally {
            harness.cleanup()
        }
    }

    @Test
    fun registryIsSingleSourceOfTruthAcrossHarnessCliAndMcp() = withHarness { h ->
        val expectedIds = setOf(
            "fs.read_tree",
            "fs.read_file",
            "fs.write_file",
            "fs.delete_file",
            "proc.spawn",
            "proc.status",
            "proc.cancel",
            "proc.list",
            "workspace.snapshot_create",
            "workspace.snapshot_list",
            "workspace.snapshot_diff",
            "workspace.snapshot_restore",
            "plan.create",
            "plan.inspect",
            "plan.revise",
            "autonomous.start",
            "autonomous.status",
            "autonomous.control"
        )

        assertTrue(CapabilityRegistry.ids().containsAll(expectedIds))
        CapabilityRegistry.all().forEach { def ->
            assertTrue("Missing description on ${def.id}", def.description.isNotBlank())
            assertTrue("Missing return fields on ${def.id}", def.returns.fields.isNotEmpty())
        }

        // 1) CLI --list --json
        val cliOut = CapabilityCliAdapter.executeCli(listOf("cap", "--list", "--json"), h.bridge)
        assertEquals(0, cliOut.exitCode)
        val cliJson = JSONObject(cliOut.stdout.joinToString("\n"))
        val cliIds = (0 until cliJson.getJSONArray("capabilities").length()).map {
            cliJson.getJSONArray("capabilities").getJSONObject(it).getString("id")
        }

        // 2) MCP tools/list
        val mcpStr = McpCapabilityServer.handleJsonRpc("""{"jsonrpc":"2.0","id":7,"method":"tools/list"}""", h.bridge)
        val mcpJson = JSONObject(mcpStr).getJSONObject("result")
        val toolsArr = mcpJson.getJSONArray("tools")
        val mcpIds = (0 until toolsArr.length()).map { toolsArr.getJSONObject(it).getString("name") }

        assertEquals(CapabilityRegistry.ids(), cliIds)
        assertEquals(CapabilityRegistry.ids(), mcpIds)

        // Verify annotations and inputSchema/outputSchema/x-preconditions present in MCP
        val fsReadTreeTool = (0 until toolsArr.length())
            .map { toolsArr.getJSONObject(it) }
            .first { it.getString("name") == "fs.read_tree" }
        assertTrue(fsReadTreeTool.getJSONObject("annotations").getBoolean("readOnlyHint"))
        assertTrue(fsReadTreeTool.getJSONObject("inputSchema").getJSONObject("properties").has("max_depth"))
        assertTrue(fsReadTreeTool.getJSONObject("outputSchema").getJSONObject("properties").has("entries"))
        assertTrue(fsReadTreeTool.getJSONArray("x-preconditions").length() >= 2)
    }

    @Test
    fun terminalCliExecutesFsReadTreeWriteFileAndRealProcSpawnWithJson() = withHarness { h ->
        var term = TerminalSessionState()

        term = WorkspaceTerminalEngine.execute(
            rawInput = "app cap fs.read_tree --json",
            state = term,
            snapshot = h.snapshot(),
            actions = h.terminalActions,
            capabilityBridge = h.bridge
        )
        val readTreeJsonText = term.lines.dropWhile { !it.text.startsWith("{") }.joinToString("\n") { it.text }
        val readTreeJson = JSONObject(readTreeJsonText)
        assertTrue(readTreeJson.getBoolean("ok"))
        assertEquals("fs.read_tree", readTreeJson.getString("capability"))
        assertTrue(readTreeJson.getJSONObject("data").getInt("total_nodes") >= 3)

        // Write a file via CLI
        val writeCli = CapabilityCliAdapter.executeCli(
            listOf("cap", "fs.write_file", "--path=src/utils.js", "--content=export const v = 2;", "--json"),
            h.bridge
        )
        assertEquals(0, writeCli.exitCode)
        val writeJson = JSONObject(writeCli.stdout.joinToString("\n"))
        assertTrue(writeJson.getBoolean("ok"))
        assertTrue(writeJson.getBoolean("mutated"))
        assertEquals("src/utils.js", writeJson.getJSONObject("data").getString("path"))
        assertNotNull(h.bridge.resolveNode("src/utils.js"))

        // Spawn a real OS sandboxed process via CLI over the materialized workspace snapshot
        val procCli = CapabilityCliAdapter.executeCli(
            listOf("cap", "proc.spawn", "--command=ls -l src", "--json"),
            h.bridge
        )
        assertEquals(0, procCli.exitCode)
        val procJson = JSONObject(procCli.stdout.joinToString("\n"))
        assertTrue(procJson.getBoolean("ok"))
        val procData = procJson.getJSONObject("data")
        assertEquals(0, procData.getInt("exit_code"))
        assertEquals("exited", procData.getString("status"))
        assertTrue(procData.optString("snapshot_id").startsWith("snap_"))
        assertTrue(procData.getJSONArray("stdout").toString().contains("utils.js"))
        assertTrue(h.bridge.listProcesses().isNotEmpty())
    }

    @Test
    fun controlledRuntimeRejectsShellAccessNetworkAndPathEscapeAcrossChannels() = withHarness { h ->
        val blockedCommands = listOf(
            "sh -c \"id\"",
            "bash -c whoami",
            "curl https://example.com",
            "cat ../../etc/passwd",
            "ls; rm -rf /",
            "echo hi > out.txt"
        )
        for (cmd in blockedCommands) {
            val harnessRes = CapabilityRegistry.invoke(
                "proc.spawn",
                mapOf("command" to cmd),
                CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, h.bridge)
            )
            assertFalse("Harness should block '$cmd'", harnessRes.ok)
            assertEquals("controlled_runtime_policy", harnessRes.failedPrecondition)

            val cliRes = CapabilityCliAdapter.executeCli(
                listOf("cap", "proc.spawn", "--command=$cmd", "--json"),
                h.bridge
            )
            assertEquals("CLI should fail for '$cmd'", 1, cliRes.exitCode)
            val cliJson = JSONObject(cliRes.stdout.joinToString("\n"))
            assertEquals("controlled_runtime_policy", cliJson.getJSONObject("error").getString("precondition"))
        }

        val mcpReject = JSONObject(
            McpCapabilityServer.handleJsonRpc(
                """{"jsonrpc":"2.0","id":19,"method":"tools/call","params":{"name":"proc.spawn","arguments":{"command":"sh -c ls"}}}""",
                h.bridge
            )
        ).getJSONObject("result")
        assertTrue(mcpReject.getBoolean("isError"))
        assertEquals(
            "controlled_runtime_policy",
            mcpReject.getJSONObject("structuredContent").getJSONObject("error").getString("precondition")
        )
    }

    @Test
    fun realExecutionCapturesStdoutStderrNonZeroExitAndScrubbedEnv() = withHarness { h ->
        // Pipeline executed via OS processes (no /bin/sh)
        val pipeRes = CapabilityRegistry.invoke(
            "proc.spawn",
            mapOf("command" to "cat README.doc | wc -l"),
            CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, h.bridge)
        )
        assertTrue(pipeRes.ok)
        assertEquals("exited", pipeRes.data["status"])
        assertEquals(0, pipeRes.data["exit_code"])
        @Suppress("UNCHECKED_CAST")
        val pipeOut = pipeRes.data["stdout"] as List<String>
        assertEquals("2", pipeOut.joinToString("").trim())

        // Standard error + non-zero exit code -> failed status
        val errRes = CapabilityRegistry.invoke(
            "proc.spawn",
            mapOf("command" to "cat does_not_exist.txt"),
            CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, h.bridge)
        )
        assertTrue(errRes.ok)
        assertEquals("failed", errRes.data["status"])
        assertTrue((errRes.data["exit_code"] as Int) != 0)
        @Suppress("UNCHECKED_CAST")
        val errLines = errRes.data["stderr"] as List<String>
        assertTrue("Expected stderr diagnostics from cat", errLines.isNotEmpty())

        // Scrubbed environment only exposes explicit sandbox vars
        val envRes = CapabilityRegistry.invoke(
            "proc.spawn",
            mapOf("command" to "env"),
            CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, h.bridge)
        )
        assertTrue(envRes.ok)
        @Suppress("UNCHECKED_CAST")
        val envLines = envRes.data["stdout"] as List<String>
        assertTrue(envLines.any { it == "LUNA_SANDBOX=1" })
        assertTrue(envLines.any { it.startsWith("LUNA_SNAPSHOT_ID=snap_") })
    }

    @Test
    fun timeoutCancellationAndResourceLimitsAreEnforcedInRealOsProcesses() = withHarness { h ->
        // 1) Hard timeout watchdog
        val timedOut = CapabilityRegistry.invoke(
            "proc.spawn",
            mapOf("command" to "sleep 3", "timeout_ms" to 200),
            CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, h.bridge)
        )
        assertTrue(timedOut.ok)
        assertEquals("timed_out", timedOut.data["status"])
        assertEquals(124, timedOut.data["exit_code"])

        // 2) Live background process identification, status polling, and cancellation
        val bg = CapabilityRegistry.invoke(
            "proc.spawn",
            mapOf("command" to "sleep 5", "background" to true),
            CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, h.bridge)
        )
        assertTrue(bg.ok)
        val pid = bg.data["pid"] as Int
        val osPid = bg.data["os_pid"] as? Long
        assertNotNull("Expected real OS PID", osPid)
        assertTrue((osPid ?: 0L) > 0L)
        assertEquals("running", bg.data["status"])

        val status = CapabilityRegistry.invoke(
            "proc.status",
            mapOf("pid" to pid),
            CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, h.bridge)
        )
        assertTrue(status.ok)
        assertEquals("running", status.data["status"])

        val cancelled = CapabilityRegistry.invoke(
            "proc.cancel",
            mapOf("pid" to pid, "force" to true, "reason" to "User abort"),
            CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, h.bridge)
        )
        assertTrue(cancelled.ok)
        assertEquals("cancelled", cancelled.data["status"])
        assertTrue((cancelled.data["exit_code"] as Int) in listOf(130, 137))

        // 3) Output byte/line resource limits
        val flood = CapabilityRegistry.invoke(
            "proc.spawn",
            mapOf("command" to "seq 1 50000", "max_stdout_bytes" to 512, "max_output_lines" to 2000),
            CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, h.bridge)
        )
        assertTrue(flood.ok)
        assertEquals("limit_exceeded", flood.data["status"])
        assertEquals(true, flood.data["truncated_output"])
        assertTrue((flood.data["stdout_bytes"] as Int) <= 512)
    }

    @Test
    fun workspaceSnapshotsProvideConsistentDiffRestoreAndTerminalCommands() = withHarness { h ->
        val snapCreate = CapabilityRegistry.invoke(
            "workspace.snapshot_create",
            mapOf("label" to "baseline"),
            CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, h.bridge)
        )
        assertTrue(snapCreate.ok)
        val snapId = snapCreate.data["snapshot_id"] as String
        val baseHash = snapCreate.data["root_hash"] as String

        // Mutate workspace consistently
        h.bridge.writeFile("src/main.js", "console.log('mutated');", createIfMissing = true, overwrite = true, append = false)
        h.bridge.writeFile("extra.txt", "temporary", createIfMissing = true, overwrite = true, append = false)

        val diffRes = CapabilityRegistry.invoke(
            "workspace.snapshot_diff",
            mapOf("from_snapshot_id" to snapId),
            CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, h.bridge)
        )
        assertTrue(diffRes.ok)
        @Suppress("UNCHECKED_CAST")
        val added = diffRes.data["added"] as List<String>
        @Suppress("UNCHECKED_CAST")
        val modified = diffRes.data["modified"] as List<String>
        assertTrue(added.contains("extra.txt"))
        assertTrue(modified.contains("src/main.js"))

        // Confirm guard blocks restore without confirm=true
        val blockedRestore = CapabilityRegistry.invoke(
            "workspace.snapshot_restore",
            mapOf("snapshot_id" to snapId, "confirm" to false),
            CapabilityInvocationContext(CapabilityChannel.CLI, h.bridge)
        )
        assertFalse(blockedRestore.ok)
        assertEquals("confirm_snapshot_restore", blockedRestore.failedPrecondition)

        // Confirmed restore brings workspace back to exact baseline
        val okRestore = CapabilityRegistry.invoke(
            "workspace.snapshot_restore",
            mapOf("snapshot_id" to snapId, "confirm" to true),
            CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, h.bridge)
        )
        assertTrue(okRestore.ok)
        assertTrue(okRestore.mutated)
        assertEquals("console.log('luna');", h.bridge.readNodePlainText(h.bridge.resolveNode("src/main.js")!!))
        assertNull(h.bridge.resolveNode("extra.txt"))

        val postVerify = h.snapshotStore.capture(h.bridge, label = "verify")
        assertEquals(baseHash, postVerify.rootHash)

        // Terminal commands: sandbox, ps, snapshot list
        var term = TerminalSessionState()
        term = WorkspaceTerminalEngine.execute("sandbox echo hello-luna", term, h.snapshot(), h.terminalActions, h.bridge)
        assertTrue(term.lines.any { it.text.contains("hello-luna") })

        term = WorkspaceTerminalEngine.execute("ps", term, h.snapshot(), h.terminalActions, h.bridge)
        assertTrue(term.lines.any { it.text.contains("PID") && it.text.contains("OS_PID") })

        term = WorkspaceTerminalEngine.execute("snapshot list", term, h.snapshot(), h.terminalActions, h.bridge)
        assertTrue(term.lines.any { it.text.contains(snapId) })
    }

    @Test
    fun preconditionsEnforcedIdenticallyAcrossHarnessCliAndMcp() = withHarness { h ->
        // Destructive capability without confirm=true fails precondition on all 3 channels
        val harnessStep = DirectorCapabilityHarness.buildCapabilityStep(
            id = "s_del",
            capabilityId = "fs.delete_file",
            args = mapOf("path" to "README.doc", "confirm" to false),
            bridge = h.bridge
        )
        assertEquals(CoreRiskLevel.PERMISSION_REQUIRED, harnessStep.riskLevel)
        assertTrue(harnessStep.preconditionIssues.any { it.contains("confirm_destructive_action") })

        val cliFail = CapabilityCliAdapter.executeCli(
            listOf("cap", "fs.delete_file", "path=README.doc", "confirm=false", "--json"),
            h.bridge
        )
        assertEquals(1, cliFail.exitCode)
        val cliFailJson = JSONObject(cliFail.stdout.joinToString("\n"))
        assertFalse(cliFailJson.getBoolean("ok"))
        assertEquals("confirm_destructive_action", cliFailJson.getJSONObject("error").getString("precondition"))

        val mcpFailRaw = McpCapabilityServer.handleJsonRpc(
            """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"fs.delete_file","arguments":{"path":"README.doc","confirm":false}}}""",
            h.bridge
        )
        val mcpFailResult = JSONObject(mcpFailRaw).getJSONObject("result")
        assertTrue(mcpFailResult.getBoolean("isError"))
        assertEquals(
            "confirm_destructive_action",
            mcpFailResult.getJSONObject("structuredContent").getJSONObject("error").getString("precondition")
        )
    }

    @Test
    fun directorLoopClassificationAndPlanReviseWorkEndToEnd() = withHarness { h ->
        val agentPlan = AiAgentPlan(
            summary = "Inspect tree and write patch",
            reply = "Ready to inspect and write",
            operations = listOf(
                AiScreenOperation.CapabilityCall("fs.read_tree", mapOf("path" to "/")),
                AiScreenOperation.CapabilityCall("fs.write_file", mapOf("path" to "patch.kt", "content" to "fun ok() = true"))
            )
        )
        val classified = CoreRiskClassifier.buildPlanSteps(
            plan = agentPlan,
            activeSpace = LumenSpace.CODE,
            activeNodeName = "main.js",
            contacts = emptyList(),
            bridge = h.bridge
        )
        assertEquals("fs.read_tree", classified[0].capabilityId)
        assertEquals(CoreRiskLevel.SAFE_LOCAL, classified[0].riskLevel)
        assertTrue(classified[0].readOnlyHint)
        assertEquals("fs.write_file", classified[1].capabilityId)
        assertEquals(CoreRiskLevel.PERMISSION_REQUIRED, classified[1].riskLevel)

        val reviseRes = CapabilityRegistry.invoke(
            "plan.revise",
            mapOf(
                "reason" to "Add verification proc.spawn step",
                "summary" to "Revised 2-step audit & verify",
                "actions" to listOf(
                    mapOf(
                        "action" to "add",
                        "step_id" to "step_verify",
                        "capability" to "proc.spawn",
                        "title" to "Run workspace checks",
                        "args" to mapOf("command" to "ls -l")
                    )
                )
            ),
            CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, h.bridge)
        )
        assertTrue(reviseRes.ok)
        assertTrue(reviseRes.mutated)
        assertEquals(1, reviseRes.data["revision_count"])
        assertEquals(2, reviseRes.data["step_count"])
        assertEquals("Revised 2-step audit & verify", h.activePlan?.summary)
        assertEquals("proc.spawn", h.activePlan?.steps?.last()?.capabilityId)
    }

    @Test
    fun directorPlanCreateInspectAndReviseShareSingleSchemaAcrossChannels() = withHarness { h ->
        // Create plan via MCP
        val mcpCreateRaw = McpCapabilityServer.handleJsonRpc(
            """
            {
              "jsonrpc": "2.0",
              "id": 42,
              "method": "tools/call",
              "params": {
                "name": "plan.create",
                "arguments": {
                  "intent": "Snapshot, clean up temp file, and verify",
                  "summary": "Safe snapshot + destructive cleanup",
                  "steps": [
                    { "step_id": "s1", "capability": "workspace.snapshot_create", "title": "Take safety snapshot", "args": { "label": "pre_clean" } },
                    { "step_id": "s2", "capability": "fs.delete_file", "title": "Delete README", "args": { "path": "README.doc", "confirm": true } }
                  ]
                }
              }
            }
            """.trimIndent(),
            h.bridge
        )
        val mcpCreateRes = JSONObject(mcpCreateRaw).getJSONObject("result")
        assertFalse(mcpCreateRes.getBoolean("isError"))
        val createdSteps = mcpCreateRes.getJSONObject("structuredContent").getJSONObject("data").getJSONArray("steps")
        assertEquals(2, createdSteps.length())
        assertEquals("safe_local", createdSteps.getJSONObject(0).getString("auth_category"))
        assertEquals("destructive", createdSteps.getJSONObject(1).getString("auth_category"))

        // Inspect via CLI
        val cliInspect = CapabilityCliAdapter.executeCli(
            listOf("cap", "plan.inspect", "--json"),
            h.bridge
        )
        assertEquals(0, cliInspect.exitCode)
        val inspectJson = JSONObject(cliInspect.stdout.joinToString("\n")).getJSONObject("data")
        assertTrue(inspectJson.getBoolean("has_active_plan"))
        assertEquals("awaiting_approval", inspectJson.getString("phase"))
        assertEquals(2, inspectJson.getInt("step_count"))

        // Unregistered capability in plan.create rejected identically across Harness/CLI
        val badCreate = CapabilityRegistry.invoke(
            "plan.create",
            mapOf(
                "intent" to "Bad plan",
                "steps" to listOf(mapOf("capability" to "does.not.exist"))
            ),
            CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, h.bridge)
        )
        assertFalse(badCreate.ok)
        assertEquals("steps_valid", badCreate.failedPrecondition)
    }

    @Test
    fun autonomousCapabilitiesShareSingleSchemaAcrossHarnessCliAndMcp() = withHarness { h ->
        // 1) Start via Internal Harness
        val startRes = CapabilityRegistry.invoke(
            "autonomous.start",
            mapOf("goal" to "Audit workspace and write auto_report.md", "policy" to "bounded_workspace", "max_rounds" to 3),
            CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, h.bridge)
        )
        assertTrue(startRes.ok)
        assertEquals("running", startRes.data["phase"])

        // 2) Inspect status via CLI
        val cliStatus = CapabilityCliAdapter.executeCli(
            listOf("cap", "autonomous.status", "--json"),
            h.bridge
        )
        assertEquals(0, cliStatus.exitCode)
        val statusJson = JSONObject(cliStatus.stdout.joinToString("\n")).getJSONObject("data")
        assertEquals("running", statusJson.getString("phase"))

        // 3) Toggle watcher & emergency stop via MCP
        val mcpWatcherRaw = McpCapabilityServer.handleJsonRpc(
            """{"jsonrpc":"2.0","id":91,"method":"tools/call","params":{"name":"autonomous.control","arguments":{"action":"toggle_watcher","watcher_id":"snapshot_guard"}}}""",
            h.bridge
        )
        val mcpWatcherRes = JSONObject(mcpWatcherRaw).getJSONObject("result")
        assertFalse(mcpWatcherRes.getBoolean("isError"))
        val armed = mcpWatcherRes.getJSONObject("structuredContent").getJSONObject("data").getJSONArray("enabled_watchers")
        assertEquals("snapshot_guard", armed.getString(0))
    }
}
