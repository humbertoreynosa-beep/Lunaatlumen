package com.example.domain

import com.example.data.model.SheetCell
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sqrt

object FormulaEngine {
    const val COLS = 26
    const val ROWS = 100

    fun colName(colIndex: Int): String {
        if (colIndex < 0) return ""
        return if (colIndex < 26) {
            ('A'.code + colIndex).toChar().toString()
        } else {
            val first = ('A'.code + (colIndex / 26) - 1).toChar()
            val second = ('A'.code + (colIndex % 26)).toChar()
            "$first$second"
        }
    }

    fun refName(colIndex: Int, rowIndex: Int): String = "${colName(colIndex)}${rowIndex + 1}"

    data class CellCoord(val col: Int, val row: Int)

    private val REF_REGEX = Regex("""^\$?([A-Za-z]{1,2})\$?(\d+)$""")

    fun parseRef(ref: String): CellCoord? {
        val m = REF_REGEX.matchEntire(ref.trim()) ?: return null
        val letters = m.groupValues[1].uppercase(Locale.US)
        val rowNum = m.groupValues[2].toIntOrNull() ?: return null
        if (rowNum < 1 || rowNum > 10000) return null
        val col = if (letters.length == 1) {
            letters[0].code - 'A'.code
        } else {
            (letters[0].code - 'A'.code + 1) * 26 + (letters[1].code - 'A'.code)
        }
        return CellCoord(col, rowNum - 1)
    }

    private class SheetEvalException(val sheetCode: String) : RuntimeException(sheetCode)

    private sealed class Token {
        data class Num(val v: Double) : Token()
        data class Range(val v: String) : Token()
        data class Id(val v: String) : Token()
        data class Str(val v: String) : Token()
        data class Op(val v: String) : Token()
    }

    private val TOKEN_REGEX = Regex(
        """(\d+\.?\d*(?:[eE][+-]?\d+)?|\.\d+)|(\$?[A-Za-z]{1,2}\$?\d+:\$?[A-Za-z]{1,2}\$?\d+)|([A-Za-z_][A-Za-z0-9_.]*)|("(?:[^"]|"")*")|(<=|>=|<>|[-+*/^(),<>=&%])"""
    )

    fun evaluateAll(cells: Map<String, SheetCell>): Map<String, Any> {
        val cache = mutableMapOf<String, Any>()
        for (id in cells.keys) {
            evaluateCell(id, cells, cache, mutableSetOf())
        }
        return cache
    }

    fun evaluateCell(
        id: String,
        cells: Map<String, SheetCell>,
        cache: MutableMap<String, Any>,
        stack: MutableSet<String> = mutableSetOf()
    ): Any {
        cache[id]?.let { return it }
        val raw = cells[id]?.v
        val result: Any = when {
            raw.isNullOrEmpty() -> ""
            raw.startsWith("=") -> {
                if (stack.contains(id)) {
                    return "#CIRC!"
                }
                stack.add(id)
                val eval = try {
                    val v = evaluateFormula(raw.substring(1)) { ref ->
                        val resolved = evaluateCell(ref, cells, cache, stack)
                        if (resolved is String && resolved.startsWith("#") &&
                            (resolved.endsWith("!") || resolved.endsWith("?"))
                        ) {
                            throw SheetEvalException(resolved)
                        }
                        resolved
                    }
                    if (v is List<*>) "#VALUE!" else v
                } catch (e: SheetEvalException) {
                    e.sheetCode
                } catch (_: Exception) {
                    "#ERROR!"
                }
                stack.remove(id)
                eval
            }
            else -> {
                val trimmed = raw.trim()
                val num = if (trimmed.isNotEmpty()) trimmed.toDoubleOrNull() else null
                if (num != null && num.isFinite()) num else raw
            }
        }
        cache[id] = result
        return result
    }

    fun extractDependencies(raw: String?): Set<String> {
        if (raw.isNullOrBlank() || !raw.startsWith("=")) return emptySet()
        val src = raw.substring(1).trim()
        if (src.isEmpty()) return emptySet()
        val deps = linkedSetOf<String>()
        var idx = 0
        while (idx < src.length) {
            while (idx < src.length && src[idx].isWhitespace()) idx++
            if (idx >= src.length) break
            val m = TOKEN_REGEX.matchAt(src, idx)
            if (m == null) {
                idx++
                continue
            }
            idx = m.range.last + 1
            when {
                m.groupValues[2].isNotEmpty() -> {
                    val parts = m.groupValues[2].uppercase(Locale.US).split(":")
                    val a = parseRef(parts[0])
                    val b = parseRef(parts[1])
                    if (a != null && b != null) {
                        val r0 = minOf(a.row, b.row).coerceIn(0, ROWS - 1)
                        val r1 = maxOf(a.row, b.row).coerceIn(0, ROWS - 1)
                        val c0 = minOf(a.col, b.col).coerceIn(0, COLS - 1)
                        val c1 = maxOf(a.col, b.col).coerceIn(0, COLS - 1)
                        for (r in r0..r1) {
                            for (c in c0..c1) {
                                deps.add(refName(c, r))
                            }
                        }
                    }
                }
                m.groupValues[3].isNotEmpty() -> {
                    val idUpper = m.groupValues[3].uppercase(Locale.US)
                    var peekIdx = idx
                    while (peekIdx < src.length && src[peekIdx].isWhitespace()) peekIdx++
                    val isFunctionCall = peekIdx < src.length && src[peekIdx] == '('
                    if (!isFunctionCall && idUpper != "TRUE" && idUpper != "FALSE") {
                        val coord = parseRef(idUpper)
                        if (coord != null && coord.col in 0 until COLS && coord.row in 0 until ROWS) {
                            deps.add(refName(coord.col, coord.row))
                        }
                    }
                }
            }
        }
        return deps
    }

    class SheetDependencyGraph(initialCells: Map<String, SheetCell> = emptyMap()) {
        private var currentCells: Map<String, SheetCell> = emptyMap()
        private val depsByCell = mutableMapOf<String, Set<String>>()
        private val revDepsByCell = mutableMapOf<String, MutableSet<String>>()
        private val cache = mutableMapOf<String, Any>()

        var lastRecalculatedCells: Set<String> = emptySet()
            private set

        init {
            reset(initialCells)
        }

        fun values(): Map<String, Any> = cache.toMap()

        fun reset(cells: Map<String, SheetCell>) {
            currentCells = cells.toMap()
            depsByCell.clear()
            revDepsByCell.clear()
            cache.clear()
            for ((id, cell) in currentCells) {
                val deps = extractDependencies(cell.v)
                if (deps.isNotEmpty()) {
                    depsByCell[id] = deps
                    for (dep in deps) {
                        revDepsByCell.getOrPut(dep) { mutableSetOf() }.add(id)
                    }
                }
            }
            for (id in currentCells.keys) {
                evaluateCell(id, currentCells, cache, mutableSetOf())
            }
            lastRecalculatedCells = currentCells.keys.toSet()
        }

        fun syncWith(nextCells: Map<String, SheetCell>): Set<String> {
            val changed = linkedSetOf<String>()
            for ((id, cell) in nextCells) {
                if (currentCells[id]?.v != cell.v) {
                    changed.add(id)
                }
            }
            for (id in currentCells.keys) {
                if (id !in nextCells) {
                    changed.add(id)
                }
            }
            if (changed.isEmpty()) {
                currentCells = nextCells.toMap()
                lastRecalculatedCells = emptySet()
                return emptySet()
            }
            return updateCells(changed, nextCells)
        }

        fun updateCell(cellId: String, cell: SheetCell?, nextCells: Map<String, SheetCell>): Set<String> {
            return updateCells(setOf(cellId), nextCells)
        }

        fun updateCells(changedIds: Set<String>, nextCells: Map<String, SheetCell>): Set<String> {
            if (changedIds.isEmpty()) {
                currentCells = nextCells.toMap()
                lastRecalculatedCells = emptySet()
                return emptySet()
            }
            currentCells = nextCells.toMap()

            // Refresh forward and reverse edges for modified cells
            for (id in changedIds) {
                val oldDeps = depsByCell.remove(id).orEmpty()
                for (dep in oldDeps) {
                    revDepsByCell[dep]?.let { set ->
                        set.remove(id)
                        if (set.isEmpty()) revDepsByCell.remove(dep)
                    }
                }
                val newDeps = extractDependencies(currentCells[id]?.v)
                if (newDeps.isNotEmpty()) {
                    depsByCell[id] = newDeps
                    for (dep in newDeps) {
                        revDepsByCell.getOrPut(dep) { mutableSetOf() }.add(id)
                    }
                }
            }

            // Collect transitive closure of dependent cells via BFS
            val dirty = linkedSetOf<String>()
            val queue = ArrayDeque<String>()
            for (id in changedIds) {
                if (dirty.add(id)) queue.addLast(id)
            }
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                val dependents = revDepsByCell[cur] ?: continue
                for (dep in dependents) {
                    if (dirty.add(dep)) queue.addLast(dep)
                }
            }

            // Invalidate only the affected subgraph
            for (id in dirty) {
                cache.remove(id)
            }
            for (id in dirty) {
                if (currentCells.containsKey(id)) {
                    evaluateCell(id, currentCells, cache, mutableSetOf())
                }
            }
            lastRecalculatedCells = dirty
            return dirty
        }
    }

    fun formatValue(v: Any?): String = when (v) {
        null -> ""
        is Double -> {
            if (v.isNaN() || v.isInfinite()) "#NUM!"
            else if (v % 1.0 == 0.0 && abs(v) < 1e15) v.toLong().toString()
            else {
                val str = String.format(Locale.US, "%.10g", v)
                if (str.contains('.') && !str.contains('e', ignoreCase = true)) {
                    str.trimEnd('0').trimEnd('.')
                } else {
                    str
                }
            }
        }
        is Number -> formatValue(v.toDouble())
        is Boolean -> if (v) "TRUE" else "FALSE"
        else -> v.toString()
    }

    fun isErrorValue(v: Any?, rawFormula: String?): Boolean {
        return rawFormula?.startsWith("=") == true &&
            v is String &&
            v.startsWith("#") &&
            (v.endsWith("!") || v.endsWith("?"))
    }

    fun evaluateFormula(src: String, getCell: (String) -> Any): Any {
        val tokens = mutableListOf<Token>()
        val s = src.trim()
        var idx = 0
        while (idx < s.length) {
            while (idx < s.length && s[idx].isWhitespace()) idx++
            if (idx >= s.length) break
            val m = TOKEN_REGEX.matchAt(s, idx) ?: throw SheetEvalException("#ERROR!")
            idx = m.range.last + 1
            when {
                m.groupValues[1].isNotEmpty() ->
                    tokens.add(Token.Num(m.groupValues[1].toDoubleOrNull() ?: throw SheetEvalException("#ERROR!")))
                m.groupValues[2].isNotEmpty() ->
                    tokens.add(Token.Range(m.groupValues[2].uppercase(Locale.US)))
                m.groupValues[3].isNotEmpty() ->
                    tokens.add(Token.Id(m.groupValues[3].uppercase(Locale.US)))
                m.groupValues[4].isNotEmpty() -> {
                    val rawStr = m.groupValues[4]
                    tokens.add(Token.Str(rawStr.substring(1, rawStr.length - 1).replace("\"\"", "\"")))
                }
                else -> tokens.add(Token.Op(m.groupValues[5]))
            }
        }

        var pos = 0
        fun peek(): Token? = tokens.getOrNull(pos)
        fun next(): Token? = tokens.getOrNull(pos++)
        fun isOp(op: String): Boolean {
            val t = peek()
            return t is Token.Op && t.v == op
        }
        fun expect(op: String) {
            if (!isOp(op)) throw SheetEvalException("#ERROR!")
            pos++
        }

        fun toNum(v: Any?): Double = when (v) {
            is List<*> -> throw SheetEvalException("#VALUE!")
            null, "" -> 0.0
            is Boolean -> if (v) 1.0 else 0.0
            is Number -> v.toDouble()
            is String -> v.trim().toDoubleOrNull() ?: throw SheetEvalException("#VALUE!")
            else -> throw SheetEvalException("#VALUE!")
        }

        fun flatten(args: List<Any>): List<Any> {
            val out = mutableListOf<Any>()
            for (a in args) {
                if (a is List<*>) {
                    @Suppress("UNCHECKED_CAST")
                    out.addAll(flatten(a as List<Any>))
                } else {
                    out.add(a)
                }
            }
            return out
        }

        fun extractNums(args: List<Any>): List<Double> {
            return flatten(args).mapNotNull { item ->
                when (item) {
                    is Number -> item.toDouble()
                    is String -> item.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
                    else -> null
                }
            }
        }

        fun callFn(name: String, args: List<Any>): Any {
            return when (name) {
                "SUM" -> extractNums(args).sum()
                "AVERAGE" -> {
                    val n = extractNums(args)
                    if (n.isEmpty()) throw SheetEvalException("#DIV/0!")
                    n.sum() / n.size
                }
                "MIN" -> extractNums(args).minOrNull() ?: 0.0
                "MAX" -> extractNums(args).maxOrNull() ?: 0.0
                "COUNT" -> extractNums(args).size.toDouble()
                "COUNTA" -> flatten(args).count { it != "" }.toDouble()
                "PRODUCT" -> extractNums(args).fold(1.0) { acc, x -> acc * x }
                "ROUND" -> {
                    val value = toNum(args.getOrNull(0))
                    val digits = toNum(args.getOrNull(1) ?: 0.0)
                    val factor = 10.0.pow(digits)
                    round(value * factor) / factor
                }
                "ABS" -> abs(toNum(args.getOrNull(0)))
                "SQRT" -> {
                    val x = toNum(args.getOrNull(0))
                    if (x < 0) throw SheetEvalException("#NUM!")
                    sqrt(x)
                }
                "IF" -> {
                    val cond = args.getOrNull(0)
                    val truthy = when (cond) {
                        null -> false
                        is Boolean -> cond
                        is Number -> cond.toDouble() != 0.0
                        is String -> cond.isNotEmpty() && cond != "0" && !cond.equals("FALSE", ignoreCase = true)
                        else -> true
                    }
                    if (truthy) (args.getOrNull(1) ?: true) else (args.getOrNull(2) ?: false)
                }
                "MEDIAN" -> {
                    val sorted = extractNums(args).sorted()
                    if (sorted.isEmpty()) 0.0
                    else {
                        val m = sorted.size / 2
                        if (sorted.size % 2 == 1) sorted[m] else (sorted[m - 1] + sorted[m]) / 2.0
                    }
                }
                "CONCAT" -> flatten(args).joinToString("") { formatValue(it) }
                "LEN" -> (args.getOrNull(0)?.let { formatValue(it) } ?: "").length.toDouble()
                "UPPER" -> (args.getOrNull(0)?.let { formatValue(it) } ?: "").uppercase(Locale.getDefault())
                "LOWER" -> (args.getOrNull(0)?.let { formatValue(it) } ?: "").lowercase(Locale.getDefault())
                "PI" -> Math.PI
                "TODAY" -> SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                else -> throw SheetEvalException("#NAME?")
            }
        }

        lateinit var cmpExpr: () -> Any

        fun primExpr(): Any {
            val t = next() ?: throw SheetEvalException("#ERROR!")
            return when (t) {
                is Token.Num -> t.v
                is Token.Str -> t.v
                is Token.Range -> {
                    val parts = t.v.split(":")
                    val a = parseRef(parts[0]) ?: throw SheetEvalException("#REF!")
                    val b = parseRef(parts[1]) ?: throw SheetEvalException("#REF!")
                    val out = mutableListOf<Any>()
                    for (r in minOf(a.row, b.row)..maxOf(a.row, b.row)) {
                        for (c in minOf(a.col, b.col)..maxOf(a.col, b.col)) {
                            out.add(getCell(refName(c, r)))
                        }
                    }
                    out
                }
                is Token.Id -> {
                    if (isOp("(")) {
                        next()
                        val args = mutableListOf<Any>()
                        if (!isOp(")")) {
                            args.add(cmpExpr())
                            while (isOp(",")) {
                                next()
                                args.add(cmpExpr())
                            }
                        }
                        expect(")")
                        callFn(t.v, args)
                    } else if (t.v == "TRUE") {
                        true
                    } else if (t.v == "FALSE") {
                        false
                    } else {
                        val coord = parseRef(t.v) ?: throw SheetEvalException("#NAME?")
                        getCell(refName(coord.col, coord.row))
                    }
                }
                is Token.Op -> {
                    if (t.v == "(") {
                        val v = cmpExpr()
                        expect(")")
                        v
                    } else {
                        throw SheetEvalException("#ERROR!")
                    }
                }
            }
        }

        fun unaryExpr(): Any {
            if (isOp("-")) {
                next()
                return -toNum(unaryExpr())
            }
            if (isOp("+")) {
                next()
                return toNum(unaryExpr())
            }
            var v = primExpr()
            if (isOp("%")) {
                next()
                v = toNum(v) / 100.0
            }
            return v
        }

        fun powExpr(): Any {
            var left = unaryExpr()
            while (isOp("^")) {
                next()
                left = toNum(left).pow(toNum(unaryExpr()))
            }
            return left
        }

        fun mulExpr(): Any {
            var left = powExpr()
            while (isOp("*") || isOp("/")) {
                val op = (next() as Token.Op).v
                val right = powExpr()
                val rNum = toNum(right)
                if (op == "/") {
                    if (rNum == 0.0) throw SheetEvalException("#DIV/0!")
                    left = toNum(left) / rNum
                } else {
                    left = toNum(left) * rNum
                }
            }
            return left
        }

        fun addExpr(): Any {
            var left = mulExpr()
            while (isOp("+") || isOp("-")) {
                val op = (next() as Token.Op).v
                val right = mulExpr()
                left = if (op == "+") toNum(left) + toNum(right) else toNum(left) - toNum(right)
            }
            return left
        }

        fun catExpr(): Any {
            var left = addExpr()
            while (isOp("&")) {
                next()
                val right = addExpr()
                left = formatValue(left) + formatValue(right)
            }
            return left
        }

        cmpExpr = {
            var left = catExpr()
            while (true) {
                val p = peek()
                if (p is Token.Op && p.v in listOf("=", "<>", "<", ">", "<=", ">=")) {
                    next()
                    val right = catExpr()
                    left = if (left is String || right is String) {
                        val ls = formatValue(left)
                        val rs = formatValue(right)
                        when (p.v) {
                            "=" -> ls == rs
                            "<>" -> ls != rs
                            "<" -> ls < rs
                            ">" -> ls > rs
                            "<=" -> ls <= rs
                            else -> ls >= rs
                        }
                    } else {
                        val ln = toNum(left)
                        val rn = toNum(right)
                        when (p.v) {
                            "=" -> ln == rn
                            "<>" -> ln != rn
                            "<" -> ln < rn
                            ">" -> ln > rn
                            "<=" -> ln <= rn
                            else -> ln >= rn
                        }
                    }
                } else break
            }
            left
        }

        val result = cmpExpr()
        if (pos < tokens.size) throw SheetEvalException("#ERROR!")
        return result
    }

    private val SHIFT_REGEX = Regex("""("(?:[^"]|"")*")|(\$?)([A-Za-z]{1,2})(\$?)(\d+)(?![\w(])""")

    fun shiftFormula(formula: String, dc: Int, dr: Int): String {
        return SHIFT_REGEX.replace(formula) { m ->
            if (m.groupValues[1].isNotEmpty()) {
                m.value
            } else {
                val d1 = m.groupValues[2]
                val col = m.groupValues[3]
                val d2 = m.groupValues[4]
                val row = m.groupValues[5]
                val coord = parseRef("$col$row") ?: return@replace m.value
                val nc = if (d1.isNotEmpty()) coord.col else coord.col + dc
                val nr = if (d2.isNotEmpty()) coord.row else coord.row + dr
                if (nc < 0 || nr < 0) "#REF!" else "$d1${colName(nc)}$d2${nr + 1}"
            }
        }
    }

    fun csvToCells(text: String, delimiter: Char = ','): Map<String, SheetCell> {
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    delimiter -> {
                        currentRow.add(field.toString())
                        field.clear()
                    }
                    '\r', '\n' -> {
                        if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                        currentRow.add(field.toString())
                        rows.add(currentRow.toList())
                        currentRow.clear()
                        field.clear()
                    }
                    else -> field.append(ch)
                }
            }
            i++
        }
        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(field.toString())
            rows.add(currentRow.toList())
        }

        val out = linkedMapOf<String, SheetCell>()
        rows.forEachIndexed { rIdx, row ->
            row.forEachIndexed { cIdx, value ->
                if (value.isNotEmpty() && rIdx < ROWS && cIdx < COLS) {
                    out[refName(cIdx, rIdx)] = SheetCell(v = value)
                }
            }
        }
        return out
    }

    fun cellsToCsv(cells: Map<String, SheetCell>): String {
        var maxRow = -1
        var maxCol = -1
        for ((k, cell) in cells) {
            if (cell.v.isEmpty()) continue
            val coord = parseRef(k) ?: continue
            if (coord.row > maxRow) maxRow = coord.row
            if (coord.col > maxCol) maxCol = coord.col
        }
        if (maxRow < 0 || maxCol < 0) return ""
        return buildString {
            for (r in 0..maxRow) {
                if (r > 0) append('\n')
                for (c in 0..maxCol) {
                    if (c > 0) append(',')
                    val v = cells[refName(c, r)]?.v ?: ""
                    if (v.contains('"') || v.contains(',') || v.contains('\n')) {
                        append('"').append(v.replace("\"", "\"\"")).append('"')
                    } else {
                        append(v)
                    }
                }
            }
        }
    }
}
