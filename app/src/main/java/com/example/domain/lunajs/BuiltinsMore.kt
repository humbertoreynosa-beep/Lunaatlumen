package com.example.domain.lunajs

internal object BuiltinsMore {
    fun install(it: Interp, c: Ctx) {
        installErrors(it, c)
        installCollections(it, c)
        installPromise(it, c)
        installRegExpAndDate(it, c)
        installGlobals(it, c)
    }

    // ------------------------------------------------------------ Errors
    private fun installErrors(it: Interp, c: Ctx) {
        var errorCtor: NativeFunction? = null
        fun build(name: String, proto: JsObject): NativeFunction {
            lateinit var self: NativeFunction
            val construct: (Interp, List<Any?>, JsFunction) -> Any? = { i, args, nt ->
                val protoObj = i.get(nt, "prototype") as? JsObject ?: proto
                val e = JsObject(protoObj); e.className = "Error"
                val msgArg = args.a(0)
                if (msgArg !== Undefined) { e.props["message"] = i.toStr(msgArg); e.hide("message") }
                val opts = args.a(1)
                if (opts is JsObject && i.hasProperty(opts, "cause")) { e.props["cause"] = i.get(opts, "cause"); e.hide("cause") }
                val msg = i.toStr(i.get(e, "message"))
                val nm = if (nt is Closure && nt.fname.isNotEmpty()) nt.fname else i.toStr(i.get(e, "name"))
                e.props["stack"] = (if (msg.isEmpty()) nm else "$nm: $msg") + i.stackTrace(); e.hide("stack")
                e
            }
            self = c.ctor(name, proto, 1, construct) { i, _, args -> construct(i, args, self) } as NativeFunction
            proto.props["name"] = name; proto.props["message"] = ""
            i0(it, name, proto)
            return self
        }
        errorCtor = build("Error", it.errorProto)
        c.def(it.errorProto, "toString") { i, t, _ ->
            val nm = i.toStr(i.get(t, "name")); val msg = i.toStr(i.get(t, "message"))
            if (msg.isEmpty()) nm else if (nm.isEmpty()) msg else "$nm: $msg"
        }
        c.def(errorCtor, "captureStackTrace", 1) { _, _, _ -> Undefined }
        for (n in listOf("TypeError", "RangeError", "SyntaxError", "ReferenceError", "EvalError", "URIError")) {
            val p = JsObject(it.errorProto); p.hidden = true
            val ctor = build(n, p)
            ctor.proto = errorCtor
        }
        val aggProto = JsObject(it.errorProto); aggProto.hidden = true
        val agg = build("AggregateError", aggProto); agg.proto = errorCtor
    }

    private fun i0(it: Interp, name: String, proto: JsObject) { it.errorProtos[name] = proto }

    // ------------------------------------------------------------ Map / Set
    private fun installCollections(it: Interp, c: Ctx) {
        fun mapOf(i: Interp, t: Any?, set: Boolean): JsMap {
            val m = t as? JsMap
            if (m == null || m.isSet != set) throw i.typeError("Method ${if (set) "Set" else "Map"}.prototype method called on incompatible receiver ${Inspect.format(i, t, false)}")
            return m
        }
        for (isSet in listOf(false, true)) {
            val names = if (isSet) listOf("Set", "WeakSet") else listOf("Map", "WeakMap")
            for ((idx, name) in names.withIndex()) {
                val proto = if (idx == 0) (if (isSet) it.setProto else it.mapProto) else JsObject(it.objectProto).also { p -> p.hidden = true }
                val construct: (Interp, List<Any?>, JsFunction) -> Any? = { i, args, nt ->
                    val m = JsMap(i.get(nt, "prototype") as? JsObject ?: proto, isSet)
                    val src = args.a(0)
                    if (src != null && src !== Undefined) i.iterate(src) { e ->
                        if (isSet) m.map[JsMap.norm(e)] = e
                        else { if (e !is JsObject) throw i.typeError("Iterator value ${i.toStr(e)} is not an entry object"); m.map[JsMap.norm(i.getIndex(e, 0.0))] = i.getIndex(e, 1.0) }
                        true
                    }
                    m
                }
                c.ctor(name, proto, 0, construct) { i, _, _ -> throw i.typeError("Constructor $name requires 'new'") }
                c.def(proto, "has", 1) { i, t, a -> mapOf(i, t, isSet).map.containsKey(JsMap.norm(a.a(0))) }
                c.def(proto, "delete", 1) { i, t, a -> val m = mapOf(i, t, isSet).map; val k = JsMap.norm(a.a(0)); val had = m.containsKey(k); m.remove(k); had }
                c.def(proto, "clear") { i, t, _ -> mapOf(i, t, isSet).map.clear(); Undefined }
                c.getter(proto, "size") { i, t -> mapOf(i, t, isSet).map.size.toDouble() }
                if (isSet) {
                    c.def(proto, "add", 1) { i, t, a -> mapOf(i, t, true).map[JsMap.norm(a.a(0))] = a.a(0); t }
                    c.def(proto, "forEach", 1) { i, t, a -> for (k in mapOf(i, t, true).map.keys.toList()) i.callFunction(a.a(0), a.a(1), listOf(k, k, t)); Undefined }
                    c.def(proto, "values") { i, t, _ -> i.newIter(mapOf(i, t, true).map.keys.toList()) }
                    c.def(proto, "keys") { i, t, _ -> i.newIter(mapOf(i, t, true).map.keys.toList()) }
                    c.def(proto, "@@iterator") { i, t, _ -> i.newIter(mapOf(i, t, true).map.keys.toList()) }
                    c.def(proto, "entries") { i, t, _ -> i.newIter(mapOf(i, t, true).map.keys.map { k -> i.newArray(listOf(k, k)) }) }
                } else {
                    c.def(proto, "get", 1) { i, t, a -> val m = mapOf(i, t, false).map; val k = JsMap.norm(a.a(0)); if (m.containsKey(k)) m[k] else Undefined }
                    c.def(proto, "set", 2) { i, t, a -> mapOf(i, t, false).map[JsMap.norm(a.a(0))] = a.a(1); t }
                    c.def(proto, "forEach", 1) { i, t, a -> for ((k, v) in mapOf(i, t, false).map.entries.toList()) i.callFunction(a.a(0), a.a(1), listOf(v, k, t)); Undefined }
                    c.def(proto, "keys") { i, t, _ -> i.newIter(mapOf(i, t, false).map.keys.toList()) }
                    c.def(proto, "values") { i, t, _ -> i.newIter(mapOf(i, t, false).map.values.toList()) }
                    c.def(proto, "@@iterator") { i, t, _ -> i.newIter(mapOf(i, t, false).map.entries.map { e -> i.newArray(listOf(e.key, e.value)) }) }
                    c.def(proto, "entries") { i, t, _ -> i.newIter(mapOf(i, t, false).map.entries.map { e -> i.newArray(listOf(e.key, e.value)) }) }
                }
            }
        }
        val mapCtor = it.global.lookup("Map")!!.value as JsFunction
        c.def(mapCtor, "groupBy", 2) { i, _, a ->
            val out = JsMap(i.mapProto, false); var idx = 0
            i.iterate(a.a(0)) { v -> val k = JsMap.norm(i.callFunction(a.a(1), Undefined, listOf(v, (idx++).toDouble()))); (out.map.getOrPut(k) { i.newArray() } as JsArray).list += v; true }
            out
        }
    }

    // ------------------------------------------------------------ Promise
    private fun installPromise(it: Interp, c: Ctx) {
        val proto = it.promiseProto
        val construct: (Interp, List<Any?>, JsFunction) -> Any? = { i, args, nt ->
            val exec = args.a(0) as? JsFunction ?: throw i.typeError("Promise resolver ${Inspect.format(i, args.a(0), false)} is not a function")
            val p = JsPromise(i.get(nt, "prototype") as? JsObject ?: proto)
            val res = c.fn("resolve", 1) { ii, _, a -> ii.resolvePromise(p, a.a(0)); Undefined }
            val rej = c.fn("reject", 1) { ii, _, a -> ii.rejectPromise(p, a.a(0)); Undefined }
            try { exec.call(i, Undefined, listOf(res, rej)) } catch (e: JsThrow) { i.rejectPromise(p, e.value) }
            p
        }
        val pc = c.ctor("Promise", proto, 1, construct) { i, _, _ -> throw i.typeError("Promise constructor cannot be invoked without 'new'") }
        fun asPromise(i: Interp, v: Any?): JsPromise = if (v is JsPromise) v else i.newPromise().also { p -> i.resolvePromise(p, v) }
        c.def(pc, "resolve", 1) { i, _, a -> asPromise(i, a.a(0)) }
        c.def(pc, "reject", 1) { i, _, a -> i.newPromise().also { p -> i.rejectPromise(p, a.a(0)) } }
        c.def(proto, "then", 2) { i, t, a -> i.promiseThen(t as? JsPromise ?: throw i.typeError("Promise.prototype.then called on incompatible receiver"), a.a(0), a.a(1)) }
        c.def(proto, "catch", 1) { i, t, a -> i.promiseThen(t as JsPromise, Undefined, a.a(0)) }
        c.def(proto, "finally", 1) { i, t, a ->
            val f = a.a(0)
            if (f !is JsFunction) i.promiseThen(t as JsPromise, f, f) else {
                val onF = c.fn("", 1) { ii, _, v -> val r = f.call(ii, Undefined, emptyList()); if (r is JsPromise) ii.promiseThen(r, c.fn("", 0) { _, _, _ -> v.a(0) }, Undefined) else v.a(0) }
                val onR = c.fn("", 1) { ii, _, v -> val r = f.call(ii, Undefined, emptyList()); if (r is JsPromise) ii.promiseThen(r, c.fn("", 0) { _, _, _ -> throw JsThrow(v.a(0)) }, Undefined) else throw JsThrow(v.a(0)) }
                i.promiseThen(t as JsPromise, onF, onR)
            }
        }
        c.def(pc, "all", 1) { i, _, a ->
            val result = i.newPromise(); val items = i.iterToList(a.a(0)); val values = ArrayList<Any?>(items.map { Undefined }); var remaining = items.size
            if (items.isEmpty()) i.resolvePromise(result, i.newArray())
            items.forEachIndexed { idx, x -> i.thenNative(asPromise(i, x), { v -> values[idx] = v; if (--remaining == 0) i.resolvePromise(result, i.newArray(values)) }, { e -> i.rejectPromise(result, e) }) }
            result
        }
        c.def(pc, "allSettled", 1) { i, _, a ->
            val result = i.newPromise(); val items = i.iterToList(a.a(0)); val values = ArrayList<Any?>(items.map { Undefined }); var remaining = items.size
            if (items.isEmpty()) i.resolvePromise(result, i.newArray())
            items.forEachIndexed { idx, x ->
                i.thenNative(asPromise(i, x), { v -> values[idx] = i.newObject().also { o -> o.props["status"] = "fulfilled"; o.props["value"] = v }; if (--remaining == 0) i.resolvePromise(result, i.newArray(values)) },
                    { e -> values[idx] = i.newObject().also { o -> o.props["status"] = "rejected"; o.props["reason"] = e }; if (--remaining == 0) i.resolvePromise(result, i.newArray(values)) })
            }
            result
        }
        c.def(pc, "race", 1) { i, _, a -> val result = i.newPromise(); i.iterToList(a.a(0)).forEach { x -> i.thenNative(asPromise(i, x), { v -> i.resolvePromise(result, v) }, { e -> i.rejectPromise(result, e) }) }; result }
        c.def(pc, "any", 1) { i, _, a ->
            val result = i.newPromise(); val items = i.iterToList(a.a(0)); var remaining = items.size
            if (items.isEmpty()) i.rejectPromise(result, i.makeError("AggregateError", "All promises were rejected"))
            items.forEach { x -> i.thenNative(asPromise(i, x), { v -> i.resolvePromise(result, v) }, { _ -> if (--remaining == 0) i.rejectPromise(result, i.makeError("AggregateError", "All promises were rejected")) }) }
            result
        }
    }

    // ------------------------------------------------------------ RegExp / Date / Symbol
    private fun installRegExpAndDate(it: Interp, c: Ctx) {
        val rp = it.regexpProto
        val rc = c.ctor("RegExp", rp, 2, { i, a, _ ->
            val p = a.a(0)
            if (p is JsRegExp) i.makeRegExp(p.source, if (a.a(1) === Undefined) p.flags else i.toStr(a.a(1)))
            else i.makeRegExp(if (p === Undefined) "(?:)" else i.toStr(p), if (a.a(1) === Undefined) "" else i.toStr(a.a(1)))
        }) { i, _, a -> val p = a.a(0); if (p is JsRegExp && a.a(1) === Undefined) p else i.makeRegExp(if (p === Undefined) "(?:)" else i.toStr(p), if (a.a(1) === Undefined) "" else i.toStr(a.a(1))) }
        c.def(rc, "escape", 1) { i, _, a -> i.toStr(a.a(0)).replace(Regex("[\\\\^$.*+?()\\[\\]{}|/]")) { m -> "\\" + m.value } }
        fun rx(i: Interp, t: Any?): JsRegExp = t as? JsRegExp ?: throw i.typeError("RegExp method called on incompatible receiver")
        c.def(rp, "test", 1) { i, t, a -> BuiltinsCore.regexExec(i, rx(i, t), i.toStr(a.a(0))) != null }
        c.def(rp, "exec", 1) { i, t, a -> BuiltinsCore.regexExec(i, rx(i, t), i.toStr(a.a(0))) }
        c.def(rp, "toString") { i, t, _ -> "/${rx(i, t).source}/${rx(i, t).flags}" }
        c.getter(rp, "source") { i, t -> rx(i, t).source }
        c.getter(rp, "flags") { i, t -> rx(i, t).flags }
        c.getter(rp, "global") { i, t -> rx(i, t).global }
        c.getter(rp, "ignoreCase") { i, t -> 'i' in rx(i, t).flags }
        c.getter(rp, "multiline") { i, t -> 'm' in rx(i, t).flags }

        val dp = it.dateProto
        fun dt(i: Interp, t: Any?): JsDate = t as? JsDate ?: throw i.typeError("this is not a Date object.")
        fun cal(ms: Double): java.util.Calendar = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).also { k -> k.timeInMillis = ms.toLong() }
        val base = System.currentTimeMillis().toDouble()
        fun nowMs(i: Interp) = Math.floor(base + i.virtualTime)
        val dc = c.ctor("Date", dp, 7, { i, a, nt ->
            val proto = i.get(nt, "prototype") as? JsObject ?: dp
            val ms: Double = when {
                a.isEmpty() -> nowMs(i)
                a.size == 1 && a[0] is Double -> a[0] as Double
                a.size == 1 && a[0] is JsDate -> (a[0] as JsDate).time
                a.size == 1 -> Builtins.parseDate(i.toStr(a[0]))
                else -> {
                    val k = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")); k.clear()
                    k.set(i.toNum(a[0]).toInt(), i.toNum(a.a(1)).toInt(), if (a.size > 2) i.toNum(a[2]).toInt() else 1,
                        if (a.size > 3) i.toNum(a[3]).toInt() else 0, if (a.size > 4) i.toNum(a[4]).toInt() else 0, if (a.size > 5) i.toNum(a[5]).toInt() else 0)
                    k.set(java.util.Calendar.MILLISECOND, if (a.size > 6) i.toNum(a[6]).toInt() else 0)
                    k.timeInMillis.toDouble()
                }
            }
            JsDate(proto, ms)
        }) { i, _, _ -> Builtins.isoString(nowMs(i)) }
        c.def(dc, "now") { i, _, _ -> nowMs(i) }
        c.def(dc, "parse", 1) { i, _, a -> Builtins.parseDate(i.toStr(a.a(0))) }
        c.def(dc, "UTC", 7) { i, _, a -> val k = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")); k.clear(); k.set(i.toNum(a.a(0)).toInt(), i.toNum(a.a(1)).toInt(), if (a.size > 2) i.toNum(a[2]).toInt() else 1, if (a.size > 3) i.toNum(a[3]).toInt() else 0, if (a.size > 4) i.toNum(a[4]).toInt() else 0, if (a.size > 5) i.toNum(a[5]).toInt() else 0); k.timeInMillis.toDouble() }
        for (n in listOf("getTime", "valueOf")) c.def(dp, n) { i, t, _ -> dt(i, t).time }
        c.def(dp, "getTimezoneOffset") { _, _, _ -> 0.0 }
        c.def(dp, "setTime", 1) { i, t, a -> dt(i, t).time = i.toNum(a.a(0)); dt(i, t).time }
        fun comp(name: String, field: Int, adj: Int = 0) { for (n in listOf("get$name", "getUTC$name")) c.def(dp, n) { i, t, _ -> val d = dt(i, t); if (d.time.isNaN()) Double.NaN else (cal(d.time).get(field) + adj).toDouble() } }
        comp("FullYear", java.util.Calendar.YEAR); comp("Month", java.util.Calendar.MONTH); comp("Date", java.util.Calendar.DAY_OF_MONTH)
        comp("Day", java.util.Calendar.DAY_OF_WEEK, -1); comp("Hours", java.util.Calendar.HOUR_OF_DAY); comp("Minutes", java.util.Calendar.MINUTE)
        comp("Seconds", java.util.Calendar.SECOND); comp("Milliseconds", java.util.Calendar.MILLISECOND)
        for (n in listOf("toISOString", "toJSON")) c.def(dp, n) { i, t, _ -> val d = dt(i, t); if (d.time.isNaN()) { if (n == "toJSON") null else throw i.rangeError("Invalid time value") } else Builtins.isoString(d.time) }
        for (n in listOf("toString", "toUTCString", "toDateString", "toLocaleDateString", "toLocaleString", "toLocaleTimeString")) c.def(dp, n) { i, t, _ -> Builtins.isoString(dt(i, t).time) }
    }

    // ------------------------------------------------------------ globals
    private fun deepClone(it: Interp, v: Any?, seen: java.util.IdentityHashMap<Any, Any?>): Any? {
        if (v !is JsObject) return v
        seen[v]?.let { return it }
        return when (v) {
            is JsFunction -> throw it.makeError("Error", "function could not be cloned").let { e -> JsThrow(e) }
            is JsArray -> { val out = it.newArray(); seen[v] = out; v.list.forEach { x -> out.list += deepClone(it, x, seen) }; out }
            is JsMap -> { val out = JsMap(if (v.isSet) it.setProto else it.mapProto, v.isSet); seen[v] = out; for ((k, x) in v.map) out.map[deepClone(it, k, seen)] = deepClone(it, x, seen); out }
            is JsDate -> JsDate(it.dateProto, v.time)
            else -> { val out = it.newObject(); seen[v] = out; for (k in v.ownKeys()) out.props[k] = deepClone(it, it.get(v, k), seen); out }
        }
    }

    private fun installGlobals(it: Interp, c: Ctx) {
        val g = it.global
        // Symbol (string-backed)
        val sym = c.ctor("Symbol", JsObject(it.objectProto).also { p -> p.hidden = true }, 0, null) { i, _, a -> "@@sym:${if (a.a(0) === Undefined) "" else i.toStr(a.a(0))}:${++i.symbolCounter}" }
        sym.props["iterator"] = "@@iterator"; sym.props["asyncIterator"] = "@@asyncIterator"; sym.props["hasInstance"] = "@@hasInstance"; sym.props["toPrimitive"] = "@@toPrimitive"; sym.props["toStringTag"] = "@@toStringTag"
        listOf("iterator", "asyncIterator", "hasInstance", "toPrimitive", "toStringTag").forEach { k -> sym.hide(k) }
        c.def(sym, "for", 1) { i, _, a -> "@@sym:${i.toStr(a.a(0))}:for" }

        // console
        val console = c.namespace("console")
        var indent = ""
        fun fmtArgs(i: Interp, a: List<Any?>): String {
            if (a.isEmpty()) return ""
            val first = a[0]
            val parts = ArrayList<String>()
            var rest = a.drop(1)
            if (first is String && '%' in first) {
                val sb = StringBuilder(); var k = 0; var ai = 0
                while (k < first.length) {
                    val ch = first[k]
                    if (ch == '%' && k + 1 < first.length) {
                        val n = first[k + 1]
                        when {
                            n == '%' -> { sb.append('%'); k += 2; continue }
                            n in "sdifjoOc" -> {
                                if (ai >= rest.size) { sb.append(ch).append(n); k += 2; continue }
                                val v = rest[ai++]
                                sb.append(when (n) {
                                    's' -> if (v is String) v else if (v is JsObject && v !is JsFunction) Inspect.format(i, v, false) else i.toStr(v)
                                    'd', 'i' -> if (v is JsObject) "NaN" else i.toNum(v).let { d -> if (n == 'i') (if (d.isNaN()) "NaN" else i.numToStr(Math.floor(Math.abs(d)) * Math.signum(d))) else i.numToStr(d) }
                                    'f' -> i.numToStr(i.toNum(v))
                                    'j' -> i.toStr(Json.stringify(i, v, Undefined, Undefined))
                                    'c' -> ""
                                    else -> Inspect.format(i, v, false)
                                })
                                k += 2; continue
                            }
                        }
                    }
                    sb.append(ch); k++
                }
                parts += sb.toString(); rest = rest.drop(ai)
            } else parts += Inspect.format(i, first, true)
            for (x in rest) parts += Inspect.format(i, x, true)
            return parts.joinToString(" ")
        }
        it.formatLog = { a -> fmtArgs(it, a) }
        fun emit(i: Interp, prefix: String, a: List<Any?>) { val text = fmtArgs(i, a); text.split("\n").forEach { line -> i.writeOutput(prefix + indent + line) } }
        for (n in listOf("log", "info", "debug")) c.def(console, n) { i, _, a -> emit(i, "", a); Undefined }
        for (n in listOf("error", "warn")) c.def(console, n) { i, _, a -> emit(i, "stderr: ", a); Undefined }
        c.def(console, "group") { i, _, a -> if (a.isNotEmpty()) emit(i, "", a); indent += "  "; Undefined }
        c.def(console, "groupEnd") { _, _, _ -> indent = indent.dropLast(2); Undefined }
        c.def(console, "assert") { i, _, a -> if (!i.toBool(a.a(0))) emit(i, "stderr: ", listOf("Assertion failed" + if (a.size > 1) ": " + fmtArgs(i, a.drop(1)) else "")); Undefined }
        c.def(console, "dir") { i, _, a -> emit(i, "", listOf(a.a(0))); Undefined }
        c.def(console, "table") { i, _, a -> emit(i, "", listOf(a.a(0))); Undefined }
        for (n in listOf("time", "timeEnd", "timeLog", "trace", "count")) c.def(console, n) { _, _, _ -> Undefined }

        // timers
        g.declare("setTimeout", c.fn("setTimeout", 2) { i, _, a -> i.addTimer(a.a(0), i.toNum(a.a(1)).let { d -> if (d.isNaN()) 0.0 else d }, a.drop(2), false).toDouble() })
        g.declare("setInterval", c.fn("setInterval", 2) { i, _, a -> i.addTimer(a.a(0), i.toNum(a.a(1)).let { d -> if (d.isNaN()) 0.0 else d }, a.drop(2), true).toDouble() })
        g.declare("setImmediate", c.fn("setImmediate", 1) { i, _, a -> i.addImmediate(a.a(0), a.drop(1)).toDouble() })
        for (n in listOf("clearTimeout", "clearInterval", "clearImmediate")) g.declare(n, c.fn(n, 1) { i, _, a -> (a.a(0) as? Double)?.let { d -> i.clearTimer(d.toInt()) }; Undefined })
        g.declare("queueMicrotask", c.fn("queueMicrotask", 1) { i, _, a -> val f = a.a(0); i.microtasks.addLast { i.callFunction(f, Undefined, emptyList()) }; Undefined })
        g.declare("structuredClone", c.fn("structuredClone", 1) { i, _, a -> deepClone(i, a.a(0), java.util.IdentityHashMap()) })

        // URI helpers
        fun enc(s: String, keep: String): String {
            val sb = StringBuilder()
            for (b in s.toByteArray(Charsets.UTF_8)) {
                val ch = (b.toInt() and 0xFF).toChar()
                if (ch.isLetterOrDigit() && ch.code < 128 || ch in keep) sb.append(ch) else sb.append(String.format("%%%02X", b.toInt() and 0xFF))
            }
            return sb.toString()
        }
        g.declare("encodeURIComponent", c.fn("encodeURIComponent", 1) { i, _, a -> enc(i.toStr(a.a(0)), "-_.!~*'()") })
        g.declare("encodeURI", c.fn("encodeURI", 1) { i, _, a -> enc(i.toStr(a.a(0)), "-_.!~*'();/?:@&=+$,#") })
        val dec = c.fn("decodeURIComponent", 1) { i, _, a -> try { java.net.URLDecoder.decode(i.toStr(a.a(0)).replace("+", "%2B"), "UTF-8") } catch (e: Exception) { throw JsThrow(i.makeError("URIError", "URI malformed")) } }
        g.declare("decodeURIComponent", dec); g.declare("decodeURI", dec)

        // generator prototype
        val gp = it.generatorProto
        fun gen(i: Interp, t: Any?): JsGenerator = t as? JsGenerator ?: throw i.typeError("next method called on incompatible receiver ${Inspect.format(i, t, false)}")
        c.def(gp, "next", 1) { i, t, a -> i.generatorStep(gen(i, t), 0, a.a(0)) }
        c.def(gp, "throw", 1) { i, t, a -> i.generatorStep(gen(i, t), 1, a.a(0)) }
        c.def(gp, "return", 1) { i, t, a -> i.generatorStep(gen(i, t), 2, a.a(0)) }
        c.def(gp, "@@iterator") { _, t, _ -> t }
        val ip = it.iteratorProto
        c.def(ip, "next") { i, t, _ ->
            val iter = t as? JsIter ?: throw i.typeError("next method called on incompatible receiver")
            val r = i.newObject()
            if (iter.source.hasNext()) { r.props["value"] = iter.source.next(); r.props["done"] = false } else { r.props["value"] = Undefined; r.props["done"] = true }
            r
        }
        c.def(ip, "@@iterator") { _, t, _ -> t }
        c.def(ip, "toArray") { i, t, _ -> i.newArray(i.iterToList(t)) }

        // process / performance / globalThis
        val process = c.namespace("process")
        process.props["argv"] = it.newArray(listOf("node", "script")); process.props["env"] = it.newObject(); process.props["platform"] = "luna"; process.props["version"] = "v0.0.0-lunajs"
        process.props["exitCode"] = Undefined
        c.def(process, "exit") { i, _, a -> throw ExitSignal(if (a.a(0) === Undefined) 0 else i.toNum(a.a(0)).toInt()) }
        c.def(process, "cwd") { _, _, _ -> "/" }
        c.def(process, "nextTick", 1) { i, _, a -> val f = a.a(0); val rest = a.drop(1); i.ticks.addLast { i.callFunction(f, Undefined, rest) }; Undefined }
        c.def(process, "hrtime") { i, _, _ -> i.newArray(listOf(Math.floor(i.virtualTime / 1000), (i.virtualTime % 1000) * 1e6)) }
        val stdout = JsObject(it.objectProto); process.props["stdout"] = stdout
        c.def(stdout, "write", 1) { i, _, a -> i.toStr(a.a(0)).trimEnd('\n').split("\n").forEach { l -> i.writeOutput(l) }; true }
        val perf = c.namespace("performance")
        c.def(perf, "now") { i, _, _ -> i.virtualTime + (System.nanoTime() % 1_000_000_000L) / 1e6 }
        val gt = JsObject(it.objectProto); gt.hidden = false
        g.declare("globalThis", gt)
        for (n in listOf("Object", "Array", "String", "Number", "Boolean", "Math", "JSON", "Promise", "Map", "Set", "Date", "RegExp", "Error", "Symbol", "console", "process"))
            g.lookup(n)?.let { r -> gt.props[n] = r.value; gt.hide(n) }
    }
}
