package com.example.domain.lunajs

/** Node-style value formatting (console.log / assertion messages), following util.inspect's layout rules. */
object Inspect {
    private val IDENT_RE = Regex("^[a-zA-Z_][a-zA-Z_0-9]*$")
    private const val BREAK = 80

    private class Ctx { var currentDepth = 0; var indent = 0; val seen = ArrayList<Any?>() }

    fun format(it: Interp, v: Any?, top: Boolean = true): String =
        if (top && v is String) v else fmt(it, Ctx(), v, 0)

    fun quote(s: String): String {
        val q = if ('\'' !in s) '\'' else if ('"' !in s) '"' else if ('`' !in s) '`' else '\''
        val sb = StringBuilder().append(q)
        for (c in s) when {
            c == q -> sb.append('\\').append(c)
            c == '\n' -> sb.append("\\n")
            c == '\t' -> sb.append("\\t")
            c == '\r' -> sb.append("\\r")
            c == '\\' -> sb.append("\\\\")
            c.code < 0x20 -> sb.append("\\x").append(String.format("%02X", c.code))
            else -> sb.append(c)
        }
        return sb.append(q).toString()
    }

    private fun ctorName(o: JsObject): String? {
        var cur: JsObject? = o.proto
        var guard = 0
        while (cur != null && guard++ < 50) {
            val c = cur.props["constructor"]
            if (c is JsFunction) return c.fname
            cur = cur.proto
        }
        return null
    }

    private fun key(k: String): String = if (IDENT_RE.matches(k)) k else quote(k)

    private fun fmt(it: Interp, ctx: Ctx, v: Any?, depth: Int): String {
        when (v) {
            Undefined -> return "undefined"
            null -> return "null"
            is Boolean -> return v.toString()
            is Double -> return if (v == 0.0 && 1.0 / v < 0) "-0" else it.numToStr(v)
            is String -> return quote(v)
        }
        val o = v as? JsObject ?: return v.toString()
        if (o is JsAsym) return when (o.kind) {
            "any" -> "Any<${(o.arg as? JsFunction)?.fname ?: "?"}>"
            "anything" -> "Anything"
            else -> "${o.kind.replaceFirstChar { c -> c.uppercase() }}<${fmt(it, ctx, o.arg, depth + 1)}>"
        }
        if (ctx.seen.any { s -> s === o }) return "[Circular *1]"
        var base = ""
        val cname = ctorName(o)
        var open = "{"; var close = "}"
        var isArrayType = false
        val keys = ArrayList(if (o is JsArray) o.ownKeys().drop(o.list.size) else o.ownKeys())
        when {
            o is JsFunction -> {
                base = if (o is Closure && o.isClassCtor) "[class ${o.fname.ifEmpty { "(anonymous)" }}${o.parentCtor?.let { " extends ${it.fname}" } ?: ""}]"
                else { val kind = if (o is Closure && o.node.isAsync) "AsyncFunction" else "Function"; if (o.fname.isEmpty()) "[$kind (anonymous)]" else "[$kind: ${o.fname}]" }
                if (keys.isEmpty()) return base
            }
            o.className == "Error" -> { base = (o.props["stack"] as? String) ?: it.describeThrown(o); keys.removeAll { k -> k == "stack" || k == "message" }; if (keys.isEmpty()) return base }
            o is JsRegExp -> { base = "/${o.source}/${o.flags}"; if (keys.isEmpty()) return base }
            o is JsDate -> { base = Builtins.isoString(o.time); if (keys.isEmpty()) return base }
            o is JsPromise -> {
                return when (o.state) {
                    0 -> "Promise { <pending> }"
                    1 -> { ctx.indent += 2; val r = fmt(it, ctx, o.value, depth + 1); ctx.indent -= 2; "Promise { $r }" }
                    else -> { ctx.indent += 2; val r = fmt(it, ctx, o.value, depth + 1); ctx.indent -= 2; "Promise { <rejected> $r }" }
                }
            }
            o is JsArray -> { open = "["; close = "]"; isArrayType = true; if (cname != null && cname != "Array") open = "$cname(${o.list.size}) [" }
            o is JsMap -> open = "${if (o.isSet) "Set" else "Map"}(${o.map.size}) {"
            o.proto == null -> open = "[Object: null prototype] {"
            cname != null && cname != "Object" -> open = "$cname {"
        }
        if (depth > 2) return if (o is JsArray) "[Array]" else "[${cname ?: "Object"}]"
        ctx.seen.add(o)
        ctx.currentDepth = depth
        try {
            var output = ArrayList<String>()
            ctx.indent += 2
            when (o) {
                is JsArray -> {
                    val n = o.list.size
                    for (i in 0 until minOf(n, 100)) output += fmt(it, ctx, o.list[i], depth + 1)
                    if (n > 100) output += "... ${n - 100} more item${if (n - 100 > 1) "s" else ""}"
                }
                is JsMap -> for ((k, x) in o.map) output += if (o.isSet) fmt(it, ctx, k, depth + 1) else "${fmt(it, ctx, k, depth + 1)} => ${fmt(it, ctx, x, depth + 1)}"
                else -> {}
            }
            for (k in keys) {
                val raw = o.props[k]
                val valueStr = when (raw) {
                    is Accessor -> if (raw.getter != null && raw.setter != null) "[Getter/Setter]" else if (raw.getter != null) "[Getter]" else "[Setter]"
                    else -> fmt(it, ctx, raw, depth + 1)
                }
                output += "${key(k)}: $valueStr"
            }
            ctx.indent -= 2
            if (output.isEmpty()) return if (base.isNotEmpty()) base else "$open$close"
            return reduce(ctx, output, base, open, close, isArrayType, (o as? JsArray)?.list, depth)
        } finally {
            ctx.seen.removeAt(ctx.seen.size - 1)
        }
    }

    private fun reduce(ctx: Ctx, output0: List<String>, base: String, open: String, close: String, isArray: Boolean, values: List<Any?>?, depth: Int): String {
        var output = output0
        val entries = output.size
        if (isArray && entries > 6) output = group(ctx, output, values)
        if (ctx.currentDepth - depth < 3 && entries == output.size) {
            val start = output.size + ctx.indent + open.length + base.length + 10
            var total = output.size + start
            var fits = total + output.size <= BREAK
            if (fits) { for (s in output) total += s.length; fits = total <= BREAK && (base.isEmpty() || '\n' !in base) }
            if (fits) {
                val joined = output.joinToString(", ")
                if ('\n' !in joined) return (if (base.isNotEmpty()) "$base " else "") + "$open $joined $close"
            }
        }
        val ind = "\n" + " ".repeat(ctx.indent)
        return (if (base.isNotEmpty()) "$base " else "") + "$open$ind  ${output.joinToString(",$ind  ")}$ind$close"
    }

    private fun group(ctx: Ctx, output: List<String>, values: List<Any?>?): List<String> {
        var totalLength = 0; var maxLength = 0
        var outputLength = output.size
        if (values != null && values.size > 100 && output.size > 100) outputLength--
        val sep = 2
        val dataLen = IntArray(outputLength)
        for (i in 0 until outputLength) { val len = output[i].length; dataLen[i] = len; totalLength += len + sep; if (maxLength < len) maxLength = len }
        val actualMax = maxLength + sep
        if (actualMax * 3 + ctx.indent < BREAK && (totalLength.toDouble() / actualMax > 5 || maxLength <= 6)) {
            val averageBias = Math.sqrt(actualMax - totalLength.toDouble() / output.size)
            val biasedMax = Math.max(actualMax - 3 - averageBias, 1.0)
            val columns = minOf(
                Math.round(Math.sqrt(2.5 * biasedMax * outputLength) / biasedMax).toInt(),
                (BREAK - ctx.indent) / actualMax, 3 * 4, 15
            )
            if (columns <= 1) return output
            val tmp = ArrayList<String>()
            val maxLineLength = ArrayList<Int>()
            for (i in 0 until columns) {
                var lineLength = 0
                var j = i
                while (j < output.size) { if (j < outputLength && dataLen[j] > lineLength) lineLength = dataLen[j]; j += columns }
                maxLineLength += lineLength + sep
            }
            var padStart = true
            if (values != null) for (i in 0 until output.size) { val x = if (i < values.size) values[i] else null; if (x !is Double) { padStart = false; break } }
            var i = 0
            while (i < outputLength) {
                val max = minOf(i + columns, outputLength)
                val sb = StringBuilder()
                var j = i
                while (j < max - 1) {
                    val cell = output[j] + ", "
                    val w = maxLineLength[j - i]
                    sb.append(if (padStart) cell.padStart(w) else cell.padEnd(w))
                    j++
                }
                if (padStart) sb.append(output[j].padStart(maxLineLength[j - i] - sep)) else sb.append(output[j])
                tmp += sb.toString()
                i += columns
            }
            if (outputLength < output.size) tmp += output[outputLength]
            return tmp
        }
        return output
    }
}

object Json {
    fun quote(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) when {
            c == '"' -> sb.append("\\\"")
            c == '\\' -> sb.append("\\\\")
            c == '\n' -> sb.append("\\n")
            c == '\r' -> sb.append("\\r")
            c == '\t' -> sb.append("\\t")
            c == '\b' -> sb.append("\\b")
            c == '\u000C' -> sb.append("\\f")
            c.code < 0x20 -> sb.append(String.format("\\u%04x", c.code))
            else -> sb.append(c)
        }
        return sb.append('"').toString()
    }

    fun stringify(it: Interp, value: Any?, replacer: Any?, space: Any?): Any? {
        val gap = when (space) {
            is Double -> " ".repeat(space.toInt().coerceIn(0, 10))
            is String -> space.take(10)
            else -> ""
        }
        val allow: Set<String>? = if (replacer is JsArray) replacer.list.map { x -> it.toStr(x) }.toSet() else null
        val fn = replacer as? JsFunction
        val stack = ArrayList<JsObject>()
        fun ser(holder: JsObject?, key: String, v0: Any?, indent: String): String? {
            var v = v0
            if (v is JsObject) {
                val tj = it.get(v, "toJSON")
                if (tj is JsFunction) v = tj.call(it, v, listOf(key))
            }
            if (fn != null) v = fn.call(it, holder ?: it.newObject(), listOf(key, v))
            when (v) {
                null -> return "null"
                is Boolean -> return v.toString()
                is Double -> return if (v.isNaN() || v.isInfinite()) "null" else it.numToStr(v)
                is String -> return quote(v)
                Undefined -> return null
                is JsFunction -> return null
            }
            val o = v as JsObject
            if (o is JsDate) return quote(Builtins.isoString(o.time))
            if (stack.any { s -> s === o }) throw it.typeError("Converting circular structure to JSON")
            stack.add(o)
            try {
                val inner = indent + gap
                if (o is JsArray) {
                    if (o.list.isEmpty()) return "[]"
                    val parts = o.list.mapIndexed { i, x -> ser(o, i.toString(), x, inner) ?: "null" }
                    return if (gap.isEmpty()) "[" + parts.joinToString(",") + "]"
                    else "[\n$inner" + parts.joinToString(",\n$inner") + "\n$indent]"
                }
                if (o is JsMap || o is JsRegExp || o is JsPromise) return "{}"
                val parts = ArrayList<String>()
                for (k in o.ownKeys()) {
                    if (allow != null && k !in allow) continue
                    val s = ser(o, k, it.get(o, k), inner) ?: continue
                    parts += quote(k) + (if (gap.isEmpty()) ":" else ": ") + s
                }
                if (parts.isEmpty()) return "{}"
                return if (gap.isEmpty()) "{" + parts.joinToString(",") + "}"
                else "{\n$inner" + parts.joinToString(",\n$inner") + "\n$indent}"
            } finally { stack.removeAt(stack.size - 1) }
        }
        val root = it.newObject()
        root.props[""] = value
        return ser(root, "", value, "") ?: Undefined
    }

    fun parse(it: Interp, text: String): Any? {
        var i = 0
        val n = text.length
        fun fail(): Nothing {
            if (i >= n) throw it.syntaxError("Unexpected end of JSON input")
            throw it.syntaxError("Unexpected token '${text[i]}', \"${text.take(30)}${if (n > 30) "..." else ""}\" is not valid JSON")
        }
        fun ws() { while (i < n && (text[i] == ' ' || text[i] == '\n' || text[i] == '\t' || text[i] == '\r')) i++ }
        fun str(): String {
            val sb = StringBuilder(); i++
            while (true) {
                if (i >= n) fail()
                val c = text[i]
                if (c == '"') { i++; return sb.toString() }
                if (c.code < 0x20) fail()
                if (c == '\\') {
                    i++; if (i >= n) fail()
                    when (text[i]) {
                        '"' -> sb.append('"'); '\\' -> sb.append('\\'); '/' -> sb.append('/')
                        'b' -> sb.append('\b'); 'f' -> sb.append('\u000C'); 'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t')
                        'u' -> { if (i + 4 >= n) fail(); sb.append(text.substring(i + 1, i + 5).toIntOrNull(16)?.toChar() ?: fail()); i += 4 }
                        else -> fail()
                    }
                    i++
                } else { sb.append(c); i++ }
            }
        }
        fun value(): Any? {
            ws()
            if (i >= n) fail()
            val c = text[i]
            when {
                c == '{' -> {
                    i++; val o = it.newObject(); ws()
                    if (i < n && text[i] == '}') { i++; return o }
                    while (true) {
                        ws(); if (i >= n || text[i] != '"') fail()
                        val k = str(); ws()
                        if (i >= n || text[i] != ':') fail()
                        i++
                        o.props[k] = value(); ws()
                        if (i < n && text[i] == ',') { i++; continue }
                        if (i < n && text[i] == '}') { i++; return o }
                        fail()
                    }
                }
                c == '[' -> {
                    i++; val a = it.newArray(); ws()
                    if (i < n && text[i] == ']') { i++; return a }
                    while (true) {
                        a.list += value(); ws()
                        if (i < n && text[i] == ',') { i++; continue }
                        if (i < n && text[i] == ']') { i++; return a }
                        fail()
                    }
                }
                c == '"' -> return str()
                text.startsWith("true", i) -> { i += 4; return true }
                text.startsWith("false", i) -> { i += 5; return false }
                text.startsWith("null", i) -> { i += 4; return null }
                c == '-' || c.isDigit() -> {
                    val st = i
                    if (text[i] == '-') i++
                    if (i >= n || !text[i].isDigit()) fail()
                    while (i < n && text[i].isDigit()) i++
                    if (i < n && text[i] == '.') { i++; if (i >= n || !text[i].isDigit()) fail(); while (i < n && text[i].isDigit()) i++ }
                    if (i < n && (text[i] == 'e' || text[i] == 'E')) { i++; if (i < n && (text[i] == '+' || text[i] == '-')) i++; if (i >= n || !text[i].isDigit()) fail(); while (i < n && text[i].isDigit()) i++ }
                    return text.substring(st, i).toDouble()
                }
                else -> fail()
            }
        }
        val v = value(); ws()
        if (i < n) fail()
        return v
    }
}
