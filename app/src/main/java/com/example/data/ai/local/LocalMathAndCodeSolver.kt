package com.example.data.ai.local

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Deterministic local mathematical expression solver, percentage/unit converter, and
 * idiomatic code synthesizer/analyzer supporting Luna's offline conversational runtime.
 */
object LocalMathAndCodeSolver {

    fun trySolveMathOrUnits(input: String): String? {
        val raw = input.trim()
        val q = raw.lowercase()

        // 1. Compound interest queries
        if (q.contains("compound") && q.contains("interest")) {
            val nums = Regex("""\d+(?:\.\d+)?""").findAll(raw).map { it.value.toDouble() }.toList()
            if (nums.size >= 3) {
                val principal = nums[0]
                val ratePct = nums[1]
                val years = nums[2]
                val n = if (q.contains("month")) 12.0 else 1.0
                val r = ratePct / 100.0
                val amount = principal * (1.0 + r / n).pow(n * years)
                val interest = amount - principal
                return buildString {
                    appendLine("Using `A = P × (1 + r/n)^(n×t)` with `P = ${fmt(principal)}`, `r = ${fmt(ratePct)}%`, `t = ${fmt(years)} years` (${if (n == 12.0) "monthly" else "annual"} compounding):")
                    appendLine("- **Final total**: **${fmt(amount)}**")
                    appendLine("- **Total interest earned**: **${fmt(interest)}**")
                    append("- **Doubling estimate (Rule of 72)**: ~${fmt(72.0 / ratePct.coerceAtLeast(0.01))} years")
                }
            }
        }

        // 2. Unit conversions ("convert 5 miles to km", "72 f in c", "100 kg to lbs")
        val convMatch = Regex(
            """(?:convert\s+|what\s+is\s+)?(-?\d+(?:\.\d+)?)\s*°?\s*(km|kilometers?|mi|miles?|m|meters?|ft|feet|cm|in|inches?|kg|kilograms?|lb|lbs|pounds?|g|grams?|oz|ounces?|c|celsius|f|fahrenheit|mb|gb|tb|kb|min|minutes?|hr|hours?|sec|seconds?)\s+(?:to|in|into|as)\s+°?(km|kilometers?|mi|miles?|m|meters?|ft|feet|cm|in|inches?|kg|kilograms?|lb|lbs|pounds?|g|grams?|oz|ounces?|c|celsius|f|fahrenheit|mb|gb|tb|kb|min|minutes?|hr|hours?|sec|seconds?)\b""",
            RegexOption.IGNORE_CASE
        ).find(raw)
        if (convMatch != null) {
            val value = convMatch.groupValues[1].toDoubleOrNull()
            val from = normalizeUnit(convMatch.groupValues[2])
            val to = normalizeUnit(convMatch.groupValues[3])
            if (value != null) {
                val converted = convertUnits(value, from, to)
                if (converted != null) {
                    return "**${fmt(value)} $from** equals **${fmt(converted)} $to**."
                }
            }
        }

        // 3. Natural percentage math ("what is 15% of 240 plus 18", "18 percent of 350")
        val pctExpr = raw
            .replace(Regex("""(\d+(?:\.\d+)?)\s*(?:%|percent)\s+of\s+(\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)) { m ->
                "(${m.groupValues[1]} / 100.0 * ${m.groupValues[2]})"
            }
            .replace(Regex("""\bplus\b""", RegexOption.IGNORE_CASE), "+")
            .replace(Regex("""\bminus\b""", RegexOption.IGNORE_CASE), "-")
            .replace(Regex("""\btimes\b|\bmultiplied by\b""", RegexOption.IGNORE_CASE), "*")
            .replace(Regex("""\bdivided by\b""", RegexOption.IGNORE_CASE), "/")

        // 4. Direct arithmetic expression extraction
        val candidate = extractMathExpression(pctExpr)
        if (candidate != null) {
            val result = evaluateExpression(candidate)
            if (result != null && result.isFinite()) {
                return buildString {
                    append("**${fmt(result)}**")
                    if (candidate != fmt(result)) {
                        append(" (from `$candidate`)")
                    }
                }
            }
        }
        return null
    }

    fun synthesizeCodeForRequest(rawPrompt: String): Pair<String, String>? {
        val q = rawPrompt.lowercase()
        val wantsCode = q.containsAny(
            "write a", "write me", "write an", "create a function", "implement",
            "example in", "code for", "snippet", "how do i write", "show me how to code",
            "kotlin", "python", "javascript", "sql", "html", "coroutines", "json"
        ) && q.containsAny(
            "function", "script", "code", "class", "query", "parse", "sort", "binary search",
            "fibonacci", "palindrome", "coroutine", "flow", "api", "fetch", "debounce", "regex", "html"
        )
        if (!wantsCode) return null

        val lang = when {
            q.contains("python") || q.contains(".py") -> "python"
            q.contains("javascript") || q.contains("typescript") || q.contains("fetch") -> "javascript"
            q.contains("sql") -> "sql"
            q.contains("html") -> "html"
            else -> "kotlin"
        }

        val snippet = when {
            q.contains("binary search") -> when (lang) {
                "python" -> """
                    def binary_search(nums: list[int], target: int) -> int:
                        left, right = 0, len(nums) - 1
                        while left <= right:
                            mid = left + (right - left) // 2
                            if nums[mid] == target:
                                return mid
                            if nums[mid] < target:
                                left = mid + 1
                            else:
                                right = mid - 1
                        return -1
                """.trimIndent()
                else -> """
                    fun binarySearch(nums: IntArray, target: Int): Int {
                        var left = 0
                        var right = nums.lastIndex
                        while (left <= right) {
                            val mid = left + (right - left) / 2
                            when {
                                nums[mid] == target -> return mid
                                nums[mid] < target -> left = mid + 1
                                else -> right = mid - 1
                            }
                        }
                        return -1
                    }
                """.trimIndent()
            }
            q.contains("json") -> when (lang) {
                "python" -> """
                    import json
                    from pathlib import Path

                    def load_json_safe(path: str) -> dict:
                        raw = Path(path).read_text(encoding="utf-8").strip()
                        if raw.startswith("```"):
                            raw = "\n".join(raw.splitlines()[1:-1])
                        data = json.loads(raw)
                        return data if isinstance(data, dict) else {}
                """.trimIndent()
                else -> """
                    fun parseSafeJson(rawInput: String): org.json.JSONObject? {
                        val cleaned = rawInput.trim()
                            .removePrefix("```json")
                            .removePrefix("```")
                            .removeSuffix("```")
                            .trim()
                        return runCatching { org.json.JSONObject(cleaned) }.getOrNull()
                    }
                """.trimIndent()
            }
            q.contains("coroutine") || q.contains("flow") -> """
                // ViewModel state flow + lifecycle-safe Compose collection
                private val _uiState = MutableStateFlow(UiState())
                val uiState: StateFlow<UiState> = _uiState.asStateFlow()

                fun refreshData() {
                    viewModelScope.launch(Dispatchers.IO) {
                        val result = repository.loadItems()
                        _uiState.update { it.copy(items = result, isLoading = false) }
                    }
                }
            """.trimIndent()
            q.contains("debounce") -> when (lang) {
                "javascript" -> """
                    function debounce(fn, waitMs = 250) {
                      let timer = null;
                      return (...args) => {
                        clearTimeout(timer);
                        timer = setTimeout(() => fn(...args), waitMs);
                      };
                    }
                """.trimIndent()
                else -> """
                    fun <T> Flow<T>.debounceLatest(waitMs: Long = 250L): Flow<T> =
                        this.debounce(waitMs).distinctUntilChanged()
                """.trimIndent()
            }
            q.contains("fibonacci") -> when (lang) {
                "python" -> """
                    def fibonacci(n: int) -> list[int]:
                        seq = []
                        a, b = 0, 1
                        for _ in range(max(0, n)):
                            seq.append(a)
                            a, b = b, a + b
                        return seq
                """.trimIndent()
                else -> """
                    fun fibonacci(n: Int): List<Long> = buildList {
                        var a = 0L
                        var b = 1L
                        repeat(n.coerceAtLeast(0)) {
                            add(a)
                            val next = a + b
                            a = b
                            b = next
                        }
                    }
                """.trimIndent()
            }
            q.contains("sql") -> """
                SELECT user_id, COUNT(*) AS event_count, MAX(created_at) AS last_seen
                FROM workspace_events
                WHERE status = 'active'
                GROUP BY user_id
                ORDER BY last_seen DESC
                LIMIT 25;
            """.trimIndent()
            else -> return null
        }

        return lang to snippet
    }

    private fun normalizeUnit(u: String): String = when (u.lowercase()) {
        "kilometer", "kilometers" -> "km"
        "mile", "miles" -> "mi"
        "meter", "meters" -> "m"
        "foot" -> "ft"
        "feet" -> "ft"
        "inch", "inches" -> "in"
        "kilogram", "kilograms" -> "kg"
        "lb", "lbs", "pound", "pounds" -> "lb"
        "gram", "grams" -> "g"
        "ounce", "ounces" -> "oz"
        "celsius" -> "c"
        "fahrenheit" -> "f"
        "minute", "minutes" -> "min"
        "hour", "hours" -> "hr"
        "second", "seconds" -> "sec"
        else -> u.lowercase()
    }

    private fun convertUnits(v: Double, from: String, to: String): Double? {
        if (from == to) return v
        if (from == "c" && to == "f") return v * 9.0 / 5.0 + 32.0
        if (from == "f" && to == "c") return (v - 32.0) * 5.0 / 9.0

        val lengthMeters = mapOf("km" to 1000.0, "mi" to 1609.344, "m" to 1.0, "ft" to 0.3048, "cm" to 0.01, "in" to 0.0254)
        if (from in lengthMeters && to in lengthMeters) {
            return v * lengthMeters.getValue(from) / lengthMeters.getValue(to)
        }
        val massGrams = mapOf("kg" to 1000.0, "g" to 1.0, "lb" to 453.59237, "oz" to 28.349523125)
        if (from in massGrams && to in massGrams) {
            return v * massGrams.getValue(from) / massGrams.getValue(to)
        }
        val dataBytes = mapOf("kb" to 1024.0, "mb" to 1048576.0, "gb" to 1073741824.0, "tb" to 1099511627776.0)
        if (from in dataBytes && to in dataBytes) {
            return v * dataBytes.getValue(from) / dataBytes.getValue(to)
        }
        val timeSec = mapOf("sec" to 1.0, "min" to 60.0, "hr" to 3600.0)
        if (from in timeSec && to in timeSec) {
            return v * timeSec.getValue(from) / timeSec.getValue(to)
        }
        return null
    }

    private fun extractMathExpression(input: String): String? {
        val stripped = input
            .replace(Regex("""^(?:what(?:'s| is)|calculate|compute|evaluate|solve)\s+""", RegexOption.IGNORE_CASE), "")
            .trim()
            .trimEnd('?', '.')
        if (Regex("""^[0-9+\-*/^().\s]+$""").matches(stripped) &&
            Regex("""[+\-*/^]""").containsMatchIn(stripped) &&
            Regex("""\d""").containsMatchIn(stripped)
        ) {
            return stripped
        }
        val inline = Regex("""(\(?-?\d+(?:\.\d+)?(?:\s*[+\-*/^]\s*\(?-?\d+(?:\.\d+)?\)?)+)""").find(input)?.value
        return inline?.trim()
    }

    private fun evaluateExpression(expr: String): Double? {
        return runCatching {
            object {
                var pos = -1
                var ch = 0
                fun nextChar() {
                    ch = if (++pos < expr.length) expr[pos].code else -1
                }
                fun eat(charToEat: Int): Boolean {
                    while (ch == ' '.code) nextChar()
                    if (ch == charToEat) {
                        nextChar()
                        return true
                    }
                    return false
                }
                fun parse(): Double {
                    nextChar()
                    val x = parseExpression()
                    while (ch == ' '.code) nextChar()
                    if (pos < expr.length) throw IllegalArgumentException("Unexpected char")
                    return x
                }
                fun parseExpression(): Double {
                    var x = parseTerm()
                    while (true) {
                        x = when {
                            eat('+'.code) -> x + parseTerm()
                            eat('-'.code) -> x - parseTerm()
                            else -> return x
                        }
                    }
                }
                fun parseTerm(): Double {
                    var x = parsePower()
                    while (true) {
                        x = when {
                            eat('*'.code) -> x * parsePower()
                            eat('/'.code) -> {
                                val d = parsePower()
                                if (abs(d) < 1e-12) Double.NaN else x / d
                            }
                            else -> return x
                        }
                    }
                }
                fun parsePower(): Double {
                    var x = parseFactor()
                    if (eat('^'.code)) x = x.pow(parsePower())
                    return x
                }
                fun parseFactor(): Double {
                    if (eat('+'.code)) return parseFactor()
                    if (eat('-'.code)) return -parseFactor()
                    val startPos = pos
                    val x = when {
                        eat('('.code) -> {
                            val inner = parseExpression()
                            eat(')'.code)
                            inner
                        }
                        ch in '0'.code..'9'.code || ch == '.'.code -> {
                            while (ch in '0'.code..'9'.code || ch == '.'.code) nextChar()
                            expr.substring(startPos, pos).toDouble()
                        }
                        ch in 'a'.code..'z'.code -> {
                            while (ch in 'a'.code..'z'.code) nextChar()
                            val fn = expr.substring(startPos, pos)
                            val arg = parseFactor()
                            when (fn) {
                                "sqrt" -> sqrt(arg)
                                "sin" -> sin(Math.toRadians(arg))
                                "cos" -> cos(Math.toRadians(arg))
                                "ln" -> ln(arg)
                                else -> throw IllegalArgumentException("Unknown fn $fn")
                            }
                        }
                        else -> throw IllegalArgumentException("Unexpected char")
                    }
                    return x
                }
            }.parse()
        }.getOrNull()
    }

    private fun fmt(v: Double): String {
        val rounded = v.roundToLong()
        return if (abs(v - rounded) < 1e-6) rounded.toString() else "%.4f".format(v).trimEnd('0').trimEnd('.')
    }

    private fun String.containsAny(vararg needles: String): Boolean = needles.any { contains(it) }
}
