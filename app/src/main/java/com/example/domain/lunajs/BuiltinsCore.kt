package com.example.domain.lunajs

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.floor

typealias Impl = (Interp, Any?, List<Any?>) -> Any?

internal fun List<Any?>.a(i: Int): Any? = if (i < size) this[i] else Undefined

class Ctx(val it: Interp) {
    fun fn(name: String, arity: Int = 0, impl: Impl) = NativeFunction(it.functionProto, name, arity, null, impl)
    fun def(o: JsObject, name: String, arity: Int = 0, impl: Impl) { o.props[name] = fn(name, arity, impl); o.hide(name) }
    fun getter(o: JsObject, name: String, impl: (Interp, Any?) -> Any?) { o.props[name] = Accessor(fn(name, 0) { i, t, _ -> impl(i, t) }, null); o.hide(name) }
    fun namespace(name: String): JsObject { val o = JsObject(it.objectProto); o.hidden = true; it.global.declare(name, o); return o }
    fun ctor(
        name: String, proto: JsObject, arity: Int,
        construct: ((Interp, List<Any?>, JsFunction) -> Any?)?, call: Impl
    ): NativeFunction {
        val c = NativeFunction(it.functionProto, name, arity, construct, call)
        c.props["prototype"] = proto; c.hide("prototype")
        proto.props["constructor"] = c
        it.global.declare(name, c)
        return c
    }
}

object Builtins {
    fun install(it: Interp) {
        val c = Ctx(it)
        BuiltinsCore.install(it, c)
        BuiltinsMore.install(it, c)
    }

    private fun sdf(pattern: String): java.text.SimpleDateFormat =
        java.text.SimpleDateFormat(pattern, java.util.Locale.US).also { it.timeZone = java.util.TimeZone.getTimeZone("UTC") }

    fun isoString(ms: Double): String = if (ms.isNaN()) "Invalid Date" else sdf("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").format(java.util.Date(ms.toLong()))

    fun parseDate(s: String): Double {
        val t = s.trim()
        val patterns = listOf("yyyy-MM-dd'T'HH:mm:ss.SSSX", "yyyy-MM-dd'T'HH:mm:ssX", "yyyy-MM-dd'T'HH:mm:ss.SSS", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm", "yyyy-MM-dd", "yyyy-MM", "yyyy")
        for (p in patterns) {
            try {
                val f = sdf(p); f.isLenient = false
                val pos = java.text.ParsePosition(0)
                val d = f.parse(t, pos)
                if (d != null && pos.index == t.length) return d.time.toDouble()
            } catch (_: Exception) {}
        }
        return Double.NaN
    }
}

internal object BuiltinsCore {
    private fun toObjKeys(it: Interp, v: Any?): List<String> = when (v) {
        null, Undefined -> throw it.typeError("Cannot convert undefined or null to object")
        is JsObject -> v.ownKeys()
        is String -> v.indices.map { i -> i.toString() }
        else -> emptyList()
    }

    private fun relIndex(it: Interp, v: Any?, len: Int, default: Int): Int {
        if (v === Undefined) return default
        val d = it.toNum(v)
        if (d.isNaN()) return 0
        val r = if (d < 0) maxOf(len + d, 0.0) else minOf(d, len.toDouble())
        return if (r.isInfinite()) (if (r > 0) len else 0) else r.toInt()
    }

    fun install(it: Interp, c: Ctx) {
        installObject(it, c)
        installFunction(it, c)
        installArray(it, c)
        installString(it, c)
        installNumberAndMath(it, c)
        installJson(it, c)
    }

    // ------------------------------------------------------------ Object
    private fun installObject(it: Interp, c: Ctx) {
        val proto = it.objectProto
        val obj = c.ctor("Object", proto, 1, { _, args, _ -> if (args.a(0) is JsObject) args.a(0) else it.newObject() }) { _, _, args ->
            val v = args.a(0); if (v == null || v === Undefined) it.newObject() else v
        }
        c.def(proto, "hasOwnProperty", 1) { i, t, a -> val k = i.propKey(a.a(0)); if (t is JsObject) t.hasOwn(k) else if (t is String) (k == "length" || (JsObject.isArrayIndex(k) && k.toLong() < t.length)) else false }
        c.def(proto, "isPrototypeOf", 1) { _, t, a -> var p = (a.a(0) as? JsObject)?.proto; var r = false; while (p != null) { if (p === t) { r = true; break }; p = p.proto }; r }
        c.def(proto, "propertyIsEnumerable", 1) { i, t, a -> t is JsObject && i.propKey(a.a(0)) in t.ownKeys() }
        c.def(proto, "valueOf") { _, t, _ -> t }
        c.def(proto, "toLocaleString") { i, t, _ -> i.toStr(t) }
        c.def(proto, "toString") { i, t, _ ->
            when {
                t === Undefined -> "[object Undefined]"
                t == null -> "[object Null]"
                t is JsArray -> "[object Array]"
                t is JsFunction -> "[object Function]"
                t is JsGenerator -> "[object Generator]"
                t is JsObject && t.className in setOf("Error", "Date", "Map", "Set", "Promise", "RegExp") -> "[object ${t.className}]"
                t is String -> "[object String]"
                t is Double -> "[object Number]"
                t is Boolean -> "[object Boolean]"
                else -> "[object Object]"
            }
        }
        c.def(obj, "keys", 1) { i, _, a -> i.newArray(toObjKeys(i, a.a(0))) }
        c.def(obj, "values", 1) { i, _, a -> val o = a.a(0); i.newArray(toObjKeys(i, o).map { k -> i.get(o, k) }) }
        c.def(obj, "entries", 1) { i, _, a -> val o = a.a(0); i.newArray(toObjKeys(i, o).map { k -> i.newArray(listOf(k, i.get(o, k))) }) }
        c.def(obj, "assign", 2) { i, _, a ->
            val target = a.a(0)
            if (target == null || target === Undefined) throw i.typeError("Cannot convert undefined or null to object")
            for (src in a.drop(1)) if (src is JsObject) for (k in src.ownKeys()) i.set(target, k, i.get(src, k))
            target
        }
        c.def(obj, "freeze", 1) { _, _, a -> (a.a(0) as? JsObject)?.frozen = true; a.a(0) }
        c.def(obj, "isFrozen", 1) { _, _, a -> (a.a(0) as? JsObject)?.frozen ?: true }
        c.def(obj, "seal", 1) { _, _, a -> a.a(0) }
        c.def(obj, "preventExtensions", 1) { _, _, a -> a.a(0) }
        c.def(obj, "isSealed", 1) { _, _, a -> (a.a(0) as? JsObject)?.frozen ?: true }
        c.def(obj, "is", 2) { _, _, a -> val x = a.a(0); val y = a.a(1); if (x is Double && y is Double) (x.equals(y)) else it.strictEq(x, y) }
        c.def(obj, "getPrototypeOf", 1) { i, _, a ->
            when (val v = a.a(0)) { is JsObject -> v.proto; is String -> i.stringProto; is Double -> i.numberProto; is Boolean -> i.booleanProto; else -> throw i.typeError("Cannot convert undefined or null to object") }
        }
        c.def(obj, "setPrototypeOf", 2) { _, _, a -> (a.a(0) as? JsObject)?.proto = a.a(1) as? JsObject; a.a(0) }
        c.def(obj, "create", 2) { i, _, a ->
            val p = a.a(0)
            if (p != null && p !is JsObject) throw i.typeError("Object prototype may only be an Object or null: ${i.toStr(p)}")
            val o = JsObject(p as? JsObject)
            val props = a.a(1)
            if (props is JsObject) for (k in props.ownKeys()) defineProp(i, o, k, i.get(props, k))
            o
        }
        c.def(obj, "fromEntries", 1) { i, _, a -> val o = i.newObject(); i.iterate(a.a(0)) { e -> o.props[i.propKey(i.getIndex(e, 0.0))] = i.getIndex(e, 1.0); true }; o }
        c.def(obj, "getOwnPropertyNames", 1) { i, _, a -> val o = a.a(0); i.newArray(if (o is JsArray) o.list.indices.map { n -> n.toString() } + o.props.keys + "length" else if (o is JsObject) o.props.keys.toList() else toObjKeys(i, o)) }
        c.def(obj, "hasOwn", 2) { i, _, a -> (a.a(0) as? JsObject)?.hasOwn(i.propKey(a.a(1))) ?: false }
        c.def(obj, "defineProperty", 3) { i, _, a ->
            val o = a.a(0) as? JsObject ?: throw i.typeError("Object.defineProperty called on non-object")
            defineProp(i, o, i.propKey(a.a(1)), a.a(2)); o
        }
        c.def(obj, "defineProperties", 2) { i, _, a ->
            val o = a.a(0) as? JsObject ?: throw i.typeError("Object.defineProperties called on non-object")
            val ps = a.a(1) as? JsObject; if (ps != null) for (k in ps.ownKeys()) defineProp(i, o, k, i.get(ps, k)); o
        }
        c.def(obj, "getOwnPropertyDescriptor", 2) { i, _, a ->
            val o = a.a(0) as? JsObject; val k = i.propKey(a.a(1))
            if (o == null || !o.hasOwn(k)) Undefined else {
                val d = i.newObject(); val raw = if (o is JsArray && JsObject.isArrayIndex(k)) o.list[k.toInt()] else o.props[k]
                if (raw is Accessor) { d.props["get"] = raw.getter ?: Undefined; d.props["set"] = raw.setter ?: Undefined }
                else { d.props["value"] = if (o is JsArray && k == "length") o.list.size.toDouble() else raw; d.props["writable"] = !o.frozen }
                d.props["enumerable"] = k in o.ownKeys(); d.props["configurable"] = !o.frozen; d
            }
        }
        c.def(obj, "groupBy", 2) { i, _, a ->
            val out = JsObject(null); var idx = 0
            i.iterate(a.a(0)) { v -> val k = i.propKey(i.callFunction(a.a(1), Undefined, listOf(v, (idx++).toDouble()))); val arr = out.props.getOrPut(k) { i.newArray() } as JsArray; arr.list += v; true }
            out
        }
    }

    private fun defineProp(it: Interp, o: JsObject, key: String, desc: Any?) {
        if (desc !is JsObject) throw it.typeError("Property description must be an object: ${it.toStr(desc)}")
        val g = it.get(desc, "get"); val s = it.get(desc, "set")
        if (g is JsFunction || s is JsFunction) o.props[key] = Accessor(g as? JsFunction, s as? JsFunction)
        else {
            if (o is JsArray && JsObject.isArrayIndex(key)) it.setIndex(o, key.toDouble(), it.get(desc, "value")) else o.props[key] = it.get(desc, "value")
        }
        if (!it.toBool(it.get(desc, "enumerable"))) o.hide(key) else o.nonEnumerable?.remove(key)
    }

    // ------------------------------------------------------------ Function
    private fun installFunction(it: Interp, c: Ctx) {
        val proto = it.functionProto
        c.ctor("Function", proto, 1, { i, _, _ -> throw i.plainError("Function constructor is not supported by LunaJs") }) { i, _, _ -> throw i.plainError("Function constructor is not supported by LunaJs") }
        c.def(proto, "call", 1) { i, t, a -> i.callFunction(t, a.a(0), a.drop(1)) }
        c.def(proto, "apply", 2) { i, t, a -> val arr = a.a(1); i.callFunction(t, a.a(0), if (arr == null || arr === Undefined) emptyList() else i.iterToList(arr)) }
        c.def(proto, "bind", 1) { i, t, a -> if (t !is JsFunction) throw i.typeError("Bind must be called on a function"); BoundFunction(i.functionProto, t, a.a(0), a.drop(1)) }
        c.def(proto, "toString") { _, t, _ -> if (t is Closure && t.isClassCtor) "class ${t.fname} { }" else "function ${(t as? JsFunction)?.fname ?: ""}() { [native code] }" }
    }

    // ------------------------------------------------------------ Array
    private fun arr(it: Interp, t: Any?): JsArray = t as? JsArray ?: throw it.typeError("Array.prototype method called on incompatible receiver")

    private fun <T> mergeSort(list: MutableList<T>, cmp: (T, T) -> Int) {
        if (list.size < 2) return
        val mid = list.size / 2
        val left = ArrayList(list.subList(0, mid)); val right = ArrayList(list.subList(mid, list.size))
        mergeSort(left, cmp); mergeSort(right, cmp)
        var i = 0; var j = 0; var k = 0
        while (i < left.size && j < right.size) { if (cmp(left[i], right[j]) <= 0) list[k++] = left[i++] else list[k++] = right[j++] }
        while (i < left.size) list[k++] = left[i++]
        while (j < right.size) list[k++] = right[j++]
    }

    private fun sortList(it: Interp, list: MutableList<Any?>, cmpFn: Any?) {
        val undef = list.filter { x -> x === Undefined }
        val vals = ArrayList(list.filter { x -> x !== Undefined })
        if (cmpFn is JsFunction) {
            mergeSort(vals) { x, y -> val r = it.toNum(cmpFn.call(it, Undefined, listOf(x, y))); if (r.isNaN()) 0 else if (r < 0) -1 else if (r > 0) 1 else 0 }
        } else {
            val keyed = vals.map { x -> it.toStr(x) to x }.toMutableList()
            mergeSort(keyed) { x, y -> x.first.compareTo(y.first) }
            vals.clear(); keyed.forEach { p -> vals += p.second }
        }
        list.clear(); list.addAll(vals); list.addAll(undef)
    }

    private fun flatten(it: Interp, src: List<Any?>, depth: Double, out: MutableList<Any?>) {
        for (x in src) if (x is JsArray && depth >= 1) flatten(it, x.list, depth - 1, out) else out += x
    }

    private fun installArray(it: Interp, c: Ctx) {
        val proto = it.arrayProto
        val ctorFn = c.ctor("Array", proto, 1, { i, args, _ ->
            if (args.size == 1 && args[0] is Double) {
                val n = args[0] as Double
                if (n < 0 || n != floor(n) || n > 5_000_000) throw i.rangeError("Invalid array length")
                JsArray(i.arrayProto, ArrayList<Any?>(List(n.toInt()) { Undefined }))
            } else i.newArray(args)
        }) { i, _, args ->
            if (args.size == 1 && args[0] is Double) JsArray(i.arrayProto, ArrayList<Any?>(List((args[0] as Double).toInt()) { Undefined })) else i.newArray(args)
        }
        c.def(ctorFn, "isArray", 1) { _, _, a -> a.a(0) is JsArray }
        c.def(ctorFn, "of") { i, _, a -> i.newArray(a) }
        c.def(ctorFn, "from", 1) { i, _, a ->
            val src = a.a(0); val mapFn = a.a(1)
            val items: List<Any?> = when {
                src == null || src === Undefined -> throw i.typeError("${i.toStr(src)} is not iterable")
                src is JsObject && src !is JsArray && src !is JsMap && !src.props.containsKey("@@iterator") && i.get(src, "@@iterator") !is JsFunction -> {
                    val len = i.toNum(i.get(src, "length")).let { n -> if (n.isNaN()) 0 else n.toInt() }
                    (0 until len).map { n -> i.get(src, n.toString()) }
                }
                else -> i.iterToList(src)
            }
            i.newArray(if (mapFn is JsFunction) items.mapIndexed { n, x -> mapFn.call(i, Undefined, listOf(x, n.toDouble())) } else items)
        }
        c.def(proto, "push", 1) { i, t, a -> val l = arr(i, t); if (l.frozen) throw i.typeError("Cannot add property ${l.list.size}, object is not extensible"); l.list.addAll(a); l.list.size.toDouble() }
        c.def(proto, "pop") { i, t, _ -> val l = arr(i, t); if (l.frozen) throw i.typeError("Cannot delete property of frozen array"); if (l.list.isEmpty()) Undefined else l.list.removeAt(l.list.size - 1) }
        c.def(proto, "shift") { i, t, _ -> val l = arr(i, t); if (l.frozen) throw i.typeError("Cannot delete property of frozen array"); if (l.list.isEmpty()) Undefined else l.list.removeAt(0) }
        c.def(proto, "unshift", 1) { i, t, a -> val l = arr(i, t); if (l.frozen) throw i.typeError("Cannot add property, object is not extensible"); l.list.addAll(0, a); l.list.size.toDouble() }
        c.def(proto, "slice", 2) { i, t, a -> val l = arr(i, t).list; val s = relIndex(i, a.a(0), l.size, 0); val e = relIndex(i, a.a(1), l.size, l.size); i.newArray(if (s < e) l.subList(s, e).toList() else emptyList()) }
        c.def(proto, "splice", 2) { i, t, a ->
            val l = arr(i, t); if (l.frozen) throw i.typeError("Cannot add/remove sealed array elements")
            val s = relIndex(i, a.a(0), l.list.size, 0)
            val dc = if (a.isEmpty()) 0 else if (a.size < 2) l.list.size - s else it.toNum(a[1]).let { d -> if (d.isNaN()) 0 else d.toInt().coerceIn(0, l.list.size - s) }
            val removed = ArrayList(l.list.subList(s, s + dc))
            for (n in 0 until dc) l.list.removeAt(s)
            if (a.size > 2) l.list.addAll(s, a.drop(2))
            i.newArray(removed)
        }
        c.def(proto, "concat", 1) { i, t, a -> val out = ArrayList(arr(i, t).list); for (x in a) if (x is JsArray) out.addAll(x.list) else out += x; JsArray(i.arrayProto, out) }
        c.def(proto, "join", 1) { i, t, a ->
            val sep = if (a.a(0) === Undefined) "," else i.toStr(a.a(0))
            arr(i, t).list.joinToString(sep) { x -> if (x == null || x === Undefined) "" else i.toStr(x) }
        }
        c.def(proto, "toString") { i, t, _ -> if (t is JsArray) t.list.joinToString(",") { x -> if (x == null || x === Undefined) "" else i.toStr(x) } else "[object Object]" }
        c.def(proto, "reverse") { i, t, _ -> val l = arr(i, t); if (l.frozen) throw i.typeError("Cannot assign to read only property of frozen array"); l.list.reverse(); l }
        c.def(proto, "indexOf", 1) { i, t, a -> val l = arr(i, t).list; var from = relIndex(i, a.a(1), l.size, 0); var r = -1; while (from < l.size) { if (i.strictEq(l[from], a.a(0))) { r = from; break }; from++ }; r.toDouble() }
        c.def(proto, "lastIndexOf", 1) { i, t, a -> val l = arr(i, t).list; var r = -1; for (n in l.indices.reversed()) if (i.strictEq(l[n], a.a(0))) { r = n; break }; r.toDouble() }
        c.def(proto, "includes", 1) { i, t, a -> arr(i, t).list.any { x -> i.sameValueZero(x, a.a(0)) } }
        c.def(proto, "at", 1) { i, t, a -> val l = arr(i, t).list; var n = i.toNum(a.a(0)).let { d -> if (d.isNaN()) 0 else d.toInt() }; if (n < 0) n += l.size; if (n in l.indices) l[n] else Undefined }
        c.def(proto, "fill", 1) { i, t, a -> val l = arr(i, t); val s = relIndex(i, a.a(1), l.list.size, 0); val e = relIndex(i, a.a(2), l.list.size, l.list.size); for (n in s until e) l.list[n] = a.a(0); l }
        fun cb(i: Interp, a: List<Any?>): JsFunction = a.a(0) as? JsFunction ?: throw i.typeError("${Inspect.format(i, a.a(0), false)} is not a function")
        c.def(proto, "forEach", 1) { i, t, a -> val l = arr(i, t); val f = cb(i, a); var n = 0; while (n < l.list.size) { f.call(i, a.a(1), listOf(l.list[n], n.toDouble(), l)); n++ }; Undefined }
        c.def(proto, "map", 1) { i, t, a -> val l = arr(i, t); val f = cb(i, a); val out = ArrayList<Any?>(l.list.size); var n = 0; while (n < l.list.size) { out += f.call(i, a.a(1), listOf(l.list[n], n.toDouble(), l)); n++ }; JsArray(i.arrayProto, out) }
        c.def(proto, "filter", 1) { i, t, a -> val l = arr(i, t); val f = cb(i, a); val out = ArrayList<Any?>(); var n = 0; while (n < l.list.size) { val x = l.list[n]; if (i.toBool(f.call(i, a.a(1), listOf(x, n.toDouble(), l)))) out += x; n++ }; JsArray(i.arrayProto, out) }
        c.def(proto, "some", 1) { i, t, a -> val l = arr(i, t); val f = cb(i, a); var r = false; var n = 0; while (n < l.list.size) { if (i.toBool(f.call(i, a.a(1), listOf(l.list[n], n.toDouble(), l)))) { r = true; break }; n++ }; r }
        c.def(proto, "every", 1) { i, t, a -> val l = arr(i, t); val f = cb(i, a); var r = true; var n = 0; while (n < l.list.size) { if (!i.toBool(f.call(i, a.a(1), listOf(l.list[n], n.toDouble(), l)))) { r = false; break }; n++ }; r }
        c.def(proto, "find", 1) { i, t, a -> val l = arr(i, t); val f = cb(i, a); var r: Any? = Undefined; var n = 0; while (n < l.list.size) { val x = l.list[n]; if (i.toBool(f.call(i, a.a(1), listOf(x, n.toDouble(), l)))) { r = x; break }; n++ }; r }
        c.def(proto, "findIndex", 1) { i, t, a -> val l = arr(i, t); val f = cb(i, a); var r = -1; var n = 0; while (n < l.list.size) { if (i.toBool(f.call(i, a.a(1), listOf(l.list[n], n.toDouble(), l)))) { r = n; break }; n++ }; r.toDouble() }
        c.def(proto, "findLast", 1) { i, t, a -> val l = arr(i, t); val f = cb(i, a); var r: Any? = Undefined; for (n in l.list.indices.reversed()) { val x = l.list[n]; if (i.toBool(f.call(i, a.a(1), listOf(x, n.toDouble(), l)))) { r = x; break } }; r }
        c.def(proto, "findLastIndex", 1) { i, t, a -> val l = arr(i, t); val f = cb(i, a); var r = -1; for (n in l.list.indices.reversed()) { if (i.toBool(f.call(i, a.a(1), listOf(l.list[n], n.toDouble(), l)))) { r = n; break } }; r.toDouble() }
        c.def(proto, "reduce", 1) { i, t, a ->
            val l = arr(i, t); val f = cb(i, a); var n = 0
            var acc: Any?
            if (a.size >= 2) acc = a[1] else { if (l.list.isEmpty()) throw i.typeError("Reduce of empty array with no initial value"); acc = l.list[0]; n = 1 }
            while (n < l.list.size) { acc = f.call(i, Undefined, listOf(acc, l.list[n], n.toDouble(), l)); n++ }
            acc
        }
        c.def(proto, "reduceRight", 1) { i, t, a ->
            val l = arr(i, t); val f = cb(i, a); var n = l.list.size - 1
            var acc: Any?
            if (a.size >= 2) acc = a[1] else { if (l.list.isEmpty()) throw i.typeError("Reduce of empty array with no initial value"); acc = l.list[n]; n-- }
            while (n >= 0) { acc = f.call(i, Undefined, listOf(acc, l.list[n], n.toDouble(), l)); n-- }
            acc
        }
        c.def(proto, "sort", 1) { i, t, a ->
            val l = arr(i, t); if (l.frozen) throw i.typeError("Cannot assign to read only property '0' of object '[object Array]'")
            if (a.a(0) !== Undefined && a.a(0) !is JsFunction) throw i.typeError("The comparison function must be either a function or undefined")
            sortList(i, l.list, a.a(0)); l
        }
        c.def(proto, "toSorted", 1) { i, t, a -> val copy = ArrayList(arr(i, t).list); sortList(i, copy, a.a(0)); JsArray(i.arrayProto, copy) }
        c.def(proto, "toReversed") { i, t, _ -> JsArray(i.arrayProto, ArrayList(arr(i, t).list.reversed())) }
        c.def(proto, "flat") { i, t, a -> val out = ArrayList<Any?>(); flatten(i, arr(i, t).list, if (a.a(0) === Undefined) 1.0 else i.toNum(a.a(0)), out); JsArray(i.arrayProto, out) }
        c.def(proto, "flatMap", 1) { i, t, a ->
            val l = arr(i, t); val f = cb(i, a); val out = ArrayList<Any?>()
            for ((n, x) in ArrayList(l.list).withIndex()) { val r = f.call(i, a.a(1), listOf(x, n.toDouble(), l)); if (r is JsArray) out.addAll(r.list) else out += r }
            JsArray(i.arrayProto, out)
        }
        c.def(proto, "keys") { i, t, _ -> i.newIter(arr(i, t).list.indices.map { n -> n.toDouble() }) }
        c.def(proto, "values") { i, t, _ -> i.newIter(arr(i, t).list) }
        c.def(proto, "@@iterator") { i, t, _ -> i.newIter(arr(i, t).list) }
        c.def(proto, "entries") { i, t, _ -> i.newIter(arr(i, t).list.mapIndexed { n, x -> i.newArray(listOf(n.toDouble(), x)) }) }
    }

    // ------------------------------------------------------------ String
    private fun str(it: Interp, t: Any?): String = when (t) { is String -> t; null, Undefined -> throw it.typeError("String.prototype method called on null or undefined"); else -> it.toStr(t) }

    private val groupNameCache = HashMap<String, List<String?>>()
    fun groupNames(source: String): List<String?> = groupNameCache.getOrPut(source) {
        val out = ArrayList<String?>(); var i = 0; var inClass = false
        while (i < source.length) {
            val ch = source[i]
            when {
                ch == '\\' -> i++
                inClass -> if (ch == ']') inClass = false
                ch == '[' -> inClass = true
                ch == '(' -> {
                    if (i + 1 < source.length && source[i + 1] == '?') {
                        if (i + 2 < source.length && source[i + 2] == '<' && i + 3 < source.length && source[i + 3] != '=' && source[i + 3] != '!') {
                            val end = source.indexOf('>', i); out += source.substring(i + 3, end)
                        }
                    } else out += null
                }
            }
            i++
        }
        out
    }

    fun matchToArray(it: Interp, rx: JsRegExp, m: java.util.regex.Matcher, input: String): JsArray {
        val items = ArrayList<Any?>()
        for (g in 0..m.groupCount()) items += m.group(g) ?: Undefined
        val arr = JsArray(it.arrayProto, items)
        arr.props["index"] = m.start().toDouble(); arr.props["input"] = input
        val names = groupNames(rx.source)
        if (names.any { n -> n != null }) {
            val go = JsObject(null)
            names.forEachIndexed { idx, n -> if (n != null) go.props[n] = m.group(idx + 1) ?: Undefined }
            arr.props["groups"] = go
        } else arr.props["groups"] = Undefined
        return arr
    }

    fun regexExec(it: Interp, rx: JsRegExp, s: String): Any? {
        val useLast = rx.global || rx.sticky
        val from = if (useLast) it.toNum(rx.props["lastIndex"]).toInt() else 0
        if (from > s.length || from < 0) { rx.props["lastIndex"] = 0.0; return null }
        val m = rx.pattern.matcher(s)
        if (!m.find(from) || (rx.sticky && m.start() != from)) { if (useLast) rx.props["lastIndex"] = 0.0; return null }
        if (useLast) rx.props["lastIndex"] = (if (m.end() == m.start() && m.end() == from) m.end() else m.end()).toDouble()
        return matchToArray(it, rx, m, s)
    }

    private fun expand(it: Interp, tpl: String, m: java.util.regex.Matcher, rx: JsRegExp?, s: String): String {
        val sb = StringBuilder(); var k = 0
        while (k < tpl.length) {
            val ch = tpl[k]
            if (ch == '$' && k + 1 < tpl.length) {
                val n = tpl[k + 1]
                when {
                    n == '$' -> { sb.append('$'); k += 2; continue }
                    n == '&' -> { sb.append(m.group()); k += 2; continue }
                    n == '`' -> { sb.append(s.substring(0, m.start())); k += 2; continue }
                    n == '\'' -> { sb.append(s.substring(m.end())); k += 2; continue }
                    n.isDigit() -> {
                        var num = n - '0'; var len = 2
                        if (k + 2 < tpl.length && tpl[k + 2].isDigit() && num * 10 + (tpl[k + 2] - '0') <= m.groupCount()) { num = num * 10 + (tpl[k + 2] - '0'); len = 3 }
                        if (num in 1..m.groupCount()) { sb.append(m.group(num) ?: ""); k += len; continue }
                    }
                    n == '<' && rx != null -> {
                        val end = tpl.indexOf('>', k)
                        if (end > 0) { val idx = groupNames(rx.source).indexOf(tpl.substring(k + 2, end)); if (idx >= 0) sb.append(m.group(idx + 1) ?: ""); k = end + 1; continue }
                    }
                }
            }
            sb.append(ch); k++
        }
        return sb.toString()
    }

    private fun replaceImpl(it: Interp, s: String, pat: Any?, rep: Any?, all: Boolean): String {
        if (pat is JsRegExp) {
            val m = pat.pattern.matcher(s)
            val sb = StringBuilder(); var last = 0
            val global = pat.global || all
            var pos = 0
            while (pos <= s.length && m.find(pos)) {
                sb.append(s, last, m.start())
                if (rep is JsFunction) {
                    val args = ArrayList<Any?>(); for (g in 0..m.groupCount()) args += m.group(g) ?: Undefined
                    args += m.start().toDouble(); args += s
                    val names = groupNames(pat.source)
                    if (names.any { n -> n != null }) { val go = JsObject(null); names.forEachIndexed { idx, n -> if (n != null) go.props[n] = m.group(idx + 1) ?: Undefined }; args += go }
                    sb.append(it.toStr(rep.call(it, Undefined, args)))
                } else sb.append(expand(it, it.toStr(rep), m, pat, s))
                last = m.end()
                if (!global) break
                pos = if (m.end() == m.start()) m.end() + 1 else m.end()
            }
            if (last <= s.length) sb.append(s, last, s.length)
            return sb.toString()
        }
        val needle = it.toStr(pat)
        val sb = StringBuilder(); var from = 0
        while (true) {
            val idx = s.indexOf(needle, from)
            if (idx < 0) break
            sb.append(s, from, idx)
            if (rep is JsFunction) sb.append(it.toStr(rep.call(it, Undefined, listOf(needle, idx.toDouble(), s))))
            else { val mm = java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(needle)).matcher(s); mm.find(idx); sb.append(expand(it, it.toStr(rep), mm, null, s)) }
            from = idx + needle.length
            if (!all) break
            if (needle.isEmpty()) { if (idx < s.length) sb.append(s[idx]); from = idx + 1; if (from > s.length) break }
        }
        if (from <= s.length) sb.append(s, minOf(from, s.length), s.length)
        return sb.toString()
    }

    private fun installString(it: Interp, c: Ctx) {
        val proto = it.stringProto
        val sc = c.ctor("String", proto, 1, null) { i, _, a -> if (a.isEmpty()) "" else i.toStr(a[0]) }
        c.def(sc, "fromCharCode", 1) { i, _, a -> a.map { x -> i.toNum(x).toInt().toChar() }.joinToString("") }
        c.def(sc, "fromCodePoint", 1) { i, _, a -> val sb = StringBuilder(); a.forEach { x -> sb.appendCodePoint(i.toNum(x).toInt()) }; sb.toString() }
        c.def(proto, "toString") { i, t, _ -> str(i, t) }
        c.def(proto, "valueOf") { i, t, _ -> str(i, t) }
        c.def(proto, "charAt", 1) { i, t, a -> val s = str(i, t); val n = i.toNum(a.a(0)).let { d -> if (d.isNaN()) 0 else d.toInt() }; if (n in s.indices) s[n].toString() else "" }
        c.def(proto, "charCodeAt", 1) { i, t, a -> val s = str(i, t); val n = i.toNum(a.a(0)).let { d -> if (d.isNaN()) 0 else d.toInt() }; if (n in s.indices) s[n].code.toDouble() else Double.NaN }
        c.def(proto, "codePointAt", 1) { i, t, a -> val s = str(i, t); val n = i.toNum(a.a(0)).let { d -> if (d.isNaN()) 0 else d.toInt() }; if (n in s.indices) s.codePointAt(n).toDouble() else Undefined }
        c.def(proto, "at", 1) { i, t, a -> val s = str(i, t); var n = i.toNum(a.a(0)).let { d -> if (d.isNaN()) 0 else d.toInt() }; if (n < 0) n += s.length; if (n in s.indices) s[n].toString() else Undefined }
        c.def(proto, "indexOf", 1) { i, t, a -> str(i, t).indexOf(i.toStr(a.a(0)), i.toNum(a.a(1)).let { d -> if (d.isNaN()) 0 else d.toInt() }.coerceAtLeast(0)).toDouble() }
        c.def(proto, "lastIndexOf", 1) { i, t, a -> str(i, t).lastIndexOf(i.toStr(a.a(0))).toDouble() }
        c.def(proto, "includes", 1) { i, t, a -> if (a.a(0) is JsRegExp) throw i.typeError("First argument to String.prototype.includes must not be a regular expression"); str(i, t).indexOf(i.toStr(a.a(0)), i.toNum(a.a(1)).let { d -> if (d.isNaN()) 0 else d.toInt() }.coerceAtLeast(0)) >= 0 }
        c.def(proto, "startsWith", 1) { i, t, a -> str(i, t).startsWith(i.toStr(a.a(0)), i.toNum(a.a(1)).let { d -> if (d.isNaN()) 0 else d.toInt() }.coerceAtLeast(0)) }
        c.def(proto, "endsWith", 1) { i, t, a -> val s = str(i, t); val e = if (a.a(1) === Undefined) s.length else i.toNum(a.a(1)).toInt().coerceIn(0, s.length); s.substring(0, e).endsWith(i.toStr(a.a(0))) }
        c.def(proto, "slice", 2) { i, t, a -> val s = str(i, t); val st = relIndex(i, a.a(0), s.length, 0); val e = relIndex(i, a.a(1), s.length, s.length); if (st < e) s.substring(st, e) else "" }
        c.def(proto, "substring", 2) { i, t, a ->
            val s = str(i, t)
            fun cl(v: Any?, d: Int): Int { if (v === Undefined) return d; val x = i.toNum(v); return if (x.isNaN()) 0 else x.coerceIn(0.0, s.length.toDouble()).toInt() }
            val x = cl(a.a(0), 0); val y = cl(a.a(1), s.length); s.substring(minOf(x, y), maxOf(x, y))
        }
        c.def(proto, "substr", 2) { i, t, a -> val s = str(i, t); val st = relIndex(i, a.a(0), s.length, 0); val len = if (a.a(1) === Undefined) s.length - st else i.toNum(a.a(1)).toInt().coerceIn(0, s.length - st); s.substring(st, st + len) }
        c.def(proto, "toUpperCase") { i, t, _ -> str(i, t).uppercase() }
        c.def(proto, "toLowerCase") { i, t, _ -> str(i, t).lowercase() }
        c.def(proto, "toLocaleUpperCase") { i, t, _ -> str(i, t).uppercase() }
        c.def(proto, "toLocaleLowerCase") { i, t, _ -> str(i, t).lowercase() }
        c.def(proto, "trim") { i, t, _ -> str(i, t).trim() }
        c.def(proto, "trimStart") { i, t, _ -> str(i, t).trimStart() }
        c.def(proto, "trimEnd") { i, t, _ -> str(i, t).trimEnd() }
        c.def(proto, "repeat", 1) { i, t, a -> val n = i.toNum(a.a(0)); if (n < 0 || n.isInfinite()) throw i.rangeError("Invalid count value: ${i.toStr(a.a(0))}"); str(i, t).repeat(if (n.isNaN()) 0 else n.toInt()) }
        c.def(proto, "padStart", 2) { i, t, a -> val s = str(i, t); val len = i.toNum(a.a(0)).toInt(); val pad = if (a.a(1) === Undefined) " " else i.toStr(a.a(1)); if (len <= s.length || pad.isEmpty()) s else { val need = len - s.length; pad.repeat(need / pad.length + 1).take(need) + s } }
        c.def(proto, "padEnd", 2) { i, t, a -> val s = str(i, t); val len = i.toNum(a.a(0)).toInt(); val pad = if (a.a(1) === Undefined) " " else i.toStr(a.a(1)); if (len <= s.length || pad.isEmpty()) s else { val need = len - s.length; s + pad.repeat(need / pad.length + 1).take(need) } }
        c.def(proto, "concat", 1) { i, t, a -> str(i, t) + a.joinToString("") { x -> i.toStr(x) } }
        c.def(proto, "localeCompare", 1) { i, t, a -> java.text.Collator.getInstance(java.util.Locale.ENGLISH).compare(str(i, t), i.toStr(a.a(0))).let { r -> if (r < 0) -1.0 else if (r > 0) 1.0 else 0.0 } }
        c.def(proto, "normalize") { i, t, a -> java.text.Normalizer.normalize(str(i, t), when (if (a.a(0) === Undefined) "NFC" else i.toStr(a.a(0))) { "NFD" -> java.text.Normalizer.Form.NFD; "NFKC" -> java.text.Normalizer.Form.NFKC; "NFKD" -> java.text.Normalizer.Form.NFKD; else -> java.text.Normalizer.Form.NFC }) }
        c.def(proto, "split", 2) { i, t, a ->
            val s = str(i, t); val sep = a.a(0)
            val limit = if (a.a(1) === Undefined) Int.MAX_VALUE else i.toNum(a.a(1)).toInt()
            val out = ArrayList<Any?>()
            when {
                sep === Undefined -> out += s
                sep is JsRegExp -> {
                    if (s.isEmpty()) { if (!sep.pattern.matcher(s).matches()) out += s }
                    else {
                        val m = sep.pattern.matcher(s); var last = 0
                        while (m.find()) {
                            if (m.end() == m.start() && (m.start() == 0 || m.start() >= s.length)) continue
                            if (m.end() == last && m.start() == last && m.end() == m.start()) continue
                            out += s.substring(last, m.start())
                            for (g in 1..m.groupCount()) out += m.group(g) ?: Undefined
                            last = m.end()
                        }
                        out += s.substring(last)
                    }
                }
                else -> {
                    val sp = i.toStr(sep)
                    if (sp.isEmpty()) s.forEach { ch -> out += ch.toString() }
                    else { var from = 0; while (true) { val idx = s.indexOf(sp, from); if (idx < 0) { out += s.substring(from); break }; out += s.substring(from, idx); from = idx + sp.length } }
                }
            }
            i.newArray(if (out.size > limit) out.subList(0, maxOf(limit, 0)).toList() else out)
        }
        c.def(proto, "replace", 2) { i, t, a -> replaceImpl(i, str(i, t), a.a(0), a.a(1), false) }
        c.def(proto, "replaceAll", 2) { i, t, a ->
            if (a.a(0) is JsRegExp && !(a.a(0) as JsRegExp).global) throw i.typeError("replaceAll must be called with a global RegExp")
            replaceImpl(i, str(i, t), a.a(0), a.a(1), true)
        }
        c.def(proto, "match", 1) { i, t, a ->
            val s = str(i, t); val rx = a.a(0) as? JsRegExp ?: i.makeRegExp(if (a.a(0) === Undefined) "(?:)" else i.toStr(a.a(0)), "")
            if (!rx.global) { rx.props["lastIndex"] = 0.0; regexExec(i, rx, s) }
            else { val m = rx.pattern.matcher(s); val out = ArrayList<Any?>(); var pos = 0; while (pos <= s.length && m.find(pos)) { out += m.group(); pos = if (m.end() == m.start()) m.end() + 1 else m.end() }; if (out.isEmpty()) null else i.newArray(out) }
        }
        c.def(proto, "matchAll", 1) { i, t, a ->
            val s = str(i, t); val rx = a.a(0) as? JsRegExp ?: i.makeRegExp(i.toStr(a.a(0)), "g")
            if (!rx.global) throw i.typeError("String.prototype.matchAll called with a non-global RegExp argument")
            val m = rx.pattern.matcher(s); val out = ArrayList<Any?>(); var pos = 0
            while (pos <= s.length && m.find(pos)) { out += matchToArray(i, rx, m, s); pos = if (m.end() == m.start()) m.end() + 1 else m.end() }
            i.newArray(out)
        }
        c.def(proto, "search", 1) { i, t, a -> val rx = a.a(0) as? JsRegExp ?: i.makeRegExp(i.toStr(a.a(0)), ""); val m = rx.pattern.matcher(str(i, t)); (if (m.find()) m.start() else -1).toDouble() }
    }

    // ------------------------------------------------------------ Number / Math / Boolean
    private fun fixed(it: Interp, d: Double, digits: Int): String {
        if (d.isNaN()) return "NaN"
        if (d.isInfinite()) return if (d > 0) "Infinity" else "-Infinity"
        if (Math.abs(d) >= 1e21) return it.numToStr(d)
        val s = BigDecimal(d).setScale(digits, RoundingMode.HALF_UP).toPlainString()
        return if (d < 0 && !s.startsWith("-")) "-$s" else s
    }

    private fun radixString(d: Double, radix: Int): String {
        if (d.isNaN()) return "NaN"
        if (d.isInfinite()) return if (d > 0) "Infinity" else "-Infinity"
        val neg = d < 0; var x = Math.abs(d)
        var ip = floor(x); var fp = x - ip
        val sb = StringBuilder(java.math.BigDecimal(ip).toBigInteger().toString(radix))
        if (fp > 0) { sb.append('.'); var n = 0; while (fp > 0 && n < 52) { fp *= radix; val dg = floor(fp).toInt(); sb.append(Character.forDigit(dg, radix)); fp -= dg; n++ } }
        return (if (neg) "-" else "") + sb
    }

    private fun installNumberAndMath(it: Interp, c: Ctx) {
        val np = it.numberProto
        fun numOf(i: Interp, t: Any?): Double = when (t) { is Double -> t; else -> throw i.typeError("Number.prototype method called on incompatible receiver") }
        val nc = c.ctor("Number", np, 1, null) { i, _, a -> if (a.isEmpty()) 0.0 else i.toNum(a[0]) }
        nc.props["MAX_SAFE_INTEGER"] = 9007199254740991.0; nc.props["MIN_SAFE_INTEGER"] = -9007199254740991.0
        nc.props["EPSILON"] = Math.ulp(1.0); nc.props["MAX_VALUE"] = Double.MAX_VALUE; nc.props["MIN_VALUE"] = java.lang.Double.MIN_VALUE
        nc.props["POSITIVE_INFINITY"] = Double.POSITIVE_INFINITY; nc.props["NEGATIVE_INFINITY"] = Double.NEGATIVE_INFINITY; nc.props["NaN"] = Double.NaN
        listOf("MAX_SAFE_INTEGER", "MIN_SAFE_INTEGER", "EPSILON", "MAX_VALUE", "MIN_VALUE", "POSITIVE_INFINITY", "NEGATIVE_INFINITY", "NaN").forEach { k -> nc.hide(k) }
        c.def(nc, "isInteger", 1) { _, _, a -> val x = a.a(0); x is Double && !x.isInfinite() && x == floor(x) }
        c.def(nc, "isSafeInteger", 1) { _, _, a -> val x = a.a(0); x is Double && !x.isInfinite() && x == floor(x) && Math.abs(x) <= 9007199254740991.0 }
        c.def(nc, "isFinite", 1) { _, _, a -> val x = a.a(0); x is Double && !x.isNaN() && !x.isInfinite() }
        c.def(nc, "isNaN", 1) { _, _, a -> val x = a.a(0); x is Double && x.isNaN() }
        val parseFloatFn = c.fn("parseFloat", 1) { i, _, a ->
            val s = i.toStr(a.a(0)).trim()
            val m = Regex("^[+-]?(Infinity|\\d+\\.?\\d*([eE][+-]?\\d+)?|\\.\\d+([eE][+-]?\\d+)?)").find(s)
            if (m == null) Double.NaN else if (m.value.endsWith("Infinity")) (if (m.value.startsWith("-")) Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY) else m.value.toDouble()
        }
        val parseIntFn = c.fn("parseInt", 2) { i, _, a ->
            var s = i.toStr(a.a(0)).trim(); var radix = i.toInt32(a.a(1))
            var neg = false
            if (s.startsWith("-")) { neg = true; s = s.substring(1) } else if (s.startsWith("+")) s = s.substring(1)
            if ((radix == 0 || radix == 16) && (s.startsWith("0x") || s.startsWith("0X"))) { s = s.substring(2); radix = 16 }
            if (radix == 0) radix = 10
            if (radix < 2 || radix > 36) Double.NaN else {
                var n = 0; while (n < s.length && Character.digit(s[n], radix) >= 0) n++
                if (n == 0) Double.NaN else { val v = java.math.BigInteger(s.substring(0, n), radix).toDouble(); if (neg) -v else v }
            }
        }
        nc.props["parseFloat"] = parseFloatFn; nc.hide("parseFloat"); nc.props["parseInt"] = parseIntFn; nc.hide("parseInt")
        it.global.declare("parseFloat", parseFloatFn); it.global.declare("parseInt", parseIntFn)
        it.global.declare("isNaN", c.fn("isNaN", 1) { i, _, a -> i.toNum(a.a(0)).isNaN() })
        it.global.declare("isFinite", c.fn("isFinite", 1) { i, _, a -> i.toNum(a.a(0)).let { d -> !d.isNaN() && !d.isInfinite() } })
        it.global.declare("NaN", Double.NaN, false); it.global.declare("Infinity", Double.POSITIVE_INFINITY, false); it.global.declare("undefined", Undefined, false)
        c.def(np, "toFixed", 1) { i, t, a -> val d = i.toNum(a.a(0)).toInt(); if (d < 0 || d > 100) throw i.rangeError("toFixed() digits argument must be between 0 and 100"); fixed(i, numOf(i, t), d) }
        c.def(np, "toString", 1) { i, t, a -> val r = if (a.a(0) === Undefined) 10 else i.toNum(a.a(0)).toInt(); if (r < 2 || r > 36) throw i.rangeError("toString() radix must be between 2 and 36"); if (r == 10) i.numToStr(numOf(i, t)) else radixString(numOf(i, t), r) }
        c.def(np, "valueOf") { i, t, _ -> numOf(i, t) }
        c.def(np, "toPrecision", 1) { i, t, a ->
            val d = numOf(i, t)
            if (a.a(0) === Undefined || d.isNaN() || d.isInfinite() || d == 0.0 && false) i.numToStr(d) else {
                val p = i.toNum(a.a(0)).toInt(); if (p < 1 || p > 100) throw i.rangeError("toPrecision() argument must be between 1 and 100")
                val bd = BigDecimal(d).round(java.math.MathContext(p, RoundingMode.HALF_UP))
                val e = if (d == 0.0) 0 else bd.precision() - bd.scale() - 1
                if (e < -6 || e >= p) { val digits = bd.unscaledValue().abs().toString().padEnd(p, '0').take(p); (if (d < 0) "-" else "") + digits[0] + (if (p > 1) "." + digits.substring(1) else "") + "e" + (if (e >= 0) "+" else "-") + Math.abs(e) }
                else bd.setScale(maxOf(p - 1 - e, 0), RoundingMode.HALF_UP).toPlainString()
            }
        }
        c.def(np, "toLocaleString") { i, t, _ ->
            val d = numOf(i, t)
            if (d.isNaN() || d.isInfinite()) i.numToStr(d) else java.text.DecimalFormat("#,##0.###", java.text.DecimalFormatSymbols(java.util.Locale.US)).also { f -> f.roundingMode = RoundingMode.HALF_EVEN }.format(d)
        }
        val bp = it.booleanProto
        c.ctor("Boolean", bp, 1, null) { i, _, a -> i.toBool(a.a(0)) }
        c.def(bp, "toString") { i, t, _ -> i.toStr(t) }
        c.def(bp, "valueOf") { _, t, _ -> t }

        val math = c.namespace("Math")
        val rnd = java.util.Random(0x4C554E41L)
        math.props["PI"] = Math.PI; math.props["E"] = Math.E; math.props["LN2"] = Math.log(2.0); math.props["LN10"] = Math.log(10.0)
        math.props["LOG2E"] = 1 / Math.log(2.0); math.props["LOG10E"] = 1 / Math.log(10.0); math.props["SQRT2"] = Math.sqrt(2.0); math.props["SQRT1_2"] = Math.sqrt(0.5)
        fun m1(name: String, f: (Double) -> Double) = c.def(math, name, 1) { i, _, a -> f(i.toNum(a.a(0))) }
        m1("abs") { x -> Math.abs(x) }; m1("floor") { x -> floor(x) }; m1("ceil") { x -> Math.ceil(x) }
        m1("round") { x -> if (x.isNaN() || x.isInfinite()) x else { val f = floor(x); if (x - f >= 0.5) f + 1 else f } }
        m1("trunc") { x -> if (x < 0) Math.ceil(x) else floor(x) }; m1("sign") { x -> if (x.isNaN()) x else if (x > 0) 1.0 else if (x < 0) -1.0 else x }
        m1("sqrt") { x -> Math.sqrt(x) }; m1("cbrt") { x -> Math.cbrt(x) }; m1("log") { x -> Math.log(x) }; m1("log2") { x -> Math.log(x) / Math.log(2.0) }
        m1("log10") { x -> Math.log10(x) }; m1("exp") { x -> Math.exp(x) }; m1("sin") { x -> Math.sin(x) }; m1("cos") { x -> Math.cos(x) }; m1("tan") { x -> Math.tan(x) }
        m1("asin") { x -> Math.asin(x) }; m1("acos") { x -> Math.acos(x) }; m1("atan") { x -> Math.atan(x) }; m1("fround") { x -> x.toFloat().toDouble() }
        m1("sinh") { x -> Math.sinh(x) }; m1("cosh") { x -> Math.cosh(x) }; m1("tanh") { x -> Math.tanh(x) }; m1("log1p") { x -> Math.log1p(x) }; m1("expm1") { x -> Math.expm1(x) }
        c.def(math, "atan2", 2) { i, _, a -> Math.atan2(i.toNum(a.a(0)), i.toNum(a.a(1))) }
        c.def(math, "pow", 2) { i, _, a -> Math.pow(i.toNum(a.a(0)), i.toNum(a.a(1))) }
        c.def(math, "random") { _, _, _ -> rnd.nextDouble() }
        c.def(math, "hypot", 2) { i, _, a -> Math.sqrt(a.sumOf { x -> i.toNum(x).let { d -> d * d } }) }
        c.def(math, "max", 2) { i, _, a -> var r = Double.NEGATIVE_INFINITY; for (x in a) { val d = i.toNum(x); if (d.isNaN()) { r = d; break }; if (d > r) r = d }; r }
        c.def(math, "min", 2) { i, _, a -> var r = Double.POSITIVE_INFINITY; for (x in a) { val d = i.toNum(x); if (d.isNaN()) { r = d; break }; if (d < r) r = d }; r }
        c.def(math, "clz32", 1) { i, _, a -> Integer.numberOfLeadingZeros(i.toInt32(a.a(0))).toDouble() }
    }

    private fun installJson(it: Interp, c: Ctx) {
        val j = c.namespace("JSON")
        c.def(j, "stringify", 3) { i, _, a -> Json.stringify(i, a.a(0), a.a(1), a.a(2)) }
        c.def(j, "parse", 2) { i, _, a ->
            val v = Json.parse(i, i.toStr(a.a(0)))
            val reviver = a.a(1)
            if (reviver is JsFunction) {
                fun walk(holder: JsObject, key: String): Any? {
                    val value = i.get(holder, key)
                    if (value is JsObject) for (k in value.ownKeys()) { val nv = walk(value, k); if (nv === Undefined) i.deleteProp(value, k) else i.set(value, k, nv) }
                    return reviver.call(i, holder, listOf(key, value))
                }
                val root = i.newObject(); root.props[""] = v; walk(root, "")
            } else v
        }
    }
}
