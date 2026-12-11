package com.example.domain

import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityRuntimeBridge
import com.example.data.model.LumenNodeType
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.E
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

enum class DiagnosticSeverity(val wire: String, val weight: Int) {
    ERROR("error", 3),
    WARNING("warning", 2),
    INFO("info", 1)
}

data class CodeDiagnosticIssue(
    val id: String,
    val filePath: String,
    val line: Int,
    val column: Int,
    val severity: DiagnosticSeverity,
    val rule: String,
    val message: String,
    val repairable: Boolean = false,
    val repairHint: String? = null
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "file_path" to filePath,
        "line" to line,
        "column" to column,
        "severity" to severity.wire,
        "rule" to rule,
        "message" to message,
        "repairable" to repairable,
        "repair_hint" to repairHint
    )
}

data class CodeSymbol(
    val name: String,
    val kind: String, // function | class | interface | object | variable | selector | heading | anchor
    val line: Int,
    val signature: String
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "name" to name,
        "kind" to kind,
        "line" to line,
        "signature" to signature
    )
}

data class FileAnalysisReport(
    val path: String,
    val language: String,
    val lineCount: Int,
    val charCount: Int,
    val complexity: Int,
    val healthy: Boolean,
    val errorCount: Int,
    val warningCount: Int,
    val issues: List<CodeDiagnosticIssue>,
    val symbols: List<CodeSymbol>
) {
    fun toMap(includeSymbols: Boolean = true): Map<String, Any?> = buildMap {
        put("path", path)
        put("language", language)
        put("line_count", lineCount)
        put("char_count", charCount)
        put("complexity", complexity)
        put("healthy", healthy)
        put("error_count", errorCount)
        put("warning_count", warningCount)
        put("issues", issues.map { it.toMap() })
        if (includeSymbols) {
            put("symbols", symbols.map { it.toMap() })
        }
    }
}

data class WorkspaceCodeAnalysisReport(
    val filesScanned: Int,
    val healthyFiles: Int,
    val totalErrors: Int,
    val totalWarnings: Int,
    val overallHealthy: Boolean,
    val reports: List<FileAnalysisReport>,
    val summary: String
) {
    fun toMap(includeSymbols: Boolean = true): Map<String, Any?> = mapOf(
        "files_scanned" to filesScanned,
        "healthy_files" to healthyFiles,
        "total_errors" to totalErrors,
        "total_warnings" to totalWarnings,
        "overall_healthy" to overallHealthy,
        "summary" to summary,
        "files" to reports.map { it.toMap(includeSymbols) }
    )
}

data class CodePatchEdit(
    val find: String? = null,
    val replace: String? = null,
    val replaceAll: Boolean = false,
    val startLine: Int? = null,
    val endLine: Int? = null,
    val replacement: String? = null
)

data class CodePatchOutcome(
    val ok: Boolean,
    val path: String,
    val appliedHunks: Int,
    val linesAdded: Int,
    val linesRemoved: Int,
    val dryRun: Boolean,
    val mutated: Boolean,
    val diff: String,
    val snapshotId: String? = null,
    val postAnalysis: FileAnalysisReport? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val bestMatchLine: Int? = null
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "ok" to ok,
        "path" to path,
        "applied_hunks" to appliedHunks,
        "lines_added" to linesAdded,
        "lines_removed" to linesRemoved,
        "dry_run" to dryRun,
        "mutated" to mutated,
        "diff" to diff,
        "snapshot_id" to snapshotId,
        "post_healthy" to (postAnalysis?.healthy ?: true),
        "post_errors" to (postAnalysis?.errorCount ?: 0),
        "post_warnings" to (postAnalysis?.warningCount ?: 0),
        "post_issues" to (postAnalysis?.issues?.map { it.toMap() } ?: emptyList<Any?>()),
        "best_match_line" to bestMatchLine,
        "error_code" to errorCode,
        "error_message" to errorMessage
    )
}

data class CodeRefactorOutcome(
    val ok: Boolean,
    val action: String,
    val filesModified: List<String>,
    val replacementsCount: Int,
    val dryRun: Boolean,
    val mutated: Boolean,
    val snapshotId: String? = null,
    val diffs: List<Map<String, Any?>> = emptyList(),
    val summary: String,
    val errorCode: String? = null,
    val errorMessage: String? = null
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "ok" to ok,
        "action" to action,
        "files_modified" to filesModified,
        "replacements_count" to replacementsCount,
        "dry_run" to dryRun,
        "mutated" to mutated,
        "snapshot_id" to snapshotId,
        "diffs" to diffs,
        "summary" to summary,
        "error_code" to errorCode,
        "error_message" to errorMessage
    )
}

data class ScriptTestCaseResult(
    val name: String,
    val passed: Boolean,
    val durationMs: Long,
    val error: String? = null
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "name" to name,
        "passed" to passed,
        "duration_ms" to durationMs,
        "error" to error
    )
}

data class ScriptEvalOutcome(
    val ok: Boolean,
    val passedCount: Int,
    val failedCount: Int,
    val assertionsPassed: Int,
    val assertionsFailed: Int,
    val stepsExecuted: Int,
    val maxSteps: Int,
    val stdout: List<String>,
    val returnValue: String?,
    val tests: List<ScriptTestCaseResult>,
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val summary: String
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "ok" to ok,
        "passed_count" to passedCount,
        "failed_count" to failedCount,
        "assertions_passed" to assertionsPassed,
        "assertions_failed" to assertionsFailed,
        "steps_executed" to stepsExecuted,
        "max_steps" to maxSteps,
        "stdout" to stdout,
        "return_value" to returnValue,
        "tests" to tests.map { it.toMap() },
        "error_code" to errorCode,
        "error_message" to errorMessage,
        "summary" to summary
    )
}

/**
 * Multi-language static analyzer, symbol indexer, surgical patcher, safe refactoring tool,
 * and unified diff engine for Luna Core and the Director pipeline.
 * Pure Kotlin implementation with zero dynamic code loading.
 */
object CodeIntelligenceEngine {

    private val HTML_VOID_TAGS = setOf(
        "area", "base", "br", "col", "embed", "hr", "img", "input",
        "link", "meta", "param", "source", "track", "wbr"
    )

    fun detectLanguage(path: String, explicitLang: String? = null): String {
        val cleanExplicit = explicitLang?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val ext = path.substringAfterLast('.', "").lowercase()
        return when (cleanExplicit ?: ext) {
            "kt", "kts", "kotlin" -> "kt"
            "js", "mjs", "cjs", "ts", "tsx", "jsx", "javascript", "typescript" -> "js"
            "py", "python" -> "py"
            "html", "htm" -> "html"
            "css", "scss" -> "css"
            "json" -> "json"
            "md", "markdown" -> "md"
            "csv", "sheet" -> "sheet"
            else -> "txt"
        }
    }

    fun analyzeFile(
        path: String,
        content: String,
        languageOverride: String? = null
    ): FileAnalysisReport {
        val lang = detectLanguage(path, languageOverride)
        val normalized = content.replace("\r\n", "\n")
        val lines = if (normalized.isEmpty()) emptyList() else normalized.split('\n')
        val issues = mutableListOf<CodeDiagnosticIssue>()
        var seq = 0

        fun addIssue(
            line: Int,
            column: Int,
            severity: DiagnosticSeverity,
            rule: String,
            message: String,
            repairable: Boolean = false,
            repairHint: String? = null
        ) {
            seq++
            issues += CodeDiagnosticIssue(
                id = "${path.replace('/', '_')}#$seq",
                filePath = path,
                line = line.coerceAtLeast(1),
                column = column.coerceAtLeast(1),
                severity = severity,
                rule = rule,
                message = message,
                repairable = repairable,
                repairHint = repairHint
            )
        }

        if (normalized.isBlank()) {
            addIssue(
                line = 1,
                column = 1,
                severity = DiagnosticSeverity.WARNING,
                rule = "empty_file",
                message = "File '$path' is empty.",
                repairable = false
            )
            return FileAnalysisReport(
                path = path,
                language = lang,
                lineCount = lines.size,
                charCount = content.length,
                complexity = 1,
                healthy = false,
                errorCount = 0,
                warningCount = 1,
                issues = issues,
                symbols = emptyList()
            )
        }

        // Token-aware lexical scan skipping strings and comments cleanly
        val scan = scanLexicalTokens(normalized, lang)
        scan.errors.forEach { err ->
            addIssue(
                line = err.line,
                column = err.column,
                severity = DiagnosticSeverity.ERROR,
                rule = err.rule,
                message = err.message,
                repairable = err.repairable,
                repairHint = err.repairHint
            )
        }

        when (lang) {
            "json" -> checkJsonDiagnostics(normalized, ::addIssue)
            "html" -> checkHtmlDiagnostics(normalized, ::addIssue)
            "py" -> checkPythonDiagnostics(lines, ::addIssue)
            "sheet" -> checkSheetDiagnostics(lines, ::addIssue)
        }

        if (lang in setOf("kt", "js", "py", "css")) {
            checkCodeSmells(normalized, scan.codeOnlyLines, lang, ::addIssue)
        }

        val symbols = extractSymbols(lines, lang)
        // Duplicate symbol detection in top-level declarations (excluding overrides/exports noise)
        val seenByKind = mutableMapOf<Pair<String, String>, Int>()
        symbols.forEach { sym ->
            if (sym.kind in setOf("function", "class", "interface", "object")) {
                val key = sym.kind to sym.name
                val prevLine = seenByKind[key]
                if (prevLine != null) {
                    addIssue(
                        line = sym.line,
                        column = 1,
                        severity = DiagnosticSeverity.WARNING,
                        rule = "duplicate_symbol",
                        message = "Duplicate ${sym.kind} '${sym.name}' (previously declared on line $prevLine)."
                    )
                } else {
                    seenByKind[key] = sym.line
                }
            }
        }

        val complexity = computeComplexity(scan.codeOnlyText, lang)
        if (complexity > 20) {
            addIssue(
                line = 1,
                column = 1,
                severity = DiagnosticSeverity.INFO,
                rule = "high_complexity",
                message = "High cyclomatic complexity ($complexity). Consider extracting smaller functions."
            )
        }

        val errCount = issues.count { it.severity == DiagnosticSeverity.ERROR }
        val warnCount = issues.count { it.severity == DiagnosticSeverity.WARNING }
        return FileAnalysisReport(
            path = path,
            language = lang,
            lineCount = lines.size,
            charCount = content.length,
            complexity = complexity,
            healthy = errCount == 0 && warnCount == 0,
            errorCount = errCount,
            warningCount = warnCount,
            issues = issues,
            symbols = symbols
        )
    }

    fun analyzeWorkspace(
        bridge: CapabilityRuntimeBridge,
        pathFilter: String? = null,
        includeSymbols: Boolean = true,
        maxFiles: Int = 50
    ): WorkspaceCodeAnalysisReport {
        val all = bridge.listNodes(includeTrashed = false).filter { !it.isFolder }
        val selected = if (!pathFilter.isNullOrBlank() && pathFilter.trim() != "/" && pathFilter.trim() != "~") {
            val target = bridge.resolveNode(pathFilter.trim())
            when {
                target != null && !target.isFolder -> listOf(target)
                target != null && target.isFolder -> {
                    val subIds = collectDescendantFolderIds(all + bridge.listNodes(false).filter { it.isFolder }, target.id)
                    all.filter { it.parent in subIds && it.nodeType == LumenNodeType.CODE }
                }
                else -> {
                    val cleanFilter = pathFilter.trim().removePrefix("/").removePrefix("~/")
                    all.filter {
                        val p = bridge.nodePath(it)
                        p.contains(cleanFilter, ignoreCase = true)
                    }
                }
            }
        } else {
            all.filter { it.nodeType == LumenNodeType.CODE || it.nodeType == LumenNodeType.SHEET }
        }.take(maxFiles.coerceIn(1, 200))

        val reports = selected.map { node ->
            val path = bridge.nodePath(node)
            val text = bridge.readNodePlainText(node)
            val langHint = if (node.nodeType == LumenNodeType.SHEET) "sheet"
            else (bridge.readNodeContent(node)["lang"] as? String)
            analyzeFile(path, text, langHint)
        }

        val errors = reports.sumOf { it.errorCount }
        val warnings = reports.sumOf { it.warningCount }
        val healthyCount = reports.count { it.healthy }
        val overallHealthy = errors == 0 && warnings == 0
        val summary = "Analyzed ${reports.size} file(s): $healthyCount healthy, $errors error(s), $warnings warning(s)"
        return WorkspaceCodeAnalysisReport(
            filesScanned = reports.size,
            healthyFiles = healthyCount,
            totalErrors = errors,
            totalWarnings = warnings,
            overallHealthy = overallHealthy,
            reports = reports,
            summary = summary
        )
    }

    suspend fun patchCode(
        bridge: CapabilityRuntimeBridge,
        rawPath: String,
        edits: List<CodePatchEdit>,
        dryRun: Boolean = false,
        createSnapshot: Boolean = true
    ): CodePatchOutcome {
        val node = bridge.resolveNode(rawPath)
            ?: return CodePatchOutcome(
                ok = false,
                path = rawPath,
                appliedHunks = 0,
                linesAdded = 0,
                linesRemoved = 0,
                dryRun = dryRun,
                mutated = false,
                diff = "",
                errorCode = "FILE_NOT_FOUND",
                errorMessage = "Target file not found: '$rawPath'"
            )
        if (node.isFolder) {
            return CodePatchOutcome(
                ok = false,
                path = rawPath,
                appliedHunks = 0,
                linesAdded = 0,
                linesRemoved = 0,
                dryRun = dryRun,
                mutated = false,
                diff = "",
                errorCode = "TARGET_IS_FOLDER",
                errorMessage = "'$rawPath' is a folder, not a file."
            )
        }
        if (edits.isEmpty()) {
            return CodePatchOutcome(
                ok = false,
                path = bridge.nodePath(node),
                appliedHunks = 0,
                linesAdded = 0,
                linesRemoved = 0,
                dryRun = dryRun,
                mutated = false,
                diff = "",
                errorCode = "NO_EDITS",
                errorMessage = "Provide at least one patch hunk (find/replace or start_line/end_line/replacement)."
            )
        }

        val resolvedPath = bridge.nodePath(node)
        val original = bridge.readNodePlainText(node).replace("\r\n", "\n")
        var working = original
        var applied = 0

        for ((idx, edit) in edits.withIndex()) {
            if (!edit.find.isNullOrEmpty()) {
                val findStr = edit.find.replace("\r\n", "\n")
                val repStr = (edit.replace ?: edit.replacement ?: "").replace("\r\n", "\n")
                if (!working.contains(findStr)) {
                    val bestLine = findClosestMatchingLine(working, findStr)
                    return CodePatchOutcome(
                        ok = false,
                        path = resolvedPath,
                        appliedHunks = 0,
                        linesAdded = 0,
                        linesRemoved = 0,
                        dryRun = dryRun,
                        mutated = false,
                        diff = "",
                        errorCode = "PATCH_HUNK_NOT_FOUND",
                        errorMessage = "Patch hunk #${idx + 1} did not match '${findStr.take(60)}'. Closest line in '$resolvedPath': line $bestLine.",
                        bestMatchLine = bestLine
                    )
                }
                working = if (edit.replaceAll) {
                    working.replace(findStr, repStr)
                } else {
                    val pos = working.indexOf(findStr)
                    working.substring(0, pos) + repStr + working.substring(pos + findStr.length)
                }
                applied++
            } else if (edit.startLine != null) {
                val lines = working.split('\n').toMutableList()
                val start = edit.startLine
                val end = edit.endLine ?: start
                if (start < 1 || end < start || start > lines.size + 1) {
                    return CodePatchOutcome(
                        ok = false,
                        path = resolvedPath,
                        appliedHunks = 0,
                        linesAdded = 0,
                        linesRemoved = 0,
                        dryRun = dryRun,
                        mutated = false,
                        diff = "",
                        errorCode = "INVALID_LINE_RANGE",
                        errorMessage = "Line range $start..$end out of bounds for '$resolvedPath' (${lines.size} lines)."
                    )
                }
                val repLines = (edit.replacement ?: edit.replace ?: "").replace("\r\n", "\n").split('\n')
                val clampedEnd = end.coerceAtMost(lines.size)
                val before = if (start <= 1) emptyList() else lines.subList(0, start - 1)
                val after = if (clampedEnd >= lines.size) emptyList() else lines.subList(clampedEnd, lines.size)
                working = (before + repLines + after).joinToString("\n")
                applied++
            } else {
                return CodePatchOutcome(
                    ok = false,
                    path = resolvedPath,
                    appliedHunks = 0,
                    linesAdded = 0,
                    linesRemoved = 0,
                    dryRun = dryRun,
                    mutated = false,
                    diff = "",
                    errorCode = "INVALID_EDIT_SPEC",
                    errorMessage = "Edit #${idx + 1} must specify 'find' or 'start_line'."
                )
            }
        }

        val (diffText, added, removed) = buildUnifiedDiff(resolvedPath, original, working)
        val langHint = bridge.readNodeContent(node)["lang"] as? String
        val postAnalysis = analyzeFile(resolvedPath, working, langHint)

        if (dryRun || working == original) {
            return CodePatchOutcome(
                ok = true,
                path = resolvedPath,
                appliedHunks = applied,
                linesAdded = added,
                linesRemoved = removed,
                dryRun = dryRun,
                mutated = false,
                diff = diffText,
                postAnalysis = postAnalysis
            )
        }

        val snapId = if (createSnapshot) {
            bridge.createWorkspaceSnapshot(
                label = "pre_patch:${node.name}",
                channel = CapabilityChannel.INTERNAL_HARNESS,
                materialize = false
            ).snapshotId
        } else null

        bridge.writeFile(
            rawPath = resolvedPath,
            contentText = working,
            createIfMissing = false,
            overwrite = true,
            append = false
        )

        return CodePatchOutcome(
            ok = true,
            path = resolvedPath,
            appliedHunks = applied,
            linesAdded = added,
            linesRemoved = removed,
            dryRun = false,
            mutated = true,
            diff = diffText,
            snapshotId = snapId,
            postAnalysis = postAnalysis
        )
    }

    suspend fun refactorWorkspace(
        bridge: CapabilityRuntimeBridge,
        action: String,
        targetPath: String? = null,
        oldName: String? = null,
        newName: String? = null,
        allowCollision: Boolean = false,
        dryRun: Boolean = false
    ): CodeRefactorOutcome {
        val cleanAction = action.trim().lowercase()
        val nodes = resolveTargetCodeFiles(bridge, targetPath)
        if (nodes.isEmpty()) {
            return CodeRefactorOutcome(
                ok = false,
                action = cleanAction,
                filesModified = emptyList(),
                replacementsCount = 0,
                dryRun = dryRun,
                mutated = false,
                summary = "No code files matched '${targetPath ?: "/"}'",
                errorCode = "NO_TARGET_FILES",
                errorMessage = "No code files matched '${targetPath ?: "/"}'"
            )
        }

        val pendingWrites = mutableListOf<Triple<String, String, String>>() // path, oldText, newText
        var totalReplacements = 0

        when (cleanAction) {
            "rename_symbol" -> {
                val from = oldName?.trim().orEmpty()
                val to = newName?.trim().orEmpty()
                val identRegex = Regex("""^[A-Za-z_][A-Za-z0-9_]*$""")
                if (!identRegex.matches(from) || !identRegex.matches(to)) {
                    return CodeRefactorOutcome(
                        ok = false,
                        action = cleanAction,
                        filesModified = emptyList(),
                        replacementsCount = 0,
                        dryRun = dryRun,
                        mutated = false,
                        summary = "Invalid identifier name for rename_symbol",
                        errorCode = "INVALID_IDENTIFIER",
                        errorMessage = "Both old_name ('$from') and new_name ('$to') must be valid identifiers."
                    )
                }
                if (from == to) {
                    return CodeRefactorOutcome(
                        ok = true,
                        action = cleanAction,
                        filesModified = emptyList(),
                        replacementsCount = 0,
                        dryRun = dryRun,
                        mutated = false,
                        summary = "Identifier '$from' unchanged."
                    )
                }

                for (n in nodes) {
                    val path = bridge.nodePath(n)
                    val text = bridge.readNodePlainText(n).replace("\r\n", "\n")
                    val lang = detectLanguage(path, bridge.readNodeContent(n)["lang"] as? String)
                    val wordRx = Regex("""\b${Regex.escape(from)}\b""")
                    if (!wordRx.containsMatchIn(text)) continue

                    if (!allowCollision) {
                        val existingSymbols = extractSymbols(text.split('\n'), lang).map { it.name }.toSet()
                        if (to in existingSymbols) {
                            return CodeRefactorOutcome(
                                ok = false,
                                action = cleanAction,
                                filesModified = emptyList(),
                                replacementsCount = 0,
                                dryRun = dryRun,
                                mutated = false,
                                summary = "Symbol collision detected in '$path': '$to' already declared.",
                                errorCode = "SYMBOL_COLLISION",
                                errorMessage = "Cannot rename '$from' to '$to' in '$path': symbol '$to' is already declared (pass allow_collision=true to override)."
                            )
                        }
                    }

                    val (rewritten, count) = replaceIdentifierLexicalAware(text, lang, from, to)
                    if (count > 0 && rewritten != text) {
                        pendingWrites += Triple(path, text, rewritten)
                        totalReplacements += count
                    }
                }
            }

            "sort_imports" -> {
                for (n in nodes) {
                    val path = bridge.nodePath(n)
                    val text = bridge.readNodePlainText(n).replace("\r\n", "\n")
                    val lang = detectLanguage(path, bridge.readNodeContent(n)["lang"] as? String)
                    val (sorted, changedLines) = sortImportsInSource(text, lang)
                    if (sorted != text) {
                        pendingWrites += Triple(path, text, sorted)
                        totalReplacements += changedLines
                    }
                }
            }

            "format_code" -> {
                for (n in nodes) {
                    val path = bridge.nodePath(n)
                    val text = bridge.readNodePlainText(n).replace("\r\n", "\n")
                    val lang = detectLanguage(path, bridge.readNodeContent(n)["lang"] as? String)
                    val formatted = formatSource(text, lang)
                    if (formatted != text) {
                        pendingWrites += Triple(path, text, formatted)
                        totalReplacements++
                    }
                }
            }

            "extract_diagnostics_summary" -> {
                val wsReport = analyzeWorkspace(bridge, pathFilter = targetPath, includeSymbols = true)
                return CodeRefactorOutcome(
                    ok = true,
                    action = cleanAction,
                    filesModified = emptyList(),
                    replacementsCount = 0,
                    dryRun = true,
                    mutated = false,
                    diffs = wsReport.reports.map { it.toMap(includeSymbols = false) },
                    summary = wsReport.summary
                )
            }

            else -> {
                return CodeRefactorOutcome(
                    ok = false,
                    action = cleanAction,
                    filesModified = emptyList(),
                    replacementsCount = 0,
                    dryRun = dryRun,
                    mutated = false,
                    summary = "Unsupported refactor action '$cleanAction'",
                    errorCode = "UNKNOWN_REFACTOR_ACTION",
                    errorMessage = "Unknown refactor action '$cleanAction'. Supported: rename_symbol, sort_imports, format_code, extract_diagnostics_summary."
                )
            }
        }

        val diffs = pendingWrites.map { (path, oldT, newT) ->
            val (diffStr, added, removed) = buildUnifiedDiff(path, oldT, newT)
            mapOf(
                "path" to path,
                "lines_added" to added,
                "lines_removed" to removed,
                "diff" to diffStr
            )
        }

        if (dryRun || pendingWrites.isEmpty()) {
            return CodeRefactorOutcome(
                ok = true,
                action = cleanAction,
                filesModified = pendingWrites.map { it.first },
                replacementsCount = totalReplacements,
                dryRun = dryRun,
                mutated = false,
                diffs = diffs,
                summary = if (pendingWrites.isEmpty()) {
                    "Refactor '$cleanAction' found no changes needed across ${nodes.size} file(s)."
                } else {
                    "Dry-run refactor '$cleanAction': ${pendingWrites.size} file(s), $totalReplacements change(s)."
                }
            )
        }

        val snapId = bridge.createWorkspaceSnapshot(
            label = "pre_refactor:$cleanAction",
            channel = CapabilityChannel.INTERNAL_HARNESS,
            materialize = false
        ).snapshotId

        for ((path, _, newT) in pendingWrites) {
            bridge.writeFile(
                rawPath = path,
                contentText = newT,
                createIfMissing = false,
                overwrite = true,
                append = false
            )
        }

        return CodeRefactorOutcome(
            ok = true,
            action = cleanAction,
            filesModified = pendingWrites.map { it.first },
            replacementsCount = totalReplacements,
            dryRun = false,
            mutated = true,
            snapshotId = snapId,
            diffs = diffs,
            summary = "Refactored ($cleanAction) ${pendingWrites.size} file(s) with $totalReplacements update(s)."
        )
    }

    // ---- Internal Lexer, Diagnostics, Diffing & Formatting Helpers ----

    private data class ScanError(
        val line: Int,
        val column: Int,
        val rule: String,
        val message: String,
        val repairable: Boolean = false,
        val repairHint: String? = null
    )

    private data class LexicalScanResult(
        val errors: List<ScanError>,
        val codeOnlyText: String,
        val codeOnlyLines: List<String>
    )

    private data class OpenDelimiter(val ch: Char, val line: Int, val col: Int)

    private fun scanLexicalTokens(source: String, lang: String): LexicalScanResult {
        val errors = mutableListOf<ScanError>()
        val codeOut = StringBuilder(source.length)
        val stack = ArrayDeque<OpenDelimiter>()

        var line = 1
        var col = 1
        var i = 0
        val n = source.length
        val hasHashComments = lang == "py" || lang == "sheet"
        val hasSlashComments = lang in setOf("kt", "js", "css", "txt")
        val checkDelimiters = lang !in setOf("md", "txt")

        fun matchingClose(open: Char): Char = when (open) {
            '(' -> ')'
            '[' -> ']'
            '{' -> '}'
            else -> open
        }

        fun matchingOpen(close: Char): Char = when (close) {
            ')' -> '('
            ']' -> '['
            '}' -> '{'
            else -> close
        }

        while (i < n) {
            val ch = source[i]
            val next = source.getOrNull(i + 1)

            // Newline tracking
            if (ch == '\n') {
                codeOut.append('\n')
                line++
                col = 1
                i++
                continue
            }

            // HTML comment <!-- ... -->
            if (lang == "html" && ch == '<' && source.startsWith("<!--", i)) {
                val end = source.indexOf("-->", i + 4)
                if (end < 0) {
                    errors += ScanError(line, col, "unclosed_comment", "Unclosed HTML comment '<!--'.")
                    break
                }
                while (i < end + 3) {
                    if (source[i] == '\n') {
                        codeOut.append('\n')
                        line++
                        col = 1
                    } else {
                        codeOut.append(' ')
                        col++
                    }
                    i++
                }
                continue
            }

            // Line comments // or #
            if ((hasSlashComments && ch == '/' && next == '/') ||
                (hasHashComments && ch == '#')
            ) {
                while (i < n && source[i] != '\n') {
                    codeOut.append(' ')
                    i++
                    col++
                }
                continue
            }

            // Block comments /* ... */
            if (hasSlashComments && ch == '/' && next == '*') {
                val startLine = line
                val startCol = col
                codeOut.append("  ")
                i += 2
                col += 2
                var closed = false
                while (i < n) {
                    if (source[i] == '*' && source.getOrNull(i + 1) == '/') {
                        codeOut.append("  ")
                        i += 2
                        col += 2
                        closed = true
                        break
                    }
                    if (source[i] == '\n') {
                        codeOut.append('\n')
                        line++
                        col = 1
                    } else {
                        codeOut.append(' ')
                        col++
                    }
                    i++
                }
                if (!closed) {
                    errors += ScanError(startLine, startCol, "unclosed_comment", "Unclosed block comment '/*'.")
                }
                continue
            }

            // Python triple-quoted strings
            if (lang == "py" && ((ch == '"' && source.startsWith("\"\"\"", i)) || (ch == '\'' && source.startsWith("'''", i)))) {
                val delim = source.substring(i, i + 3)
                val startLine = line
                val startCol = col
                codeOut.append("   ")
                i += 3
                col += 3
                var closed = false
                while (i < n) {
                    if (source.startsWith(delim, i)) {
                        codeOut.append("   ")
                        i += 3
                        col += 3
                        closed = true
                        break
                    }
                    if (source[i] == '\\' && i + 1 < n) {
                        codeOut.append("  ")
                        i += 2
                        col += 2
                        continue
                    }
                    if (source[i] == '\n') {
                        codeOut.append('\n')
                        line++
                        col = 1
                    } else {
                        codeOut.append(' ')
                        col++
                    }
                    i++
                }
                if (!closed) {
                    errors += ScanError(startLine, startCol, "unclosed_string", "Unclosed triple-quoted string starting at line $startLine.")
                }
                continue
            }

            // Single/double/template strings (ignore quotes in HTML/markdown prose)
            if (lang != "html" && lang != "md" && lang != "txt" &&
                (ch == '"' || ch == '\'' || (ch == '`' && lang in setOf("js", "kt")))
            ) {
                val quote = ch
                val startLine = line
                val startCol = col
                codeOut.append(' ')
                i++
                col++
                var closed = false
                while (i < n) {
                    val sc = source[i]
                    if (sc == '\\' && i + 1 < n) {
                        if (source[i + 1] == '\n') {
                            codeOut.append('\n')
                            line++
                            col = 1
                        } else {
                            codeOut.append("  ")
                            col += 2
                        }
                        i += 2
                        continue
                    }
                    if (sc == quote) {
                        codeOut.append(' ')
                        i++
                        col++
                        closed = true
                        break
                    }
                    if (sc == '\n') {
                        if (quote != '`') {
                            errors += ScanError(
                                startLine,
                                startCol,
                                "unclosed_string",
                                "Unterminated string literal ($quote) opened on line $startLine."
                            )
                            break
                        }
                        codeOut.append('\n')
                        line++
                        col = 1
                    } else {
                        codeOut.append(' ')
                        col++
                    }
                    i++
                }
                if (!closed && i >= n) {
                    errors += ScanError(
                        startLine,
                        startCol,
                        "unclosed_string",
                        "Unterminated string literal ($quote) opened on line $startLine."
                    )
                }
                continue
            }

            codeOut.append(ch)
            if (checkDelimiters) {
                when (ch) {
                    '(', '[', '{' -> stack.addLast(OpenDelimiter(ch, line, col))
                    ')', ']', '}' -> {
                        val expectedOpen = matchingOpen(ch)
                        if (stack.isEmpty()) {
                            errors += ScanError(
                                line = line,
                                column = col,
                                rule = "unmatched_delimiter",
                                message = "Unexpected closing '$ch' at line $line:$col.",
                                repairable = (ch == '}' && lang in setOf("kt", "js", "json", "css")),
                                repairHint = "Remove stray '$ch'"
                            )
                        } else if (stack.last().ch != expectedOpen) {
                            val top = stack.last()
                            errors += ScanError(
                                line = line,
                                column = col,
                                rule = "mismatched_delimiter",
                                message = "Mismatched '$ch' at line $line:$col (expected '${matchingClose(top.ch)}' for '${top.ch}' opened at ${top.line}:${top.col})."
                            )
                            stack.removeLast()
                        } else {
                            stack.removeLast()
                        }
                    }
                }
            }
            col++
            i++
        }

        while (stack.isNotEmpty()) {
            val unclosed = stack.removeLast()
            errors += ScanError(
                line = unclosed.line,
                column = unclosed.col,
                rule = "unclosed_delimiter",
                message = "Unclosed '${unclosed.ch}' opened at line ${unclosed.line}:${unclosed.col} (missing '${matchingClose(unclosed.ch)}').",
                repairable = true,
                repairHint = "Append missing '${matchingClose(unclosed.ch)}'"
            )
        }

        val cleaned = codeOut.toString()
        return LexicalScanResult(errors = errors, codeOnlyText = cleaned, codeOnlyLines = cleaned.split('\n'))
    }

    private fun checkJsonDiagnostics(
        source: String,
        addIssue: (Int, Int, DiagnosticSeverity, String, String, Boolean, String?) -> Unit
    ) {
        val trimmed = source.trim()
        if (trimmed.isEmpty()) return

        // Detect trailing commas like `, }` or `, ]`
        val lines = source.split('\n')
        val trailingCommaRx = Regex(""",\s*([}\]])""")
        trailingCommaRx.findAll(source).forEach { m ->
            val lineNum = source.substring(0, m.range.first).count { it == '\n' } + 1
            addIssue(
                lineNum,
                1,
                DiagnosticSeverity.ERROR,
                "json_trailing_comma",
                "JSON trailing comma before '${m.groupValues[1]}' on line $lineNum.",
                true,
                "Remove trailing comma"
            )
        }

        try {
            if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONObject(trimmed)
        } catch (e: Exception) {
            val msg = e.message ?: "Invalid JSON syntax"
            // Avoid duplicate message if trailing comma already reported the exact issue
            if (!trailingCommaRx.containsMatchIn(source)) {
                val charIdxMatch = Regex("""at character (\d+)""").find(msg)
                val lineNum = charIdxMatch?.groupValues?.get(1)?.toIntOrNull()?.let { pos ->
                    trimmed.substring(0, pos.coerceIn(0, trimmed.length)).count { it == '\n' } + 1
                } ?: lines.size.coerceAtLeast(1)
                addIssue(lineNum, 1, DiagnosticSeverity.ERROR, "json_syntax", "JSON error: $msg", true, "Fix JSON structure")
            }
        }
    }

    private fun checkHtmlDiagnostics(
        source: String,
        addIssue: (Int, Int, DiagnosticSeverity, String, String, Boolean, String?) -> Unit
    ) {
        val tagStack = ArrayDeque<Pair<String, Int>>()
        val tagRx = Regex("""<(\s*/?\s*)([A-Za-z][A-Za-z0-9:-]*)([^>]*?)(\s*/?\s*)>""")
        var inRawTag: String? = null

        for (match in tagRx.findAll(source)) {
            val isClosing = match.groupValues[1].contains('/')
            val tagName = match.groupValues[2].lowercase()
            val selfClosing = match.groupValues[4].contains('/') || tagName in HTML_VOID_TAGS
            val lineNum = source.substring(0, match.range.first).count { it == '\n' } + 1

            if (inRawTag != null) {
                if (isClosing && tagName == inRawTag) {
                    if (tagStack.lastOrNull()?.first == inRawTag) tagStack.removeLast()
                    inRawTag = null
                }
                continue
            }

            if (isClosing) {
                if (tagName in HTML_VOID_TAGS) continue
                if (tagStack.isEmpty()) {
                    addIssue(
                        lineNum,
                        1,
                        DiagnosticSeverity.WARNING,
                        "html_unmatched_close",
                        "Closing tag '</$tagName>' at line $lineNum has no matching opening tag.",
                        false,
                        null
                    )
                } else if (tagStack.last().first != tagName) {
                    val open = tagStack.removeLast()
                    addIssue(
                        lineNum,
                        1,
                        DiagnosticSeverity.ERROR,
                        "html_mismatched_tag",
                        "Mismatched closing tag '</$tagName>' at line $lineNum; expected '</${open.first}>' opened at line ${open.second}.",
                        false,
                        null
                    )
                } else {
                    tagStack.removeLast()
                }
            } else if (!selfClosing) {
                tagStack.addLast(tagName to lineNum)
                if (tagName == "script" || tagName == "style") {
                    inRawTag = tagName
                }
            }
        }

        while (tagStack.isNotEmpty()) {
            val (tag, openLine) = tagStack.removeLast()
            addIssue(
                openLine,
                1,
                DiagnosticSeverity.ERROR,
                "html_unclosed_tag",
                "Unclosed HTML tag '<$tag>' opened at line $openLine.",
                true,
                "Append '</$tag>'"
            )
        }
    }

    private fun checkPythonDiagnostics(
        lines: List<String>,
        addIssue: (Int, Int, DiagnosticSeverity, String, String, Boolean, String?) -> Unit
    ) {
        var sawTabs = false
        var sawSpaces = false
        for ((idx, line) in lines.withIndex()) {
            val lineNo = idx + 1
            if (line.startsWith("\t")) sawTabs = true
            if (line.startsWith(" ")) sawSpaces = true
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            if (trimmed.endsWith(":") && (trimmed.startsWith("def ") || trimmed.startsWith("class ") ||
                    trimmed.startsWith("if ") || trimmed.startsWith("for ") || trimmed.startsWith("while ") ||
                    trimmed.startsWith("try") || trimmed.startsWith("except"))
            ) {
                val curIndent = line.takeWhile { it == ' ' || it == '\t' }.length
                val nextNonBlank = lines.drop(idx + 1).firstOrNull { it.trim().isNotEmpty() && !it.trim().startsWith("#") }
                if (nextNonBlank == null || nextNonBlank.takeWhile { it == ' ' || it == '\t' }.length <= curIndent) {
                    addIssue(
                        lineNo,
                        1,
                        DiagnosticSeverity.ERROR,
                        "py_empty_block",
                        "Expected indented block after ':' on line $lineNo.",
                        false,
                        null
                    )
                }
            }
        }
        if (sawTabs && sawSpaces) {
            addIssue(
                1,
                1,
                DiagnosticSeverity.WARNING,
                "py_mixed_indentation",
                "Mixed tabs and spaces detected in Python indentation.",
                true,
                "Normalize tabs to 4 spaces"
            )
        }
    }

    private fun checkSheetDiagnostics(
        lines: List<String>,
        addIssue: (Int, Int, DiagnosticSeverity, String, String, Boolean, String?) -> Unit
    ) {
        val cells = linkedMapOf<String, com.example.data.model.SheetCell>()
        for ((idx, raw) in lines.withIndex()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val eqIdx = line.indexOf('=')
            if (eqIdx > 0) {
                val ref = line.substring(0, eqIdx).trim().uppercase()
                val valStr = line.substring(eqIdx + 1)
                if (FormulaEngine.parseRef(ref) != null) {
                    cells[ref] = com.example.data.model.SheetCell(v = valStr)
                }
            }
        }
        if (cells.isEmpty()) return
        val evaluated = FormulaEngine.SheetDependencyGraph(cells).values()
        cells.keys.forEachIndexed { idx, ref ->
            val v = evaluated[ref]
            if (v is String && v.startsWith("#") && (v.endsWith("!") || v.endsWith("?"))) {
                addIssue(
                    idx + 1,
                    1,
                    DiagnosticSeverity.ERROR,
                    "sheet_formula_error",
                    "Spreadsheet cell $ref failed formula evaluation ($v).",
                    false,
                    null
                )
            }
        }
    }

    private fun checkCodeSmells(
        source: String,
        codeOnlyLines: List<String>,
        lang: String,
        addIssue: (Int, Int, DiagnosticSeverity, String, String, Boolean, String?) -> Unit
    ) {
        val divZeroRx = Regex("""/\s*0(?![.\d])""")
        codeOnlyLines.forEachIndexed { idx, codeLine ->
            val divMatch = divZeroRx.find(codeLine)
            if (divMatch != null) {
                addIssue(
                    idx + 1,
                    divMatch.range.first + 1,
                    DiagnosticSeverity.WARNING,
                    "division_by_zero",
                    "Potential literal division by zero on line ${idx + 1}.",
                    false,
                    null
                )
            }
        }

        val fullCode = codeOnlyLines.joinToString("\n")
        val infLoopRx = Regex("""\bwhile\s*(?:\(\s*true\s*\)|True\s*:)""")
        infLoopRx.findAll(fullCode).forEach { m ->
            val lineNo = fullCode.substring(0, m.range.first).count { it == '\n' } + 1
            val windowEnd = (m.range.last + 400).coerceAtMost(fullCode.length)
            val bodySnippet = fullCode.substring(m.range.last, windowEnd)
            if (!Regex("""\b(break|return|throw|raise)\b""").containsMatchIn(bodySnippet)) {
                addIssue(
                    lineNo,
                    1,
                    DiagnosticSeverity.WARNING,
                    "unbounded_loop",
                    "Loop on line $lineNo appears unbounded (no 'break' or 'return' nearby).",
                    false,
                    null
                )
            }
        }

        if (lang in setOf("kt", "js")) {
            val todoRx = Regex("""//\s*(FIXME|BUG|HACK)\b""", RegexOption.IGNORE_CASE)
            source.split('\n').forEachIndexed { idx, rawLine ->
                if (todoRx.containsMatchIn(rawLine)) {
                    addIssue(
                        idx + 1,
                        1,
                        DiagnosticSeverity.INFO,
                        "fixme_marker",
                        "Marker '${todoRx.find(rawLine)?.groupValues?.get(1)}' noted on line ${idx + 1}.",
                        false,
                        null
                    )
                }
            }
        }
    }

    private fun computeComplexity(codeOnly: String, lang: String): Int {
        if (lang in setOf("json", "md", "txt", "sheet")) return 1
        val branchRx = Regex("""\b(if|else\s+if|elif|when|switch|case|for|while|catch|except)\b|&&|\|\||\?[^:]""")
        return 1 + branchRx.findAll(codeOnly).count()
    }

    fun extractSymbols(lines: List<String>, lang: String): List<CodeSymbol> {
        val out = mutableListOf<CodeSymbol>()
        lines.forEachIndexed { idx, raw ->
            val lineNo = idx + 1
            val t = raw.trim()
            if (t.isEmpty()) return@forEachIndexed
            when (lang) {
                "kt" -> {
                    Regex("""^(?:(?:public|private|internal|protected|suspend|override|open|inline)\s+)*fun\s+(?:<[^>]+>\s*)?([A-Za-z_][A-Za-z0-9_]*)\s*\(""").find(t)?.let {
                        out += CodeSymbol(it.groupValues[1], "function", lineNo, t.take(90))
                    }
                    Regex("""^(?:(?:data|sealed|enum|open|abstract|private|internal|public)\s+)*(class|interface|object)\s+([A-Za-z_][A-Za-z0-9_]*)""").find(t)?.let {
                        out += CodeSymbol(it.groupValues[2], it.groupValues[1], lineNo, t.take(90))
                    }
                    if (raw.firstOrNull()?.isWhitespace() == false) {
                        Regex("""^(?:const\s+)?(?:val|var)\s+([A-Za-z_][A-Za-z0-9_]*)""").find(t)?.let {
                            out += CodeSymbol(it.groupValues[1], "variable", lineNo, t.take(90))
                        }
                    }
                }
                "js" -> {
                    Regex("""^(?:export\s+)?(?:async\s+)?function\s+([A-Za-z_$][A-Za-z0-9_$]*)\s*\(""").find(t)?.let {
                        out += CodeSymbol(it.groupValues[1], "function", lineNo, t.take(90))
                    }
                    Regex("""^(?:export\s+)?class\s+([A-Za-z_$][A-Za-z0-9_$]*)""").find(t)?.let {
                        out += CodeSymbol(it.groupValues[1], "class", lineNo, t.take(90))
                    }
                    Regex("""^(?:export\s+)?(?:const|let|var)\s+([A-Za-z_$][A-Za-z0-9_$]*)\s*=""").find(t)?.let {
                        val kind = if (t.contains("=>") || t.contains("function(") || t.contains("function (")) "function" else "variable"
                        out += CodeSymbol(it.groupValues[1], kind, lineNo, t.take(90))
                    }
                }
                "py" -> {
                    Regex("""^(?:async\s+)?def\s+([A-Za-z_][A-Za-z0-9_]*)\s*\(""").find(t)?.let {
                        out += CodeSymbol(it.groupValues[1], "function", lineNo, t.take(90))
                    }
                    Regex("""^class\s+([A-Za-z_][A-Za-z0-9_]*)""").find(t)?.let {
                        out += CodeSymbol(it.groupValues[1], "class", lineNo, t.take(90))
                    }
                }
                "css" -> {
                    if (t.endsWith("{") && !t.startsWith("/*")) {
                        val sel = t.removeSuffix("{").trim()
                        if (sel.isNotEmpty()) out += CodeSymbol(sel.take(50), "selector", lineNo, sel.take(90))
                    }
                }
                "md" -> {
                    Regex("""^(#{1,4})\s+(.+)$""").find(t)?.let {
                        out += CodeSymbol(it.groupValues[2].trim(), "heading", lineNo, t.take(90))
                    }
                }
                "html" -> {
                    Regex("""\bid\s*=\s*["']([^"']+)["']""").findAll(t).forEach { m ->
                        out += CodeSymbol("#${m.groupValues[1]}", "anchor", lineNo, t.take(90))
                    }
                }
            }
        }
        return out
    }

    private fun resolveTargetCodeFiles(
        bridge: CapabilityRuntimeBridge,
        targetPath: String?
    ): List<com.example.data.model.LumenNode> {
        val all = bridge.listNodes(includeTrashed = false)
        val nonFolders = all.filter { !it.isFolder }
        val clean = targetPath?.trim().orEmpty()
        if (clean.isEmpty() || clean == "/" || clean == "~") {
            return nonFolders.filter { it.nodeType == LumenNodeType.CODE }
        }
        val target = bridge.resolveNode(clean) ?: return emptyList()
        return if (!target.isFolder) {
            listOf(target)
        } else {
            val subIds = collectDescendantFolderIds(all.filter { it.isFolder }, target.id)
            nonFolders.filter { it.parent in subIds && it.nodeType == LumenNodeType.CODE }
        }
    }

    private fun collectDescendantFolderIds(
        folders: List<com.example.data.model.LumenNode>,
        rootId: String
    ): Set<String> {
        val ids = linkedSetOf(rootId)
        var added = true
        while (added) {
            added = false
            folders.forEach { f ->
                if (f.parent in ids && ids.add(f.id)) added = true
            }
        }
        return ids
    }

    private fun replaceIdentifierLexicalAware(
        source: String,
        lang: String,
        oldIdent: String,
        newIdent: String
    ): Pair<String, Int> {
        val out = StringBuilder(source.length)
        var i = 0
        val n = source.length
        var count = 0
        val hasHashComments = lang == "py"
        val hasSlashComments = lang in setOf("kt", "js", "css", "txt")

        fun isIdentChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_' || c == '$'

        while (i < n) {
            val ch = source[i]
            val next = source.getOrNull(i + 1)
            if ((hasSlashComments && ch == '/' && next == '/') || (hasHashComments && ch == '#')) {
                val end = source.indexOf('\n', i).let { if (it < 0) n else it }
                out.append(source, i, end)
                i = end
                continue
            }
            if (hasSlashComments && ch == '/' && next == '*') {
                val end = source.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
                out.append(source, i, end)
                i = end
                continue
            }
            if (lang != "html" && lang != "md" && (ch == '"' || ch == '\'' || ch == '`')) {
                val quote = ch
                out.append(ch)
                i++
                while (i < n) {
                    val sc = source[i]
                    out.append(sc)
                    i++
                    if (sc == '\\' && i < n) {
                        out.append(source[i])
                        i++
                    } else if (sc == quote) {
                        break
                    }
                }
                continue
            }
            if (isIdentChar(ch) && !ch.isDigit()) {
                val start = i
                while (i < n && isIdentChar(source[i])) i++
                val token = source.substring(start, i)
                if (token == oldIdent) {
                    out.append(newIdent)
                    count++
                } else {
                    out.append(token)
                }
                continue
            }
            out.append(ch)
            i++
        }
        return out.toString() to count
    }

    private fun sortImportsInSource(source: String, lang: String): Pair<String, Int> {
        val lines = source.split('\n').toMutableList()
        val importPrefix = when (lang) {
            "kt", "js" -> Regex("""^\s*import\s+.+$""")
            "py" -> Regex("""^\s*(?:import|from)\s+.+$""")
            else -> return source to 0
        }
        val importIndices = lines.mapIndexedNotNull { idx, l -> if (importPrefix.matches(l)) idx else null }
        if (importIndices.size < 2) return source to 0
        val firstIdx = importIndices.first()
        val lastIdx = importIndices.last()
        // Only sort contiguous header import blocks (plus blank lines)
        val block = lines.subList(firstIdx, lastIdx + 1)
        if (block.any { it.isNotBlank() && !importPrefix.matches(it) }) return source to 0
        val sortedUnique = block.filter { it.isNotBlank() }.map { it.trim() }.distinct().sorted()
        val rebuilt = lines.subList(0, firstIdx) + sortedUnique + lines.subList(lastIdx + 1, lines.size)
        return rebuilt.joinToString("\n") to sortedUnique.size
    }

    fun formatSource(source: String, lang: String): String {
        val normalized = source.replace("\r\n", "\n")
        if (lang == "json") {
            val trimmed = normalized.trim()
            return runCatching {
                when {
                    trimmed.startsWith("{") -> JSONObject(trimmed).toString(2) + "\n"
                    trimmed.startsWith("[") -> JSONArray(trimmed).toString(2) + "\n"
                    else -> normalized
                }
            }.getOrElse { normalized }
        }
        val cleaned = normalized.split('\n')
            .map { line -> line.trimEnd() }
            .fold(mutableListOf<String>()) { acc, line ->
                if (line.isEmpty() && acc.lastOrNull()?.isEmpty() == true) acc
                else acc.apply { add(line) }
            }
        val result = cleaned.joinToString("\n").trimEnd('\n')
        return if (result.isEmpty()) "" else "$result\n"
    }

    private fun findClosestMatchingLine(source: String, needle: String): Int {
        val needleFirst = needle.lineSequence().firstOrNull { it.trim().isNotEmpty() }?.trim().orEmpty()
        if (needleFirst.isEmpty()) return 1
        val needleTokens = needleFirst.split(Regex("""\W+""")).filter { it.length >= 2 }.toSet()
        var bestLine = 1
        var bestScore = -1
        source.split('\n').forEachIndexed { idx, line ->
            val t = line.trim()
            if (t.isEmpty()) return@forEachIndexed
            val lineTokens = t.split(Regex("""\W+""")).filter { it.length >= 2 }.toSet()
            val overlap = if (needleTokens.isEmpty()) {
                if (t.contains(needleFirst, ignoreCase = true)) 1 else 0
            } else {
                needleTokens.count { it in lineTokens }
            }
            if (overlap > bestScore) {
                bestScore = overlap
                bestLine = idx + 1
            }
        }
        return bestLine
    }

    fun buildUnifiedDiff(path: String, before: String, after: String): Triple<String, Int, Int> {
        val a = before.replace("\r\n", "\n").split('\n')
        val b = after.replace("\r\n", "\n").split('\n')
        if (before == after) return Triple("", 0, 0)

        var prefix = 0
        while (prefix < a.size && prefix < b.size && a[prefix] == b[prefix]) {
            prefix++
        }
        var aEnd = a.size - 1
        var bEnd = b.size - 1
        while (aEnd >= prefix && bEnd >= prefix && a[aEnd] == b[bEnd]) {
            aEnd--
            bEnd--
        }

        val removed = (aEnd - prefix + 1).coerceAtLeast(0)
        val added = (bEnd - prefix + 1).coerceAtLeast(0)
        val ctxStart = (prefix - 2).coerceAtLeast(0)
        val ctxAfterA = (aEnd + 2).coerceAtMost(a.lastIndex)
        val ctxAfterB = (bEnd + 2).coerceAtMost(b.lastIndex)

        val sb = StringBuilder()
        sb.appendLine("--- a/$path")
        sb.appendLine("+++ b/$path")
        sb.appendLine("@@ -${ctxStart + 1},${(ctxAfterA - ctxStart + 1).coerceAtLeast(0)} +${ctxStart + 1},${(ctxAfterB - ctxStart + 1).coerceAtLeast(0)} @@")
        for (i in ctxStart until prefix) {
            sb.appendLine(" ${a[i]}")
        }
        for (i in prefix..aEnd) {
            sb.appendLine("-${a[i]}")
        }
        for (i in prefix..bEnd) {
            sb.appendLine("+${b[i]}")
        }
        for (i in (aEnd + 1)..ctxAfterA) {
            sb.appendLine(" ${a[i]}")
        }
        return Triple(sb.toString().trimEnd(), added, removed)
    }
}

/**
 * Deterministic sandboxed multi-statement & test-suite evaluator for Director coding tasks.
 * Supports variables, user-defined functions, closures, loops, conditionals, try/catch,
 * `assert`, `assertEqual`, `expect(...).toBe/toEqual/toContain`, `test(name, fn)`,
 * and enforces a strict execution step watchdog to catch infinite loops safely.
 */
object ScriptTestEvaluator {

    private class WatchdogTimeoutException(message: String) : RuntimeException(message)
    private class ReturnSignal(val value: Any?) : RuntimeException(null, null, false, false)
    private class BreakSignal : RuntimeException(null, null, false, false)
    private class ContinueSignal : RuntimeException(null, null, false, false)
    private class AssertionFailedException(message: String) : RuntimeException(message)
    private class ScriptThrowException(val thrown: Any?) : RuntimeException(thrown?.toString() ?: "Script exception")

    private data class ScriptFunction(
        val name: String?,
        val params: List<String>,
        val bodySource: String,
        val closureScope: ScopeEnv,
        val isExpressionBody: Boolean = false
    )

    private class ScopeEnv(val parent: ScopeEnv? = null) {
        private val vars = linkedMapOf<String, Any?>()

        fun define(name: String, value: Any?) {
            vars[name] = value
        }

        fun assign(name: String, value: Any?) {
            var cur: ScopeEnv? = this
            while (cur != null) {
                if (cur.vars.containsKey(name)) {
                    cur.vars[name] = value
                    return
                }
                cur = cur.parent
            }
            vars[name] = value
        }

        fun get(name: String): Any? {
            var cur: ScopeEnv? = this
            while (cur != null) {
                if (cur.vars.containsKey(name)) return cur.vars[name]
                cur = cur.parent
            }
            return UNSET
        }

        companion object {
            val UNSET = Any()
        }
    }

    private data class ExpectBox(val actual: Any?)

    private class ExecutionContext(val maxSteps: Int) {
        var steps = 0
        var depth = 0
        var assertionsPassed = 0
        var assertionsFailed = 0
        val stdout = mutableListOf<String>()
        val tests = mutableListOf<ScriptTestCaseResult>()

        fun tick() {
            steps++
            if (steps > maxSteps) {
                throw WatchdogTimeoutException("WATCHDOG_STEP_LIMIT_EXCEEDED: Halted after $maxSteps steps (possible infinite loop)")
            }
        }
    }

    fun evaluate(
        source: String,
        maxSteps: Int = 10_000
    ): ScriptEvalOutcome {
        val clampedMax = maxSteps.coerceIn(100, 100_000)
        val exec = ExecutionContext(clampedMax)
        val rootScope = ScopeEnv()
        return try {
            val stmts = splitTopLevelStatements(source)
            // Hoist top-level function declarations first
            for (s in stmts) {
                tryHoistFunction(s, rootScope)
            }
            var lastVal: Any? = Unit
            for (s in stmts) {
                lastVal = evalStatement(s, rootScope, exec)
            }
            val failedTests = exec.tests.count { !it.passed }
            val passedTests = exec.tests.count { it.passed }
            val ok = failedTests == 0 && exec.assertionsFailed == 0
            val formattedLast = if (lastVal === Unit) null else MiniReplEvaluator.formatValue(lastVal)
            val summary = when {
                exec.tests.isNotEmpty() ->
                    "${passedTests}/${exec.tests.size} test(s) passed, ${exec.assertionsPassed} assertion(s) passed (${exec.steps} steps)"
                exec.assertionsPassed > 0 || exec.assertionsFailed > 0 ->
                    "${exec.assertionsPassed} assertion(s) passed, ${exec.assertionsFailed} failed (${exec.steps} steps)"
                else -> "Evaluated in ${exec.steps} step(s)${formattedLast?.let { " -> $it" } ?: ""}"
            }
            ScriptEvalOutcome(
                ok = ok,
                passedCount = passedTests,
                failedCount = failedTests,
                assertionsPassed = exec.assertionsPassed,
                assertionsFailed = exec.assertionsFailed,
                stepsExecuted = exec.steps,
                maxSteps = clampedMax,
                stdout = exec.stdout.toList(),
                returnValue = formattedLast,
                tests = exec.tests.toList(),
                errorCode = if (ok) null else "TEST_FAILURE",
                errorMessage = if (ok) null else exec.tests.firstOrNull { !it.passed }?.error ?: "One or more assertions failed",
                summary = summary
            )
        } catch (w: WatchdogTimeoutException) {
            ScriptEvalOutcome(
                ok = false,
                passedCount = exec.tests.count { it.passed },
                failedCount = exec.tests.count { !it.passed } + 1,
                assertionsPassed = exec.assertionsPassed,
                assertionsFailed = exec.assertionsFailed + 1,
                stepsExecuted = exec.steps,
                maxSteps = clampedMax,
                stdout = exec.stdout.toList(),
                returnValue = null,
                tests = exec.tests.toList(),
                errorCode = "WATCHDOG_STEP_LIMIT_EXCEEDED",
                errorMessage = w.message,
                summary = w.message ?: "Execution watchdog limit exceeded"
            )
        } catch (e: Exception) {
            val code = if (e is AssertionFailedException) "ASSERTION_FAILED" else "RUNTIME_ERROR"
            val msg = e.message ?: "Script error"
            ScriptEvalOutcome(
                ok = false,
                passedCount = exec.tests.count { it.passed },
                failedCount = exec.tests.count { !it.passed } + 1,
                assertionsPassed = exec.assertionsPassed,
                assertionsFailed = exec.assertionsFailed + 1,
                stepsExecuted = exec.steps,
                maxSteps = clampedMax,
                stdout = exec.stdout.toList(),
                returnValue = null,
                tests = exec.tests.toList(),
                errorCode = code,
                errorMessage = msg,
                summary = "$code: $msg"
            )
        }
    }

    private fun tryHoistFunction(raw: String, scope: ScopeEnv): Boolean {
        val trimmed = stripLeadingComments(raw)
        val fnMatch = Regex("""^(?:export\s+)?(?:fun|function)\s+([A-Za-z_$][A-Za-z0-9_$]*)\s*\(([^)]*)\)\s*\{([\s\S]*)\}$""")
            .matchEntire(trimmed) ?: return false
        val name = fnMatch.groupValues[1]
        val params = fnMatch.groupValues[2].split(',').map {
            it.trim().substringBefore(':').trim()
        }.filter { it.isNotEmpty() }
        val body = fnMatch.groupValues[3]
        scope.define(name, ScriptFunction(name = name, params = params, bodySource = body, closureScope = scope))
        return true
    }

    private fun evalBlock(bodySource: String, scope: ScopeEnv, exec: ExecutionContext): Any? {
        val stmts = splitTopLevelStatements(bodySource)
        for (s in stmts) {
            tryHoistFunction(s, scope)
        }
        var last: Any? = Unit
        for (s in stmts) {
            last = evalStatement(s, scope, exec)
        }
        return last
    }

    private fun evalStatement(raw: String, scope: ScopeEnv, exec: ExecutionContext): Any? {
        exec.tick()
        val trimmed = stripLeadingComments(raw)
        if (trimmed.isEmpty()) return Unit

        if (trimmed == "break") throw BreakSignal()
        if (trimmed == "continue") throw ContinueSignal()

        if (trimmed == "return") throw ReturnSignal(Unit)
        if (trimmed.startsWith("return ") || trimmed.startsWith("return(")) {
            val expr = trimmed.removePrefix("return").trim()
            val v = if (expr.isEmpty()) Unit else ExprParser(expr, scope, exec).parse()
            throw ReturnSignal(v)
        }

        if (trimmed.startsWith("throw ")) {
            val v = ExprParser(trimmed.removePrefix("throw ").trim(), scope, exec).parse()
            throw ScriptThrowException(v)
        }

        // Top-level/nested function declaration
        if (tryHoistFunction(trimmed, scope)) return Unit

        // if (...) { ... } else ...
        if (trimmed.startsWith("if")) {
            val ifParsed = parseIfStatement(trimmed)
            if (ifParsed != null) {
                val (condStr, thenBody, elseBranch) = ifParsed
                val cond = asBool(ExprParser(condStr, scope, exec).parse())
                if (cond) {
                    return evalBranchOrBlock(thenBody, ScopeEnv(scope), exec)
                } else if (elseBranch != null) {
                    return evalBranchOrBlock(elseBranch, ScopeEnv(scope), exec)
                }
                return Unit
            }
        }

        // while (cond) { body }
        if (trimmed.startsWith("while")) {
            val loopParsed = parseParenBlock(trimmed, "while")
            if (loopParsed != null) {
                val (condStr, body) = loopParsed
                while (asBool(ExprParser(condStr, scope, exec).parse())) {
                    exec.tick()
                    try {
                        evalBlock(body, ScopeEnv(scope), exec)
                    } catch (_: BreakSignal) {
                        break
                    } catch (_: ContinueSignal) {
                        continue
                    }
                }
                return Unit
            }
        }

        // for (...) { body }
        if (trimmed.startsWith("for")) {
            val forParsed = parseParenBlock(trimmed, "for")
            if (forParsed != null) {
                val (header, body) = forParsed
                evalForLoop(header, body, scope, exec)
                return Unit
            }
        }

        // try { ... } catch (e) { ... }
        if (trimmed.startsWith("try")) {
            val tryMatch = Regex("""^try\s*\{([\s\S]*)\}\s*catch\s*\(\s*([A-Za-z_$][A-Za-z0-9_$]*)\s*\)\s*\{([\s\S]*)\}$""")
                .matchEntire(trimmed)
            if (tryMatch != null) {
                val tryBody = tryMatch.groupValues[1]
                val errVar = tryMatch.groupValues[2]
                val catchBody = tryMatch.groupValues[3]
                return try {
                    evalBlock(tryBody, ScopeEnv(scope), exec)
                } catch (r: ReturnSignal) {
                    throw r
                } catch (b: BreakSignal) {
                    throw b
                } catch (c: ContinueSignal) {
                    throw c
                } catch (w: WatchdogTimeoutException) {
                    throw w
                } catch (e: Throwable) {
                    val catchScope = ScopeEnv(scope)
                    val valErr = if (e is ScriptThrowException) e.thrown else (e.message ?: "Error")
                    catchScope.define(errVar, valErr)
                    evalBlock(catchBody, catchScope, exec)
                }
            }
        }

        // Block { ... }
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            // Only treat as block if not object literal assignment; statements like { a: 1 } unlikely standalone
            return evalBlock(trimmed.substring(1, trimmed.length - 1), ScopeEnv(scope), exec)
        }

        // Variable declaration let / const / var / val
        val declMatch = Regex("""^(?:let|const|var|val)\s+([A-Za-z_$][A-Za-z0-9_$]*)(?:\s*:\s*[A-Za-z0-9_<>?]+)?\s*=\s*([\s\S]+)$""")
            .matchEntire(trimmed)
        if (declMatch != null) {
            val name = declMatch.groupValues[1]
            val value = ExprParser(declMatch.groupValues[2], scope, exec).parse()
            scope.define(name, value)
            return Unit
        }

        // Postfix i++ / i--
        val incMatch = Regex("""^([A-Za-z_$][A-Za-z0-9_$]*)\s*(\+\+|--)$""").matchEntire(trimmed)
        if (incMatch != null) {
            val name = incMatch.groupValues[1]
            val delta = if (incMatch.groupValues[2] == "++") 1.0 else -1.0
            val cur = scope.get(name)
            val next = asNumber(if (cur === ScopeEnv.UNSET) 0.0 else cur) + delta
            scope.assign(name, next)
            return next
        }

        // Compound assignment +=, -=, *=, /=
        val compMatch = Regex("""^([A-Za-z_$][A-Za-z0-9_$]*)\s*(\+=|-=|\*=|/=)\s*([\s\S]+)$""").matchEntire(trimmed)
        if (compMatch != null) {
            val name = compMatch.groupValues[1]
            val op = compMatch.groupValues[2]
            val rhs = ExprParser(compMatch.groupValues[3], scope, exec).parse()
            val rawCur = scope.get(name)
            val cur = if (rawCur === ScopeEnv.UNSET) null else rawCur
            val next: Any = when (op) {
                "+=" -> addValues(cur, rhs)
                "-=" -> asNumber(cur) - asNumber(rhs)
                "*=" -> asNumber(cur) * asNumber(rhs)
                "/=" -> asNumber(cur) / asNumber(rhs)
                else -> rhs ?: Unit
            }
            scope.assign(name, next)
            return next
        }

        // Simple assignment: x = expr (or arr[idx] = expr / obj.prop = expr)
        val idxAssign = Regex("""^([A-Za-z_$][A-Za-z0-9_$]*)\[([^\]]+)\]\s*=(?!=)\s*([\s\S]+)$""").matchEntire(trimmed)
        if (idxAssign != null) {
            val container = scope.get(idxAssign.groupValues[1])
            val keyVal = ExprParser(idxAssign.groupValues[2], scope, exec).parse()
            val value = ExprParser(idxAssign.groupValues[3], scope, exec).parse()
            when (container) {
                is MutableList<*> -> {
                    @Suppress("UNCHECKED_CAST")
                    val list = container as MutableList<Any?>
                    val idx = asNumber(keyVal).toInt()
                    if (idx in 0 until list.size) list[idx] = value
                    else if (idx == list.size) list.add(value)
                }
                is MutableMap<*, *> -> {
                    @Suppress("UNCHECKED_CAST")
                    val map = container as MutableMap<String, Any?>
                    map[formatPrint(keyVal)] = value
                }
            }
            return value
        }

        val assignMatch = Regex("""^([A-Za-z_$][A-Za-z0-9_$]*)\s*=(?!=)\s*([\s\S]+)$""").matchEntire(trimmed)
        if (assignMatch != null) {
            val name = assignMatch.groupValues[1]
            val value = ExprParser(assignMatch.groupValues[2], scope, exec).parse()
            scope.assign(name, value)
            return value
        }

        return ExprParser(trimmed, scope, exec).parse()
    }

    private fun evalForLoop(header: String, body: String, parentScope: ScopeEnv, exec: ExecutionContext) {
        val forOfMatch = Regex("""^(?:(?:let|const|var|val)\s+)?([A-Za-z_$][A-Za-z0-9_$]*)\s+(?:of|in)\s+([\s\S]+)$""")
            .matchEntire(header.trim())
        if (forOfMatch != null) {
            val varName = forOfMatch.groupValues[1]
            val iterVal = ExprParser(forOfMatch.groupValues[2], parentScope, exec).parse()
            val items: List<Any?> = when (iterVal) {
                is List<*> -> iterVal
                is String -> iterVal.map { it.toString() }
                is Map<*, *> -> iterVal.keys.map { it?.toString() }
                else -> emptyList()
            }
            for (item in items) {
                exec.tick()
                val iterScope = ScopeEnv(parentScope)
                iterScope.define(varName, item)
                try {
                    evalBlock(body, iterScope, exec)
                } catch (_: BreakSignal) {
                    break
                } catch (_: ContinueSignal) {
                    continue
                }
            }
            return
        }

        val parts = splitTopLevelByChar(header, ';')
        if (parts.size != 3) {
            throw IllegalArgumentException("Invalid for-loop header: '$header'")
        }
        val loopScope = ScopeEnv(parentScope)
        if (parts[0].isNotBlank()) evalStatement(parts[0], loopScope, exec)
        while (true) {
            exec.tick()
            if (parts[1].isNotBlank() && !asBool(ExprParser(parts[1], loopScope, exec).parse())) break
            try {
                evalBlock(body, ScopeEnv(loopScope), exec)
            } catch (_: BreakSignal) {
                break
            } catch (_: ContinueSignal) {
                // advance step below
            }
            if (parts[2].isNotBlank()) evalStatement(parts[2], loopScope, exec)
        }
    }

    private fun evalBranchOrBlock(src: String, scope: ScopeEnv, exec: ExecutionContext): Any? {
        val t = src.trim()
        return if (t.startsWith("{") && t.endsWith("}")) {
            evalBlock(t.substring(1, t.length - 1), scope, exec)
        } else {
            evalStatement(t, scope, exec)
        }
    }

    private fun parseParenBlock(trimmed: String, keyword: String): Pair<String, String>? {
        var i = keyword.length
        while (i < trimmed.length && trimmed[i].isWhitespace()) i++
        if (i >= trimmed.length || trimmed[i] != '(') return null
        val parenEnd = findMatchingDelimiter(trimmed, i, '(', ')') ?: return null
        val header = trimmed.substring(i + 1, parenEnd)
        var j = parenEnd + 1
        while (j < trimmed.length && trimmed[j].isWhitespace()) j++
        if (j >= trimmed.length || trimmed[j] != '{') return null
        val braceEnd = findMatchingDelimiter(trimmed, j, '{', '}') ?: return null
        if (braceEnd != trimmed.lastIndex) return null
        val body = trimmed.substring(j + 1, braceEnd)
        return header to body
    }

    private fun parseIfStatement(trimmed: String): Triple<String, String, String?>? {
        var i = 2 // "if"
        while (i < trimmed.length && trimmed[i].isWhitespace()) i++
        if (i >= trimmed.length || trimmed[i] != '(') return null
        val parenEnd = findMatchingDelimiter(trimmed, i, '(', ')') ?: return null
        val cond = trimmed.substring(i + 1, parenEnd)
        var j = parenEnd + 1
        while (j < trimmed.length && trimmed[j].isWhitespace()) j++
        if (j >= trimmed.length) return null

        val thenBranch: String
        val afterThen: Int
        if (trimmed[j] == '{') {
            val braceEnd = findMatchingDelimiter(trimmed, j, '{', '}') ?: return null
            thenBranch = trimmed.substring(j, braceEnd + 1)
            afterThen = braceEnd + 1
        } else {
            val elseIdx = findTopLevelKeyword(trimmed, "else", j)
            if (elseIdx < 0) {
                thenBranch = trimmed.substring(j).trim()
                return Triple(cond, thenBranch, null)
            } else {
                thenBranch = trimmed.substring(j, elseIdx).trim()
                afterThen = elseIdx
            }
        }
        val tail = trimmed.substring(afterThen).trim()
        if (tail.isEmpty()) return Triple(cond, thenBranch, null)
        if (tail.startsWith("else")) {
            val rest = tail.removePrefix("else").trim()
            return Triple(cond, thenBranch, rest)
        }
        return null
    }

    private fun findMatchingDelimiter(s: String, openIdx: Int, openCh: Char, closeCh: Char): Int? {
        var depth = 0
        var quote: Char? = null
        var esc = false
        for (i in openIdx until s.length) {
            val c = s[i]
            if (esc) { esc = false; continue }
            if (quote != null) {
                if (c == '\\') esc = true else if (c == quote) quote = null
                continue
            }
            if (c == '"' || c == '\'' || c == '`') { quote = c; continue }
            if (c == openCh) depth++
            else if (c == closeCh) {
                depth--
                if (depth == 0) return i
            }
        }
        return null
    }

    private fun findTopLevelKeyword(s: String, kw: String, from: Int): Int {
        var depth = 0
        var quote: Char? = null
        var esc = false
        for (i in from until s.length) {
            val c = s[i]
            if (esc) { esc = false; continue }
            if (quote != null) {
                if (c == '\\') esc = true else if (c == quote) quote = null
                continue
            }
            if (c == '"' || c == '\'' || c == '`') { quote = c; continue }
            if (c == '(' || c == '[' || c == '{') depth++
            else if (c == ')' || c == ']' || c == '}') depth--
            else if (depth == 0 && s.startsWith(kw, i)) {
                val beforeOk = i == 0 || !s[i - 1].isLetterOrDigit()
                val afterIdx = i + kw.length
                val afterOk = afterIdx >= s.length || !s[afterIdx].isLetterOrDigit()
                if (beforeOk && afterOk) return i
            }
        }
        return -1
    }

    private fun stripLeadingComments(raw: String): String {
        return raw.lines()
            .filterNot { it.trim().startsWith("//") }
            .joinToString("\n")
            .trim()
    }

    private fun splitTopLevelStatements(source: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        var esc = false
        var paren = 0
        var bracket = 0
        var brace = 0
        var i = 0
        val n = source.length
        while (i < n) {
            val ch = source[i]
            if (esc) { cur.append(ch); esc = false; i++; continue }
            if (quote != null) {
                cur.append(ch)
                if (ch == '\\') esc = true else if (ch == quote) quote = null
                i++
                continue
            }
            if (ch == '/' && source.getOrNull(i + 1) == '/') {
                while (i < n && source[i] != '\n') i++
                continue
            }
            if (ch == '/' && source.getOrNull(i + 1) == '*') {
                val end = source.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
                i = end
                continue
            }
            when (ch) {
                '\'', '"', '`' -> { quote = ch; cur.append(ch) }
                '(' -> { paren++; cur.append(ch) }
                ')' -> { paren--; cur.append(ch) }
                '[' -> { bracket++; cur.append(ch) }
                ']' -> { bracket--; cur.append(ch) }
                '{' -> { brace++; cur.append(ch) }
                '}' -> {
                    brace--
                    cur.append(ch)
                    if (paren == 0 && bracket == 0 && brace == 0) {
                        val rem = source.substring(i + 1).trimStart()
                        val continuedControl = rem.startsWith("else") || rem.startsWith("catch") || rem.startsWith("finally")
                        if (!continuedControl) {
                            val s = cur.toString().trim()
                            if (s.isNotEmpty()) out.add(s)
                            cur.clear()
                        }
                    }
                }
                ';', '\n' -> {
                    if (paren == 0 && bracket == 0 && brace == 0) {
                        val rem = source.substring(i + 1).trimStart()
                        val continuedControl = rem.startsWith("else") || rem.startsWith("catch")
                        if (!continuedControl) {
                            val s = cur.toString().trim()
                            if (s.isNotEmpty()) out.add(s)
                            cur.clear()
                        } else {
                            cur.append(' ')
                        }
                    } else {
                        cur.append(ch)
                    }
                }
                else -> cur.append(ch)
            }
            i++
        }
        val tail = cur.toString().trim()
        if (tail.isNotEmpty()) out.add(tail)
        return out
    }

    private fun splitTopLevelByChar(src: String, sep: Char): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var depth = 0
        var quote: Char? = null
        var esc = false
        for (c in src) {
            if (esc) { cur.append(c); esc = false; continue }
            if (quote != null) {
                cur.append(c)
                if (c == '\\') esc = true else if (c == quote) quote = null
                continue
            }
            if (c == '"' || c == '\'' || c == '`') { quote = c; cur.append(c); continue }
            if (c == '(' || c == '[' || c == '{') depth++
            else if (c == ')' || c == ']' || c == '}') depth--
            if (depth == 0 && c == sep) {
                out.add(cur.toString().trim())
                cur.clear()
            } else {
                cur.append(c)
            }
        }
        out.add(cur.toString().trim())
        return out
    }

    private fun invokeCallable(fn: ScriptFunction, args: List<Any?>, exec: ExecutionContext): Any? {
        exec.tick()
        if (exec.depth >= 64) {
            throw WatchdogTimeoutException("WATCHDOG_RECURSION_DEPTH_EXCEEDED: Max call depth 64 reached.")
        }
        exec.depth++
        val callScope = ScopeEnv(fn.closureScope)
        fn.params.forEachIndexed { idx, pName ->
            callScope.define(pName, args.getOrNull(idx))
        }
        return try {
            if (fn.isExpressionBody) {
                ExprParser(fn.bodySource, callScope, exec).parse()
            } else {
                try {
                    evalBlock(fn.bodySource, callScope, exec)
                    Unit
                } catch (ret: ReturnSignal) {
                    ret.value
                }
            }
        } finally {
            exec.depth--
        }
    }

    private class ExprParser(
        private val input: String,
        private val scope: ScopeEnv,
        private val exec: ExecutionContext
    ) {
        private var pos = 0

        fun parse(): Any? {
            exec.tick()
            val v = parseTernary()
            skipWs()
            if (pos < input.length) {
                throw IllegalArgumentException("Unexpected token '${input.substring(pos).take(16)}'")
            }
            return v
        }

        private fun parseTernary(): Any? {
            // Check arrow function: ident => expr OR (p1, p2) => expr/{...}
            tryParseArrowFunction()?.let { return it }

            val cond = parseOr()
            skipWs()
            if (match("?")) {
                val t = parseTernary()
                expect(":")
                val f = parseTernary()
                return if (asBool(cond)) t else f
            }
            return cond
        }

        private fun tryParseArrowFunction(): ScriptFunction? {
            val saved = pos
            skipWs()
            if (pos >= input.length) return null
            if (input[pos] == '(') {
                val close = findMatchingDelimiter(input, pos, '(', ')')
                if (close != null) {
                    var j = close + 1
                    while (j < input.length && input[j].isWhitespace()) j++
                    if (input.startsWith("=>", j)) {
                        val paramsRaw = input.substring(pos + 1, close)
                        val params = paramsRaw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                        return readArrowBody(j + 2, params)
                    }
                }
            } else if (input[pos].isLetter() || input[pos] == '_' || input[pos] == '$') {
                val idStart = pos
                var p = pos
                while (p < input.length && (input[p].isLetterOrDigit() || input[p] == '_' || input[p] == '$')) p++
                var j = p
                while (j < input.length && input[j].isWhitespace()) j++
                if (input.startsWith("=>", j)) {
                    val param = input.substring(idStart, p)
                    return readArrowBody(j + 2, listOf(param))
                }
            }
            pos = saved
            return null
        }

        private fun readArrowBody(afterArrow: Int, params: List<String>): ScriptFunction {
            var j = afterArrow
            while (j < input.length && input[j].isWhitespace()) j++
            if (j < input.length && input[j] == '{') {
                val endBrace = findMatchingDelimiter(input, j, '{', '}')
                    ?: throw IllegalArgumentException("Unclosed arrow function block")
                pos = endBrace + 1
                return ScriptFunction(null, params, input.substring(j + 1, endBrace), scope, isExpressionBody = false)
            }
            // Read expression until top-level comma, closing paren/bracket/brace, or EOF
            var depth = 0
            var quote: Char? = null
            var esc = false
            var k = j
            while (k < input.length) {
                val c = input[k]
                if (esc) { esc = false; k++; continue }
                if (quote != null) {
                    if (c == '\\') esc = true else if (c == quote) quote = null
                    k++
                    continue
                }
                if (c == '"' || c == '\'' || c == '`') { quote = c; k++; continue }
                when (c) {
                    '(', '[', '{' -> depth++
                    ')', ']', '}' -> if (depth == 0) break else depth--
                    ',' -> if (depth == 0) break
                }
                k++
            }
            pos = k
            return ScriptFunction(null, params, input.substring(j, k).trim(), scope, isExpressionBody = true)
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
                    match("===") -> left = valuesEqual(left, parseComparison(), true)
                    match("!==") -> left = !valuesEqual(left, parseComparison(), true)
                    match("==") -> left = valuesEqual(left, parseComparison(), false)
                    match("!=") -> left = !valuesEqual(left, parseComparison(), false)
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
                match("typeof ") -> when (parseUnary()) {
                    null, Unit -> "undefined"
                    is Boolean -> "boolean"
                    is Number -> "number"
                    is String -> "string"
                    is ScriptFunction -> "function"
                    else -> "object"
                }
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
                        target = if (match("(")) {
                            val args = readArgs()
                            invokeMember(target, member, args)
                        } else {
                            readProperty(target, member)
                        }
                    }
                    match("[") -> {
                        val idx = parseTernary()
                        expect("]")
                        target = when (target) {
                            is List<*> -> target.getOrNull(asNumber(idx).toInt())
                            is String -> target.getOrNull(asNumber(idx).toInt())?.toString()
                            is Map<*, *> -> target[formatPrint(idx)]
                            else -> null
                        }
                    }
                    match("(") -> {
                        val args = readArgs()
                        target = if (target is ScriptFunction) {
                            invokeCallable(target, args, exec)
                        } else {
                            throw IllegalArgumentException("${formatPrint(target)} is not a function")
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
                '`' -> readTemplateString()
                in '0'..'9' -> readNumber()
                else -> {
                    val ident = readIdent()
                    skipWs()
                    if (match("(")) {
                        val args = readArgs()
                        val scoped = scope.get(ident)
                        if (scoped is ScriptFunction) {
                            invokeCallable(scoped, args, exec)
                        } else {
                            invokeGlobal(ident, args)
                        }
                    } else {
                        when (ident) {
                            "true" -> true
                            "false" -> false
                            "null" -> null
                            "undefined" -> Unit
                            "Math" -> Ns.MATH
                            "JSON" -> Ns.JSON
                            "console" -> Ns.CONSOLE
                            "Object" -> Ns.OBJECT
                            "Array" -> Ns.ARRAY
                            "Date" -> Ns.DATE
                            else -> {
                                val v = scope.get(ident)
                                if (v === ScopeEnv.UNSET) {
                                    throw IllegalArgumentException("ReferenceError: '$ident' is not defined")
                                }
                                v
                            }
                        }
                    }
                }
            }
        }

        private fun parseArrayLiteral(): MutableList<Any?> {
            pos++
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

        private fun parseObjectLiteral(): MutableMap<String, Any?> {
            pos++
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
                } else sb.append(c)
            }
            throw IllegalArgumentException("Unterminated string literal")
        }

        private fun readTemplateString(): String {
            pos++ // '`'
            val sb = StringBuilder()
            while (pos < input.length) {
                val c = input[pos++]
                if (c == '`') return sb.toString()
                if (c == '\\' && pos < input.length) {
                    sb.append(input[pos++])
                } else if (c == '$' && input.getOrNull(pos) == '{') {
                    val braceEnd = findMatchingDelimiter(input, pos, '{', '}')
                        ?: throw IllegalArgumentException("Unclosed template interpolation")
                    val expr = input.substring(pos + 1, braceEnd)
                    pos = braceEnd + 1
                    sb.append(formatPrint(ExprParser(expr, scope, exec).parse()))
                } else {
                    sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated template literal")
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
            if (pos == start) throw IllegalArgumentException("Expected identifier near '${input.substring(pos).take(12)}'")
            return input.substring(start, pos)
        }

        private fun invokeGlobal(name: String, args: List<Any?>): Any? = when (name) {
            "print", "log" -> {
                exec.stdout += args.joinToString(" ") { formatPrint(it) }
                Unit
            }
            "assert" -> {
                val cond = asBool(args.firstOrNull())
                val msg = args.getOrNull(1)?.let { formatPrint(it) } ?: "Assertion failed"
                if (cond) {
                    exec.assertionsPassed++
                    true
                } else {
                    exec.assertionsFailed++
                    throw AssertionFailedException(msg)
                }
            }
            "assertEqual", "assertEquals" -> {
                val actual = args.getOrNull(0)
                val expected = args.getOrNull(1)
                val msg = args.getOrNull(2)?.let { formatPrint(it) }
                    ?: "Expected ${MiniReplEvaluator.formatValue(expected)} but got ${MiniReplEvaluator.formatValue(actual)}"
                if (deepEqual(actual, expected)) {
                    exec.assertionsPassed++
                    true
                } else {
                    exec.assertionsFailed++
                    throw AssertionFailedException(msg)
                }
            }
            "expect" -> ExpectBox(args.firstOrNull())
            "test", "it" -> {
                val testName = formatPrint(args.getOrNull(0) ?: "unnamed test")
                val fn = args.getOrNull(1) as? ScriptFunction
                    ?: throw IllegalArgumentException("test('$testName', fn) expects a function")
                val t0 = System.currentTimeMillis()
                try {
                    invokeCallable(fn, emptyList(), exec)
                    exec.tests += ScriptTestCaseResult(testName, passed = true, durationMs = System.currentTimeMillis() - t0)
                } catch (w: WatchdogTimeoutException) {
                    throw w
                } catch (e: Throwable) {
                    exec.tests += ScriptTestCaseResult(
                        name = testName,
                        passed = false,
                        durationMs = System.currentTimeMillis() - t0,
                        error = e.message ?: "Test failed"
                    )
                }
                Unit
            }
            "describe" -> {
                val fn = args.getOrNull(1) as? ScriptFunction
                if (fn != null) invokeCallable(fn, emptyList(), exec)
                Unit
            }
            "len" -> when (val a = args.firstOrNull()) {
                is String -> a.length.toDouble()
                is List<*> -> a.size.toDouble()
                is Map<*, *> -> a.size.toDouble()
                else -> 0.0
            }
            "Number" -> asNumber(args.firstOrNull())
            "String" -> formatPrint(args.firstOrNull())
            "Boolean" -> asBool(args.firstOrNull())
            "parseInt" -> formatPrint(args.firstOrNull()).trim().toIntOrNull()?.toDouble() ?: Double.NaN
            "parseFloat" -> formatPrint(args.firstOrNull()).trim().toDoubleOrNull() ?: Double.NaN
            "range" -> {
                val a = args.getOrNull(0)?.let { asNumber(it).toInt() } ?: 0
                val b = args.getOrNull(1)?.let { asNumber(it).toInt() }
                (if (b == null) (0 until a) else (a until b)).map { it.toDouble() }.toMutableList()
            }
            else -> throw IllegalArgumentException("Unknown function '$name'")
        }

        private fun readProperty(target: Any?, prop: String): Any? = when (target) {
            Ns.MATH -> when (prop) {
                "PI" -> PI
                "E" -> E
                else -> null
            }
            is String -> if (prop == "length") target.length.toDouble() else null
            is List<*> -> if (prop == "length") target.size.toDouble() else null
            is Map<*, *> -> target[prop]
            else -> null
        }

        private fun invokeMember(target: Any?, method: String, args: List<Any?>): Any? = when (target) {
            is ExpectBox -> when (method) {
                "toBe", "toEqual" -> {
                    val expected = args.firstOrNull()
                    if (deepEqual(target.actual, expected)) {
                        exec.assertionsPassed++
                        true
                    } else {
                        exec.assertionsFailed++
                        throw AssertionFailedException(
                            "Expected ${MiniReplEvaluator.formatValue(target.actual)} $method ${MiniReplEvaluator.formatValue(expected)}"
                        )
                    }
                }
                "toBeTruthy" -> {
                    if (asBool(target.actual)) { exec.assertionsPassed++; true }
                    else { exec.assertionsFailed++; throw AssertionFailedException("Expected value to be truthy") }
                }
                "toContain" -> {
                    val needle = args.firstOrNull()
                    val contains = when (val a = target.actual) {
                        is String -> a.contains(formatPrint(needle))
                        is List<*> -> a.any { deepEqual(it, needle) }
                        else -> false
                    }
                    if (contains) { exec.assertionsPassed++; true }
                    else { exec.assertionsFailed++; throw AssertionFailedException("Expected value to contain ${MiniReplEvaluator.formatValue(needle)}") }
                }
                "toThrow" -> {
                    val fn = target.actual as? ScriptFunction
                        ?: throw AssertionFailedException("expect(fn).toThrow() expects a function")
                    var threw = false
                    try {
                        invokeCallable(fn, emptyList(), exec)
                    } catch (w: WatchdogTimeoutException) {
                        throw w
                    } catch (_: Throwable) {
                        threw = true
                    }
                    if (threw) { exec.assertionsPassed++; true }
                    else { exec.assertionsFailed++; throw AssertionFailedException("Expected function to throw") }
                }
                else -> throw IllegalArgumentException("Unknown expect().$method")
            }
            Ns.CONSOLE -> when (method) {
                "log", "info", "warn", "error" -> {
                    exec.stdout += args.joinToString(" ") { formatPrint(it) }
                    Unit
                }
                else -> throw IllegalArgumentException("Unknown console.$method")
            }
            Ns.MATH -> when (method) {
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
            Ns.JSON -> when (method) {
                "stringify" -> toJsonStr(args.firstOrNull())
                "parse" -> fromJsonStr(formatPrint(args.firstOrNull()))
                else -> throw IllegalArgumentException("Unknown JSON.$method")
            }
            Ns.OBJECT -> when (method) {
                "keys" -> ((args.firstOrNull() as? Map<*, *>)?.keys?.map { it.toString() } ?: emptyList()).toMutableList()
                "values" -> ((args.firstOrNull() as? Map<*, *>)?.values?.toList() ?: emptyList()).toMutableList()
                else -> throw IllegalArgumentException("Unknown Object.$method")
            }
            Ns.ARRAY -> when (method) {
                "isArray" -> args.firstOrNull() is List<*>
                else -> throw IllegalArgumentException("Unknown Array.$method")
            }
            Ns.DATE -> when (method) {
                "now" -> System.currentTimeMillis().toDouble()
                else -> throw IllegalArgumentException("Unknown Date.$method")
            }
            is String -> when (method) {
                "toUpperCase", "upper" -> target.uppercase()
                "toLowerCase", "lower" -> target.lowercase()
                "trim" -> target.trim()
                "split" -> target.split(formatPrint(args.firstOrNull() ?: "")).toMutableList()
                "includes", "contains" -> target.contains(formatPrint(args.firstOrNull()))
                "startsWith" -> target.startsWith(formatPrint(args.firstOrNull()))
                "endsWith" -> target.endsWith(formatPrint(args.firstOrNull()))
                "replace" -> target.replace(formatPrint(args.getOrNull(0)), formatPrint(args.getOrNull(1)))
                "slice" -> {
                    val s = asNumber(args.getOrNull(0)).toInt().coerceIn(0, target.length)
                    val e = (args.getOrNull(1)?.let { asNumber(it).toInt() } ?: target.length).coerceIn(s, target.length)
                    target.substring(s, e)
                }
                else -> throw IllegalArgumentException("Unknown string method '$method'")
            }
            is MutableList<*> -> {
                @Suppress("UNCHECKED_CAST")
                val list = target as MutableList<Any?>
                when (method) {
                    "push", "append" -> { args.forEach { list.add(it) }; list.size.toDouble() }
                    "pop" -> if (list.isEmpty()) Unit else list.removeAt(list.lastIndex)
                    "join" -> list.joinToString(args.firstOrNull()?.let { formatPrint(it) } ?: ",") { formatPrint(it) }
                    "includes" -> list.any { deepEqual(it, args.firstOrNull()) }
                    "reverse" -> list.reversed().toMutableList()
                    "slice" -> {
                        val s = asNumber(args.getOrNull(0)).toInt().coerceIn(0, list.size)
                        val e = (args.getOrNull(1)?.let { asNumber(it).toInt() } ?: list.size).coerceIn(s, list.size)
                        list.subList(s, e).toMutableList()
                    }
                    "map" -> {
                        val fn = args.firstOrNull() as? ScriptFunction
                            ?: throw IllegalArgumentException("map requires a function")
                        list.mapIndexed { i, item -> invokeCallable(fn, listOf(item, i.toDouble()), exec) }.toMutableList()
                    }
                    "filter" -> {
                        val fn = args.firstOrNull() as? ScriptFunction
                            ?: throw IllegalArgumentException("filter requires a function")
                        list.filterIndexed { i, item -> asBool(invokeCallable(fn, listOf(item, i.toDouble()), exec)) }.toMutableList()
                    }
                    "find" -> {
                        val fn = args.firstOrNull() as? ScriptFunction
                            ?: throw IllegalArgumentException("find requires a function")
                        list.firstOrNull { item -> asBool(invokeCallable(fn, listOf(item), exec)) }
                    }
                    "some" -> {
                        val fn = args.firstOrNull() as? ScriptFunction
                            ?: throw IllegalArgumentException("some requires a function")
                        list.any { item -> asBool(invokeCallable(fn, listOf(item), exec)) }
                    }
                    "every" -> {
                        val fn = args.firstOrNull() as? ScriptFunction
                            ?: throw IllegalArgumentException("every requires a function")
                        list.all { item -> asBool(invokeCallable(fn, listOf(item), exec)) }
                    }
                    "forEach" -> {
                        val fn = args.firstOrNull() as? ScriptFunction
                            ?: throw IllegalArgumentException("forEach requires a function")
                        list.forEachIndexed { i, item -> invokeCallable(fn, listOf(item, i.toDouble()), exec) }
                        Unit
                    }
                    "reduce" -> {
                        val fn = args.getOrNull(0) as? ScriptFunction
                            ?: throw IllegalArgumentException("reduce requires a function")
                        var acc = if (args.size >= 2) args[1] else list.firstOrNull()
                        val startIdx = if (args.size >= 2) 0 else 1
                        for (i in startIdx until list.size) {
                            acc = invokeCallable(fn, listOf(acc, list[i], i.toDouble()), exec)
                        }
                        acc
                    }
                    else -> throw IllegalArgumentException("Unknown array method '$method'")
                }
            }
            else -> throw IllegalArgumentException("Cannot call '$method' on ${MiniReplEvaluator.formatValue(target)}")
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
                throw IllegalArgumentException("Expected '$token' near '${input.substring(pos).take(12)}'")
            }
        }
    }

    private enum class Ns { MATH, JSON, CONSOLE, OBJECT, ARRAY, DATE }

    private fun addValues(a: Any?, b: Any?): Any =
        if (a is String || b is String) "${formatPrint(a)}${formatPrint(b)}"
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

    private fun formatPrint(value: Any?): String = when (value) {
        null -> "null"
        Unit -> "undefined"
        is String -> value
        is Double -> if (value % 1.0 == 0.0 && abs(value) < 1e15) value.toLong().toString() else value.toString()
        is List<*> -> "[${value.joinToString(", ") { MiniReplEvaluator.formatValue(it) }}]"
        is Map<*, *> -> "{${value.entries.joinToString(", ") { "${it.key}: ${MiniReplEvaluator.formatValue(it.value)}" }}}"
        else -> value.toString()
    }

    private fun valuesEqual(a: Any?, b: Any?, strict: Boolean): Boolean {
        if (a is Number && b is Number) return a.toDouble() == b.toDouble()
        if (!strict && ((a is Number && b is String) || (a is String && b is Number))) {
            return asNumber(a) == asNumber(b)
        }
        return a == b
    }

    private fun deepEqual(a: Any?, b: Any?): Boolean {
        if (a === b) return true
        if (a is Number && b is Number) return a.toDouble() == b.toDouble()
        if (a is List<*> && b is List<*>) {
            if (a.size != b.size) return false
            return a.indices.all { deepEqual(a[it], b[it]) }
        }
        if (a is Map<*, *> && b is Map<*, *>) {
            if (a.size != b.size) return false
            return a.keys.all { k -> b.containsKey(k) && deepEqual(a[k], b[k]) }
        }
        return a == b
    }

    private fun toJsonStr(v: Any?): String = when (v) {
        null, Unit -> "null"
        is Map<*, *> -> JSONObject().apply { v.forEach { (k, val2) -> put(k.toString(), toJsonElem(val2)) } }.toString()
        is List<*> -> JSONArray().apply { v.forEach { put(toJsonElem(it)) } }.toString()
        is String -> JSONObject.quote(v)
        else -> formatPrint(v)
    }

    private fun toJsonElem(v: Any?): Any = when (v) {
        null, Unit -> JSONObject.NULL
        is Map<*, *> -> JSONObject().apply { v.forEach { (k, val2) -> put(k.toString(), toJsonElem(val2)) } }
        is List<*> -> JSONArray().apply { v.forEach { put(toJsonElem(it)) } }
        is Double -> if (v % 1.0 == 0.0 && abs(v) < 1e15) v.toLong() else v
        else -> v
    }

    private fun fromJsonStr(raw: String): Any? {
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("{") -> jsonObjToMutableMap(JSONObject(trimmed))
            trimmed.startsWith("[") -> jsonArrToMutableList(JSONArray(trimmed))
            trimmed == "null" -> null
            trimmed == "true" -> true
            trimmed == "false" -> false
            trimmed.toDoubleOrNull() != null -> trimmed.toDouble()
            else -> trimmed.removeSurrounding("\"")
        }
    }

    private fun jsonObjToMutableMap(obj: JSONObject): MutableMap<String, Any?> {
        val out = linkedMapOf<String, Any?>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            out[k] = unwrapJsonVal(obj.get(k))
        }
        return out
    }

    private fun jsonArrToMutableList(arr: JSONArray): MutableList<Any?> =
        (0 until arr.length()).mapTo(mutableListOf()) { unwrapJsonVal(arr.get(it)) }

    private fun unwrapJsonVal(v: Any?): Any? = when (v) {
        null, JSONObject.NULL -> null
        is JSONObject -> jsonObjToMutableMap(v)
        is JSONArray -> jsonArrToMutableList(v)
        is Number -> v.toDouble()
        else -> v
    }
}
