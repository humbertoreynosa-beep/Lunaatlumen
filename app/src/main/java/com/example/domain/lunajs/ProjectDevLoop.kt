package com.example.domain.lunajs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// ---------------------------------------------------------------- data model

data class FileEdit(val path: String, val action: String, val content: String? = null, val find: String? = null, val replace: String? = null)

data class DevPlan(val thought: String, val edits: List<FileEdit>, val done: Boolean, val parseError: String? = null)

data class DevAttempt(
    val iteration: Int, val thought: String, val editedPaths: List<String>, val summary: String,
    val accepted: Boolean, val note: String?
)

data class DevRequest(
    val goal: String,
    val files: Map<String, String>,
    val report: ProjectReport?,
    val iteration: Int,
    val maxIterations: Int,
    val history: List<DevAttempt>,
    val problems: List<String>
)

interface DevPlanner { suspend fun plan(request: DevRequest): DevPlan }

interface ProjectWorkspace {
    suspend fun readAll(): Map<String, String>
    suspend fun write(path: String, content: String)
    suspend fun delete(path: String)
}

class InMemoryWorkspace(initial: Map<String, String> = emptyMap()) : ProjectWorkspace {
    val files = LinkedHashMap(initial)
    override suspend fun readAll(): Map<String, String> = LinkedHashMap(files)
    override suspend fun write(path: String, content: String) { files[path] = content }
    override suspend fun delete(path: String) { files.remove(path) }
}

data class DevRunResult(
    val success: Boolean,
    val stopReason: String,
    val attempts: List<DevAttempt>,
    val finalReport: ProjectReport?,
    val files: Map<String, String>,
    val changedPaths: List<String>,
    val deletedPaths: List<String>
) {
    fun summary(): String = (if (success) "SUCCESS" else "NOT COMPLETE ($stopReason)") + " after ${attempts.size} iteration(s). " +
        (finalReport?.summary() ?: "No test run.") + " Changed ${changedPaths.size} file(s)" + (if (deletedPaths.isNotEmpty()) ", deleted ${deletedPaths.size}" else "") + "."
}

class DevConfig(
    val maxIterations: Int = 8,
    val maxFiles: Int = 60,
    val maxFileBytes: Int = 64 * 1024,
    val maxProjectBytes: Int = 400 * 1024,
    val allowedExtensions: Set<String> = setOf("js", "mjs", "cjs", "json", "md", "txt"),
    val maxStalls: Int = 3
)

// ---------------------------------------------------------------- the loop

/**
 * Plan -> edit -> run tests -> repair, until the project's own tests pass.
 *
 * Safeguards: edits are validated and applied atomically per step; a step that reduces the number of tests or
 * assertions is rejected (so a failing test can't be "fixed" by deleting it); a stalled loop stops; the best-scoring
 * state is restored if the run does not end green; the workspace is updated after every accepted step.
 */
class ProjectDevLoop(
    private val planner: DevPlanner,
    private val workspace: ProjectWorkspace,
    private val config: DevConfig = DevConfig(),
    private val runnerFactory: (Map<String, String>) -> ProjectRunner = { ProjectRunner(it) }
) {
    private suspend fun runTests(files: Map<String, String>): ProjectReport = withContext(Dispatchers.Default) { runnerFactory(files).runTests() }

    private fun score(r: ProjectReport): Int = r.passed * 3 - r.failed * 2 - r.loadErrors * 5 + (if (r.ok) 100 else 0)

    suspend fun run(goal: String, onEvent: (String) -> Unit = {}): DevRunResult {
        val original = workspace.readAll().filterKeys { isProjectPath(it) }
        var files: Map<String, String> = original
        var written: Map<String, String> = original
        var report: ProjectReport? = if (files.isNotEmpty()) runTests(files) else null
        var best = files; var bestReport = report; var bestScore = report?.let { score(it) } ?: Int.MIN_VALUE
        var testsHigh = report?.total ?: 0
        var assertsHigh = report?.assertions ?: 0
        val attempts = ArrayList<DevAttempt>()
        var problems: List<String> = emptyList()
        var stalls = 0
        var lastSignature: String? = null
        var stop = "max_iterations"

        suspend fun sync(target: Map<String, String>) {
            for ((p, c) in target) if (written[p] != c) workspace.write(p, c)
            for (p in written.keys) if (p !in target) workspace.delete(p)
            written = target
        }

        iterations@ for (iter in 1..config.maxIterations) {
            onEvent("Iteration $iter/${config.maxIterations}: " + (report?.summary() ?: "empty project"))
            val plan = try {
                planner.plan(DevRequest(goal, files, report, iter, config.maxIterations, attempts.takeLast(4), problems))
            } catch (e: Exception) {
                stop = "planner_error: ${e.message ?: e.javaClass.simpleName}"
                attempts += DevAttempt(iter, "", emptyList(), "planner failed", false, stop)
                break@iterations
            }
            if (plan.parseError != null) {
                problems = listOf("Your last reply could not be used: ${plan.parseError}. Reply with ONE JSON object exactly in the requested format.")
                attempts += DevAttempt(iter, plan.thought, emptyList(), "unusable reply", false, plan.parseError)
                if (++stalls >= config.maxStalls) { stop = "stalled"; break@iterations }
                continue
            }
            val applied = applyEdits(files, plan.edits)
            problems = applied.problems
            if (applied.changed.isEmpty()) {
                if (plan.done && report?.ok == true) { stop = "done"; attempts += DevAttempt(iter, plan.thought, emptyList(), "no changes needed", true, null); break@iterations }
                attempts += DevAttempt(iter, plan.thought, emptyList(), "no valid edits", false, applied.problems.firstOrNull() ?: "planner proposed no changes")
                if (problems.isEmpty()) problems = listOf("You proposed no edits but the project is not passing. Make concrete edits.")
                if (++stalls >= config.maxStalls) { stop = "stalled"; break@iterations }
                continue
            }
            val candidate = runTests(applied.files)
            val lostTests = candidate.total < testsHigh
            val lostAsserts = assertsHigh >= 4 && candidate.assertions * 10 < assertsHigh * 6
            if (lostTests || lostAsserts) {
                val why = if (lostTests) "tests dropped from $testsHigh to ${candidate.total}" else "assertions dropped from $assertsHigh to ${candidate.assertions}"
                problems = problems + "REJECTED: your edits reduced test coverage ($why). Do not delete, skip or weaken tests; fix the source code so the existing tests pass."
                attempts += DevAttempt(iter, plan.thought, applied.changed, "rejected: $why", false, why)
                onEvent("  rejected edits ($why)")
                if (++stalls >= config.maxStalls) { stop = "stalled"; break@iterations }
                continue
            }
            files = applied.files; report = candidate
            testsHigh = maxOf(testsHigh, candidate.total); assertsHigh = maxOf(assertsHigh, candidate.assertions)
            sync(files)
            val sc = score(candidate)
            if (sc >= bestScore) { best = files; bestReport = candidate; bestScore = sc }
            attempts += DevAttempt(iter, plan.thought, applied.changed, candidate.summary(), true, applied.problems.firstOrNull())
            onEvent("  edited ${applied.changed.joinToString(", ")} -> ${candidate.summary()}")
            if (candidate.ok) { stop = "tests_pass"; break@iterations }
            val sig = candidate.signature()
            if (sig == lastSignature) { if (++stalls >= config.maxStalls) { stop = "stalled"; break@iterations } } else stalls = 0
            lastSignature = sig
        }

        val success = report?.ok == true
        if (!success && best !== files && best != files) {
            sync(best); files = best; report = bestReport
            onEvent("Restored the best state seen (${bestReport?.summary()}).")
        }
        val changed = files.filter { (p, c) -> original[p] != c }.keys.sorted()
        val deleted = original.keys.filter { it !in files }.sorted()
        return DevRunResult(success, if (success) stop.takeIf { it == "tests_pass" || it == "done" } ?: "tests_pass" else stop, attempts, report, files, changed, deleted)
    }

    // ------------------------------------------------------------ edit application

    private class Applied(val files: Map<String, String>, val changed: List<String>, val problems: List<String>)

    fun isProjectPath(p: String): Boolean {
        if (p.isEmpty() || p.startsWith("/") || p.contains("..") || p.contains("\\") || p.contains("node_modules/")) return false
        if (!Regex("^[A-Za-z0-9._\\-/]+$").matches(p)) return false
        if (p.count { it == '/' } > 6) return false
        return p.substringAfterLast('.', "").lowercase() in config.allowedExtensions
    }

    private fun normPath(p: String): String = p.trim().removePrefix("./").trimStart('/')

    private fun applyEdits(base: Map<String, String>, edits: List<FileEdit>): Applied {
        val out = LinkedHashMap(base)
        val problems = ArrayList<String>()
        val changed = LinkedHashSet<String>()
        for (e in edits) {
            val path = normPath(e.path)
            if (!isProjectPath(path)) { problems += "Invalid path '${e.path}' (use relative paths like src/app.js; allowed extensions: ${config.allowedExtensions.joinToString(", ")})."; continue }
            when (e.action) {
                "write" -> {
                    val c = e.content ?: run { problems += "write for '$path' has no content."; null } ?: continue
                    if (c.toByteArray().size > config.maxFileBytes) { problems += "'$path' is larger than ${config.maxFileBytes / 1024}KB; split it into smaller files."; continue }
                    if (path !in out && out.size >= config.maxFiles) { problems += "Too many files (max ${config.maxFiles})."; continue }
                    if (out[path] != c) { out[path] = c; changed += path }
                }
                "delete" -> { if (out.remove(path) != null) changed += path else problems += "Cannot delete '$path': it does not exist." }
                "patch" -> {
                    val cur = out[path]
                    if (cur == null) { problems += "Cannot patch '$path': file does not exist (use write to create it)."; continue }
                    val find = e.find
                    if (find.isNullOrEmpty()) { problems += "patch for '$path' has an empty 'find'."; continue }
                    val replace = e.replace ?: ""
                    var idx = cur.indexOf(find)
                    var needle = find
                    if (idx < 0) { // tolerate trailing-whitespace / CRLF differences
                        val norm = { s: String -> s.replace("\r\n", "\n").lines().joinToString("\n") { l -> l.trimEnd() }.trim('\n') }
                        val nCur = norm(cur); val nFind = norm(find)
                        if (nFind.isNotEmpty() && nCur.indexOf(nFind) >= 0 && nCur.indexOf(nFind) == nCur.lastIndexOf(nFind)) {
                            val updated = nCur.replace(nFind, replace.replace("\r\n", "\n"))
                            if (updated.toByteArray().size <= config.maxFileBytes) { out[path] = updated + (if (cur.endsWith("\n")) "\n" else ""); changed += path }
                            continue
                        }
                        problems += "patch for '$path': the 'find' text was not found. Copy it exactly from the current file, or use a full write."
                        continue
                    }
                    if (cur.indexOf(needle, idx + 1) >= 0) { problems += "patch for '$path': the 'find' text matches more than once. Include more surrounding lines to make it unique."; continue }
                    val updated = cur.substring(0, idx) + replace + cur.substring(idx + needle.length)
                    if (updated.toByteArray().size > config.maxFileBytes) { problems += "'$path' would exceed ${config.maxFileBytes / 1024}KB."; continue }
                    if (updated != cur) { out[path] = updated; changed += path }
                }
                else -> problems += "Unknown action '${e.action}' for '$path' (use write, patch or delete)."
            }
        }
        if (out.values.sumOf { it.length } > config.maxProjectBytes) return Applied(base, emptyList(), problems + "Project would exceed ${config.maxProjectBytes / 1024}KB; keep it smaller.")
        return Applied(out, changed.toList(), problems)
    }
}

// ---------------------------------------------------------------- prompts + model-backed planner

object DevPrompts {
    val SYSTEM = """
You are Luna's autonomous software engineer. You build and repair a small JavaScript project that runs inside Luna's own sandbox. You work in a loop: you receive the goal, the current files, and the latest test results; you reply with file edits; the system applies them, runs the tests, and shows you the outcome. Continue until all tests pass.

RUNTIME (LunaJs, not Node): modern JavaScript (ES2022): let/const, classes (private #fields, static, getters/setters), arrow functions, destructuring, spread, optional chaining, async/await, generators, Promises, Map/Set, regex, JSON, Math, Date (UTC only). Modules: either CommonJS (require/module.exports) or ES modules (import/export) - pick one style and use it consistently. Built-in modules: assert, events, path, util, fs (in-memory), timers/promises. NO npm packages, no network, no real disk, no process spawning. Timers run on a virtual clock (they finish instantly). Not supported: async generators / for-await, tagged templates, Proxy/Reflect, typed arrays, BigInt, Symbol as a distinct type.

TESTS: files named *.test.js using the Jest-style globals: describe, it/test, beforeEach/afterEach/beforeAll/afterAll, expect(...) with toBe, toEqual, toStrictEqual, toBeTruthy/Falsy, toBeNull/Undefined/Defined, toBeGreaterThan/LessThan(OrEqual), toBeCloseTo, toContain, toHaveLength, toMatch, toThrow, toHaveProperty, toMatchObject, toBeInstanceOf, .not, .resolves/.rejects, jest.fn()/jest.spyOn() with toHaveBeenCalled(With|Times). Every test must contain real assertions about behavior. Cover normal cases, edge cases and error cases.

RULES
1. Make the tests pass by fixing the real cause in the source. NEVER delete, skip, or weaken a test to make it pass; edits that reduce the number of tests or assertions are rejected.
2. If a test itself is wrong (contradicts the goal), fix that test but keep its intent and assertions.
3. Keep files small and focused (under ~200 lines). Put code in src/, tests next to it or in tests/.
4. Prefer "patch" edits for small changes (the find text must match the file EXACTLY and appear once). Use "write" to create a file or replace one entirely.
5. Read the failure output carefully: it includes error messages, stack frames (file:line) and the source around the failing line.
6. Set "done": true only when you believe the goal is fully met AND the latest results are green.

REPLY FORMAT: exactly one JSON object, no markdown fences, no commentary:
{"thought": "one or two sentences on what you are doing and why",
 "edits": [
   {"path": "src/stack.js", "action": "write", "content": "...entire file..."},
   {"path": "src/stack.js", "action": "patch", "find": "exact existing text", "replace": "new text"},
   {"path": "old.js", "action": "delete"}
 ],
 "done": false}
""".trim()

    private val FRAME_RE = Regex("at (.*?) \\((.+?):(\\d+)\\)")

    fun feedback(report: ProjectReport, files: Map<String, String>, maxChars: Int = 5500): String {
        val sb = StringBuilder()
        sb.append(report.summary()).append('\n')
        if (report.noTests) { sb.append("There are no tests yet. Write tests (*.test.js) for the goal.\n"); return sb.toString() }
        if (report.vacuous) sb.append("WARNING: tests passed but contain no assertions. Add real expect(...) assertions.\n")
        for (f in report.files.filter { it.loadError != null }.take(3)) {
            sb.append("\nLOAD ERROR in ${f.path}:\n").append(trimBlock(f.loadError!!, 900)).append('\n')
            sb.append(contextFor(f.loadError, files)).append('\n')
        }
        val failures = report.results.filter { it.status == "failed" }
        for (t in failures.take(6)) {
            sb.append("\nFAILED ${t.file} > ${t.name}\n").append(trimBlock(t.error ?: "(no message)", 900)).append('\n')
            sb.append(contextFor(t.error, files)).append('\n')
            if (sb.length > maxChars) break
        }
        if (failures.size > 6) sb.append("\n... and ${failures.size - 6} more failing test(s).\n")
        val noisy = report.files.filter { f -> f.output.isNotEmpty() && (f.loadError != null || f.tests.any { it.status == "failed" }) }
        for (f in noisy.take(2)) { sb.append("\nConsole output from ${f.path} (last lines):\n").append(f.output.takeLast(12).joinToString("\n") { "  $it".take(200) }).append('\n') }
        return if (sb.length > maxChars) sb.substring(0, maxChars) + "\n...[truncated]" else sb.toString()
    }

    private fun trimBlock(s: String, max: Int) = if (s.length > max) s.take(max) + "..." else s

    private fun contextFor(error: String?, files: Map<String, String>): String {
        if (error == null) return ""
        val frames = FRAME_RE.findAll(error).map { Triple(it.groupValues[1], it.groupValues[2], it.groupValues[3].toInt()) }.filter { it.second in files }.toList()
        val pick = frames.firstOrNull { !ProjectRunner.isTestFile(it.second) } ?: frames.firstOrNull() ?: return ""
        val snip = ProjectRunner.snippet(files, pick.second, pick.third) ?: return ""
        return "Source near ${pick.second}:${pick.third}:\n$snip"
    }

    fun user(req: DevRequest, budget: Int = 26_000): String {
        val sb = StringBuilder()
        sb.append("GOAL:\n${req.goal.trim()}\n\n")
        sb.append("ITERATION ${req.iteration} of ${req.maxIterations}.\n\n")
        sb.append("CURRENT FILES (${req.files.size}):\n")
        if (req.files.isEmpty()) sb.append("(empty project)\n")
        val failing = req.report?.let { r -> (r.results.filter { it.status == "failed" }.map { it.file } + r.files.filter { it.loadError != null }.map { it.path }).toSet() } ?: emptySet()
        val ordered = req.files.keys.sortedWith(compareBy({ if (it in failing) 0 else if (ProjectRunner.isTestFile(it)) 1 else 2 }, { it }))
        var used = 0
        for (p in ordered) {
            val c = req.files.getValue(p)
            val room = budget - used
            if (room < 400) { sb.append("--- $p (${c.length} chars, omitted for space)\n"); continue }
            val shown = if (c.length > minOf(room, 9000)) c.take(minOf(room, 9000)) + "\n...[truncated; ${c.length - minOf(room, 9000)} more chars - use a full write to change this file]" else c
            sb.append("--- $p\n").append(shown).append("\n")
            used += shown.length
        }
        sb.append("\nLATEST TEST RESULTS:\n")
        sb.append(req.report?.let { feedback(it, req.files) } ?: "No run yet. Create the project and its tests.\n")
        if (req.history.isNotEmpty()) {
            sb.append("\nYOUR PREVIOUS STEPS:\n")
            req.history.forEach { a -> sb.append("#${a.iteration} ${if (a.accepted) "" else "(not applied) "}${a.thought.take(160)} -> ${a.summary.take(160)}${a.note?.let { n -> " [$n]" } ?: ""}\n") }
            sb.append("Do not repeat an approach that did not change the result.\n")
        }
        if (req.problems.isNotEmpty()) sb.append("\nPROBLEMS WITH YOUR LAST REPLY:\n").append(req.problems.joinToString("\n") { "- $it" }).append('\n')
        sb.append("\nReply with the JSON object now.")
        return sb.toString()
    }

    fun parse(raw: String): DevPlan {
        val text = raw.trim()
        val json = extractObject(text) ?: return DevPlan("", emptyList(), false, "no JSON object found in the reply")
        val o = try { JSONObject(json) } catch (e: Exception) { return DevPlan("", emptyList(), false, "invalid JSON (${e.message?.take(80)})") }
        val edits = ArrayList<FileEdit>()
        val arr: JSONArray? = o.optJSONArray("edits")
        if (arr != null) for (k in 0 until arr.length()) {
            val e = arr.optJSONObject(k) ?: continue
            val action = when (e.optString("action", "write").lowercase()) {
                "write", "create", "update", "overwrite", "add" -> "write"
                "patch", "replace", "edit" -> "patch"
                "delete", "remove" -> "delete"
                else -> e.optString("action")
            }
            edits += FileEdit(e.optString("path"), action, if (e.has("content")) e.optString("content") else null, if (e.has("find")) e.optString("find") else null, if (e.has("replace")) e.optString("replace") else null)
        }
        val filesObj = o.optJSONObject("files")
        if (filesObj != null) for (key in filesObj.keys()) edits += FileEdit(key, "write", filesObj.optString(key))
        return DevPlan(o.optString("thought"), edits, o.optBoolean("done", false))
    }

    private fun extractObject(text: String): String? {
        val start = text.indexOf('{'); if (start < 0) return null
        var depth = 0; var inStr = false; var esc = false
        for (i in start until text.length) {
            val c = text[i]
            if (inStr) { if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false; continue }
            when (c) { '"' -> inStr = true; '{' -> depth++; '}' -> { depth--; if (depth == 0) return text.substring(start, i + 1) } }
        }
        return null
    }
}

/** Planner backed by any text-completion function (Luna's configured model: Gemini, your endpoint, or on-device). */
class LlmDevPlanner(private val complete: suspend (system: String, user: String) -> String?) : DevPlanner {
    override suspend fun plan(request: DevRequest): DevPlan {
        val raw = complete(DevPrompts.SYSTEM, DevPrompts.user(request)) ?: throw IllegalStateException("No AI model is available")
        return DevPrompts.parse(raw)
    }
}
