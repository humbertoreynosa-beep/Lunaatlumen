package com.example.domain.lunajs

import kotlin.math.floor

private object OptShort : RuntimeException(null, null, false, false) { private fun readResolve(): Any = OptShort }

interface ModuleHost {
    /** Resolve and load a module (CommonJS or ESM); returns its exports object. */
    fun require(spec: String, fromFile: String, interp: Interp): Any?
}

class Interp(val maxSteps: Long = 5_000_000L, val timeoutMs: Long = 15_000L) {
    companion object {
        const val NORMAL = 0
        const val BREAK = 1
        const val CONTINUE = 2
        const val RETURN = 3
        const val MAX_DEPTH = 400
        val NUM_RE = Regex("^[+-]?(\\d+\\.?\\d*([eE][+-]?\\d+)?|\\.\\d+([eE][+-]?\\d+)?)$")
    }

    val global = Scope(null)
    val output = ArrayList<String>()
    var outputChars = 0
    var steps = 0L
    var depth = 0
    var curFile = "<main>"
    var curLine = 0
    var strict = false
    var moduleHost: ModuleHost? = null
    @Volatile var cancelled = false
    private var deadline = System.nanoTime() + timeoutMs * 1_000_000L
    private var retVal: Any? = Undefined
    private var ctlLabel: String? = null

    // prototypes
    val objectProto = JsObject(null).also { it.hidden = true }
    val functionProto = JsObject(objectProto).also { it.hidden = true }
    val arrayProto = JsObject(objectProto).also { it.hidden = true }
    val stringProto = JsObject(objectProto).also { it.hidden = true }
    val numberProto = JsObject(objectProto).also { it.hidden = true }
    val booleanProto = JsObject(objectProto).also { it.hidden = true }
    val errorProto = JsObject(objectProto).also { it.hidden = true }
    val mapProto = JsObject(objectProto).also { it.hidden = true }
    val setProto = JsObject(objectProto).also { it.hidden = true }
    val promiseProto = JsObject(objectProto).also { it.hidden = true }
    val regexpProto = JsObject(objectProto).also { it.hidden = true }
    val dateProto = JsObject(objectProto).also { it.hidden = true }
    val errorProtos = HashMap<String, JsObject>()
    val generatorProto = JsObject(objectProto).also { it.hidden = true }
    val iteratorProto = JsObject(objectProto).also { it.hidden = true }
    fun newIter(items: Collection<Any?>): JsIter = JsIter(iteratorProto, ArrayList(items).iterator())

    // event loop
    class Timer(val id: Int, var time: Double, val seq: Long, val fn: Any?, val args: List<Any?>, val interval: Double?)
    val microtasks = ArrayDeque<() -> Unit>()
    val ticks = ArrayDeque<() -> Unit>()
    class Immediate(val id: Int, val fn: Any?, val args: List<Any?>)
    val immediates = ArrayList<Immediate>()
    val timers = ArrayList<Timer>()
    var virtualTime = 0.0
    private var timerSeq = 0L
    private var timerId = 0
    private var timerRuns = 0
    val unhandled = LinkedHashSet<JsPromise>()
    var symbolCounter = 0
    var currentCo: Coroutine? = null
    class Frame(val name: String, val file: String, val line: Int)
    var frames = ArrayList<Frame>()
    var formatLog: (List<Any?>) -> String = { "" }

    fun stackTrace(): String {
        val sb = StringBuilder()
        var file = curFile; var line = curLine
        var n = 0
        for (k in frames.indices.reversed()) {
            val f = frames[k]
            sb.append("\n    at ").append(f.name.ifEmpty { "<anonymous>" }).append(" (").append(file).append(':').append(line).append(')')
            file = f.file; line = f.line
            if (++n >= 10) return sb.toString()
        }
        sb.append("\n    at <module> (").append(file).append(':').append(line).append(')')
        return sb.toString()
    }
    val liveCos = ArrayList<Coroutine>()

    init { Builtins.install(this) }

    fun resetDeadline() { deadline = System.nanoTime() + timeoutMs * 1_000_000L; steps = 0 }

    fun tick() {
        if (++steps > maxSteps) throw WatchdogError("Execution step limit exceeded ($maxSteps steps). Possible infinite loop.")
        if ((steps and 0x3FFL) == 0L && (cancelled || System.nanoTime() > deadline)) throw WatchdogError("Execution timed out (${timeoutMs}ms). Possible infinite loop.")
    }

    // ---------------------------------------------------------------- errors
    fun makeError(type: String, msg: String): JsObject {
        val proto = errorProtos[type] ?: errorProto
        val e = JsObject(proto)
        e.className = "Error"
        e.props["message"] = msg; e.hide("message")
        e.props["stack"] = "$type: $msg" + stackTrace(); e.hide("stack")
        return e
    }
    fun typeError(msg: String) = JsThrow(makeError("TypeError", msg))
    fun rangeError(msg: String) = JsThrow(makeError("RangeError", msg))
    fun referenceError(msg: String) = JsThrow(makeError("ReferenceError", msg))
    fun syntaxError(msg: String) = JsThrow(makeError("SyntaxError", msg))
    fun plainError(msg: String) = JsThrow(makeError("Error", msg))

    // ---------------------------------------------------------------- conversions
    fun toBool(v: Any?): Boolean = when (v) {
        null, Undefined -> false
        is Boolean -> v
        is Double -> !(v == 0.0 || v.isNaN())
        is String -> v.isNotEmpty()
        else -> true
    }

    fun strToNum(s: String): Double {
        val t = s.trim()
        if (t.isEmpty()) return 0.0
        if (t.startsWith("0x") || t.startsWith("0X")) return t.substring(2).toLongOrNull(16)?.toDouble() ?: Double.NaN
        if (t.startsWith("0b") || t.startsWith("0B")) return t.substring(2).toLongOrNull(2)?.toDouble() ?: Double.NaN
        if (t.startsWith("0o") || t.startsWith("0O")) return t.substring(2).toLongOrNull(8)?.toDouble() ?: Double.NaN
        if (t == "Infinity" || t == "+Infinity") return Double.POSITIVE_INFINITY
        if (t == "-Infinity") return Double.NEGATIVE_INFINITY
        return if (NUM_RE.matches(t)) t.toDouble() else Double.NaN
    }

    fun toNum(v: Any?): Double = when (v) {
        is Double -> v
        null -> 0.0
        Undefined -> Double.NaN
        is Boolean -> if (v) 1.0 else 0.0
        is String -> strToNum(v)
        is JsObject -> toNum(toPrimitive(v, "number"))
        else -> Double.NaN
    }

    fun toInt32(v: Any?): Int {
        val d = toNum(v)
        if (d.isNaN() || d.isInfinite()) return 0
        return if (Math.abs(d) < 2147483648.0) d.toInt() else (d % 4294967296.0).toLong().toInt()
    }

    fun numToStr(d: Double): String {
        if (d.isNaN()) return "NaN"
        if (d.isInfinite()) return if (d > 0) "Infinity" else "-Infinity"
        if (d == 0.0) return "0"
        val a = Math.abs(d)
        if (d == floor(d) && a < 1e15) return d.toLong().toString()
        val bd = java.math.BigDecimal(java.lang.Double.toString(d)).stripTrailingZeros()
        if (a >= 1e-6 && a < 1e21) return bd.toPlainString()
        val digits = bd.unscaledValue().abs().toString()
        val exp = digits.length - 1 - bd.scale()
        val mant = if (digits.length > 1) digits[0] + "." + digits.substring(1) else digits
        return (if (d < 0) "-" else "") + mant + "e" + (if (exp >= 0) "+" else "-") + Math.abs(exp)
    }

    fun toStr(v: Any?): String = when (v) {
        is String -> v
        null -> "null"
        Undefined -> "undefined"
        is Boolean -> v.toString()
        is Double -> numToStr(v)
        is JsObject -> toStr(toPrimitive(v, "string"))
        else -> v.toString()
    }

    fun toPrimitive(v: Any?, hint: String): Any? {
        if (v !is JsObject) return v
        val order = if (hint == "string") listOf("toString", "valueOf") else listOf("valueOf", "toString")
        for (name in order) {
            val f = get(v, name)
            if (f is JsFunction) {
                val r = f.call(this, v, emptyList())
                if (r !is JsObject) return r
            }
        }
        throw typeError("Cannot convert object to primitive value")
    }

    fun typeOf(v: Any?): String = when (v) {
        Undefined -> "undefined"
        null -> "object"
        is Boolean -> "boolean"
        is Double -> "number"
        is String -> "string"
        is JsFunction -> "function"
        else -> "object"
    }

    fun strictEq(a: Any?, b: Any?): Boolean = when {
        a is Double && b is Double -> a == b
        a is String && b is String -> a == b
        a is Boolean && b is Boolean -> a == b
        else -> a === b
    }

    fun sameValueZero(a: Any?, b: Any?): Boolean =
        if (a is Double && b is Double) (a == b || (a.isNaN() && b.isNaN())) else strictEq(a, b)

    fun looseEq(a: Any?, b: Any?): Boolean {
        if ((a == null || a === Undefined) && (b == null || b === Undefined)) return true
        if (a == null || a === Undefined || b == null || b === Undefined) return false
        if (a is JsObject && b is JsObject) return a === b
        if (a is Boolean) return looseEq(toNum(a), b)
        if (b is Boolean) return looseEq(a, toNum(b))
        if (a is JsObject) return looseEq(toPrimitive(a, "default"), b)
        if (b is JsObject) return looseEq(a, toPrimitive(b, "default"))
        if (a is String && b is String) return a == b
        return toNum(a) == toNum(b)
    }

    fun propKey(v: Any?): String = when (v) {
        is String -> v
        is Double -> if (v == floor(v) && Math.abs(v) < 1e15) v.toLong().toString() else numToStr(v)
        else -> toStr(v)
    }

    // ---------------------------------------------------------------- property access
    fun get(target: Any?, key: String): Any? {
        when (target) {
            is JsObject -> return getFromObject(target, key, target)
            is String -> {
                if (key == "length") return target.length.toDouble()
                if (JsObject.isArrayIndex(key)) { val i = key.toLong(); return if (i < target.length) target[i.toInt()].toString() else Undefined }
                return getFromObject(stringProto, key, target)
            }
            is Double -> return getFromObject(numberProto, key, target)
            is Boolean -> return getFromObject(booleanProto, key, target)
            null -> throw typeError("Cannot read properties of null (reading '$key')")
            Undefined -> throw typeError("Cannot read properties of undefined (reading '$key')")
        }
        return Undefined
    }

    fun getFromObject(o: JsObject, key: String, receiver: Any?): Any? {
        if (o is JsArray) {
            if (key == "length") return o.list.size.toDouble()
            if (JsObject.isArrayIndex(key)) { val i = key.toLong(); return if (i < o.list.size) o.list[i.toInt()] else Undefined }
        }
        if (o is JsFunction && !o.props.containsKey(key)) {
            when (key) {
                "name" -> return o.fname
                "length" -> return o.arity.toDouble()
                "prototype" -> if (o is Closure && !o.node.isArrow && o.node.exprBody == null) {
                    val po = JsObject(objectProto); po.hidden = true
                    po.props["constructor"] = o
                    o.props["prototype"] = po; o.hide("prototype")
                    return po
                }
            }
        }
        var cur: JsObject? = o
        while (cur != null) {
            val v = cur.props[key]
            if (v != null || cur.props.containsKey(key)) {
                if (v is Accessor) return v.getter?.call(this, receiver, emptyList()) ?: Undefined
                return v
            }
            cur = cur.proto
            if (cur is JsFunction && cur !== o && !cur.props.containsKey(key) && (key == "name" || key == "length")) return Undefined
        }
        return Undefined
    }

    fun getIndex(target: Any?, key: Any?): Any? {
        if (key is Double && target is JsArray) {
            val i = key.toInt()
            if (i >= 0 && i.toDouble() == key) return if (i < target.list.size) target.list[i] else Undefined
        }
        if (key is Double && target is String) {
            val i = key.toInt()
            if (i >= 0 && i.toDouble() == key) return if (i < target.length) target[i].toString() else Undefined
        }
        if (target == null || target === Undefined) throw typeError("Cannot read properties of ${if (target == null) "null" else "undefined"} (reading '${propKey(key)}')")
        return get(target, propKey(key))
    }

    fun set(target: Any?, key: String, v: Any?) {
        when (target) {
            is JsArray -> {
                if (key == "length") { setArrayLength(target, v); return }
                if (JsObject.isArrayIndex(key)) { setArrayIndex(target, key.toLong(), v); return }
                setOnObject(target, key, v)
            }
            is JsObject -> setOnObject(target, key, v)
            null -> throw typeError("Cannot set properties of null (setting '$key')")
            Undefined -> throw typeError("Cannot set properties of undefined (setting '$key')")
            else -> {}
        }
    }

    fun setIndex(target: Any?, key: Any?, v: Any?) {
        if (key is Double && target is JsArray) {
            val i = key.toLong()
            if (i >= 0 && i.toDouble() == key) { if (target.frozen) { if (strict) throw typeError("Cannot assign to read only property '$i' of object '[object Array]'"); return }; setArrayIndex(target, i, v); return }
        }
        set(target, propKey(key), v)
    }

    private fun setArrayIndex(a: JsArray, i: Long, v: Any?) {
        if (a.frozen) { if (strict) throw typeError("Cannot assign to read only property '$i' of object '[object Array]'"); return }
        if (i < a.list.size) { a.list[i.toInt()] = v; return }
        if (i > 5_000_000L) throw rangeError("Invalid array length")
        while (a.list.size < i) a.list.add(Undefined)
        a.list.add(v)
    }

    private fun setArrayLength(a: JsArray, v: Any?) {
        val n = toNum(v)
        if (n < 0 || n != floor(n) || n > 5_000_000.0) throw rangeError("Invalid array length")
        if (a.frozen) return
        val len = n.toInt()
        while (a.list.size > len) a.list.removeAt(a.list.size - 1)
        while (a.list.size < len) a.list.add(Undefined)
    }

    private fun setOnObject(o: JsObject, key: String, v: Any?) {
        var cur: JsObject? = o
        while (cur != null) {
            val e = cur.props[key]
            if (e is Accessor) {
                val s = e.setter
                if (s == null) { if (strict) throw typeError("Cannot set property $key of #<${o.className}> which has only a getter"); return }
                s.call(this, o, listOf(v)); return
            }
            if (cur.props.containsKey(key)) break
            cur = cur.proto
        }
        if (o.frozen) { if (strict) throw typeError("Cannot assign to read only property '$key' of object '#<${o.className}>'"); return }
        o.props[key] = v
    }

    fun hasProperty(o: Any?, key: String): Boolean {
        if (o !is JsObject) throw typeError("Cannot use 'in' operator to search for '$key' in ${toStr(o)}")
        var cur: JsObject? = o
        while (cur != null) { if (cur.hasOwn(key)) return true; cur = cur.proto }
        if (o is JsFunction && (key == "name" || key == "length" || key == "prototype")) return true
        return false
    }

    fun callFunction(f: Any?, thisV: Any?, args: List<Any?>): Any? {
        if (f !is JsFunction) throw typeError("${if (f is JsObject) "object" else toStr(f)} is not a function")
        return f.call(this, thisV, args)
    }

    fun newArray(items: List<Any?> = emptyList()): JsArray = JsArray(arrayProto, ArrayList(items))
    fun newObject(): JsObject = JsObject(objectProto)

    // ---------------------------------------------------------------- iteration
    fun iterate(v: Any?, fn: (Any?) -> Boolean) {
        when (v) {
            is JsArray -> { var i = 0; while (i < v.list.size) { if (!fn(v.list[i++])) return } }
            is String -> { var i = 0; while (i < v.length) { val cp = v.codePointAt(i); val len = Character.charCount(cp); if (!fn(v.substring(i, i + len))) return; i += len } }
            is JsMap -> {
                val snapshot = if (v.isSet) v.map.keys.toList() else v.map.entries.map { newArray(listOf(it.key, it.value)) }
                for (x in snapshot) if (!fn(x)) return
            }
            is JsIter -> { while (v.source.hasNext()) { if (!fn(v.source.next())) return } }
            is JsObject -> {
                val itf = get(v, "@@iterator")
                if (itf !is JsFunction) throw typeError("${describeValue(v)} is not iterable")
                val iter = itf.call(this, v, emptyList())
                val next = get(iter, "next")
                while (true) {
                    tick()
                    val r = callFunction(next, iter, emptyList())
                    if (toBool(get(r, "done"))) return
                    if (!fn(get(r, "value"))) { val ret = get(iter, "return"); if (ret is JsFunction) ret.call(this, iter, emptyList()); return }
                }
            }
            else -> throw typeError("${describeValue(v)} is not iterable")
        }
    }

    fun iterToList(v: Any?): ArrayList<Any?> {
        if (v is JsArray) return ArrayList(v.list)
        val out = ArrayList<Any?>()
        iterate(v) { out += it; true }
        return out
    }

    fun describeValue(v: Any?): String = when (v) {
        Undefined -> "undefined"
        null -> "null"
        is String -> "\"$v\""
        is JsFunction -> "function"
        is JsObject -> "object"
        else -> toStr(v)
    }

    // ---------------------------------------------------------------- closures & calls
    fun makeClosure(n: FuncNode, scope: Scope): Closure {
        val c = Closure(functionProto, n, scope)
        c.file = curFile
        return c
    }

    fun callClosure(fn: Closure, thisV: Any?, args: List<Any?>, newTarget: JsFunction?, holder: Array<Scope?>?): Any? {
        if (depth >= MAX_DEPTH) throw rangeError("Maximum call stack size exceeded")
        depth++
        val saveFile = curFile
        val saveLine = curLine
        frames.add(Frame(fn.fname, saveFile, saveLine))
        if (fn.file.isNotEmpty()) curFile = fn.file
        try {
            val node = fn.node
            val scope = Scope(fn.scope)
            scope.args = args
            if (!node.isArrow) {
                val effThis = if ((thisV === Undefined || thisV == null) && !strict && fn.homeObject == null && !fn.isClassCtor) (global.vars["globalThis"]?.value ?: thisV) else thisV
                scope.declare("this", effThis)
                scope.vars["%fn"] = Ref(fn)
                if (newTarget != null) scope.vars["%nt"] = Ref(newTarget)
            }
            holder?.set(0, scope)
            bindParams(node.params, args, scope)
            if (node.exprBody != null) return eval(node.exprBody, scope)
            val body = node.body!!
            hoist(body, scope, scope, true)
            for (st in body) {
                val c = exec(st, scope)
                if (c == RETURN) { val r = retVal; retVal = Undefined; return r }
            }
            return Undefined
        } catch (so: StackOverflowError) {
            throw rangeError("Maximum call stack size exceeded")
        } finally {
            depth--
            if (frames.isNotEmpty()) frames.removeAt(frames.size - 1)
            curFile = saveFile
            curLine = saveLine
        }
    }

    private fun bindParams(params: List<Pat>, args: List<Any?>, scope: Scope) {
        for ((i, p) in params.withIndex()) {
            if (p is PRest) {
                val rest = if (i < args.size) args.subList(i, args.size) else emptyList()
                bindPattern(p.pat, newArray(rest), scope, "param")
            } else {
                bindPattern(p, if (i < args.size) args[i] else Undefined, scope, "param")
            }
        }
    }

    fun initFields(cls: Closure, obj: JsObject) {
        if (cls.fields.isEmpty()) return
        val scope = Scope(cls.fieldScope ?: cls.scope)
        scope.declare("this", obj)
        scope.vars["%fn"] = Ref(cls)
        for (f in cls.fields) {
            val key = if (f.computed) propKey(eval(f.key, scope)) else (f.key as Lit).v as String
            val v = if (f.value != null) eval(f.value, scope) else Undefined
            nameFunction(v, key, f.value)
            obj.props[key] = v
        }
    }

    fun nameFunction(v: Any?, name: String, node: Node?) {
        if (v is Closure && v.inferredName == null && v.node.name == null && (node is FuncNode || node is ClassNode)) v.inferredName = name
    }

    // ---------------------------------------------------------------- hoisting
    private fun collectVars(stmts: List<Node>, out: MutableList<String>) {
        for (s in stmts) collectVarsNode(s, out)
    }

    private fun patNames(p: Pat?, out: MutableList<String>) {
        when (p) {
            is PIdent -> out += p.name
            is PArray -> { p.elems.forEach { patNames(it, out) }; patNames(p.rest, out) }
            is PObject -> { p.props.forEach { patNames(it.value, out) }; patNames(p.rest, out) }
            is PDefault -> patNames(p.pat, out)
            is PRest -> patNames(p.pat, out)
            else -> {}
        }
    }

    private fun collectVarsNode(s: Node?, out: MutableList<String>) {
        when (s) {
            is VarDecl -> if (s.kind == "var") s.decls.forEach { patNames(it.first, out) }
            is IfStmt -> { collectVarsNode(s.a, out); collectVarsNode(s.b, out) }
            is ForStmt -> { collectVarsNode(s.init, out); collectVarsNode(s.body, out) }
            is ForInOf -> { if (s.declKind == "var") patNames(s.pat, out); collectVarsNode(s.body, out) }
            is WhileStmt -> collectVarsNode(s.body, out)
            is DoWhile -> collectVarsNode(s.body, out)
            is BlockStmt -> collectVars(s.body, out)
            is LabeledStmt -> collectVarsNode(s.body, out)
            is TryStmt -> { collectVars(s.block, out); s.handler?.let { collectVars(it, out) }; s.finalizer?.let { collectVars(it, out) } }
            is SwitchStmt -> s.cases.forEach { collectVars(it.body, out) }
            is ExportNamed -> collectVarsNode(s.decl, out)
            else -> {}
        }
    }

    fun hoist(stmts: List<Node>, scope: Scope, funcScope: Scope, functionLevel: Boolean) {
        if (functionLevel) {
            val names = ArrayList<String>()
            collectVars(stmts, names)
            for (n in names) if (funcScope.vars[n] == null) funcScope.declare(n, Undefined)
        }
        for (st in stmts) {
            val d = when {
                st is FuncDecl -> st
                st is ExportNamed && st.decl is FuncDecl -> st.decl
                st is ExportDefault && st.expr is FuncDecl && st.expr.fn.name != null -> st.expr
                else -> null
            }
            if (d is FuncDecl && d.fn.name != null) scope.declare(d.fn.name, makeClosure(d.fn, scope))
        }
    }

    // ---------------------------------------------------------------- statements
    fun execBlock(stmts: List<Node>, scope: Scope): Int {
        val inner = Scope(scope)
        hoist(stmts, inner, scope, false)
        for (s in stmts) { val c = exec(s, inner); if (c != NORMAL) return c }
        return NORMAL
    }

    fun execProgram(stmts: List<Node>, scope: Scope): Any? {
        hoist(stmts, scope, scope, true)
        var last: Any? = Undefined
        for (s in stmts) {
            if (s is ExprStmt) { curLine = s.line; last = eval(s.expr, scope) } else { val c = exec(s, scope); if (c == RETURN) return retVal.also { retVal = Undefined } }
        }
        return last
    }

    private fun labelMatches(label: String?, mine: Set<String>?): Boolean = label == null || (mine != null && label in mine)

    fun exec(n: Node, scope: Scope, labels: Set<String>? = null): Int {
        tick()
        curLine = n.line
        when (n) {
            is ExprStmt -> { eval(n.expr, scope); return NORMAL }
            is VarDecl -> {
                for ((pat, init) in n.decls) {
                    if (init == null) {
                        if (n.kind != "var") bindPattern(pat, Undefined, scope, n.kind)
                        continue
                    }
                    val v = eval(init, scope)
                    if (pat is PIdent) nameFunction(v, pat.name, init)
                    bindPattern(pat, v, scope, n.kind)
                }
                return NORMAL
            }
            is ReturnStmt -> { retVal = if (n.arg == null) Undefined else eval(n.arg, scope); return RETURN }
            is IfStmt -> {
                return if (toBool(eval(n.test, scope))) exec(n.a, scope) else if (n.b != null) exec(n.b, scope) else NORMAL
            }
            is BlockStmt -> return execBlock(n.body, scope)
            is FuncDecl -> return NORMAL
            is ClassDecl -> {
                val c = evalClass(n.cls, scope)
                scope.declare(n.cls.name!!, c)
                return NORMAL
            }
            is ForStmt -> return execFor(n, scope, labels)
            is ForInOf -> return execForInOf(n, scope, labels)
            is WhileStmt -> {
                while (toBool(eval(n.test, scope))) {
                    tick()
                    val c = exec(n.body, scope)
                    if (c == BREAK) { if (labelMatches(ctlLabel, labels)) { ctlLabel = null; break }; return c }
                    if (c == CONTINUE) { if (labelMatches(ctlLabel, labels)) { ctlLabel = null; continue }; return c }
                    if (c == RETURN) return c
                }
                return NORMAL
            }
            is DoWhile -> {
                do {
                    tick()
                    val c = exec(n.body, scope)
                    if (c == BREAK) { if (labelMatches(ctlLabel, labels)) { ctlLabel = null; break }; return c }
                    if (c == CONTINUE) { if (labelMatches(ctlLabel, labels)) { ctlLabel = null } else return c }
                    if (c == RETURN) return c
                } while (toBool(eval(n.test, scope)))
                return NORMAL
            }
            is BreakStmt -> { ctlLabel = n.label; return BREAK }
            is ContinueStmt -> { ctlLabel = n.label; return CONTINUE }
            is ThrowStmt -> throw JsThrow(eval(n.arg, scope))
            is TryStmt -> return execTry(n, scope)
            is SwitchStmt -> return execSwitch(n, scope)
            is EmptyStmt -> return NORMAL
            is LabeledStmt -> {
                val set = (labels ?: emptySet()) + n.label
                val c = exec(n.body, scope, set)
                if (c == BREAK && ctlLabel == n.label) { ctlLabel = null; return NORMAL }
                return c
            }
            is ImportDecl -> { doImport(n, scope); return NORMAL }
            is ExportNamed -> {
                val c = exec(n.decl, scope)
                val names = ArrayList<String>()
                when (val d = n.decl) {
                    is VarDecl -> d.decls.forEach { patNames(it.first, names) }
                    is FuncDecl -> d.fn.name?.let { names += it }
                    is ClassDecl -> d.cls.name?.let { names += it }
                    else -> {}
                }
                val ex = exportsObject(scope)
                for (nm in names) ex.props[nm] = scope.lookup(nm)?.value ?: Undefined
                return c
            }
            is ExportDefault -> {
                val e = n.expr
                val v: Any? = when (e) {
                    is FuncDecl -> { val nm = e.fn.name; if (nm != null) scope.lookup(nm)?.value else makeClosure(e.fn, scope) }
                    is ClassDecl -> { val cls = evalClass(e.cls, scope); e.cls.name?.let { scope.declare(it, cls) }; cls }
                    else -> eval(e, scope)
                }
                exportsObject(scope).props["default"] = v
                return NORMAL
            }
            is ExportList -> {
                val ex = exportsObject(scope)
                if (n.from != null) {
                    val m = requireModule(n.from)
                    for ((local, exported) in n.specs) ex.props[exported] = get(m, local)
                } else for ((local, exported) in n.specs) ex.props[exported] = scope.lookup(local)?.value ?: Undefined
                return NORMAL
            }
            is ExportAll -> {
                val m = requireModule(n.from)
                val ex = exportsObject(scope)
                if (n.asName != null) ex.props[n.asName] = m
                else if (m is JsObject) for (k in m.ownKeys()) if (k != "default") ex.props[k] = m.props[k]
                return NORMAL
            }
            else -> throw plainError("Unsupported statement: ${n.javaClass.simpleName}")
        }
    }

    private fun exportsObject(scope: Scope): JsObject {
        val r = scope.lookup("%exports")
        if (r != null && r.value is JsObject) return r.value as JsObject
        val o = newObject()
        global.declare("%exports", o)
        return o
    }

    private fun requireModule(spec: String): Any? {
        val host = moduleHost ?: throw plainError("Cannot find module '$spec' (modules are not available here)")
        return host.require(spec, curFile, this)
    }

    private fun doImport(n: ImportDecl, scope: Scope) {
        val m = requireModule(n.source)
        if (n.default != null) {
            val v = if (m is JsObject && m.props.containsKey("default")) m.props["default"] else if (m is JsObject && m.props["__esModule"] == true) Undefined else m
            scope.declare(n.default, v, false)
        }
        if (n.namespace != null) scope.declare(n.namespace, m, false)
        for ((imported, local) in n.named) {
            val v = if (m is JsObject) get(m, imported) else Undefined
            if (m is JsObject && !hasProperty(m, imported)) throw syntaxError("The requested module '${n.source}' does not provide an export named '$imported'")
            scope.declare(local, v, false)
        }
    }

    private fun execTry(n: TryStmt, scope: Scope): Int {
        var comp = NORMAL
        var pending: Throwable? = null
        try {
            try {
                comp = execBlock(n.block, scope)
            } catch (e: JsThrow) {
                if (n.handler == null) throw e
                comp = runHandler(n, e.value, scope)
            } catch (e: StackOverflowError) {
                if (n.handler == null) throw e
                comp = runHandler(n, makeError("RangeError", "Maximum call stack size exceeded"), scope)
            }
        } catch (t: Throwable) {
            if (n.finalizer == null || t is CoroutineKilled) throw t
            pending = t
        }
        if (n.finalizer != null) {
            val savedRet = retVal
            val fc = execBlock(n.finalizer, scope)
            if (fc != NORMAL) return fc
            retVal = savedRet
        }
        if (pending != null) throw pending
        return comp
    }

    private fun runHandler(n: TryStmt, value: Any?, scope: Scope): Int {
        val inner = Scope(scope)
        if (n.param != null) bindPattern(n.param, value, inner, "let")
        return execBlock(n.handler!!, inner)
    }

    private fun execSwitch(n: SwitchStmt, scope: Scope): Int {
        val d = eval(n.disc, scope)
        val inner = Scope(scope)
        for (c in n.cases) hoist(c.body, inner, scope, false)
        var matched = -1
        for ((i, c) in n.cases.withIndex()) {
            if (c.test != null && strictEq(d, eval(c.test, inner))) { matched = i; break }
        }
        if (matched < 0) matched = n.cases.indexOfFirst { it.test == null }
        if (matched < 0) return NORMAL
        for (i in matched until n.cases.size) {
            for (s in n.cases[i].body) {
                val c = exec(s, inner)
                if (c == BREAK && ctlLabel == null) return NORMAL
                if (c != NORMAL) return c
            }
        }
        return NORMAL
    }

    private fun execFor(n: ForStmt, scope: Scope, labels: Set<String>?): Int {
        var cur = Scope(scope)
        val perIter = n.init is VarDecl && n.init.kind != "var"
        if (n.init != null) exec(n.init, cur)
        while (true) {
            tick()
            if (n.test != null && !toBool(eval(n.test, cur))) break
            val c = exec(n.body, cur)
            if (c == BREAK) { if (labelMatches(ctlLabel, labels)) { ctlLabel = null; break }; return c }
            if (c == CONTINUE) { if (!labelMatches(ctlLabel, labels)) return c; ctlLabel = null }
            if (c == RETURN) return c
            if (perIter) {
                val next = Scope(scope)
                for ((k, r) in cur.vars) next.vars[k] = Ref(r.value, r.mutable)
                cur = next
            }
            if (n.update != null) eval(n.update, cur)
        }
        return NORMAL
    }

    private fun execForInOf(n: ForInOf, scope: Scope, labels: Set<String>?): Int {
        val src = eval(n.iter, scope)
        var result = NORMAL
        val body: (Any?) -> Boolean = { item ->
            val iterScope = Scope(scope)
            bindPattern(n.pat, item, iterScope, n.declKind)
            val c = exec(n.body, iterScope)
            when {
                c == BREAK -> { if (labelMatches(ctlLabel, labels)) { ctlLabel = null } else result = c; false }
                c == CONTINUE -> { if (labelMatches(ctlLabel, labels)) { ctlLabel = null; true } else { result = c; false } }
                c == RETURN -> { result = c; false }
                else -> true
            }
        }
        if (n.isIn) {
            if (src == null || src === Undefined) return NORMAL
            val keys = ArrayList<String>()
            if (src is JsObject) {
                var cur: JsObject? = src
                val seen = HashSet<String>()
                while (cur != null) { for (k in cur.ownKeys()) if (seen.add(k)) keys += k; cur = cur.proto }
            } else if (src is String) for (i in src.indices) keys += i.toString()
            for (k in keys) { tick(); if (!body(k)) break }
        } else {
            iterate(src) { tick(); body(it) }
        }
        return result
    }

    // ---------------------------------------------------------------- patterns
    fun bindPattern(p: Pat, value: Any?, scope: Scope, kind: String?) {
        when (p) {
            is PIdent -> assignName(p.name, value, scope, kind)
            is PMember -> {
                when (val t = p.target) {
                    is Member -> set(eval(t.obj, scope), t.name, value)
                    is Index -> setIndex(eval(t.obj, scope), eval(t.prop, scope), value)
                    else -> throw syntaxError("Invalid assignment target")
                }
            }
            is PDefault -> bindPattern(p.pat, if (value === Undefined) eval(p.def, scope).also { if (p.pat is PIdent) nameFunction(it, p.pat.name, p.def) } else value, scope, kind)
            is PArray -> {
                if (value == null || value === Undefined) throw typeError("${toStr(value)} is not iterable")
                val items = if (p.rest == null) iterTake(value, p.elems.size) else iterToList(value)
                for ((i, e) in p.elems.withIndex()) {
                    if (e == null) continue
                    bindPattern(e, if (i < items.size) items[i] else Undefined, scope, kind)
                }
                if (p.rest != null) bindPattern(p.rest, newArray(if (p.elems.size < items.size) items.subList(p.elems.size, items.size) else emptyList()), scope, kind)
            }
            is PObject -> {
                if (value == null || value === Undefined) {
                    val first = p.props.firstOrNull()?.key
                    val nm = (first as? Lit)?.v
                    throw typeError(if (nm != null) "Cannot destructure property '$nm' of '${toStr(value)}' as it is ${toStr(value)}." else "Cannot destructure '${toStr(value)}' as it is ${toStr(value)}.")
                }
                val used = HashSet<String>()
                for (pp in p.props) {
                    val key = if (pp.computed) propKey(eval(pp.key, scope)) else (pp.key as Lit).v as String
                    used += key
                    bindPattern(pp.value, get(value, key), scope, kind)
                }
                if (p.rest != null) {
                    val rest = newObject()
                    if (value is JsObject) for (k in value.ownKeys()) if (k !in used) rest.props[k] = get(value, k)
                    bindPattern(p.rest, rest, scope, kind)
                }
            }
            is PRest -> bindPattern(p.pat, value, scope, kind)
        }
    }

    private fun assignName(name: String, value: Any?, scope: Scope, kind: String?) {
        when (kind) {
            "let", "param" -> scope.declare(name, value, true)
            "const" -> scope.declare(name, value, false)
            "var" -> { val r = scope.lookup(name); if (r != null) r.value = value else scope.declare(name, value) }
            else -> assignIdent(name, value, scope)
        }
    }

    fun assignIdent(name: String, value: Any?, scope: Scope) {
        val r = scope.lookup(name)
        if (r == null) {
            if (strict) throw referenceError("$name is not defined")
            global.declare(name, value); return
        }
        if (!r.mutable) throw typeError("Assignment to constant variable.")
        r.value = value
    }

    // ---------------------------------------------------------------- classes
    fun evalClass(n: ClassNode, scope: Scope): Closure {
        val parentV = if (n.superClass != null) eval(n.superClass, scope) else null
        if (n.superClass != null && parentV != null && parentV !is JsFunction) throw typeError("Class extends value ${toStr(parentV)} is not a constructor or null")
        val parent = parentV as? JsFunction
        val protoParent: JsObject? = if (n.superClass == null) objectProto else if (parent == null) null else (get(parent, "prototype") as? JsObject)
        val proto = JsObject(protoParent); proto.hidden = true
        val classScope = Scope(scope)
        val ctorMember = n.members.firstOrNull { it.kind == "constructor" }
        val ctorNode = (ctorMember?.value as? FuncNode)
            ?: FuncNode(n.name, emptyList(), emptyList(), null, false, false).also { it.line = n.line }
        val ctorNamed = if (ctorNode.name == n.name) ctorNode else FuncNode(n.name, ctorNode.params, ctorNode.body, ctorNode.exprBody, false, false).also { it.line = ctorNode.line }
        val cls = Closure(parent ?: functionProto, ctorNamed, classScope)
        cls.file = curFile
        cls.isClassCtor = true
        cls.isDerived = n.superClass != null
        cls.isDefaultCtor = ctorMember == null
        cls.parentCtor = parent
        cls.homeObject = proto
        cls.fieldScope = classScope
        cls.props["prototype"] = proto; cls.hide("prototype")
        proto.props["constructor"] = cls
        if (n.name != null) classScope.declare(n.name, cls, false)
        val instanceFields = ArrayList<ClassMember>()
        val staticInits = ArrayList<ClassMember>()
        for (m in n.members) {
            if (m.kind == "constructor") continue
            val target: JsObject = if (m.isStatic) cls else proto
            if (m.kind == "field") { if (m.isStatic) staticInits += m else instanceFields += m; continue }
            val key = if (m.computed) propKey(eval(m.key, classScope)) else (m.key as Lit).v as String
            val fnc = makeClosure(m.value as FuncNode, classScope)
            fnc.homeObject = target
            fnc.inferredName = key
            when (m.kind) {
                "get" -> { val acc = target.props[key] as? Accessor ?: Accessor(null, null).also { target.props[key] = it }; acc.getter = fnc }
                "set" -> { val acc = target.props[key] as? Accessor ?: Accessor(null, null).also { target.props[key] = it }; acc.setter = fnc }
                else -> target.props[key] = fnc
            }
            if (m.isStatic) cls.hide(key)
        }
        cls.fields = instanceFields
        if (staticInits.isNotEmpty()) {
            val ss = Scope(classScope)
            ss.declare("this", cls); ss.vars["%fn"] = Ref(cls)
            for (f in staticInits) {
                val key = if (f.computed) propKey(eval(f.key, ss)) else (f.key as Lit).v as String
                val v = if (f.value != null) eval(f.value, ss) else Undefined
                nameFunction(v, key, f.value)
                cls.props[key] = v
            }
        }
        return cls
    }

    private fun superHome(scope: Scope): Pair<Closure, JsObject?> {
        val fn = scope.lookup("%fn")?.value as? Closure ?: throw syntaxError("'super' keyword unexpected here")
        return fn to fn.homeObject
    }

    private fun evalSuperCall(n: Call, scope: Scope): Any? {
        val (fn, _) = superHome(scope)
        val parent = fn.parentCtor ?: throw syntaxError("'super' keyword unexpected here")
        val nt = scope.lookup("%nt")?.value as? JsFunction ?: fn
        val args = evalArgs(n.args, scope)
        val thisRef = scope.lookup("this")
        if (thisRef != null && thisRef.value !== Uninit) throw referenceError("Super constructor may only be called once")
        val made = parent.construct(this, args, nt)
        if (thisRef != null) thisRef.value = made
        if (made is JsObject) initFields(fn, made)
        return Undefined
    }

    // ---------------------------------------------------------------- expressions
    fun evalArgs(args: List<Node>, scope: Scope): List<Any?> {
        if (args.isEmpty()) return emptyList()
        val out = ArrayList<Any?>(args.size)
        for (a in args) if (a is Spread) out.addAll(iterToList(eval(a.arg, scope))) else out += eval(a, scope)
        return out
    }

    fun describe(n: Node): String = when (n) {
        is Ident -> n.name
        is Member -> describe(n.obj) + "." + n.name
        is Index -> describe(n.obj) + "[...]"
        is Call -> describe(n.callee) + "(...)"
        is ThisExpr -> "this"
        is SuperRef -> "super"
        is OptChain -> describe(n.expr)
        is FuncNode -> "(intermediate value)"
        else -> "(intermediate value)"
    }

    private fun lookupVar(name: String, scope: Scope): Any? {
        val r = scope.lookup(name)
        if (r != null) {
            if (r.value === Uninit) throw referenceError("Cannot access '$name' before initialization")
            return r.value
        }
        if (name == "arguments") {
            var s: Scope? = scope
            while (s != null) { val a = s.args; if (a != null && s.vars.containsKey("this")) return newArray(a); s = s.parent }
        }
        throw referenceError("$name is not defined")
    }

    fun eval(n: Node, scope: Scope): Any? {
        tick()
        when (n) {
            is Lit -> return n.v
            is Ident -> return lookupVar(n.name, scope)
            is Member -> {
                if (n.obj is SuperRef) {
                    val (_, home) = superHome(scope)
                    val thisV = scope.lookup("this")?.value
                    return getFromObject(home?.proto ?: objectProto, n.name, thisV)
                }
                val o = eval(n.obj, scope)
                if (n.optional && (o == null || o === Undefined)) throw OptShort
                curLine = n.line
                return get(o, n.name)
            }
            is Index -> {
                val o = eval(n.obj, scope)
                if (n.optional && (o == null || o === Undefined)) throw OptShort
                val k = eval(n.prop, scope)
                curLine = n.line
                return getIndex(o, k)
            }
            is Call -> return evalCall(n, scope)
            is Binary -> {
                val a = eval(n.l, scope)
                val b = eval(n.r, scope)
                curLine = n.line
                return binaryOp(n.op, a, b)
            }
            is Assign -> return evalAssign(n, scope)
            is Logical -> {
                val a = eval(n.l, scope)
                return when (n.op) {
                    "&&" -> if (toBool(a)) eval(n.r, scope) else a
                    "||" -> if (toBool(a)) a else eval(n.r, scope)
                    else -> if (a == null || a === Undefined) eval(n.r, scope) else a
                }
            }
            is Cond -> return if (toBool(eval(n.test, scope))) eval(n.a, scope) else eval(n.b, scope)
            is Unary -> return evalUnary(n, scope)
            is Update -> return evalUpdate(n, scope)
            is ThisExpr -> {
                val r = scope.lookup("this") ?: return Undefined
                if (r.value === Uninit) throw referenceError("Must call super constructor in derived class before accessing 'this' or returning from derived constructor")
                return r.value
            }
            is TemplateLit -> {
                val sb = StringBuilder(n.quasis[0])
                for (i in n.exprs.indices) { sb.append(toStr(eval(n.exprs[i], scope))); sb.append(n.quasis[i + 1]) }
                return sb.toString()
            }
            is ArrayLit -> {
                val list = ArrayList<Any?>(n.elems.size)
                for (e in n.elems) {
                    if (e == null) list += Undefined
                    else if (e is Spread) list.addAll(iterToList(eval(e.arg, scope)))
                    else list += eval(e, scope)
                }
                return JsArray(arrayProto, list)
            }
            is ObjectLit -> return evalObject(n, scope)
            is FuncNode -> {
                if (n.name != null && !n.isArrow) {
                    val s = Scope(scope)
                    val c = makeClosure(n, s)
                    s.declare(n.name, c)
                    return c
                }
                return makeClosure(n, scope)
            }
            is ClassNode -> return evalClass(n, scope)
            is NewExpr -> {
                val callee = eval(n.callee, scope)
                val args = evalArgs(n.args, scope)
                curLine = n.line
                if (callee !is JsFunction) throw typeError("${describe(n.callee)} is not a constructor")
                return callee.construct(this, args, callee)
            }
            is OptChain -> return try { eval(n.expr, scope) } catch (e: OptShort) { Undefined }
            is Seq -> { var r: Any? = Undefined; for (e in n.list) r = eval(e, scope); return r }
            is AwaitExpr -> return awaitValue(eval(n.arg, scope))
            is YieldExpr -> return evalYield(n, scope)
            is RegexLit -> return makeRegExp(n.pattern, n.flags)
            is Spread -> throw syntaxError("Unexpected spread")
            is SuperRef -> throw syntaxError("'super' keyword unexpected here")
            else -> throw plainError("Unsupported expression: ${n.javaClass.simpleName}")
        }
    }

    fun makeRegExp(pattern: String, flags: String): JsRegExp = try {
        JsRegExp(regexpProto, pattern, flags)
    } catch (e: IllegalArgumentException) { throw syntaxError(e.message ?: "Invalid regular expression") }

    private fun evalCall(n: Call, scope: Scope): Any? {
        val callee = n.callee
        if (callee is SuperRef) return evalSuperCall(n, scope)
        var thisV: Any? = Undefined
        val fnV: Any?
        if (callee is Member) {
            if (callee.obj is SuperRef) {
                val (_, home) = superHome(scope)
                thisV = scope.lookup("this")?.value
                fnV = getFromObject(home?.proto ?: objectProto, callee.name, thisV)
            } else {
                val o = eval(callee.obj, scope)
                if (callee.optional && (o == null || o === Undefined)) throw OptShort
                curLine = callee.line
                thisV = o
                fnV = get(o, callee.name)
            }
        } else if (callee is Index) {
            val o = eval(callee.obj, scope)
            if (callee.optional && (o == null || o === Undefined)) throw OptShort
            thisV = o
            fnV = getIndex(o, eval(callee.prop, scope))
        } else {
            fnV = eval(callee, scope)
        }
        if (n.optional && (fnV == null || fnV === Undefined)) throw OptShort
        val args = evalArgs(n.args, scope)
        curLine = n.line
        if (fnV !is JsFunction) throw typeError("${describe(callee)} is not a function")
        return fnV.call(this, thisV, args)
    }

    private fun evalObject(n: ObjectLit, scope: Scope): Any? {
        val o = newObject()
        for (p in n.props) {
            when (p.kind) {
                "spread" -> {
                    val src = eval(p.value!!, scope)
                    when (src) {
                        is JsArray -> src.list.forEachIndexed { i, v -> o.props[i.toString()] = v }
                        is JsObject -> for (k in src.ownKeys()) o.props[k] = get(src, k)
                        is String -> src.forEachIndexed { i, c -> o.props[i.toString()] = c.toString() }
                        else -> {}
                    }
                }
                "get", "set" -> {
                    val key = if (p.computed) propKey(eval(p.key!!, scope)) else (p.key as Lit).v as String
                    val f = makeClosure(p.value as FuncNode, scope); f.homeObject = o; f.inferredName = key
                    val acc = o.props[key] as? Accessor ?: Accessor(null, null).also { o.props[key] = it }
                    if (p.kind == "get") acc.getter = f else acc.setter = f
                }
                else -> {
                    val key = if (p.computed) propKey(eval(p.key!!, scope)) else (p.key as Lit).v as String
                    val v = eval(p.value!!, scope)
                    if (v is Closure && p.value is FuncNode && !p.value.isArrow && p.value.name == null || (v is Closure && p.value is FuncNode)) { v.homeObject = o }
                    nameFunction(v, key, p.value)
                    o.props[key] = v
                }
            }
        }
        return o
    }

    private fun evalUnary(n: Unary, scope: Scope): Any? {
        when (n.op) {
            "typeof" -> {
                val a = n.arg
                if (a is Ident) { val r = scope.lookup(a.name) ?: return if (a.name == "arguments") "object" else "undefined"; return typeOf(r.value) }
                return typeOf(eval(a, scope))
            }
            "delete" -> {
                val a = n.arg
                return when (a) {
                    is Member -> deleteProp(eval(a.obj, scope), a.name)
                    is Index -> deleteProp(eval(a.obj, scope), propKey(eval(a.prop, scope)))
                    else -> true
                }
            }
        }
        val v = eval(n.arg, scope)
        return when (n.op) {
            "!" -> !toBool(v)
            "-" -> -toNum(v)
            "+" -> toNum(v)
            "~" -> toInt32(v).inv().toDouble()
            "void" -> Undefined
            else -> throw plainError("Unsupported unary operator ${n.op}")
        }
    }

    fun deleteProp(o: Any?, key: String): Boolean {
        if (o is JsObject) {
            if (o.frozen) { if (strict) throw typeError("Cannot delete property '$key' of #<${o.className}>"); return false }
            if (o is JsArray && JsObject.isArrayIndex(key)) { val i = key.toInt(); if (i < o.list.size) o.list[i] = Undefined; return true }
            o.props.remove(key)
        }
        return true
    }

    private fun evalUpdate(n: Update, scope: Scope): Any? {
        val delta = if (n.op == "++") 1.0 else -1.0
        when (val t = n.arg) {
            is Ident -> {
                val r = scope.lookup(t.name) ?: throw referenceError("${t.name} is not defined")
                if (!r.mutable) throw typeError("Assignment to constant variable.")
                val old = toNum(r.value)
                r.value = old + delta
                return if (n.prefix) old + delta else old
            }
            is Member -> {
                val o = eval(t.obj, scope)
                val old = toNum(get(o, t.name))
                set(o, t.name, old + delta)
                return if (n.prefix) old + delta else old
            }
            is Index -> {
                val o = eval(t.obj, scope)
                val k = eval(t.prop, scope)
                val old = toNum(getIndex(o, k))
                setIndex(o, k, old + delta)
                return if (n.prefix) old + delta else old
            }
            else -> throw syntaxError("Invalid left-hand side expression in postfix operation")
        }
    }

    private fun evalAssign(n: Assign, scope: Scope): Any? {
        val t = n.target
        if (n.op == "=") {
            when (t) {
                is PIdent -> { val v = eval(n.value, scope); nameFunction(v, t.name, n.value); assignIdent(t.name, v, scope); return v }
                is PMember -> {
                    when (val m = t.target) {
                        is Member -> { val o = eval(m.obj, scope); val v = eval(n.value, scope); curLine = n.line; set(o, m.name, v); return v }
                        is Index -> { val o = eval(m.obj, scope); val k = eval(m.prop, scope); val v = eval(n.value, scope); curLine = n.line; setIndex(o, k, v); return v }
                        else -> throw syntaxError("Invalid assignment target")
                    }
                }
                else -> { val v = eval(n.value, scope); bindPattern(t as Pat, v, scope, null); return v }
            }
        }
        val op = n.op.dropLast(1)
        when (t) {
            is Ident -> {
                val cur = lookupVar(t.name, scope)
                if (op == "&&" || op == "||" || op == "??") {
                    if (!shouldAssign(op, cur)) return cur
                    val v = eval(n.value, scope); assignIdent(t.name, v, scope); return v
                }
                val v = binaryOp(op, cur, eval(n.value, scope)); assignIdent(t.name, v, scope); return v
            }
            is Member -> {
                val o = eval(t.obj, scope)
                val cur = get(o, t.name)
                if (op == "&&" || op == "||" || op == "??") { if (!shouldAssign(op, cur)) return cur; val v = eval(n.value, scope); set(o, t.name, v); return v }
                val v = binaryOp(op, cur, eval(n.value, scope)); curLine = n.line; set(o, t.name, v); return v
            }
            is Index -> {
                val o = eval(t.obj, scope); val k = eval(t.prop, scope)
                val cur = getIndex(o, k)
                if (op == "&&" || op == "||" || op == "??") { if (!shouldAssign(op, cur)) return cur; val v = eval(n.value, scope); setIndex(o, k, v); return v }
                val v = binaryOp(op, cur, eval(n.value, scope)); curLine = n.line; setIndex(o, k, v); return v
            }
            else -> throw syntaxError("Invalid assignment target")
        }
    }

    private fun shouldAssign(op: String, cur: Any?): Boolean = when (op) {
        "&&" -> toBool(cur)
        "||" -> !toBool(cur)
        else -> cur == null || cur === Undefined
    }

    fun binaryOp(op: String, a: Any?, b: Any?): Any? {
        when (op) {
            "+" -> {
                if (a is Double && b is Double) return a + b
                val pa = toPrimitive(a, "default"); val pb = toPrimitive(b, "default")
                return if (pa is String || pb is String) toStr(pa) + toStr(pb) else toNum(pa) + toNum(pb)
            }
            "-" -> return toNum(a) - toNum(b)
            "*" -> return toNum(a) * toNum(b)
            "/" -> return toNum(a) / toNum(b)
            "%" -> { val x = toNum(a); val y = toNum(b); return if (y == 0.0 || x.isInfinite() || x.isNaN() || y.isNaN()) Double.NaN else if (y.isInfinite()) x else x % y }
            "**" -> return Math.pow(toNum(a), toNum(b))
            "===" -> return strictEq(a, b)
            "!==" -> return !strictEq(a, b)
            "==" -> return looseEq(a, b)
            "!=" -> return !looseEq(a, b)
            "<", ">", "<=", ">=" -> {
                val pa = toPrimitive(a, "number"); val pb = toPrimitive(b, "number")
                if (pa is String && pb is String) {
                    val c = pa.compareTo(pb)
                    return when (op) { "<" -> c < 0; ">" -> c > 0; "<=" -> c <= 0; else -> c >= 0 }
                }
                val x = toNum(pa); val y = toNum(pb)
                return when (op) { "<" -> x < y; ">" -> x > y; "<=" -> x <= y; else -> x >= y }
            }
            "&" -> return (toInt32(a) and toInt32(b)).toDouble()
            "|" -> return (toInt32(a) or toInt32(b)).toDouble()
            "^" -> return (toInt32(a) xor toInt32(b)).toDouble()
            "<<" -> return (toInt32(a) shl (toInt32(b) and 31)).toDouble()
            ">>" -> return (toInt32(a) shr (toInt32(b) and 31)).toDouble()
            ">>>" -> return ((toInt32(a).toLong() and 0xFFFFFFFFL) ushr (toInt32(b) and 31)).toDouble()
            "in" -> return hasProperty(b, propKey(a))
            "instanceof" -> {
                if (b !is JsFunction) throw typeError("Right-hand side of 'instanceof' is not callable")
                if (a !is JsObject) return false
                val protoTarget = get(b, "prototype") as? JsObject ?: return false
                var cur = a.proto
                while (cur != null) { if (cur === protoTarget) return true; cur = cur.proto }
                return false
            }
        }
        throw plainError("Unsupported operator $op")
    }

    // ---------------------------------------------------------------- promises & event loop
    fun newPromise() = JsPromise(promiseProto)

    fun callAsync(fn: Closure, thisV: Any?, args: List<Any?>): JsPromise {
        val p = newPromise()
        Coroutine(this).start {
            try { resolvePromise(p, callClosure(fn, thisV, args, null, null)) } catch (e: JsThrow) { rejectPromise(p, e.value) }
        }
        return p
    }

    fun makeGenerator(fn: Closure, thisV: Any?, args: List<Any?>): JsObject {
        val protoObj = get(fn, "prototype") as? JsObject
        return JsGenerator(protoObj ?: generatorProto, fn, thisV, args).also { if (protoObj != null && protoObj.proto === objectProto) protoObj.proto = generatorProto }
    }

    private fun iterResult(value: Any?, done: Boolean): JsObject {
        val o = newObject(); o.props["value"] = value; o.props["done"] = done; return o
    }

    fun generatorStep(g: JsGenerator, mode: Int, sent: Any?): JsObject {
        if (g.running) throw typeError("Generator is already running")
        if (g.finished) {
            if (mode == 1) throw JsThrow(sent)
            return iterResult(if (mode == 2) sent else Undefined, true)
        }
        g.mode = mode
        if (!g.started) {
            if (mode == 1) { g.finished = true; throw JsThrow(sent) }
            if (mode == 2) { g.finished = true; return iterResult(sent, true) }
            g.started = true
            val co = Coroutine(this); co.tag = g; g.co = co
            g.running = true
            try {
                co.start {
                    try { g.result = callClosure(g.fn, g.thisV, g.args, null, null) }
                    catch (e: GeneratorReturn) { g.result = e.value }
                    catch (e: JsThrow) { g.error = e }
                    g.finished = true
                }
            } finally { g.running = false }
        } else {
            g.running = true
            try { g.co!!.resume(sent, mode == 1) } finally { g.running = false }
        }
        if (g.finished) {
            val err = g.error
            if (err != null) { g.error = null; throw err }
            val r = g.result; g.result = Undefined
            return iterResult(r, true)
        }
        return iterResult(g.yielded, false)
    }

    private fun evalYield(n: YieldExpr, scope: Scope): Any? {
        val co = currentCo
        val g = co?.tag as? JsGenerator ?: throw syntaxError("yield is only valid inside a generator function")
        fun yieldValue(v: Any?): Any? {
            g.yielded = v
            co.yieldOut()
            return when (g.mode) {
                1 -> throw JsThrow(co.resumeValue)
                2 -> throw GeneratorReturn(co.resumeValue)
                else -> co.resumeValue
            }
        }
        val v = if (n.arg != null) eval(n.arg, scope) else Undefined
        if (!n.delegate) return yieldValue(v)
        if (v is JsGenerator) {
            var sent: Any? = Undefined
            while (true) {
                val r = generatorStep(v, 0, sent)
                if (toBool(get(r, "done"))) return get(r, "value")
                sent = yieldValue(get(r, "value"))
            }
        }
        iterate(v) { x -> yieldValue(x); true }
        return Undefined
    }

    /** Takes at most [n] items (so destructuring an infinite generator terminates). */
    fun iterTake(v: Any?, n: Int): ArrayList<Any?> {
        if (v is JsArray) return ArrayList(v.list)
        val out = ArrayList<Any?>()
        if (n <= 0) return out
        iterate(v) { out += it; out.size < n }
        return out
    }

    /** Stops any async bodies still suspended (their promises never settled). */
    fun shutdown() { for (c in liveCos.toList()) c.kill(); liveCos.clear() }

    fun runAsync(body: () -> Any?): JsPromise {
        val p = newPromise()
        try { resolvePromise(p, body()) } catch (e: JsThrow) { rejectPromise(p, e.value) }
        return p
    }

    fun resolvePromise(p: JsPromise, v: Any?) {
        if (p.state != 0) return
        if (v === p) { rejectPromise(p, makeError("TypeError", "Chaining cycle detected for promise")); return }
        if (v is JsPromise) {
            microtasks.addLast { attach(v, PromiseReaction(null, null, null, { resolvePromise(p, it) }, { rejectPromise(p, it) })) }
            return
        }
        if (v is JsObject) {
            val then = try { get(v, "then") } catch (e: JsThrow) { rejectPromise(p, e.value); return }
            if (then is JsFunction) {
                microtasks.addLast {
                    var called = false
                    val res = NativeFunction(functionProto, "", 1, null) { _, _, a -> if (!called) { called = true; resolvePromise(p, a.getOrElse(0) { Undefined }) }; Undefined }
                    val rej = NativeFunction(functionProto, "", 1, null) { _, _, a -> if (!called) { called = true; rejectPromise(p, a.getOrElse(0) { Undefined }) }; Undefined }
                    try { then.call(this, v, listOf(res, rej)) } catch (e: JsThrow) { if (!called) { called = true; rejectPromise(p, e.value) } }
                }
                return
            }
        }
        settle(p, 1, v)
    }

    fun rejectPromise(p: JsPromise, reason: Any?) { if (p.state == 0) settle(p, 2, reason) }

    private fun settle(p: JsPromise, state: Int, value: Any?) {
        p.state = state; p.value = value
        val rs = ArrayList(p.reactions); p.reactions.clear()
        if (state == 2 && rs.isEmpty() && !p.handled) unhandled += p
        for (r in rs) microtasks.addLast { runReaction(r, state, value) }
    }

    private fun attach(p: JsPromise, r: PromiseReaction) {
        p.handled = true; unhandled.remove(p)
        if (p.state == 0) p.reactions += r else { val st = p.state; val v = p.value; microtasks.addLast { runReaction(r, st, v) } }
    }

    private fun runReaction(r: PromiseReaction, state: Int, value: Any?) {
        if (r.nativeFul != null || r.nativeRej != null) {
            if (state == 1) r.nativeFul?.invoke(value) else r.nativeRej?.invoke(value)
            return
        }
        val handler = if (state == 1) r.onFulfilled else r.onRejected
        val result = r.result
        if (handler is JsFunction) {
            try {
                val out = handler.call(this, Undefined, listOf(value))
                if (result != null) resolvePromise(result, out)
            } catch (e: JsThrow) { if (result != null) rejectPromise(result, e.value) }
        } else if (result != null) {
            if (state == 1) resolvePromise(result, value) else rejectPromise(result, value)
        }
    }

    fun promiseThen(p: JsPromise, onF: Any?, onR: Any?): JsPromise {
        val result = newPromise()
        attach(p, PromiseReaction(onF, onR, result))
        return result
    }

    fun thenNative(p: JsPromise, onF: (Any?) -> Unit, onR: (Any?) -> Unit) = attach(p, PromiseReaction(null, null, null, onF, onR))

    fun awaitValue(v: Any?): Any? {
        val co = currentCo
        if (co != null) {
            val pr: JsPromise = if (v is JsPromise) v else newPromise().also { resolvePromise(it, v) }
            thenNative(pr, { co.resume(it, false) }, { co.resume(it, true) })
            co.yieldOut()
            if (co.resumeThrows) throw JsThrow(co.resumeValue)
            return co.resumeValue
        }
        val p: JsPromise = when {
            v is JsPromise -> v
            v is JsObject && get(v, "then") is JsFunction -> newPromise().also { resolvePromise(it, v) }
            else -> return v
        }
        p.handled = true; unhandled.remove(p)
        runLoop(p)
        return when (p.state) {
            1 -> p.value
            2 -> throw JsThrow(p.value)
            else -> throw plainError("await never completed: the promise is still pending and no timers or tasks remain (possible deadlock)")
        }
    }

    private fun drainTasks() {
        do {
            while (ticks.isNotEmpty()) { tick(); ticks.removeFirst().invoke() }
            while (microtasks.isNotEmpty()) { tick(); microtasks.removeFirst().invoke() }
        } while (ticks.isNotEmpty())
    }

    fun runLoop(until: JsPromise?) {
        while (true) {
            tick()
            drainTasks()
            if (until != null && until.state != 0) return
            var ran = false
            // timers phase: everything due at the current virtual time
            while (true) {
                var due: Timer? = null
                for (t in timers) if (t.time <= virtualTime && (due == null || t.time < due.time || (t.time == due.time && t.seq < due.seq))) due = t
                if (due == null) break
                if (++timerRuns > 100_000) throw WatchdogError("Too many timer callbacks (possible runaway setInterval)")
                if (due.interval != null) due.time = virtualTime + maxOf(due.interval, 1.0) else timers.remove(due)
                callFunction(due.fn, Undefined, due.args)
                ran = true
                drainTasks()
                if (until != null && until.state != 0) return
            }
            // check phase: setImmediate callbacks
            if (immediates.isNotEmpty()) {
                val batch = ArrayList(immediates); immediates.clear()
                for (im in batch) {
                    if (++timerRuns > 100_000) throw WatchdogError("Too many timer callbacks (possible runaway setImmediate)")
                    callFunction(im.fn, Undefined, im.args)
                    drainTasks()
                    if (until != null && until.state != 0) return
                }
                continue
            }
            if (ran) continue
            if (timers.isEmpty()) return
            virtualTime = maxOf(virtualTime, timers.minOf { t -> t.time })
        }
    }

    /** Advances virtual time by [ms], running every timer that becomes due (jest.advanceTimersByTime). */
    fun advanceTime(ms: Double) {
        val target = virtualTime + ms
        while (true) {
            drainTasks()
            val next = timers.filter { t -> t.time <= target }.minWithOrNull(compareBy({ t -> t.time }, { t -> t.seq })) ?: break
            virtualTime = maxOf(virtualTime, next.time)
            if (++timerRuns > 100_000) throw WatchdogError("Too many timer callbacks (possible runaway setInterval)")
            if (next.interval != null) next.time = virtualTime + maxOf(next.interval, 1.0) else timers.remove(next)
            callFunction(next.fn, Undefined, next.args)
        }
        virtualTime = target
        drainTasks()
    }

    fun addImmediate(fn: Any?, args: List<Any?>): Int { val id = ++timerId; immediates += Immediate(id, fn, args); return id }

    fun addTimer(fn: Any?, ms: Double, args: List<Any?>, interval: Boolean): Int {
        val d = if (ms.isNaN() || ms < 1) 1.0 else ms
        val id = ++timerId
        timers += Timer(id, virtualTime + d, ++timerSeq, fn, args, if (interval) d else null)
        return id
    }

    fun clearTimer(id: Int) { timers.removeAll { it.id == id }; immediates.removeAll { it.id == id } }

    fun writeOutput(line: String) {
        if (outputChars > 200_000) return
        outputChars += line.length + 1
        output += line
    }

    /** Human-readable description of a thrown value for reports. */
    fun describeThrown(v: Any?): String {
        if (v is JsObject && v.className == "Error") {
            val name = toStr(get(v, "name")); val msg = toStr(get(v, "message"))
            val stack = (v.props["stack"] as? String)?.lineSequence()?.drop(1)?.firstOrNull()?.trim()
            return (if (msg.isEmpty()) name else "$name: $msg") + (if (stack != null) "  ($stack)" else "")
        }
        return Inspect.format(this, v)
    }
}
