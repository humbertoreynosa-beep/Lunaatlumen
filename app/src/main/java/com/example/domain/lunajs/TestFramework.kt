package com.example.domain.lunajs

class TestCase(val name: String, val fn: Any?, val skip: Boolean, val only: Boolean, val line: Int, val file: String)
class Suite(val name: String, val parent: Suite?) {
    val items = ArrayList<Any>() // TestCase | Suite, in definition order
    val beforeAll = ArrayList<JsFunction>(); val afterAll = ArrayList<JsFunction>()
    val beforeEach = ArrayList<JsFunction>(); val afterEach = ArrayList<JsFunction>()
    var skip = false
    fun fullName(): String = if (parent == null || parent.name.isEmpty()) name else parent.fullName() + " > " + name
}

class MockFn(proto: JsObject?, private val interp: Interp, var impl: JsFunction?, val original: Pair<JsObject, String>? = null) : JsFunction(proto) {
    val calls = ArrayList<List<Any?>>()
    val results = ArrayList<Pair<String, Any?>>()
    val instances = ArrayList<Any?>()
    var returnValue: Any? = Undefined; var hasReturnValue = false
    val onceImpls = ArrayDeque<JsFunction>()
    val onceValues = ArrayDeque<Pair<Boolean, Any?>>()
    var name = "mockConstructor"
    override val fname: String get() = name
    private fun record(thisV: Any?, args: List<Any?>) { calls += args; instances += thisV }
    override fun call(it: Interp, thisV: Any?, args: List<Any?>): Any? {
        record(thisV, args)
        try {
            val r: Any? = when {
                onceImpls.isNotEmpty() -> onceImpls.removeFirst().call(it, thisV, args)
                onceValues.isNotEmpty() -> onceValues.removeFirst().second
                impl != null -> impl!!.call(it, thisV, args)
                hasReturnValue -> returnValue
                else -> Undefined
            }
            results += "return" to r
            return r
        } catch (e: JsThrow) { results += "throw" to e.value; throw e }
    }
    override fun construct(it: Interp, args: List<Any?>, newTarget: JsFunction): Any? {
        val obj = JsObject(it.get(newTarget, "prototype") as? JsObject ?: it.objectProto)
        val r = call(it, obj, args)
        return if (r is JsObject) r else obj
    }
    fun reset() { calls.clear(); results.clear(); instances.clear() }
}

class TestHarness(val it: Interp) {
    val root = Suite("", null)
    var current = root
    var assertions = 0
    var expectedAssertions = -1
    var hasAssertionsRequired = false
    val mocks = ArrayList<MockFn>()
    var onlyMode = false
    val c = Ctx(it)
    private val asymProto = JsObject(it.objectProto).also { p -> p.hidden = true }

    fun install() {
        val g = it.global
        val apProto = JsObject(it.errorProto).also { p -> p.hidden = true; p.props["name"] = "AssertionError"; p.props["message"] = "" }
        it.errorProtos["AssertionError"] = apProto
        val ae = c.ctor("AssertionError", apProto, 1, { i, a, nt ->
            val o = i.makeError("AssertionError", if (a.a(0) is JsObject) i.toStr(i.get(a.a(0), "message")) else i.toStr(a.a(0)).let { s -> if (a.a(0) === Undefined) "Failed" else s })
            o.proto = i.get(nt, "prototype") as? JsObject ?: apProto; o
        }) { i, _, a -> i.makeError("AssertionError", if (a.a(0) === Undefined) "Failed" else i.toStr(a.a(0))) }
        installRegistry(g)
        installExpect(g)
        installJest(g)
        g.declare("assert", AssertModule.build(this, ae))
        g.declare("assertEqual", c.fn("assertEqual", 2) { i, _, a -> assertions++; if (!deepEqual(a.a(0), a.a(1), false)) throw failure("assertEqual failed\n\nExpected: ${Inspect.format(i, a.a(1), false)}\nReceived: ${Inspect.format(i, a.a(0), false)}"); Undefined })
    }

    fun failure(msg: String): JsThrow = JsThrow(it.makeError("AssertionError", msg))

    // ------------------------------------------------------------ registry
    private fun nameOf(v: Any?): String = if (v is JsFunction) v.fname else it.toStr(v)

    private fun fmtEach(name: String, row: List<Any?>): String {
        var idx = 0
        val out = StringBuilder(); var k = 0
        while (k < name.length) {
            val ch = name[k]
            if (ch == '%' && k + 1 < name.length) {
                val n = name[k + 1]
                if (n == '%') { out.append('%'); k += 2; continue }
                if (n in "sdifjop#") {
                    if (n == '#') { out.append(0); k += 2; continue }
                    if (idx < row.size) {
                        val v = row[idx++]
                        out.append(when (n) { 's' -> if (v is String) v else Inspect.format(it, v, false); 'd', 'i' -> it.numToStr(it.toNum(v)); 'f' -> it.numToStr(it.toNum(v)); 'j' -> it.toStr(Json.stringify(it, v, Undefined, Undefined)); else -> Inspect.format(it, v, false) })
                        k += 2; continue
                    }
                }
            }
            out.append(ch); k++
        }
        return out.toString()
    }

    private fun installRegistry(g: Scope) {
        fun addTest(name: String, fn: Any?, skip: Boolean, only: Boolean) {
            if (only) onlyMode = true
            current.items += TestCase(name, fn, skip || current.skip, only, it.curLine, it.curFile)
        }
        fun addSuite(name: String, fn: Any?, skip: Boolean) {
            val s = Suite(name, current); s.skip = skip || current.skip
            current.items += s
            val prev = current; current = s
            try { if (fn is JsFunction) fn.call(it, Undefined, emptyList()) } finally { current = prev }
        }
        fun withModifiers(base: NativeFunction, add: (String, Any?, Boolean, Boolean) -> Unit) {
            base.props["skip"] = c.fn("skip", 2) { i, _, a -> add(nameOf(a.a(0)), a.a(1), true, false); Undefined }
            base.props["only"] = c.fn("only", 2) { i, _, a -> add(nameOf(a.a(0)), a.a(1), false, true); Undefined }
            base.props["todo"] = c.fn("todo", 1) { i, _, a -> add(nameOf(a.a(0)), Undefined, true, false); Undefined }
            base.props["concurrent"] = base
            base.props["each"] = c.fn("each", 1) { i, _, table ->
                val rows = i.iterToList(table.a(0)).map { r -> if (r is JsArray) ArrayList(r.list) else arrayListOf(r) }
                c.fn("each", 2) { _, _, a -> rows.forEach { row -> add(fmtEach(nameOf(a.a(0)), row), c.fn("eachBody", row.size) { ii, t, _ -> ii.callFunction(a.a(1), t, row) }, false, false) }; Undefined }
            }
            listOf("skip", "only", "todo", "concurrent", "each").forEach { k -> base.hide(k) }
        }
        val testFn = c.fn("test", 2) { _, _, a -> addTest(nameOf(a.a(0)), a.a(1), false, false); Undefined }
        withModifiers(testFn, ::addTest)
        g.declare("test", testFn); g.declare("it", testFn)
        val descFn = c.fn("describe", 2) { _, _, a -> addSuite(nameOf(a.a(0)), a.a(1), false); Undefined }
        withModifiers(descFn) { n, f, sk, _ -> addSuite(n, f, sk || f === Undefined) }
        descFn.props["only"] = c.fn("only", 2) { _, _, a -> onlyMode = true; addSuite(nameOf(a.a(0)), a.a(1), false); Undefined }; descFn.hide("only")
        g.declare("describe", descFn); g.declare("suite", descFn)
        for ((nm, sel) in listOf<Pair<String, (Suite) -> ArrayList<JsFunction>>>("beforeEach" to { s -> s.beforeEach }, "afterEach" to { s -> s.afterEach }, "beforeAll" to { s -> s.beforeAll }, "afterAll" to { s -> s.afterAll }, "before" to { s -> s.beforeAll }, "after" to { s -> s.afterAll })) {
            g.declare(nm, c.fn(nm, 1) { _, _, a -> (a.a(0) as? JsFunction)?.let { f -> sel(current) += f }; Undefined })
        }
    }

    // ------------------------------------------------------------ equality
    fun asym(kind: String, arg: Any?) = JsAsym(asymProto, kind, arg)

    private fun asymMatch(a: JsAsym, actual: Any?): Boolean = when (a.kind) {
        "anything" -> actual != null && actual !== Undefined
        "any" -> {
            val t = a.arg
            when ((t as? JsFunction)?.fname) {
                "Number" -> actual is Double; "String" -> actual is String; "Boolean" -> actual is Boolean
                "Function" -> actual is JsFunction; "Object" -> actual is JsObject; "Array" -> actual is JsArray
                else -> t is JsFunction && actual is JsObject && it.toBool(it.binaryOp("instanceof", actual, t))
            }
        }
        "objectContaining" -> { val e = a.arg as? JsObject; e != null && actual is JsObject && e.ownKeys().all { k -> it.hasProperty(actual, k) && deepEqual(it.get(actual, k), it.get(e, k), false) } }
        "arrayContaining" -> { val e = a.arg as? JsArray; e != null && actual is JsArray && e.list.all { x -> actual.list.any { y -> deepEqual(y, x, false) } } }
        "stringContaining" -> actual is String && actual.contains(it.toStr(a.arg))
        "stringMatching" -> actual is String && (a.arg as? JsRegExp)?.pattern?.matcher(actual)?.find() ?: actual.contains(it.toStr(a.arg))
        else -> false
    }

    fun deepEqual(a: Any?, b: Any?, strict: Boolean, depth: Int = 0): Boolean {
        if (b is JsAsym) return asymMatch(b, a)
        if (a is JsAsym) return asymMatch(a, b)
        if (a is Double && b is Double) return a == b && (!strict || a != 0.0 || 1 / a == 1 / b) || (a.isNaN() && b.isNaN())
        if (a !is JsObject || b !is JsObject) return it.strictEq(a, b)
        if (a === b) return true
        if (depth > 60) return true
        if (a is JsFunction || b is JsFunction) return false
        if (a is JsDate && b is JsDate) return a.time == b.time || (a.time.isNaN() && b.time.isNaN())
        if (a is JsRegExp && b is JsRegExp) return a.source == b.source && a.flags == b.flags
        if (a.className == "Error" && b.className == "Error") return it.toStr(it.get(a, "message")) == it.toStr(it.get(b, "message")) && it.toStr(it.get(a, "name")) == it.toStr(it.get(b, "name"))
        if (a is JsArray != b is JsArray) return false
        if (a is JsMap != b is JsMap) return false
        if (a is JsMap && b is JsMap) {
            if (a.isSet != b.isSet || a.map.size != b.map.size) return false
            if (a.isSet) return a.map.keys.all { x -> b.map.keys.any { y -> deepEqual(x, y, strict, depth + 1) } }
            return a.map.entries.all { (k, v) -> b.map.entries.any { e -> deepEqual(k, e.key, strict, depth + 1) && deepEqual(v, e.value, strict, depth + 1) } }
        }
        if (strict) {
            val pa = a.proto; val pb = b.proto
            if (pa !== pb) return false
        }
        if (a is JsArray && b is JsArray) {
            if (a.list.size != b.list.size) return false
            for (k in a.list.indices) if (!deepEqual(a.list[k], b.list[k], strict, depth + 1)) return false
        }
        val ka = a.ownKeys().filter { k -> !(a is JsArray && JsObject.isArrayIndex(k)) && (strict || it.get(a, k) !== Undefined) }
        val kb = b.ownKeys().filter { k -> !(b is JsArray && JsObject.isArrayIndex(k)) && (strict || it.get(b, k) !== Undefined) }
        if (ka.size != kb.size) return false
        for (k in ka) { if (!b.hasOwn(k) && it.get(b, k) === Undefined && strict) return false; if (!deepEqual(it.get(a, k), it.get(b, k), strict, depth + 1)) return false }
        return true
    }

    // ------------------------------------------------------------ expect
    private fun fmt(v: Any?): String = Inspect.format(it, v, false)

    private fun installExpect(g: Scope) {
        val expectFn = c.fn("expect", 1) { i, _, a -> makeExpect({ a.a(0) }, false, "", a.a(0)) }
        expectFn.props["any"] = c.fn("any", 1) { _, _, a -> asym("any", a.a(0)) }
        expectFn.props["anything"] = c.fn("anything", 0) { _, _, _ -> asym("anything", Undefined) }
        expectFn.props["objectContaining"] = c.fn("objectContaining", 1) { _, _, a -> asym("objectContaining", a.a(0)) }
        expectFn.props["arrayContaining"] = c.fn("arrayContaining", 1) { _, _, a -> asym("arrayContaining", a.a(0)) }
        expectFn.props["stringContaining"] = c.fn("stringContaining", 1) { _, _, a -> asym("stringContaining", a.a(0)) }
        expectFn.props["stringMatching"] = c.fn("stringMatching", 1) { _, _, a -> asym("stringMatching", a.a(0)) }
        expectFn.props["assertions"] = c.fn("assertions", 1) { i, _, a -> expectedAssertions = i.toNum(a.a(0)).toInt(); Undefined }
        expectFn.props["hasAssertions"] = c.fn("hasAssertions", 0) { _, _, _ -> hasAssertionsRequired = true; Undefined }
        listOf("any", "anything", "objectContaining", "arrayContaining", "stringContaining", "stringMatching", "assertions", "hasAssertions").forEach { k -> expectFn.hide(k) }
        g.declare("expect", expectFn)
    }

    private fun makeExpect(actualOf: () -> Any?, negated: Boolean, mode: String, rawActual: Any?): JsObject {
        val o = JsObject(it.objectProto)
        fun actual(): Any? = when (mode) {
            "resolves" -> { val p = rawActual; if (p !is JsPromise) throw failure("received value must be a promise\n\nReceived: ${fmt(p)}"); try { it.awaitValue(p) } catch (e: JsThrow) { throw failure("expected promise to resolve, but it rejected with ${fmt(e.value)}") } }
            "rejects" -> { val p = rawActual; if (p !is JsPromise) throw failure("received value must be a promise\n\nReceived: ${fmt(p)}"); try { it.awaitValue(p); throw failure("expected promise to reject, but it resolved") } catch (e: JsThrow) { e.value } }
            else -> actualOf()
        }
        val label = (if (mode.isEmpty()) "" else ".$mode") + (if (negated) ".not" else "")
        fun check(name: String, args: String, pass: Boolean, detail: () -> String) {
            assertions++
            if (pass == negated) throw failure("expect(received)$label.$name($args)\n\n" + detail())
        }
        fun exp(name: String, arity: Int = 1, impl: (Any?, List<Any?>) -> Unit) { o.props[name] = c.fn(name, arity) { _, _, a -> impl(actual(), a); Undefined }; o.hide(name) }
        val n = if (negated) "not " else ""
        fun ordering(name: String, test: (Double, Double) -> Boolean) = exp(name) { act, a -> check(name, "expected", act is Double && test(act, it.toNum(a.a(0))), { "Expected: $n${name.removePrefix("toBe").let { s -> when (s) { "GreaterThan" -> ">"; "GreaterThanOrEqual" -> ">="; "LessThan" -> "<"; else -> "<=" } }} ${fmt(a.a(0))}\nReceived:     ${fmt(act)}" }) }
        exp("toBe") { act, a -> check("toBe", "expected", it.strictEq(act, a.a(0)) || (act is Double && a.a(0) is Double && act.isNaN() && (a.a(0) as Double).isNaN()), { "Expected: $n${fmt(a.a(0))}\nReceived: ${fmt(act)}" + (if (!negated && act is JsObject && a.a(0) is JsObject && deepEqual(act, a.a(0), true)) "\n\nIf it should pass with deep equality, replace \"toBe\" with \"toStrictEqual\"" else "") }) }
        exp("toEqual") { act, a -> check("toEqual", "expected", deepEqual(act, a.a(0), false), { "Expected: $n${fmt(a.a(0))}\nReceived: ${fmt(act)}" }) }
        exp("toStrictEqual") { act, a -> check("toStrictEqual", "expected", deepEqual(act, a.a(0), true), { "Expected: $n${fmt(a.a(0))}\nReceived: ${fmt(act)}" }) }
        exp("toBeTruthy", 0) { act, _ -> check("toBeTruthy", "", it.toBool(act), { "Received: ${fmt(act)}" }) }
        exp("toBeFalsy", 0) { act, _ -> check("toBeFalsy", "", !it.toBool(act), { "Received: ${fmt(act)}" }) }
        exp("toBeNull", 0) { act, _ -> check("toBeNull", "", act == null, { "Expected: ${n}null\nReceived: ${fmt(act)}" }) }
        exp("toBeUndefined", 0) { act, _ -> check("toBeUndefined", "", act === Undefined, { "Expected: ${n}undefined\nReceived: ${fmt(act)}" }) }
        exp("toBeDefined", 0) { act, _ -> check("toBeDefined", "", act !== Undefined, { "Expected: ${n}defined\nReceived: ${fmt(act)}" }) }
        exp("toBeNaN", 0) { act, _ -> check("toBeNaN", "", act is Double && act.isNaN(), { "Expected: ${n}NaN\nReceived: ${fmt(act)}" }) }
        ordering("toBeGreaterThan") { x, y -> x > y }; ordering("toBeGreaterThanOrEqual") { x, y -> x >= y }
        ordering("toBeLessThan") { x, y -> x < y }; ordering("toBeLessThanOrEqual") { x, y -> x <= y }
        exp("toBeCloseTo", 2) { act, a ->
            val digits = if (a.a(1) === Undefined) 2.0 else it.toNum(a.a(1))
            check("toBeCloseTo", "expected, precision", act is Double && Math.abs(act - it.toNum(a.a(0))) < Math.pow(10.0, -digits) / 2, { "Expected: $n${fmt(a.a(0))}\nReceived: ${fmt(act)}\n\nExpected precision: $digits" })
        }
        exp("toContain") { act, a ->
            val found = when (act) { is JsArray -> act.list.any { x -> it.strictEq(x, a.a(0)) || (x is Double && a.a(0) is Double && x.isNaN() && (a.a(0) as Double).isNaN()) }; is String -> act.contains(it.toStr(a.a(0))); is JsMap -> if (act.isSet) act.map.containsKey(JsMap.norm(a.a(0))) else false; else -> throw failure("received value must not be null nor undefined\n\nReceived: ${fmt(act)}") }
            check("toContain", "item", found, { "Expected value: $n${fmt(a.a(0))}\nReceived array: ${fmt(act)}" })
        }
        exp("toContainEqual") { act, a -> check("toContainEqual", "item", (act as? JsArray)?.list?.any { x -> deepEqual(x, a.a(0), false) } ?: false, { "Expected value: $n${fmt(a.a(0))}\nReceived array: ${fmt(act)}" }) }
        exp("toHaveLength") { act, a ->
            val len = when (act) { is JsArray -> act.list.size.toDouble(); is String -> act.length.toDouble(); is JsObject -> (it.get(act, "length") as? Double) ?: Double.NaN; else -> Double.NaN }
            check("toHaveLength", "expected", len == it.toNum(a.a(0)), { "Expected length: $n${fmt(a.a(0))}\nReceived length: ${it.numToStr(len)}\nReceived: ${fmt(act)}" })
        }
        exp("toMatch") { act, a ->
            val ok = act is String && (if (a.a(0) is JsRegExp) (a.a(0) as JsRegExp).pattern.matcher(act).find() else act.contains(it.toStr(a.a(0))))
            check("toMatch", "expected", ok, { "Expected pattern: $n${fmt(a.a(0))}\nReceived string: ${fmt(act)}" })
        }
        exp("toBeInstanceOf") { act, a -> check("toBeInstanceOf", "Class", a.a(0) is JsFunction && it.toBool(it.binaryOp("instanceof", act, a.a(0))), { "Expected constructor: $n${(a.a(0) as? JsFunction)?.fname}\nReceived value: ${fmt(act)}" }) }
        exp("toHaveProperty", 2) { act, a ->
            val path = if (a.a(0) is JsArray) (a.a(0) as JsArray).list.map { x -> it.toStr(x) } else it.toStr(a.a(0)).split(".")
            var cur: Any? = act; var has = act != null && act !== Undefined
            for (p in path) { if (cur is JsObject && it.hasProperty(cur, p) || (cur is String && p == "length")) cur = it.get(cur, p) else { has = false; break } }
            val ok = has && (a.size < 2 || deepEqual(cur, a[1], false))
            check("toHaveProperty", "path${if (a.size > 1) ", value" else ""}", ok, { "Expected path: ${fmt(a.a(0))}\n" + (if (a.size > 1) "Expected value: $n${fmt(a[1])}\n" else "") + (if (has) "Received value: ${fmt(cur)}" else "Received path: []\nReceived: ${fmt(act)}") })
        }
        exp("toMatchObject") { act, a ->
            fun sub(x: Any?, y: Any?): Boolean = when {
                y is JsAsym -> asymMatch(y, x)
                y is JsArray -> x is JsArray && x.list.size == y.list.size && y.list.indices.all { k -> sub(x.list[k], y.list[k]) }
                y is JsObject && y !is JsFunction && y !is JsDate -> x is JsObject && y.ownKeys().all { k -> it.hasProperty(x, k) && sub(it.get(x, k), it.get(y, k)) }
                else -> deepEqual(x, y, false)
            }
            check("toMatchObject", "expected", sub(act, a.a(0)), { "Expected: $n${fmt(a.a(0))}\nReceived: ${fmt(act)}" })
        }
        exp("toThrow") { act, a ->
            if (act !is JsFunction) throw failure("received value must be a function\n\nReceived: ${fmt(act)}")
            var thrown: Any? = Undefined; var did = false
            try { act.call(it, Undefined, emptyList()) } catch (e: JsThrow) { did = true; thrown = e.value }
            val exp0 = a.a(0)
            val msgOf = { v: Any? -> if (v is JsObject) it.toStr(it.get(v, "message")) else it.toStr(v) }
            val ok = did && when {
                exp0 === Undefined -> true
                exp0 is String -> msgOf(thrown).contains(exp0)
                exp0 is JsRegExp -> exp0.pattern.matcher(msgOf(thrown)).find()
                exp0 is JsFunction -> thrown is JsObject && it.toBool(it.binaryOp("instanceof", thrown, exp0))
                exp0 is JsObject && exp0.className == "Error" -> msgOf(thrown) == msgOf(exp0)
                exp0 is JsAsym -> asymMatch(exp0, thrown)
                else -> true
            }
            check("toThrow", if (a.isEmpty()) "" else "expected", ok, {
                (if (exp0 !== Undefined) "Expected: $n${if (exp0 is JsFunction) exp0.fname else fmt(exp0)}\n" else "") +
                    (if (did) "Received: ${if (thrown is JsObject && thrown.className == "Error") "${it.toStr(it.get(thrown, "name"))}: ${msgOf(thrown)}" else fmt(thrown)}" else "Received function did not throw")
            })
        }
        // mock matchers
        fun mockOf(act: Any?): MockFn = act as? MockFn ?: throw failure("received value must be a mock or spy function\n\nReceived: ${fmt(act)}")
        fun callsStr(m: MockFn) = if (m.calls.isEmpty()) "Received: (no calls)" else "Received calls:\n" + m.calls.mapIndexed { i, c -> "  ${i + 1}: ${c.joinToString(", ") { x -> fmt(x) }}" }.joinToString("\n")
        exp("toHaveBeenCalled", 0) { act, _ -> val m = mockOf(act); check("toHaveBeenCalled", "", m.calls.isNotEmpty(), { "Expected number of calls: ${if (negated) "0" else ">= 1"}\nReceived number of calls: ${m.calls.size}" }) }
        o.props["toBeCalled"] = o.props["toHaveBeenCalled"]; o.hide("toBeCalled")
        exp("toHaveBeenCalledTimes") { act, a -> val m = mockOf(act); check("toHaveBeenCalledTimes", "expected", m.calls.size.toDouble() == it.toNum(a.a(0)), { "Expected number of calls: $n${fmt(a.a(0))}\nReceived number of calls: ${m.calls.size}" }) }
        exp("toHaveBeenCalledWith", 1) { act, a -> val m = mockOf(act); check("toHaveBeenCalledWith", "...expected", m.calls.any { c -> c.size == a.size && a.indices.all { k -> deepEqual(c[k], a[k], false) } }, { "Expected: $n${a.joinToString(", ") { x -> fmt(x) }}\n${callsStr(m)}" }) }
        o.props["toBeCalledWith"] = o.props["toHaveBeenCalledWith"]; o.hide("toBeCalledWith")
        exp("toHaveBeenLastCalledWith", 1) { act, a -> val m = mockOf(act); val last = m.calls.lastOrNull(); check("toHaveBeenLastCalledWith", "...expected", last != null && last.size == a.size && a.indices.all { k -> deepEqual(last[k], a[k], false) }, { "Expected: $n${a.joinToString(", ") { x -> fmt(x) }}\n${callsStr(m)}" }) }
        exp("toHaveBeenNthCalledWith", 2) { act, a -> val m = mockOf(act); val nth = m.calls.getOrNull(it.toNum(a.a(0)).toInt() - 1); val rest = a.drop(1); check("toHaveBeenNthCalledWith", "n, ...expected", nth != null && nth.size == rest.size && rest.indices.all { k -> deepEqual(nth[k], rest[k], false) }, { "Expected: $n${rest.joinToString(", ") { x -> fmt(x) }}\n${callsStr(m)}" }) }
        exp("toHaveReturnedWith") { act, a -> val m = mockOf(act); check("toHaveReturnedWith", "expected", m.results.any { r -> r.first == "return" && deepEqual(r.second, a.a(0), false) }, { "Expected: $n${fmt(a.a(0))}\nReceived: ${m.results.joinToString(", ") { r -> fmt(r.second) }}" }) }
        if (mode.isEmpty() && !negated) {
            val not = makeExpect(actualOf, true, "", rawActual); o.props["not"] = not; o.hide("not")
            for (m in listOf("resolves", "rejects")) { o.props[m] = makeExpect(actualOf, false, m, rawActual); o.hide(m) }
        } else if (mode.isNotEmpty() && !negated) {
            val not = makeExpect(actualOf, true, mode, rawActual); o.props["not"] = not; o.hide("not")
        }
        return o
    }

    // ------------------------------------------------------------ jest
    private fun newMock(impl: JsFunction?, original: Pair<JsObject, String>? = null): MockFn {
        val m = MockFn(it.functionProto, it, impl, original)
        mocks += m
        fun m0(name: String, arity: Int = 0, f: (List<Any?>) -> Any?) = c.def(m, name, arity) { _, _, a -> f(a) }
        val mockInfo = it.newObject()
        m.props["mock"] = Accessor(c.fn("mock") { i, _, _ ->
            mockInfo.props["calls"] = i.newArray(m.calls.map { c -> i.newArray(c) })
            mockInfo.props["results"] = i.newArray(m.results.map { r -> i.newObject().also { o -> o.props["type"] = r.first; o.props["value"] = r.second } })
            mockInfo.props["instances"] = i.newArray(m.instances)
            mockInfo.props["lastCall"] = m.calls.lastOrNull()?.let { c -> i.newArray(c) } ?: Undefined
            mockInfo
        }, null)
        m.hide("mock")
        m0("mockReturnValue", 1) { a -> m.returnValue = a.a(0); m.hasReturnValue = true; m }
        m0("mockReturnValueOnce", 1) { a -> m.onceValues += (true to a.a(0)); m }
        m0("mockImplementation", 1) { a -> m.impl = a.a(0) as? JsFunction; m }
        m0("mockImplementationOnce", 1) { a -> (a.a(0) as? JsFunction)?.let { f -> m.onceImpls += f }; m }
        m0("mockResolvedValue", 1) { a -> val v = a.a(0); m.impl = c.fn("") { i, _, _ -> i.newPromise().also { p -> i.resolvePromise(p, v) } }; m }
        m0("mockRejectedValue", 1) { a -> val v = a.a(0); m.impl = c.fn("") { i, _, _ -> i.newPromise().also { p -> i.rejectPromise(p, v) } }; m }
        m0("mockResolvedValueOnce", 1) { a -> val v = a.a(0); m.onceImpls += c.fn("") { i, _, _ -> i.newPromise().also { p -> i.resolvePromise(p, v) } }; m }
        m0("mockRejectedValueOnce", 1) { a -> val v = a.a(0); m.onceImpls += c.fn("") { i, _, _ -> i.newPromise().also { p -> i.rejectPromise(p, v) } }; m }
        m0("mockReturnThis") { _ -> m.impl = c.fn("") { _, t, _ -> t }; m }
        m0("mockName", 1) { a -> m.name = it.toStr(a.a(0)); m }
        m0("getMockName") { _ -> m.name }
        m0("mockClear") { _ -> m.reset(); m }
        m0("mockReset") { _ -> m.reset(); m.impl = null; m.hasReturnValue = false; m.onceImpls.clear(); m.onceValues.clear(); m }
        m0("mockRestore") { _ -> m.reset(); m.original?.let { (o, k) -> o.props[k] = m.impl ?: Undefined }; Undefined }
        return m
    }

    private fun installJest(g: Scope) {
        val jest = c.namespace("jest")
        c.def(jest, "fn", 1) { _, _, a -> newMock(a.a(0) as? JsFunction) }
        c.def(jest, "spyOn", 2) { i, _, a ->
            val obj = a.a(0) as? JsObject ?: throw i.typeError("Cannot spy on a non-object value")
            val key = i.toStr(a.a(1))
            val orig = i.get(obj, key) as? JsFunction ?: throw i.typeError("Cannot spy the $key property because it is not a function; ${fmt(i.get(obj, key))} given instead")
            val m = newMock(null, obj to key)
            m.impl = c.fn("") { ii, t, args -> orig.call(ii, t, args) }
            val originalImpl = m.impl
            m.name = key
            obj.props[key] = m
            // restore must put the real function back
            c.def(m, "mockRestore") { _, _, _ -> obj.props[key] = orig; Undefined }
            m
        }
        c.def(jest, "clearAllMocks") { _, _, _ -> mocks.forEach { m -> m.reset() }; Undefined }
        c.def(jest, "resetAllMocks") { _, _, _ -> mocks.forEach { m -> m.reset(); m.impl = null; m.hasReturnValue = false }; Undefined }
        c.def(jest, "restoreAllMocks") { i, _, _ -> mocks.forEach { m -> m.reset(); m.original?.let { (o, k) -> val f = i.get(o, "__orig_" + k); if (f is JsFunction) o.props[k] = f } }; Undefined }
        c.def(jest, "useFakeTimers") { _, _, _ -> Undefined }
        c.def(jest, "useRealTimers") { _, _, _ -> Undefined }
        c.def(jest, "advanceTimersByTime", 1) { i, _, a -> i.advanceTime(i.toNum(a.a(0))); Undefined }
        c.def(jest, "runAllTimers") { i, _, _ -> i.runLoop(null); Undefined }
        c.def(jest, "runOnlyPendingTimers") { i, _, _ -> i.advanceTime(i.timers.maxOfOrNull { t -> t.time - i.virtualTime } ?: 0.0); Undefined }
        c.def(jest, "setTimeout", 1) { _, _, _ -> Undefined }
        c.def(jest, "isMockFunction", 1) { _, _, a -> a.a(0) is MockFn }
    }
}
