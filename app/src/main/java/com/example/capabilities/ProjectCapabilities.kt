package com.example.capabilities

import com.example.data.model.LumenSpace
import com.example.domain.lunajs.DevConfig
import com.example.domain.lunajs.DevPrompts
import com.example.domain.lunajs.LlmDevPlanner
import com.example.domain.lunajs.ProjectDevLoop
import com.example.domain.lunajs.ProjectRunner
import com.example.domain.lunajs.ProjectWorkspace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A project folder in Luna's workspace, seen as a path -> text map for the LunaJs runner and dev loop. */
internal class BridgeProjectWorkspace(private val bridge: CapabilityRuntimeBridge, root: String) : ProjectWorkspace {
    val root: String = root.trim().removePrefix("~/").trim('/').let { if (it == ".") "" else it }
    private val extensions = setOf("js", "mjs", "cjs", "json", "md", "txt")

    private fun clean(p: String) = p.trim().removePrefix("~/").trim('/')

    override suspend fun readAll(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val prefix = if (root.isEmpty()) "" else "$root/"
        for (n in bridge.listNodes()) {
            if (n.isFolder) continue
            val full = clean(bridge.nodePath(n))
            if (prefix.isNotEmpty() && !full.startsWith(prefix)) continue
            val rel = full.removePrefix(prefix)
            if (rel.isEmpty() || rel.substringAfterLast('.', "").lowercase() !in extensions) continue
            out[rel] = bridge.readNodePlainText(n)
        }
        return out
    }

    private fun full(path: String) = if (root.isEmpty()) path else "$root/$path"

    override suspend fun write(path: String, content: String) {
        bridge.writeFile(full(path), content, createIfMissing = true, overwrite = true, append = false)
    }

    override suspend fun delete(path: String) {
        val node = bridge.resolveNode(full(path)) ?: return
        bridge.trashNode(node)
    }
}

internal object ProjectCapabilities {
    fun createAll(): List<CapabilityDefinition> = listOf(projectTest(), projectRun(), projectDevelop())

    private val ROOT_PARAM = ParamSpec("root", ParamType.STRING, "Project folder in the workspace (default: whole workspace, e.g. 'project')", required = false, defaultValue = "")

    private fun projectTest(): CapabilityDefinition = CapabilityDefinition(
        id = "project.test",
        summary = "Run a project's *.test.js files in Luna's JavaScript engine and report failures with source context",
        description = "Loads every file under 'root' into the LunaJs engine (ES2022, CommonJS or ES modules, Jest-style describe/it/expect, assert), runs each test file in isolation, and returns per-test results, assertion counts, stack frames and the source near each failure.",
        category = "Coding",
        params = listOf(
            ROOT_PARAM,
            ParamSpec("only", ParamType.STRING, "Optional single test file (relative to root) to run", required = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Run Project Tests", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL, requiresApproval = false, spaceHint = LumenSpace.CODE, toolLabel = "Project Runner"
        ),
        returns = ReturnSchema(
            description = "Aggregated test report",
            fields = listOf(
                ReturnFieldSpec("ok", ParamType.BOOLEAN, "True when tests exist, all pass, and assertions ran"),
                ReturnFieldSpec("summary", ParamType.STRING, "One-line summary"),
                ReturnFieldSpec("feedback", ParamType.STRING, "Failure details with stack frames and source context"),
                ReturnFieldSpec("passed", ParamType.INTEGER, "Passed tests"),
                ReturnFieldSpec("failed", ParamType.INTEGER, "Failed tests")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val ws = BridgeProjectWorkspace(ctx.bridge, (args["root"] as? String).orEmpty())
            val files = ws.readAll()
            val only = (args["only"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val report = withContext(Dispatchers.Default) { ProjectRunner(files).runTests(only?.let { setOf(it) }) }
            CapabilityExecutionOutcome.Success(
                summary = report.summary(),
                data = report.toMap() + mapOf("feedback" to DevPrompts.feedback(report, files)),
                mutated = false,
                warnings = if (report.ok) emptyList() else listOf(report.summary())
            )
        }
    )

    private fun projectRun(): CapabilityDefinition = CapabilityDefinition(
        id = "project.run",
        summary = "Run a JavaScript entry file from the project in Luna's engine and capture its console output",
        description = "Executes 'entry' (and the modules it requires/imports from the project) in LunaJs with virtual timers, returning console output or the error with a stack trace.",
        category = "Coding",
        params = listOf(ROOT_PARAM, ParamSpec("entry", ParamType.STRING, "Entry file relative to root, e.g. src/main.js", required = true)),
        annotations = CapabilityAnnotations(
            title = "Run Project Script", readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL, requiresApproval = false, spaceHint = LumenSpace.CODE, toolLabel = "Project Runner"
        ),
        returns = ReturnSchema(
            description = "Script outcome",
            fields = listOf(
                ReturnFieldSpec("ok", ParamType.BOOLEAN, "True if the script finished without throwing"),
                ReturnFieldSpec("output", ParamType.ARRAY, "Console output lines", itemType = ParamType.STRING),
                ReturnFieldSpec("error", ParamType.STRING, "Error with stack trace if it failed", required = false)
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val ws = BridgeProjectWorkspace(ctx.bridge, (args["root"] as? String).orEmpty())
            val files = ws.readAll()
            val entry = (args["entry"] as String).trim().removePrefix("./")
            val r = withContext(Dispatchers.Default) { ProjectRunner(files).runScript(entry) }
            CapabilityExecutionOutcome.Success(
                summary = if (r.ok) "Ran $entry (${r.output.size} output lines)" else "Failed: ${r.error?.lineSequence()?.firstOrNull()}",
                data = mapOf("ok" to r.ok, "output" to r.output.take(200), "error" to r.error),
                warnings = if (r.ok) emptyList() else listOfNotNull(r.error)
            )
        }
    )

    private fun projectDevelop(): CapabilityDefinition = CapabilityDefinition(
        id = "project.develop",
        summary = "Autonomously build or repair a JavaScript project: write code and tests, run them, read failures, and fix until green",
        description = "Runs Luna's develop-test-repair loop with the configured AI model. Each iteration the model proposes file edits for the goal, the edits are applied to the project folder, the project's tests run in the LunaJs engine, and failures (with stack frames and source context) are fed back. Edits that delete or weaken tests are rejected. Stops when tests pass, progress stalls, or max_iterations is reached; the best state is kept.",
        category = "Coding",
        params = listOf(
            ParamSpec("goal", ParamType.STRING, "What to build or fix, in plain language (include behavior and edge cases)", required = true),
            ParamSpec("root", ParamType.STRING, "Project folder in the workspace (created if missing)", required = false, defaultValue = "project"),
            ParamSpec("max_iterations", ParamType.INTEGER, "Maximum develop/test/repair rounds (1..15)", required = false, defaultValue = 8)
        ),
        annotations = CapabilityAnnotations(
            title = "Develop, Test & Repair Project", readOnlyHint = false, destructiveHint = false, idempotentHint = false, openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED, requiresApproval = true,
            permissionReasonTemplate = "Luna will create, edit and delete files in project folder '{root}' and run its tests",
            spaceHint = LumenSpace.CODE, toolLabel = "Project Developer"
        ),
        returns = ReturnSchema(
            description = "Outcome of the autonomous run",
            fields = listOf(
                ReturnFieldSpec("success", ParamType.BOOLEAN, "True when all tests pass"),
                ReturnFieldSpec("stop_reason", ParamType.STRING, "tests_pass | done | max_iterations | stalled | planner_error"),
                ReturnFieldSpec("iterations", ParamType.INTEGER, "Rounds used"),
                ReturnFieldSpec("changed_files", ParamType.ARRAY, "Files created or modified", itemType = ParamType.STRING),
                ReturnFieldSpec("test_summary", ParamType.STRING, "Final test summary"),
                ReturnFieldSpec("remaining_failures", ParamType.STRING, "Failure details if not green", required = false)
            )
        ),
        preconditions = listOf(
            PreconditionRule("goal_present", "Provide a non-empty 'goal'.") { _, args -> if ((args["goal"] as? String).isNullOrBlank()) "goal must not be blank" else null },
            PreconditionRule("iterations_bounds", "max_iterations must be between 1 and 15.") { _, args ->
                val n = (args["max_iterations"] as? Number)?.toInt() ?: 8
                if (n !in 1..15) "max_iterations out of bounds (1..15): $n" else null
            }
        ),
        executor = { ctx, args ->
            val goal = (args["goal"] as String).trim()
            val root = (args["root"] as? String)?.takeIf { it.isNotBlank() } ?: "project"
            val maxIter = ((args["max_iterations"] as? Number)?.toInt() ?: 8).coerceIn(1, 15)
            val ws = BridgeProjectWorkspace(ctx.bridge, root)
            val planner = LlmDevPlanner { system, user -> ctx.bridge.modelComplete(system, user) }
            val events = ArrayList<String>()
            val result = ProjectDevLoop(planner, ws, DevConfig(maxIterations = maxIter)).run(goal) { events += it }
            if (result.attempts.isNotEmpty() && result.attempts.all { it.note?.startsWith("planner_error") == true } && result.changedPaths.isEmpty()) {
                return@CapabilityDefinition CapabilityExecutionOutcome.Failure("NO_MODEL", "The AI model could not be reached: ${result.stopReason.removePrefix("planner_error: ")}. Configure a model (palette: AI model) or go online.")
            }
            val rep = result.finalReport
            CapabilityExecutionOutcome.Success(
                summary = result.summary(),
                data = mapOf(
                    "success" to result.success, "stop_reason" to result.stopReason, "iterations" to result.attempts.size,
                    "changed_files" to result.changedPaths, "deleted_files" to result.deletedPaths,
                    "test_summary" to (rep?.summary() ?: "no tests"),
                    "remaining_failures" to if (!result.success && rep != null) DevPrompts.feedback(rep, result.files, 3000) else null,
                    "log" to events.takeLast(40),
                    "attempts" to result.attempts.map { a -> mapOf("iteration" to a.iteration, "thought" to a.thought.take(200), "files" to a.editedPaths, "result" to a.summary, "applied" to a.accepted) }
                ),
                mutated = result.changedPaths.isNotEmpty() || result.deletedPaths.isNotEmpty(),
                warnings = if (result.success) emptyList() else listOf("Project is not green: ${result.stopReason}")
            )
        }
    )
}
