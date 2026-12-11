package com.example.domain

import kotlin.math.E
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject

data class ReplEvalResult(
    val outputLines: List<String> = emptyList(),
    val lastValue: String? = null,
    val isError: Boolean = false
)

class ReplScope {
    val vars: MutableMap<String, Any?> = linkedMapOf()

    fun clear() {
        vars.clear()
    }
}

/**
 * Sandboxed, deterministic in-app REPL & expression evaluator supporting JS-like syntax
 * (let/const/var, arithmetic, strings, arrays, JSON, Math.*, console.log/print).
 * Runs purely in Kotlin with zero Dynamic Code Loading (DCL).
 */
object MiniReplEvaluator {

    fun eval(source: String, scope: ReplScope = ReplScope()): ReplEvalResult {
        val printed = mutableListOf<String>()
        val statements = splitStatements(source)
        if (statements.isEmpty()) return ReplEvalResult()

        var lastVal: Any? = Unit
        return try {
            for (stmt in statements) {
                lastVal = evalStatement(stmt, scope, printed)
            }
            val formatted = if (lastVal === Unit) null else formatValue(lastVal)
            ReplEvalResult(outputLines = printed, lastValue = formatted)
        } catch (e: Exception) {
            ReplEvalResult(
                outputLines = printed + listOf("Error: ${e.message ?: "Evaluation error"}"),
                isError = true
            )
        }
    }

    fun formatValue(value: Any?): String = when (value) {
        null -> "null"
        Unit -> "undefined"
        is String -> "\"$value\""
        is Double -> {
            if (value.isNaN()) "NaN"
            else if (value.isInfinite()) if (value > 0) "Infinity" else "-Infinity"
            else if (value % 1.0 == 0.0 && abs(value) < 1e15) value.toLong().toString()
            else value.toString()
        }
        is List<*> -> "[${value.joinToString(", ") { formatValue(it) }}]"
        is Map<*, *> -> "{${value.entries.joinToString(", ") { "${it.key}: ${formatValue(it.value)}" }}}"
        else -> value.toString()
    }

    fun formatPrintArg(value: Any?): String = when (value) {
        null -> "null"
        Unit -> "undefined"
        is String -> value
        is Double -> if (value % 1.0 == 0.0 && abs(value) < 1e15) value.toLong().toString() else value.toString()
        is List<*> -> "[${value.joinToString(", ") { formatValue(it) }}]"
        is Map<*, *> -> "{${value.entries.joinToString(", ") { "${it.key}: ${formatValue(it.value)}" }}}"
        else -> value.toString()
    }

    private fun evalStatement(raw: String, scope: ReplScope, printed: MutableList<String>): Any? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("//")) return Unit

        // Declaration: let / const / var x = expr
        val declMatch = Regex("""^(?:let|const|var)\s+([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.+)$""").matchEntire(trimmed)
        if (declMatch != null) {
            val name = declMatch.groupValues[1]
            val value = Parser(declMatch.groupValues[2], scope, printed).parseExpression()
            scope.vars[name] = value
            return Unit
        }

        // Compound assignment: x += expr, -=, *=, /=
        val compMatch = Regex("""^([A-Za-z_][A-Za-z0-9_]*)\s*(\+=|-=|\*=|/=)\s*(.+)$""").matchEntire(trimmed)
        if (compMatch != null) {
            val name = compMatch.groupValues[1]
            val op = compMatch.groupValues[2]
            val rhs = Parser(compMatch.groupValues[3], scope, printed).parseExpression()
            val cur = scope.vars[name]
            val next = when (op) {
                "+=" -> addValues(cur, rhs)
                "-=" -> asNumber(cur) - asNumber(rhs)
                "*=" -> asNumber(cur) * asNumber(rhs)
                "/=" -> asNumber(cur) / asNumber(rhs)
                else -> rhs
            }
            scope.vars[name] = next
            return next
        }

        // Simple assignment: x = expr (avoid ==, ===)
        val assignMatch = Regex("""^([A-Za-z_][A-Za-z0-9_]*)\s*=(?!=)\s*(.+)$""").matchEntire(trimmed)
        if (assignMatch != null) {
            val name = assignMatch.groupValues[1]
            val value = Parser(assignMatch.groupValues[2], scope, printed).parseExpression()
            scope.vars[name] = value
            return value
        }

        val value = Parser(trimmed, scope, printed).parseExpression()
        return value
    }

    private fun splitStatements(source: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        var escaped = false
        var paren = 0
        var bracket = 0
        var brace = 0
        for (ch in source) {
            if (escaped) {
                cur.append(ch)
                escaped = false
                continue
            }
            if (quote != null) {
                cur.append(ch)
                if (ch == '\\') escaped = true
                else if (ch == quote) quote = null
                continue
            }
            when (ch) {
                '\'', '"' -> {
                    quote = ch
                    cur.append(ch)
                }
                '(' -> { paren++; cur.append(ch) }
                ')' -> { paren--; cur.append(ch) }
                '[' -> { bracket++; cur.append(ch) }
                ']' -> { bracket--; cur.append(ch) }
                '{' -> { brace++; cur.append(ch) }
                '}' -> { brace--; cur.append(ch) }
                ';', '\n' -> {
                    if (paren == 0 && bracket == 0 && brace == 0) {
                        val s = cur.toString().trim()
                        if (s.isNotEmpty()) out.add(s)
                        cur.clear()
                    } else {
                        cur.append(ch)
                    }
                }
                else -> cur.append(ch)
            }
        }
        val tail = cur.toString().trim()
        if (tail.isNotEmpty()) out.add(tail)
        return out
    }

    private fun addValues(a: Any?, b: Any?): Any =
        if (a is String || b is String) "${formatPrintArg(a)}${formatPrintArg(b)}"
        else asNumber(a) + asNumber(b)

    private fun asNumber(v: Any?): Double = when (v) {
        is Number -> v.toDouble()
        is Boolean -> if (v) 1.0 else 0.0
        is String -> v.toDoubleOrNull() ?: Double.NaN
        null -> 0.0
        else -> Double.NaN
    }

    private fun asBool(v: Any?): Boolean = when (v) {
        null, Unit -> false
        is Boolean -> v
        is Number -> v.toDouble() != 0.0 && !v.toDouble().isNaN()
        is String -> v.isNotEmpty()
        else -> true
    }

    private class Parser(
        private val input: String,
        private val scope: ReplScope,
        private val printed: MutableList<String>
    ) {
        private var pos = 0

        fun parseExpression(): Any? {
            val v = parseTernary()
            skipWs()
            if (pos < input.length) {
                throw IllegalArgumentException("Unexpected token '${input.substring(pos).take(12)}'")
            }
            return v
        }

        private fun parseTernary(): Any? {
            val cond = parseOr()
            skipWs()
            if (match("?")) {
                val ifTrue = parseTernary()
                expect(":")
                val ifFalse = parseTernary()
                return if (asBool(cond)) ifTrue else ifFalse
            }
            return cond
        }

        private fun parseOr(): Any? {
            var left = parseAnd()
            while (true) {
                skipWs()
                if (match("||")) {
                    val right = parseAnd()
                    left = if (asBool(left)) left else right
                } else break
            }
            return left
        }

        private fun parseAnd(): Any? {
            var left = parseEquality()
            while (true) {
                skipWs()
                if (match("&&")) {
                    val right = parseEquality()
                    left = if (asBool(left)) right else left
                } else break
            }
            return left
        }

        private fun parseEquality(): Any? {
            var left = parseComparison()
            while (true) {
                skipWs()
                when {
                    match("===") -> left = valuesEqual(left, parseComparison(), strict = true)
                    match("!==") -> left = !valuesEqual(left, parseComparison(), strict = true)
                    match("==") -> left = valuesEqual(left, parseComparison(), strict = false)
                    match("!=") -> left = !valuesEqual(left, parseComparison(), strict = false)
                    else -> return left
                }
            }
        }

        private fun parseComparison(): Any? {
            var left = parseAddSub()
            while (true) {
                skipWs()
                when {
                    match("<=") -> left = asNumber(left) <= asNumber(parseAddSub())
                    match(">=") -> left = asNumber(left) >= asNumber(parseAddSub())
                    match("<") -> left = asNumber(left) < asNumber(parseAddSub())
                    match(">") -> left = asNumber(left) > asNumber(parseAddSub())
                    else -> return left
                }
            }
        }

        private fun parseAddSub(): Any? {
            var left = parseMulDiv()
            while (true) {
                skipWs()
                when {
                    match("+") -> left = addValues(left, parseMulDiv())
                    match("-") -> left = asNumber(left) - asNumber(parseMulDiv())
                    else -> return left
                }
            }
        }

        private fun parseMulDiv(): Any? {
            var left = parsePower()
            while (true) {
                skipWs()
                when {
                    match("*") -> left = asNumber(left) * asNumber(parsePower())
                    match("/") -> left = asNumber(left) / asNumber(parsePower())
                    match("%") -> left = asNumber(left) % asNumber(parsePower())
                    else -> return left
                }
            }
        }

        private fun parsePower(): Any? {
            val base = parseUnary()
            skipWs()
            if (match("**") || match("^")) {
                return asNumber(base).pow(asNumber(parsePower()))
            }
            return base
        }

        private fun parseUnary(): Any? {
            skipWs()
            return when {
                match("!") -> !asBool(parseUnary())
                match("-") -> -asNumber(parseUnary())
                match("+") -> asNumber(parseUnary())
                else -> parsePostfix()
            }
        }

        private fun parsePostfix(): Any? {
            var target = parsePrimary()
            while (true) {
                skipWs()
                when {
                    match(".") -> {
                        val member = readIdent()
                        skipWs()
                        if (match("(")) {
                            val args = readArgs()
                            target = invokeMember(target, member, args)
                        } else {
                            target = readProperty(target, member)
                        }
                    }
                    match("[") -> {
                        val idxVal = parseTernary()
                        expect("]")
                        target = when (target) {
                            is List<*> -> {
                                val i = asNumber(idxVal).toInt()
                                target.getOrNull(i)
                            }
                            is String -> {
                                val i = asNumber(idxVal).toInt()
                                target.getOrNull(i)?.toString()
                            }
                            is Map<*, *> -> target[formatPrintArg(idxVal)]
                            else -> null
                        }
                    }
                    else -> break
                }
            }
            return target
        }

        private fun parsePrimary(): Any? {
            skipWs()
            if (pos >= input.length) throw IllegalArgumentException("Unexpected end of expression")
            return when (val ch = input[pos]) {
                '(' -> {
                    pos++
                    val v = parseTernary()
                    expect(")")
                    v
                }
                '[' -> parseArrayLiteral()
                '{' -> parseObjectLiteral()
                '"', '\'' -> readString(ch)
                in '0'..'9' -> readNumber()
                else -> {
                    val ident = readIdent()
                    skipWs()
                    if (match("(")) {
                        val args = readArgs()
                        invokeGlobal(ident, args)
                    } else {
                        when (ident) {
                            "true" -> true
                            "false" -> false
                            "null" -> null
                            "undefined" -> Unit
                            "Math" -> BuiltinNamespace.MATH
                            "JSON" -> BuiltinNamespace.JSON
                            "console" -> BuiltinNamespace.CONSOLE
                            "Object" -> BuiltinNamespace.OBJECT
                            "Array" -> BuiltinNamespace.ARRAY
                            "Date" -> BuiltinNamespace.DATE
                            else -> scope.vars[ident] ?: throw IllegalArgumentException("ReferenceError: '$ident' is not defined")
                        }
                    }
                }
            }
        }

        private fun parseArrayLiteral(): List<Any?> {
            pos++ // '['
            val list = mutableListOf<Any?>()
            skipWs()
            if (match("]")) return list
            while (true) {
                list.add(parseTernary())
                skipWs()
                if (match(",")) {
                    skipWs()
                    if (peek() == ']') { pos++; break }
                } else {
                    expect("]")
                    break
                }
            }
            return list
        }

        private fun parseObjectLiteral(): Map<String, Any?> {
            pos++ // '{'
            val map = linkedMapOf<String, Any?>()
            skipWs()
            if (match("}")) return map
            while (true) {
                skipWs()
                val key = if (peek() == '"' || peek() == '\'') readString(peek()!!) else readIdent()
                expect(":")
                val value = parseTernary()
                map[key] = value
                skipWs()
                if (match(",")) {
                    skipWs()
                    if (peek() == '}') { pos++; break }
                } else {
                    expect("}")
                    break
                }
            }
            return map
        }

        private fun readArgs(): List<Any?> {
            val args = mutableListOf<Any?>()
            skipWs()
            if (match(")")) return args
            while (true) {
                args.add(parseTernary())
                skipWs()
                if (!match(",")) {
                    expect(")")
                    break
                }
            }
            return args
        }

        private fun readString(quote: Char): String {
            pos++
            val sb = StringBuilder()
            while (pos < input.length) {
                val c = input[pos++]
                if (c == quote) return sb.toString()
                if (c == '\\' && pos < input.length) {
                    val esc = input[pos++]
                    sb.append(
                        when (esc) {
                            'n' -> '\n'
                            't' -> '\t'
                            'r' -> '\r'
                            '\\' -> '\\'
                            '\'' -> '\''
                            '"' -> '"'
                            else -> esc
                        }
                    )
                } else {
                    sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated string literal")
        }

        private fun readNumber(): Double {
            val start = pos
            var hasDot = false
            while (pos < input.length) {
                val c = input[pos]
                if (c.isDigit()) pos++
                else if (c == '.' && !hasDot) { hasDot = true; pos++ }
                else break
            }
            return input.substring(start, pos).toDouble()
        }

        private fun readIdent(): String {
            skipWs()
            val start = pos
            while (pos < input.length && (input[pos].isLetterOrDigit() || input[pos] == '_' || input[pos] == '$')) {
                pos++
            }
            if (pos == start) throw IllegalArgumentException("Expected identifier near '${input.substring(pos).take(10)}'")
            return input.substring(start, pos)
        }

        private fun invokeGlobal(name: String, args: List<Any?>): Any? = when (name) {
            "print", "log" -> {
                val line = args.joinToString(" ") { formatPrintArg(it) }
                printed.add(line)
                Unit
            }
            "len" -> when (val a = args.firstOrNull()) {
                is String -> a.length.toDouble()
                is List<*> -> a.size.toDouble()
                is Map<*, *> -> a.size.toDouble()
                else -> 0.0
            }
            "Number" -> asNumber(args.firstOrNull())
            "String" -> formatPrintArg(args.firstOrNull())
            "Boolean" -> asBool(args.firstOrNull())
            "range" -> {
                val a = args.getOrNull(0)?.let { asNumber(it).toInt() } ?: 0
                val b = args.getOrNull(1)?.let { asNumber(it).toInt() }
                if (b == null) (0 until a).map { it.toDouble() }
                else (a until b).map { it.toDouble() }
            }
            else -> throw IllegalArgumentException("Unknown function '$name'")
        }

        private fun readProperty(target: Any?, prop: String): Any? = when (target) {
            BuiltinNamespace.MATH -> when (prop) {
                "PI" -> PI
                "E" -> E
                else -> throw IllegalArgumentException("Unknown Math property '$prop'")
            }
            is String -> when (prop) {
                "length" -> target.length.toDouble()
                else -> null
            }
            is List<*> -> when (prop) {
                "length" -> target.size.toDouble()
                else -> null
            }
            is Map<*, *> -> target[prop]
            else -> null
        }

        private fun invokeMember(target: Any?, method: String, args: List<Any?>): Any? = when (target) {
            BuiltinNamespace.CONSOLE -> when (method) {
                "log", "info", "warn", "error" -> {
                    printed.add(args.joinToString(" ") { formatPrintArg(it) })
                    Unit
                }
                else -> throw IllegalArgumentException("Unknown console method '$method'")
            }
            BuiltinNamespace.MATH -> when (method) {
                "sqrt" -> sqrt(asNumber(args.firstOrNull()))
                "pow" -> asNumber(args.getOrNull(0)).pow(asNumber(args.getOrNull(1)))
                "abs" -> abs(asNumber(args.firstOrNull()))
                "round" -> round(asNumber(args.firstOrNull()))
                "floor" -> floor(asNumber(args.firstOrNull()))
                "ceil" -> ceil(asNumber(args.firstOrNull()))
                "sin" -> sin(asNumber(args.firstOrNull()))
                "cos" -> cos(asNumber(args.firstOrNull()))
                "tan" -> tan(asNumber(args.firstOrNull()))
                "log" -> ln(asNumber(args.firstOrNull()))
                "max" -> args.maxOfOrNull { asNumber(it) } ?: Double.NEGATIVE_INFINITY
                "min" -> args.minOfOrNull { asNumber(it) } ?: Double.POSITIVE_INFINITY
                "random" -> Random.nextDouble()
                else -> throw IllegalArgumentException("Unknown Math.$method")
            }
            BuiltinNamespace.JSON -> when (method) {
                "stringify" -> toJsonString(args.firstOrNull())
                "parse" -> fromJsonString(formatPrintArg(args.firstOrNull()))
                else -> throw IllegalArgumentException("Unknown JSON.$method")
            }
            BuiltinNamespace.OBJECT -> when (method) {
                "keys" -> (args.firstOrNull() as? Map<*, *>)?.keys?.map { it.toString() } ?: emptyList<String>()
                "values" -> (args.firstOrNull() as? Map<*, *>)?.values?.toList() ?: emptyList<Any?>()
                else -> throw IllegalArgumentException("Unknown Object.$method")
            }
            BuiltinNamespace.ARRAY -> when (method) {
                "isArray" -> args.firstOrNull() is List<*>
                else -> throw IllegalArgumentException("Unknown Array.$method")
            }
            BuiltinNamespace.DATE -> when (method) {
                "now" -> System.currentTimeMillis().toDouble()
                else -> throw IllegalArgumentException("Unknown Date.$method")
            }
            is String -> when (method) {
                "toUpperCase", "upper" -> target.uppercase()
                "toLowerCase", "lower" -> target.lowercase()
                "trim" -> target.trim()
                "split" -> target.split(formatPrintArg(args.firstOrNull() ?: ""))
                "includes", "contains" -> target.contains(formatPrintArg(args.firstOrNull()))
                "startsWith" -> target.startsWith(formatPrintArg(args.firstOrNull()))
                "endsWith" -> target.endsWith(formatPrintArg(args.firstOrNull()))
                "replace" -> target.replace(
                    formatPrintArg(args.getOrNull(0)),
                    formatPrintArg(args.getOrNull(1))
                )
                "slice" -> {
                    val start = asNumber(args.getOrNull(0)).toInt().coerceIn(0, target.length)
                    val end = (args.getOrNull(1)?.let { asNumber(it).toInt() } ?: target.length)
                        .coerceIn(start, target.length)
                    target.substring(start, end)
                }
                else -> throw IllegalArgumentException("Unknown string method '$method'")
            }
            is List<*> -> when (method) {
                "join" -> target.joinToString(args.firstOrNull()?.let { formatPrintArg(it) } ?: ",") { formatPrintArg(it) }
                "includes" -> target.any { valuesEqual(it, args.firstOrNull(), strict = false) }
                "reverse" -> target.reversed()
                "slice" -> {
                    val start = asNumber(args.getOrNull(0)).toInt().coerceIn(0, target.size)
                    val end = (args.getOrNull(1)?.let { asNumber(it).toInt() } ?: target.size)
                        .coerceIn(start, target.size)
                    target.subList(start, end).toList()
                }
                else -> throw IllegalArgumentException("Unknown array method '$method'")
            }
            else -> throw IllegalArgumentException("Cannot call '$method' on ${formatValue(target)}")
        }

        private fun valuesEqual(a: Any?, b: Any?, strict: Boolean): Boolean {
            if (a is Number && b is Number) return a.toDouble() == b.toDouble()
            if (!strict && ((a is Number && b is String) || (a is String && b is Number))) {
                return asNumber(a) == asNumber(b)
            }
            return a == b
        }

        private fun skipWs() {
            while (pos < input.length && input[pos].isWhitespace()) pos++
        }

        private fun peek(): Char? = input.getOrNull(pos)

        private fun match(token: String): Boolean {
            skipWs()
            if (input.startsWith(token, pos)) {
                pos += token.length
                return true
            }
            return false
        }

        private fun expect(token: String) {
            if (!match(token)) {
                throw IllegalArgumentException("Expected '$token' near '${input.substring(pos).take(10)}'")
            }
        }
    }

    private enum class BuiltinNamespace { MATH, JSON, CONSOLE, OBJECT, ARRAY, DATE }

    private fun toJsonString(v: Any?): String = when (v) {
        null, Unit -> "null"
        is Map<*, *> -> JSONObject().apply {
            v.forEach { (k, value) -> put(k.toString(), toJsonElement(value)) }
        }.toString()
        is List<*> -> JSONArray().apply {
            v.forEach { put(toJsonElement(it)) }
        }.toString()
        is String -> JSONObject.quote(v)
        else -> formatPrintArg(v)
    }

    private fun toJsonElement(v: Any?): Any = when (v) {
        null, Unit -> JSONObject.NULL
        is Map<*, *> -> JSONObject().apply { v.forEach { (k, val2) -> put(k.toString(), toJsonElement(val2)) } }
        is List<*> -> JSONArray().apply { v.forEach { put(toJsonElement(it)) } }
        is Double -> if (v % 1.0 == 0.0 && abs(v) < 1e15) v.toLong() else v
        else -> v
    }

    private fun fromJsonString(raw: String): Any? {
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("{") -> jsonObjToMap(JSONObject(trimmed))
            trimmed.startsWith("[") -> jsonArrToList(JSONArray(trimmed))
            trimmed == "null" -> null
            trimmed == "true" -> true
            trimmed == "false" -> false
            trimmed.toDoubleOrNull() != null -> trimmed.toDouble()
            else -> trimmed.removeSurrounding("\"")
        }
    }

    private fun jsonObjToMap(obj: JSONObject): Map<String, Any?> {
        val out = linkedMapOf<String, Any?>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            out[k] = unwrapJson(obj.get(k))
        }
        return out
    }

    private fun jsonArrToList(arr: JSONArray): List<Any?> =
        (0 until arr.length()).map { unwrapJson(arr.get(it)) }

    private fun unwrapJson(v: Any?): Any? = when (v) {
        null, JSONObject.NULL -> null
        is JSONObject -> jsonObjToMap(v)
        is JSONArray -> jsonArrToList(v)
        is Number -> v.toDouble()
        else -> v
    }
}
