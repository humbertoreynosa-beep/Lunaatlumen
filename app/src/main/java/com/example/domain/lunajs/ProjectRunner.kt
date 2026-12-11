package com.example.domain.lunajs

data class TestResult(
    val file: String, val name: String, val status: String, val error: String?, val line: Int?,
    val assertions: Int, val ms: Long
)

data class FileReport(
    val path: String, val tests: List<TestResult>, val loadError: String?,
    val output: List<String>, val steps: Long, val isScript: Boolean
)

data class ProjectReport(val files: List<FileReport>, val discovered: List<String>, val durationMs: Long) {
    val results: List<TestResult> get() = files.flatMap { it.tests }
    val total: Int get() = results.count { it.status != "skipped" }
    val passed: Int get() = results.count { it.status == "passed" }
    val failed: Int get() = results.count { it.status == "failed" }
    val skipped: Int get() = results.count { it.status == "skipped" }
    val loadErrors: Int get() = files.count { it.loadError != null }
    val assertions: Int get() = results.sumOf { it.assertions }
    val noTests: Boolean get() = discovered.isEmpty()
    val vacuous: Boolean get() = passed > 0 && failed == 0 && assertions == 0 && files.none { it.isScript }
    val ok: Boolean get() = !noTests && failed == 0 && loadErrors == 0 && total > 0 && !vacuous

    fun summary(): String = when {
        noTests -> "No test files found (name them *.test.js or *.spec.js)."
        else -> "Tests: ${if (failed > 0) "$failed failed, " else ""}$passed passed, ${total} total" +
            (if (skipped > 0) " ($skipped skipped)" else "") + (if (loadErrors > 0) "; $loadErrors file(s) failed to load" else "") +
            "; ${assertions} assertions; ${files.size} file(s)"
    }

    /** A stable fingerprint of what is failing, used to detect a loop that is not making progress. */
    fun signature(): String = (files.filter { it.loadError != null }.map { "L:" + it.path + ":" + it.loadError!!.lineSequence().first() } +
        results.filter { it.status == "failed" }.map { "F:" + it.file + ":" + it.name + ":" + (it.error ?: "").lineSequence().first() }).sorted().joinToString("|")

    fun toMap(): Map<String, Any?> = mapOf(
        "ok" to ok, "total" to total, "passed" to passed, "failed" to failed, "skipped" to skipped,
        "load_errors" to loadErrors, "assertions" to assertions, "summary" to summary(), "duration_ms" to durationMs,
        "files" to files.map { f ->
            mapOf("path" to f.path, "load_error" to f.loadError, "script" to f.isScript,
                "tests" to f.tests.map { t -> mapOf("name" to t.name, "status" to t.status, "error" to t.error, "assertions" to t.assertions) })
        }
    )
}

class ProjectRunner(private val files: Map<String, String>, private val options: Options = Options()) {
    data class Options(val maxStepsPerFile: Long = 4_000_000L, val timeoutMsPerFile: Long = 12_000L, val stackBytes: Long = 96L * 1024 * 1024)

    companion object {
        private val TEST_RE = Regex("^(?:.*/)?[^/]+\\.(?:test|spec)\\.(?:js|mjs|cjs)$")
        private val DIR_RE = Regex("^(?:.*/)?(?:tests?|__tests__)/[^/]*(?:^|[-_.])?test[^/]*\\.(?:js|mjs|cjs)$|^(?:.*/)?(?:tests?|__tests__)/[^/]+[-_]test\\.(?:js|mjs|cjs)$")

        fun isTestFile(path: String) = TEST_RE.matches(path) || DIR_RE.matches(path)

        /** Source line context around [line] for failure feedback. */
        fun snippet(files: Map<String, String>, path: String, line: Int, radius: Int = 2): String? {
            val src = files[path] ?: return null
            val lines = src.lines()
            if (line < 1 || line > lines.size) return null
            val from = maxOf(1, line - radius); val to = minOf(lines.size, line + radius)
            return (from..to).joinToString("\n") { n -> (if (n == line) ">" else " ") + " ${n.toString().padStart(3)} | ${lines[n - 1]}" }
        }
    }

    fun discoverTests(): List<String> = files.keys.filter { isTestFile(it) }.sorted()

    fun runTests(selected: Collection<String>? = null): ProjectReport {
        val start = System.nanoTime()
        val discovered = discoverTests()
        val targets = if (selected == null) discovered else discovered.filter { it in selected }
        val reports = targets.map { runTestFile(it) }
        return ProjectReport(reports, discovered, (System.nanoTime() - start) / 1_000_000)
    }

    data class ScriptResult(val ok: Boolean, val output: List<String>, val error: String?)

    fun runScript(entry: String): ScriptResult {
        if (entry !in files) return ScriptResult(false, emptyList(), "Entry file not found: $entry")
        val r = runFile(entry, scriptOnly = true)
        return ScriptResult(r.loadError == null && r.tests.none { it.status == "failed" }, r.output, r.loadError ?: r.tests.firstOrNull { it.status == "failed" }?.error)
    }

    fun runTestFile(path: String): FileReport = runFile(path, scriptOnly = false)

    private fun runFile(path: String, scriptOnly: Boolean): FileReport {
        var report: FileReport? = null
        val worker = Thread(null, { report = execute(path, scriptOnly) }, "lunajs-project", options.stackBytes)
        worker.isDaemon = true
        worker.start()
        worker.join(options.timeoutMsPerFile + 5_000)
        if (worker.isAlive) {
            return FileReport(path, emptyList(), "Timed out: the runner did not finish within ${options.timeoutMsPerFile / 1000}s (possible infinite loop).", emptyList(), 0, scriptOnly)
        }
        return report ?: FileReport(path, emptyList(), "Runner crashed unexpectedly.", emptyList(), 0, scriptOnly)
    }

    private class AbortFile(val reason: String) : RuntimeException(null, null, false, false)

    private fun execute(path: String, scriptOnly: Boolean): FileReport {
        val interp = Interp(options.maxStepsPerFile, options.timeoutMsPerFile)
        val harness = TestHarness(interp)
        harness.install()
        val modules = ProjectModules(files, interp, harness)
        interp.moduleHost = modules
        val results = ArrayList<TestResult>()
        var loadError: String? = null
        try {
            try {
                modules.load(path)
                interp.runLoop(null)
                interp.unhandled.firstOrNull()?.let { p -> loadError = "Unhandled promise rejection during load: ${interp.describeThrown(p.value)}"; interp.unhandled.clear() }
            } catch (e: JsThrow) { loadError = errorText(interp, e.value)
            } catch (e: WatchdogError) { loadError = e.message ?: "Execution limit exceeded"
            } catch (e: ExitSignal) { if (e.code != 0) loadError = "process.exit(${e.code}) was called while loading $path" }
            if (loadError == null && !scriptOnly) {
                if (harness.root.items.isEmpty()) {
                    results += TestResult(path, "(script ran without throwing)", "passed", null, null, harness.assertions, 0)
                } else {
                    try { runSuite(interp, harness, harness.root, emptyList(), results) } catch (a: AbortFile) {
                        results += TestResult(path, "(file aborted)", "failed", a.reason, null, 0, 0)
                    }
                }
            }
        } finally { interp.shutdown() }
        return FileReport(path, results, loadError, ArrayList(interp.output), interp.steps, harness.root.items.isEmpty() && !scriptOnly)
    }

    private fun errorText(i: Interp, v: Any?): String {
        if (v is JsObject && v.className == "Error") {
            val name = i.toStr(i.get(v, "name")); val msg = i.toStr(i.get(v, "message"))
            val frames = ((v.props["stack"] as? String) ?: "").lines().drop(1).filter { l -> l.isNotBlank() }.take(7)
            return (if (msg.isEmpty()) name else "$name: $msg") + (if (frames.isNotEmpty()) "\n" + frames.joinToString("\n") else "")
        }
        return "Uncaught " + Inspect.format(i, v, false)
    }

    private fun allTests(s: Suite, out: MutableList<TestCase>) { for (x in s.items) if (x is TestCase) out += x else if (x is Suite) allTests(x, out) }

    private fun runSuite(i: Interp, h: TestHarness, s: Suite, chain: List<Suite>, out: MutableList<TestResult>) {
        val here = chain + s
        val title = { tc: TestCase -> (s.fullName().let { n -> if (n.isEmpty()) "" else "$n > " }) + tc.name }
        if (s.skip) { val tests = ArrayList<TestCase>(); allTests(s, tests); tests.forEach { t -> out += TestResult(t.file, fullName(here, t), "skipped", null, t.line, 0, 0) }; return }
        for (hook in s.beforeAll) try { hook.call(i, Undefined, emptyList()); settle(i, null) } catch (e: JsThrow) {
            val tests = ArrayList<TestCase>(); allTests(s, tests)
            tests.forEach { t -> out += TestResult(t.file, fullName(here, t), "failed", "beforeAll hook failed: " + errorText(i, e.value), t.line, 0, 0) }; return
        }
        for (item in s.items) {
            if (item is Suite) runSuite(i, h, item, here, out)
            else if (item is TestCase) out += runCase(i, h, item, here)
        }
        for (hook in s.afterAll) try { hook.call(i, Undefined, emptyList()); settle(i, null) } catch (e: JsThrow) { out += TestResult("", s.fullName() + " (afterAll)", "failed", errorText(i, e.value), null, 0, 0) }
    }

    private fun fullName(chain: List<Suite>, t: TestCase): String = (chain.map { it.name }.filter { it.isNotEmpty() } + t.name).joinToString(" > ")

    /** Runs the event loop until [p] settles (or everything is idle). Returns the promise's state. */
    private fun settle(i: Interp, p: JsPromise?): Int {
        i.runLoop(p)
        return p?.state ?: 1
    }

    private fun runCase(i: Interp, h: TestHarness, tc: TestCase, chain: List<Suite>): TestResult {
        val name = fullName(chain, tc)
        if (tc.skip || tc.fn !is JsFunction || (h.onlyMode && !tc.only)) return TestResult(tc.file, name, "skipped", null, tc.line, 0, 0)
        h.assertions = 0; h.expectedAssertions = -1; h.hasAssertionsRequired = false
        val t0 = System.nanoTime()
        var failure: String? = null
        fun guard(block: () -> Unit) {
            try { block() } catch (e: JsThrow) { if (failure == null) failure = errorText(i, e.value) }
            catch (e: ExitSignal) { if (failure == null) failure = "process.exit(${e.code}) was called during the test" }
            catch (e: WatchdogError) { throw AbortFile(e.message ?: "Execution limit exceeded") }
        }
        guard { for (s in chain) for (hk in s.beforeEach) { hk.call(i, Undefined, emptyList()); settle(i, null) } }
        if (failure == null) guard {
            val fn = tc.fn
            if (fn.arity >= 1) {
                val done = i.newPromise()
                val doneFn = h.c.fn("done", 1) { ii, _, a -> if (a.a(0) !== Undefined && a.a(0) != null) ii.rejectPromise(done, a.a(0)) else ii.resolvePromise(done, Undefined); Undefined }
                fn.call(i, Undefined, listOf(doneFn))
                settle(i, done)
                when (done.state) { 2 -> { done.handled = true; i.unhandled.remove(done); failure = errorText(i, done.value) }; 0 -> failure = "Test did not call done() (callback never invoked)" }
            } else {
                val r = fn.call(i, Undefined, emptyList())
                if (r is JsPromise) {
                    settle(i, r)
                    when (r.state) { 2 -> { r.handled = true; i.unhandled.remove(r); failure = errorText(i, r.value) }; 0 -> failure = "Test did not complete: the returned promise never settled (an await is waiting on something that never resolves)" }
                } else i.runLoop(null)
            }
        }
        guard { for (s in chain.reversed()) for (hk in s.afterEach) { hk.call(i, Undefined, emptyList()); settle(i, null) } }
        if (failure == null && h.expectedAssertions >= 0 && h.assertions != h.expectedAssertions) failure = "expect.assertions(${h.expectedAssertions}) but ${h.assertions} assertion(s) ran"
        if (failure == null && h.hasAssertionsRequired && h.assertions == 0) failure = "expect.hasAssertions() but no assertions ran"
        if (failure == null && i.unhandled.isNotEmpty()) { failure = "Unhandled promise rejection: " + i.describeThrown(i.unhandled.first().value); i.unhandled.clear() }
        val ms = (System.nanoTime() - t0) / 1_000_000
        return TestResult(tc.file, name, if (failure == null) "passed" else "failed", failure, tc.line, h.assertions, ms)
    }
}

/** Resolves `require` / `import` against the in-memory project, plus a few Node built-ins. */
class ProjectModules(private val files: Map<String, String>, private val interp: Interp, private val harness: TestHarness) : ModuleHost {
    private val cache = HashMap<String, JsObject>()
    private val builtinCache = HashMap<String, Any?>()
    private val vfs = HashMap<String, String>(files)

    init {
        val native = interp.newObject()
        harness.c.def(native, "inspect", 2) { i, _, a -> Inspect.format(i, a.a(0), false) }
        harness.c.def(native, "format", 1) { i, _, a -> i.formatLog(a) }
        harness.c.def(native, "deepEqual", 2) { _, _, a -> harness.deepEqual(a.a(0), a.a(1), true) }
        interp.global.declare("__native", native)
    }

    private fun normalize(path: String): String {
        val out = ArrayList<String>()
        for (seg in path.split('/')) when (seg) { "", "." -> {}; ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1); else -> out += seg }
        return out.joinToString("/")
    }

    private fun resolve(spec: String, from: String): String? {
        val base = if (spec.startsWith("/")) normalize(spec) else normalize(from.substringBeforeLast('/', "") + "/" + spec)
        val candidates = listOf(base, "$base.js", "$base.mjs", "$base.cjs", "$base.json", "$base/index.js", "$base/index.mjs")
        return candidates.firstOrNull { it in files }
    }

    override fun require(spec: String, fromFile: String, interp: Interp): Any? {
        if (!spec.startsWith(".") && !spec.startsWith("/")) return builtin(spec.removePrefix("node:"))
        val path = resolve(spec, fromFile)
            ?: throw interp.plainError("Cannot find module '$spec' from '$fromFile'. Project files: ${files.keys.filter { it.endsWith(".js") || it.endsWith(".mjs") || it.endsWith(".json") }.sorted().take(12).joinToString(", ")}")
        val m = load(path)
        return interp.get(m, "exports")
    }

    fun load(path: String): JsObject {
        cache[path]?.let { return it }
        val src = files[path] ?: throw interp.plainError("Cannot find module '$path'")
        val module = interp.newObject()
        val exports = interp.newObject()
        module.props["exports"] = exports
        cache[path] = module
        if (path.endsWith(".json")) {
            module.props["exports"] = try { Json.parse(interp, src) } catch (e: JsThrow) { throw interp.syntaxError("Invalid JSON in $path") }
            return module
        }
        val prog = try { Parser.parseProgram(src) } catch (e: JsSyntaxError) {
            cache.remove(path)
            throw JsThrow(interp.makeError("SyntaxError", "${e.message} (${path}:${e.line}:${e.col})"))
        }
        val isEsm = prog.any { it is ImportDecl || it is ExportNamed || it is ExportDefault || it is ExportList || it is ExportAll }
        val scope = Scope(interp.global)
        scope.declare("module", module); scope.declare("exports", exports)
        scope.declare("require", harness.c.fn("require", 1) { i, _, a -> require(i.toStr(a.a(0)), path, i) })
        scope.declare("__filename", "/$path"); scope.declare("__dirname", "/" + path.substringBeforeLast('/', ""))
        scope.declare("this", if (isEsm) Undefined else exports)
        scope.declare("%exports", exports)
        if (isEsm) { interp.strict = true; exports.props["__esModule"] = true; exports.hide("__esModule") }
        else if (src.trimStart().startsWith("\"use strict\"") || src.trimStart().startsWith("'use strict'")) interp.strict = true
        val ordered = prog.filter { it is ImportDecl } + prog.filter { it !is ImportDecl }
        val saveFile = interp.curFile
        interp.curFile = path
        try { interp.execProgram(ordered, scope) } catch (e: JsThrow) { cache.remove(path); throw e } finally { interp.curFile = saveFile }
        return module
    }

    // ------------------------------------------------------------ built-in modules
    private fun builtin(name: String): Any? = builtinCache.getOrPut(name) {
        when (name) {
            "assert", "assert/strict" -> interp.global.lookup("assert")!!.value
            "events" -> js("events", EVENTS_JS)
            "path", "path/posix" -> js("path", PATH_JS)
            "util" -> js("util", UTIL_JS)
            "timers/promises" -> js("timers/promises", "module.exports = { setTimeout: (ms, v) => new Promise(r => setTimeout(() => r(v), ms)), setImmediate: v => new Promise(r => setImmediate(() => r(v))) };")
            "timers" -> js("timers", "module.exports = { setTimeout, setInterval, setImmediate, clearTimeout, clearInterval, clearImmediate };")
            "test" -> js("test", "module.exports = Object.assign(test, { test, describe, it, before, after, beforeEach, afterEach });")
            "fs" -> buildFs()
            "fs/promises" -> interp.get(buildFs(), "promises")
            else -> throw interp.plainError("Module '$name' is not available in LunaJs. Available: assert, events, path, util, fs (in-memory), timers, timers/promises, test.")
        }
    }

    private fun js(name: String, source: String): Any? {
        val module = interp.newObject(); val exports = interp.newObject(); module.props["exports"] = exports
        val scope = Scope(interp.global)
        scope.declare("module", module); scope.declare("exports", exports)
        scope.declare("require", harness.c.fn("require", 1) { i, _, a -> require(i.toStr(a.a(0)), "node:$name", i) })
        val save = interp.curFile; interp.curFile = "node:$name"
        try { interp.execProgram(Parser.parseProgram(source), scope) } finally { interp.curFile = save }
        return interp.get(module, "exports")
    }

    private fun buildFs(): JsObject {
        val c = harness.c; val i = interp
        val fs = i.newObject()
        fun norm(p: Any?): String = normalize(i.toStr(p))
        fun enoent(op: String, p: String): JsThrow {
            val e = i.makeError("Error", "ENOENT: no such file or directory, $op '$p'"); e.props["code"] = "ENOENT"; return JsThrow(e)
        }
        fun read(p: Any?): String { val k = norm(p); return vfs[k] ?: throw enoent("open", i.toStr(p)) }
        fun dirNames(dir: String): List<String> {
            val prefix = if (dir.isEmpty()) "" else "$dir/"
            return vfs.keys.filter { k -> k.startsWith(prefix) && k != dir }.map { k -> k.removePrefix(prefix).substringBefore('/') }.distinct().sorted()
        }
        c.def(fs, "readFileSync", 2) { _, _, a -> read(a.a(0)) }
        c.def(fs, "writeFileSync", 2) { ii, _, a -> vfs[norm(a.a(0))] = ii.toStr(a.a(1)); Undefined }
        c.def(fs, "appendFileSync", 2) { ii, _, a -> val k = norm(a.a(0)); vfs[k] = (vfs[k] ?: "") + ii.toStr(a.a(1)); Undefined }
        c.def(fs, "existsSync", 1) { _, _, a -> val k = norm(a.a(0)); vfs.containsKey(k) || dirNames(k).isNotEmpty() }
        c.def(fs, "unlinkSync", 1) { _, _, a -> val k = norm(a.a(0)); if (vfs.remove(k) == null) throw enoent("unlink", i.toStr(a.a(0))); Undefined }
        c.def(fs, "rmSync", 2) { _, _, a -> vfs.remove(norm(a.a(0))); Undefined }
        c.def(fs, "mkdirSync", 2) { _, _, _ -> Undefined }
        c.def(fs, "readdirSync", 1) { ii, _, a -> val k = norm(a.a(0)); val n = dirNames(k); if (n.isEmpty() && !vfs.containsKey(k)) throw enoent("scandir", ii.toStr(a.a(0))); ii.newArray(n) }
        c.def(fs, "statSync", 1) { ii, _, a ->
            val k = norm(a.a(0)); val isFile = vfs.containsKey(k); val isDir = !isFile && dirNames(k).isNotEmpty()
            if (!isFile && !isDir) throw enoent("stat", ii.toStr(a.a(0)))
            val st = ii.newObject(); st.props["size"] = (vfs[k]?.length ?: 0).toDouble()
            c.def(st, "isFile") { _, _, _ -> isFile }; c.def(st, "isDirectory") { _, _, _ -> isDir }; st
        }
        val promises = i.newObject()
        fun asyncOf(name: String) { c.def(promises, name, 2) { ii, _, a -> val p = ii.newPromise(); try { ii.resolvePromise(p, ii.callFunction(ii.get(fs, name + "Sync"), fs, a)) } catch (e: JsThrow) { ii.rejectPromise(p, e.value) }; p } }
        listOf("readFile", "writeFile", "appendFile", "unlink", "readdir", "stat", "mkdir", "rm").forEach { n -> asyncOf(n) }
        fs.props["promises"] = promises; fs.hide("promises")
        c.def(fs, "readFile", 3) { ii, _, a -> val cb = a.last(); val p = ii.newPromise(); try { val d = read(a.a(0)); ii.addTimer(c.fn("") { x, _, _ -> x.callFunction(cb, Undefined, listOf(null, d)) }, 0.0, emptyList(), false) } catch (e: JsThrow) { ii.addTimer(c.fn("") { x, _, _ -> x.callFunction(cb, Undefined, listOf(e.value)) }, 0.0, emptyList(), false) }; Undefined }
        return fs
    }

    companion object {
        private const val EVENTS_JS = """
class EventEmitter {
  constructor() { this._events = {}; this._maxListeners = 10; }
  _list(e) { return this._events[e] || (this._events[e] = []); }
  on(e, f) { this._list(e).push({ f, once: false }); return this; }
  addListener(e, f) { return this.on(e, f); }
  prependListener(e, f) { this._list(e).unshift({ f, once: false }); return this; }
  once(e, f) { this._list(e).push({ f, once: true }); return this; }
  off(e, f) { const l = this._events[e]; if (!l) return this; const i = l.findIndex(x => x.f === f); if (i >= 0) l.splice(i, 1); if (!l.length) delete this._events[e]; return this; }
  removeListener(e, f) { return this.off(e, f); }
  removeAllListeners(e) { if (e === undefined) this._events = {}; else delete this._events[e]; return this; }
  emit(e, ...args) {
    const l = this._events[e];
    if (!l || !l.length) { if (e === 'error') { throw args[0] instanceof Error ? args[0] : new Error('Unhandled error. (' + String(args[0]) + ')'); } return false; }
    for (const x of l.slice()) { if (x.once) this.off(e, x.f); x.f.apply(this, args); }
    return true;
  }
  listenerCount(e) { return (this._events[e] || []).length; }
  listeners(e) { return (this._events[e] || []).map(x => x.f); }
  eventNames() { return Object.keys(this._events); }
  setMaxListeners(n) { this._maxListeners = n; return this; }
  getMaxListeners() { return this._maxListeners; }
}
EventEmitter.EventEmitter = EventEmitter;
EventEmitter.once = (em, name) => new Promise((res, rej) => { em.once(name, (...a) => res(a)); if (name !== 'error') em.once('error', rej); });
module.exports = EventEmitter;
"""
        private const val PATH_JS = """
const normalize = p => { if (p === '') return '.'; const abs = p.startsWith('/'); const out = []; for (const s of p.split('/')) { if (s === '' || s === '.') continue; if (s === '..') { if (out.length && out[out.length - 1] !== '..') out.pop(); else if (!abs) out.push('..'); } else out.push(s); } let r = out.join('/'); if (abs) r = '/' + r; else if (r === '') r = '.'; if (p.endsWith('/') && r !== '/' && r !== '.') r += '/'; return r; };
const join = (...a) => normalize(a.filter(x => x !== '').join('/') || '.');
const resolve = (...a) => { let r = ''; for (let i = a.length - 1; i >= 0 && !r.startsWith('/'); i--) r = a[i] + (r ? '/' + r : ''); if (!r.startsWith('/')) r = '/' + r; const n = normalize(r); return n.length > 1 && n.endsWith('/') ? n.slice(0, -1) : n; };
const dirname = p => { const i = p.replace(/\/+$/, '').lastIndexOf('/'); return i < 0 ? '.' : i === 0 ? '/' : p.slice(0, i); };
const basename = (p, ext) => { let b = p.replace(/\/+$/, '').split('/').pop(); if (ext && b.endsWith(ext) && b !== ext) b = b.slice(0, -ext.length); return b; };
const extname = p => { const b = basename(p); const i = b.lastIndexOf('.'); return i <= 0 ? '' : b.slice(i); };
const relative = (from, to) => { const f = resolve(from).split('/').filter(Boolean), t = resolve(to).split('/').filter(Boolean); let i = 0; while (i < f.length && i < t.length && f[i] === t[i]) i++; return [...f.slice(i).map(() => '..'), ...t.slice(i)].join('/'); };
const parse = p => { const base = basename(p), ext = extname(p); return { root: p.startsWith('/') ? '/' : '', dir: dirname(p) === '.' && !p.includes('/') ? '' : dirname(p), base, ext, name: ext ? base.slice(0, -ext.length) : base }; };
const format = o => (o.dir ? o.dir + '/' : (o.root || '')) + (o.base || (o.name || '') + (o.ext || ''));
const path = { sep: '/', delimiter: ':', normalize, join, resolve, dirname, basename, extname, relative, parse, format, isAbsolute: p => p.startsWith('/') };
path.posix = path;
module.exports = path;
"""
        private const val UTIL_JS = """
module.exports = {
  inspect: (v, o) => __native.inspect(v, o), format: (...a) => __native.format(...a), isDeepStrictEqual: (a, b) => __native.deepEqual(a, b),
  promisify: fn => (...a) => new Promise((res, rej) => fn(...a, (err, v) => err ? rej(err) : res(v))),
  inherits: (c, s) => { Object.setPrototypeOf(c.prototype, s.prototype); },
  types: { isPromise: v => v instanceof Promise, isDate: v => v instanceof Date, isRegExp: v => v instanceof RegExp, isMap: v => v instanceof Map, isSet: v => v instanceof Set }
};
"""
    }
}
