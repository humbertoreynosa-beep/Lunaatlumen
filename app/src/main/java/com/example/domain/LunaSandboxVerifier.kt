package com.example.domain

import java.util.Locale

data class SandboxAttemptRecord(
    val attempt: Int,
    val ok: Boolean,
    val stepsExecuted: Int,
    val stdout: List<String>,
    val returnValue: String?,
    val passedTests: Int,
    val failedTests: Int,
    val errorCode: String?,
    val errorMessage: String?,
    val fixApplied: String? = null
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "attempt" to attempt,
        "ok" to ok,
        "steps_executed" to stepsExecuted,
        "stdout" to stdout,
        "return_value" to returnValue,
        "passed_tests" to passedTests,
        "failed_tests" to failedTests,
        "error_code" to errorCode,
        "error_message" to errorMessage,
        "fix_applied" to fixApplied
    )
}

data class SandboxVerificationReport(
    val passed: Boolean,
    val executedInSandbox: Boolean,
    val language: String,
    val iterationsUsed: Int,
    val initialSource: String,
    val finalSource: String,
    val attempts: List<SandboxAttemptRecord>,
    val finalStdout: List<String>,
    val finalReturnValue: String?,
    val staticIssues: List<CodeDiagnosticIssue>,
    val summary: String
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "passed" to passed,
        "executed_in_sandbox" to executedInSandbox,
        "language" to language,
        "iterations_used" to iterationsUsed,
        "final_source" to finalSource,
        "attempts" to attempts.map { it.toMap() },
        "final_stdout" to finalStdout,
        "final_return_value" to finalReturnValue,
        "static_issue_count" to staticIssues.size,
        "summary" to summary
    )

    fun toPromptEvidenceBlock(): String = buildString {
        appendLine("[SANDBOX EXECUTION & VERIFICATION EVIDENCE]")
        appendLine("- Executed live in sandbox: $executedInSandbox ($language, ${iterationsUsed} iteration(s), passed=$passed)")
        attempts.forEach { a ->
            val errPart = if (a.ok) "PASSED (${a.stepsExecuted} steps)" else "FAILED [${a.errorCode ?: "ERR"}]: ${a.errorMessage.orEmpty()}"
            appendLine("  * Attempt #${a.attempt}: $errPart${a.fixApplied?.let { " | Auto-fix: $it" } ?: ""}")
        }
        if (finalStdout.isNotEmpty()) {
            appendLine("- Observed stdout: ${finalStdout.take(8).joinToString(" | ")}")
        }
        if (!finalReturnValue.isNullOrBlank()) {
            appendLine("- Observed return value: $finalReturnValue")
        }
        if (staticIssues.isNotEmpty()) {
            appendLine("- Static diagnostics remaining (${staticIssues.size}): ${staticIssues.take(4).joinToString("; ") { "L${it.line}:${it.message}" }}")
        }
    }.trim()

    fun toUserReport(): String = buildString {
        if (attempts.size > 1) {
            appendLine("**Sandbox Execution & Auto-Iteration (${attempts.size} run(s)):**")
            attempts.forEach { a ->
                if (a.ok) {
                    appendLine("- Run #${a.attempt}: **Passed** (${a.stepsExecuted} steps${a.fixApplied?.let { ", after $it" } ?: ""})")
                } else {
                    appendLine("- Run #${a.attempt}: **Failed** (`${a.errorCode ?: "ERROR"}`: ${a.errorMessage ?: "execution error"})${a.fixApplied?.let { " -> Applied fix: $it" } ?: ""}")
                }
            }
        } else {
            val only = attempts.firstOrNull()
            if (only?.ok == true) {
                appendLine("**Verified in Sandbox** (${only.stepsExecuted} steps):")
            } else if (only != null) {
                appendLine("**Sandbox Run Failed** (`${only.errorCode ?: "ERROR"}`): ${only.errorMessage ?: "Could not verify"}")
            }
        }
        if (finalStdout.isNotEmpty()) {
            appendLine("- Output: `${finalStdout.joinToString(" | ")}`")
        }
        if (!finalReturnValue.isNullOrBlank()) {
            appendLine("- Return value: `$finalReturnValue`")
        }
        if (!passed && staticIssues.isNotEmpty()) {
            appendLine("- Static issues detected:")
            staticIssues.take(4).forEach { issue ->
                appendLine("  • Line ${issue.line}: ${issue.message} (${issue.rule})")
            }
        }
    }.trim()
}

/**
 * Real-time sandbox execution and automatic iterative repair engine.
 *
 * Instead of merely predicting what code should do, `LunaSandboxVerifier` runs executable logic
 * inside `ScriptTestEvaluator` (step-bounded pure-Kotlin sandbox) + static inspection, inspects
 * actual stdout/test failures/runtime errors, applies targeted repairs automatically, and re-runs
 * to obtain verified execution output.
 */
object LunaSandboxVerifier {

    private val FENCED_CODE_REGEX = Regex("""```([A-Za-z0-9_+#-]*)\n([\s\S]*?)```""")

    fun verifyAndIterate(
        source: String,
        languageHint: String = "js",
        testsScript: String = "",
        maxIterations: Int = 3,
        maxSteps: Int = 10_000
    ): SandboxVerificationReport {
        val rawSrc = source.trim()
        val lang = inferLanguage(rawSrc, languageHint)
        val iterationsCap = maxIterations.coerceIn(1, 5)

        if (rawSrc.isEmpty()) {
            return SandboxVerificationReport(
                passed = false,
                executedInSandbox = false,
                language = lang,
                iterationsUsed = 0,
                initialSource = rawSrc,
                finalSource = rawSrc,
                attempts = emptyList(),
                finalStdout = emptyList(),
                finalReturnValue = null,
                staticIssues = emptyList(),
                summary = "No executable source provided for sandbox verification."
            )
        }

        // Convert Python-like simple syntax if needed for sandbox execution
        var workingSource = if (lang == "py" || lang == "python") {
            normalizePythonForSandbox(rawSrc)
        } else {
            rawSrc
        }
        val extraNote = if (workingSource != rawSrc && (lang == "py" || lang == "python")) {
            "transpiled Python snippet into sandbox JS AST"
        } else null

        val attempts = mutableListOf<SandboxAttemptRecord>()
        var lastOutcome: ScriptEvalOutcome? = null

        for (attemptIdx in 1..iterationsCap) {
            val analysis = runCatching {
                CodeIntelligenceEngine.analyzeFile("sandbox.$lang", workingSource, lang)
            }.getOrNull()

            // First check critical delimiter mismatch statically before eval so we catch unclosed syntax
            val hasDelimiterError = analysis?.issues?.any {
                it.severity == DiagnosticSeverity.ERROR &&
                    (it.rule.contains("delimiter", true) || it.rule.contains("brace", true) || it.rule.contains("paren", true) || it.rule.contains("unclosed", true))
            } == true

            val combined = buildString {
                append(workingSource)
                if (testsScript.isNotBlank()) {
                    appendLine()
                    append(testsScript)
                }
            }

            val outcome = if (hasDelimiterError) {
                val firstErr = analysis!!.issues.first { it.severity == DiagnosticSeverity.ERROR }
                ScriptEvalOutcome(
                    ok = false,
                    passedCount = 0,
                    failedCount = 1,
                    assertionsPassed = 0,
                    assertionsFailed = 1,
                    stepsExecuted = 0,
                    maxSteps = maxSteps,
                    stdout = emptyList(),
                    returnValue = null,
                    tests = emptyList(),
                    errorCode = "SYNTAX_ERROR",
                    errorMessage = "L${firstErr.line}: ${firstErr.message}",
                    summary = "SYNTAX_ERROR: L${firstErr.line}: ${firstErr.message}"
                )
            } else {
                ScriptTestEvaluator.evaluate(combined, maxSteps = maxSteps)
            }
            lastOutcome = outcome

            if (outcome.ok) {
                attempts += SandboxAttemptRecord(
                    attempt = attemptIdx,
                    ok = true,
                    stepsExecuted = outcome.stepsExecuted,
                    stdout = outcome.stdout,
                    returnValue = outcome.returnValue,
                    passedTests = outcome.passedCount,
                    failedTests = outcome.failedCount,
                    errorCode = null,
                    errorMessage = null,
                    fixApplied = if (attemptIdx == 1) extraNote else attempts.lastOrNull()?.fixApplied
                )
                return SandboxVerificationReport(
                    passed = true,
                    executedInSandbox = true,
                    language = lang,
                    iterationsUsed = attemptIdx,
                    initialSource = rawSrc,
                    finalSource = workingSource,
                    attempts = attempts,
                    finalStdout = outcome.stdout,
                    finalReturnValue = outcome.returnValue,
                    staticIssues = analysis?.issues.orEmpty(),
                    summary = "Verified in sandbox in $attemptIdx run(s): ${outcome.summary}"
                )
            }

            // Failed -> inspect actual failure and try targeted repair if attempts remain
            val repair = if (attemptIdx < iterationsCap) {
                attemptTargetedRepair(workingSource, outcome, analysis)
            } else null

            attempts += SandboxAttemptRecord(
                attempt = attemptIdx,
                ok = false,
                stepsExecuted = outcome.stepsExecuted,
                stdout = outcome.stdout,
                returnValue = outcome.returnValue,
                passedTests = outcome.passedCount,
                failedTests = outcome.failedCount,
                errorCode = outcome.errorCode,
                errorMessage = outcome.errorMessage,
                fixApplied = repair?.first
            )

            if (repair == null || repair.second == workingSource) {
                break
            }
            workingSource = repair.second
        }

        val finalAnalysis = runCatching {
            CodeIntelligenceEngine.analyzeFile("sandbox.$lang", workingSource, lang)
        }.getOrNull()

        return SandboxVerificationReport(
            passed = false,
            executedInSandbox = true,
            language = lang,
            iterationsUsed = attempts.size,
            initialSource = rawSrc,
            finalSource = workingSource,
            attempts = attempts,
            finalStdout = lastOutcome?.stdout.orEmpty(),
            finalReturnValue = lastOutcome?.returnValue,
            staticIssues = finalAnalysis?.issues.orEmpty(),
            summary = "Sandbox verification failed after ${attempts.size} run(s): ${lastOutcome?.summary ?: "unknown error"}"
        )
    }

    /**
     * Extracts runnable code from a user prompt (fenced code blocks or inline statements/function)
     * if present and returns `(code, language)` or null.
     */
    fun extractCodeFromPrompt(prompt: String): Pair<String, String>? {
        val fenced = FENCED_CODE_REGEX.find(prompt)
        if (fenced != null) {
            val lang = fenced.groupValues[1].trim().ifBlank { "js" }
            val body = fenced.groupValues[2].trim()
            if (body.isNotEmpty()) return body to lang
        }
        // Check for inline test/console/function pattern in prompt
        val lines = prompt.lines().dropWhile { !looksLikeCodeLine(it) }
        if (lines.size >= 2) {
            val candidate = lines.joinToString("\n").trim()
            if (looksLikeCodeLine(candidate)) {
                return candidate to inferLanguage(candidate, "js")
            }
        }
        return null
    }

    private fun looksLikeCodeLine(line: String): Boolean {
        val t = line.trim()
        return t.startsWith("function ") ||
            t.startsWith("fun ") ||
            t.startsWith("def ") ||
            t.startsWith("let ") ||
            t.startsWith("const ") ||
            t.startsWith("val ") ||
            t.startsWith("console.log(") ||
            t.startsWith("println(") ||
            t.startsWith("test(") ||
            t.startsWith("assert") ||
            t.startsWith("expect(")
    }

    private fun attemptTargetedRepair(
        source: String,
        outcome: ScriptEvalOutcome,
        analysis: FileAnalysisReport?
    ): Pair<String, String>? {
        val err = outcome.errorMessage.orEmpty()

        // 1. Repair missing closing ')' before '{' (e.g. `if (raw == null {` -> `if (raw == null) {`)
        val missingParenBeforeBrace = Regex("""\b(if|while|for)\s*\(([^()\n{]+)\s*\{""")
        if (missingParenBeforeBrace.containsMatchIn(source)) {
            val fixed = missingParenBeforeBrace.replace(source) { m ->
                "${m.groupValues[1]} (${m.groupValues[2].trim()}) {"
            }
            if (fixed != source) {
                return "closed missing ')' before '{'" to fixed
            }
        }

        // 2. Balance unmatched brackets/braces/parentheses
        val openParens = source.count { it == '(' }
        val closeParens = source.count { it == ')' }
        val openBraces = source.count { it == '{' }
        val closeBraces = source.count { it == '}' }
        if (openParens > closeParens || openBraces > closeBraces) {
            val fixed = buildString {
                append(source.trimEnd())
                repeat((openParens - closeParens).coerceAtMost(4)) { append(')') }
                repeat((openBraces - closeBraces).coerceAtMost(4)) {
                    appendLine()
                    append('}')
                }
            }
            if (fixed != source) {
                return "balanced unclosed delimiters" to fixed
            }
        }

        // 3. Auto-declare unassigned top-level variable typos / undefined identifiers if obvious in assignment or console.log
        if (err.contains("undefined", ignoreCase = true) || err.contains("not defined", ignoreCase = true)) {
            val varMatch = Regex("""['"`]?([A-Za-z_][A-Za-z0-9_]*)['"`]?\s+is\s+not\s+defined""", RegexOption.IGNORE_CASE).find(err)
            val missingName = varMatch?.groupValues?.getOrNull(1)
            if (missingName != null && !source.contains(Regex("""\b(?:let|const|var|val|function|fun)\s+$missingName\b"""))) {
                val fixed = "let $missingName = 0;\n$source"
                return "initialized missing binding `$missingName`" to fixed
            }
        }

        // 4. Repair missing `return` on last expression line inside a function when function evaluated to null/undefined
        if (err.contains("expected", ignoreCase = true) && (err.contains("null", ignoreCase = true) || err.contains("Unit", ignoreCase = true))) {
            val fnRegex = Regex("""(function\s+[A-Za-z0-9_]+\s*\([^)]*\)\s*\{)([\s\S]*?)(\})""")
            val match = fnRegex.find(source)
            if (match != null && !match.groupValues[2].contains("return ")) {
                val bodyLines = match.groupValues[2].trimEnd().lines().toMutableList()
                val lastIdx = bodyLines.indexOfLast { it.trim().isNotEmpty() && !it.trim().startsWith("//") }
                if (lastIdx >= 0) {
                    val lastLine = bodyLines[lastIdx].trim()
                    if (!lastLine.startsWith("let ") && !lastLine.startsWith("const ") && !lastLine.startsWith("if") && !lastLine.startsWith("for")) {
                        bodyLines[lastIdx] = "  return $lastLine"
                        val replacedFn = match.groupValues[1] + "\n" + bodyLines.joinToString("\n") + "\n" + match.groupValues[3]
                        val fixed = source.replaceRange(match.range, replacedFn)
                        return "added missing `return` in function body" to fixed
                    }
                }
            }
        }

        // 5. Watchdog infinite loop guard: check `while (true)` or non-advancing loop
        if (outcome.errorCode == "WATCHDOG_STEP_LIMIT_EXCEEDED") {
            val fixed = source.replace(Regex("""while\s*\(\s*true\s*\)"""), "for (let _guard = 0; _guard < 100; _guard++)")
            if (fixed != source) {
                return "bounded unbounded `while (true)` loop" to fixed
            }
        }

        // 6. Common assignment `=` inside `if (...)` condition (`if (x = 5)` -> `if (x == 5)`)
        val assignInIf = Regex("""\bif\s*\(\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(?!=)\s*([^)]+)\)""")
        if (assignInIf.containsMatchIn(source)) {
            val fixed = assignInIf.replace(source) { m ->
                "if (${m.groupValues[1]} == ${m.groupValues[2]})"
            }
            return "converted assignment '=' to equality '==' in `if` condition" to fixed
        }

        // 7. Static repair suggestion (unused / missing semicolon edge)
        val repairable = analysis?.issues?.firstOrNull { it.repairable && !it.repairHint.isNullOrBlank() }
        if (repairable != null && source.contains("var ")) {
            val fixed = source.replace("var ", "let ")
            return "replaced `var` with block-scoped `let`" to fixed
        }

        return null
    }

    private fun normalizePythonForSandbox(py: String): String {
        val out = StringBuilder()
        var inFunction = false
        py.lines().forEach { line ->
            val trimmed = line.trim()
            when {
                trimmed.isEmpty() -> Unit
                trimmed.startsWith("#") -> out.appendLine("// ${trimmed.removePrefix("#").trim()}")
                trimmed.startsWith("def ") -> {
                    if (inFunction) out.appendLine("}")
                    inFunction = true
                    val sig = trimmed.removePrefix("def ").removeSuffix(":").trim()
                    out.appendLine("function $sig {")
                }
                trimmed.startsWith("print(") -> out.appendLine("console.log(${trimmed.removePrefix("print(")}")
                trimmed.startsWith("elif ") -> {
                    val cond = trimmed.removePrefix("elif ").removeSuffix(":").trim()
                    out.appendLine("} else if ($cond) {")
                }
                trimmed == "else:" -> out.appendLine("} else {")
                trimmed.startsWith("if ") && trimmed.endsWith(":") -> {
                    val cond = trimmed.removePrefix("if ").removeSuffix(":").trim()
                    out.appendLine("if ($cond) {")
                }
                else -> {
                    val clean = trimmed
                        .replace(Regex("""\bTrue\b"""), "true")
                        .replace(Regex("""\bFalse\b"""), "false")
                        .replace(Regex("""\bNone\b"""), "null")
                        .replace(Regex("""\band\b"""), "&&")
                        .replace(Regex("""\bor\b"""), "||")
                    out.appendLine("  $clean${if (!clean.endsWith(";") && !clean.endsWith("{") && !clean.endsWith("}")) ";" else ""}")
                }
            }
        }
        if (inFunction) out.appendLine("}")
        return out.toString().trim()
    }

    private fun inferLanguage(source: String, hint: String): String {
        val h = hint.trim().lowercase()
        if (h in setOf("js", "javascript", "ts", "kt", "kotlin", "py", "python")) return h
        return when {
            source.contains("def ") && !source.contains("function ") -> "py"
            source.contains("fun ") && source.contains("val ") -> "kt"
            else -> "js"
        }
    }
}
