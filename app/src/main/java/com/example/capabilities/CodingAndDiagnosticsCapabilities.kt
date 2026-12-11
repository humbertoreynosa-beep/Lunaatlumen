package com.example.capabilities

import com.example.data.model.LumenSpace
import com.example.domain.CodeIntelligenceEngine
import com.example.domain.CodePatchEdit
import com.example.domain.ScriptTestEvaluator
import com.example.os.SelfDiagnosticRepairEngine

internal object CodingAndDiagnosticsCapabilities {

    fun createAll(): List<CapabilityDefinition> = listOf(
        codeAnalyze(),
        codePatch(),
        codeRefactor(),
        codeEvalTest(),
        codeVerifyAndIterate(),
        diagSelfCheck(),
        diagIsolate(),
        diagRepair()
    )

    private fun codeAnalyze(): CapabilityDefinition = CapabilityDefinition(
        id = "code.analyze",
        summary = "Run static analysis, symbol indexing, and syntax checks on workspace code",
        description = "Scans a file, directory, or workspace for lexical delimiter balance, syntax issues (JSON/HTML/Python/JS/Kotlin/Sheets), cyclomatic complexity, smells, and extracted symbols.",
        category = "Coding",
        params = listOf(
            ParamSpec(
                name = "path",
                type = ParamType.STRING,
                description = "Optional workspace file or folder path (defaults to all workspace code files)",
                required = false,
                defaultValue = "/"
            ),
            ParamSpec(
                name = "include_symbols",
                type = ParamType.BOOLEAN,
                description = "Include extracted symbols (functions, classes, selectors) per file",
                required = false,
                defaultValue = true
            ),
            ParamSpec(
                name = "max_files",
                type = ParamType.INTEGER,
                description = "Maximum workspace files to analyze (1..200)",
                required = false,
                defaultValue = 40
            )
        ),
        annotations = CapabilityAnnotations(
            title = "Analyze Code",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            spaceHint = LumenSpace.CODE,
            toolLabel = "Code Intelligence"
        ),
        returns = ReturnSchema(
            description = "Workspace or file static analysis diagnostics and extracted symbols",
            fields = listOf(
                ReturnFieldSpec("files_scanned", ParamType.INTEGER, "Count of analyzed files"),
                ReturnFieldSpec("healthy_files", ParamType.INTEGER, "Count of healthy files"),
                ReturnFieldSpec("total_errors", ParamType.INTEGER, "Total static errors across files"),
                ReturnFieldSpec("total_warnings", ParamType.INTEGER, "Total warnings across files"),
                ReturnFieldSpec("overall_healthy", ParamType.BOOLEAN, "True when no errors or warnings exist"),
                ReturnFieldSpec("summary", ParamType.STRING, "Human-readable analysis summary"),
                ReturnFieldSpec("files", ParamType.ARRAY, "Per-file diagnostic and symbol reports", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = listOf(
            PreconditionRule("max_files_valid", "max_files must be between 1 and 200.") { _, args ->
                val mf = (args["max_files"] as? Number)?.toInt() ?: 40
                if (mf !in 1..200) "max_files must be between 1 and 200 (got $mf)" else null
            }
        ),
        executor = { ctx, args ->
            val rawPath = (args["path"] as? String)?.trim()?.takeIf { it.isNotEmpty() && it != "/" }
            val includeSymbols = (args["include_symbols"] as? Boolean) ?: true
            val maxFiles = ((args["max_files"] as? Number)?.toInt() ?: 40).coerceIn(1, 200)
            val report = CodeIntelligenceEngine.analyzeWorkspace(
                bridge = ctx.bridge,
                pathFilter = rawPath,
                maxFiles = maxFiles
            )
            CapabilityExecutionOutcome.Success(
                summary = report.summary,
                data = report.toMap(includeSymbols = includeSymbols),
                mutated = false
            )
        }
    )

    private fun codePatch(): CapabilityDefinition = CapabilityDefinition(
        id = "code.patch",
        summary = "Apply surgical multi-hunk or line-range patches with unified diff and verification",
        description = "Applies targeted find/replace hunks or 1-based inclusive line-range edits to a workspace file, generates a unified diff, captures a pre-patch snapshot, and runs post-patch static analysis.",
        category = "Coding",
        params = listOf(
            ParamSpec(
                name = "path",
                type = ParamType.STRING,
                description = "Target workspace file path or name",
                required = true
            ),
            ParamSpec(
                name = "find",
                type = ParamType.STRING,
                description = "Exact text snippet to replace when using single-hunk find/replace",
                required = false
            ),
            ParamSpec(
                name = "replace",
                type = ParamType.STRING,
                description = "Replacement text for 'find'",
                required = false
            ),
            ParamSpec(
                name = "replace_all",
                type = ParamType.BOOLEAN,
                description = "Replace every occurrence of 'find' in the file",
                required = false,
                defaultValue = false
            ),
            ParamSpec(
                name = "start_line",
                type = ParamType.INTEGER,
                description = "1-based inclusive starting line number for line-range replacement",
                required = false
            ),
            ParamSpec(
                name = "end_line",
                type = ParamType.INTEGER,
                description = "1-based inclusive ending line number (defaults to start_line)",
                required = false
            ),
            ParamSpec(
                name = "replacement",
                type = ParamType.STRING,
                description = "Replacement text for line-range edit",
                required = false
            ),
            ParamSpec(
                name = "edits",
                type = ParamType.ARRAY,
                description = "List of patch hunk objects ({find, replace, replace_all} or {start_line, end_line, replacement})",
                required = false,
                itemType = ParamType.OBJECT
            ),
            ParamSpec(
                name = "dry_run",
                type = ParamType.BOOLEAN,
                description = "Preview diff and post-patch diagnostics without mutating the file",
                required = false,
                defaultValue = false
            ),
            ParamSpec(
                name = "create_snapshot",
                type = ParamType.BOOLEAN,
                description = "Capture a rollback snapshot before applying non-dry-run patches",
                required = false,
                defaultValue = true
            )
        ),
        annotations = CapabilityAnnotations(
            title = "Patch Code",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Apply surgical code patch to '{path}'.",
            spaceHint = LumenSpace.CODE,
            toolLabel = "Code Intelligence"
        ),
        returns = ReturnSchema(
            description = "Patch diff, hunk counts, snapshot ID, and post-patch diagnostics",
            fields = listOf(
                ReturnFieldSpec("ok", ParamType.BOOLEAN, "True when patch applied cleanly"),
                ReturnFieldSpec("path", ParamType.STRING, "Resolved workspace file path"),
                ReturnFieldSpec("applied_hunks", ParamType.INTEGER, "Number of hunks applied"),
                ReturnFieldSpec("lines_added", ParamType.INTEGER, "Unified diff added lines count"),
                ReturnFieldSpec("lines_removed", ParamType.INTEGER, "Unified diff removed lines count"),
                ReturnFieldSpec("dry_run", ParamType.BOOLEAN, "True if preview only"),
                ReturnFieldSpec("mutated", ParamType.BOOLEAN, "True if workspace file was modified"),
                ReturnFieldSpec("diff", ParamType.STRING, "Unified diff preview"),
                ReturnFieldSpec("snapshot_id", ParamType.STRING, "Rollback snapshot identifier", required = false),
                ReturnFieldSpec("post_healthy", ParamType.BOOLEAN, "True when post-patch file has zero syntax errors or warnings"),
                ReturnFieldSpec("post_errors", ParamType.INTEGER, "Post-patch static error count")
            )
        ),
        preconditions = listOf(
            PreconditionRule("target_file_exists", "Target file must exist and not be a folder.") { ctx, args ->
                val path = (args["path"] as? String)?.trim().orEmpty()
                if (path.isEmpty()) return@PreconditionRule "Target file path cannot be empty."
                val node = ctx.bridge.resolveNode(path)
                when {
                    node == null -> "Target file not found: '$path'"
                    node.isFolder -> "'$path' is a folder, not a file."
                    else -> null
                }
            },
            PreconditionRule("patch_edits_present", "Provide 'edits' array, 'find', or 'start_line'.") { _, args ->
                val editsList = args["edits"] as? List<*>
                val hasFind = !(args["find"] as? String).isNullOrEmpty()
                val hasLine = args["start_line"] != null
                if ((editsList == null || editsList.isEmpty()) && !hasFind && !hasLine) {
                    "Specify 'find'/'replace', 'start_line'/'replacement', or non-empty 'edits' array."
                } else null
            }
        ),
        executor = { ctx, args ->
            val path = (args["path"] as String).trim()
            val dryRun = (args["dry_run"] as? Boolean) ?: false
            val createSnapshot = (args["create_snapshot"] as? Boolean) ?: true
            val edits = buildList {
                val rawEdits = args["edits"] as? List<*>
                if (!rawEdits.isNullOrEmpty()) {
                    rawEdits.forEach { entry ->
                        val m = entry as? Map<*, *> ?: return@forEach
                        add(
                            CodePatchEdit(
                                find = m["find"] as? String,
                                replace = m["replace"] as? String,
                                replaceAll = (m["replace_all"] as? Boolean) ?: false,
                                startLine = (m["start_line"] as? Number)?.toInt(),
                                endLine = (m["end_line"] as? Number)?.toInt(),
                                replacement = m["replacement"] as? String
                            )
                        )
                    }
                } else {
                    add(
                        CodePatchEdit(
                            find = args["find"] as? String,
                            replace = args["replace"] as? String,
                            replaceAll = (args["replace_all"] as? Boolean) ?: false,
                            startLine = (args["start_line"] as? Number)?.toInt(),
                            endLine = (args["end_line"] as? Number)?.toInt(),
                            replacement = args["replacement"] as? String
                        )
                    )
                }
            }
            val outcome = CodeIntelligenceEngine.patchCode(
                bridge = ctx.bridge,
                rawPath = path,
                edits = edits,
                dryRun = dryRun,
                createSnapshot = createSnapshot
            )
            if (!outcome.ok) {
                CapabilityExecutionOutcome.Failure(
                    errorCode = outcome.errorCode ?: "PATCH_FAILED",
                    message = outcome.errorMessage ?: "Failed to patch '$path'"
                )
            } else {
                val modeTag = if (outcome.dryRun) "Dry-run patch" else "Patched"
                val warnList = if ((outcome.postAnalysis?.errorCount ?: 0) > 0) {
                    listOf("Post-patch analysis found ${outcome.postAnalysis?.errorCount} error(s) in '${outcome.path}'.")
                } else emptyList()
                CapabilityExecutionOutcome.Success(
                    summary = "$modeTag '${outcome.path}' (${outcome.appliedHunks} hunk(s), +${outcome.linesAdded}/-${outcome.linesRemoved})",
                    data = outcome.toMap(),
                    mutated = outcome.mutated,
                    warnings = warnList
                )
            }
        }
    )

    private fun codeRefactor(): CapabilityDefinition = CapabilityDefinition(
        id = "code.refactor",
        summary = "Perform safe lexical-aware multi-file refactoring across workspace code",
        description = "Executes rename_symbol (collision-checked, respecting strings/comments), sort_imports, format_code, or extract_diagnostics_summary with automatic snapshot creation and unified diffs.",
        category = "Coding",
        params = listOf(
            ParamSpec(
                name = "action",
                type = ParamType.STRING,
                description = "Refactoring operation",
                required = true,
                enumValues = listOf("rename_symbol", "sort_imports", "format_code", "extract_diagnostics_summary")
            ),
            ParamSpec(
                name = "path",
                type = ParamType.STRING,
                description = "Optional workspace file or directory filter (defaults to workspace)",
                required = false,
                defaultValue = "/"
            ),
            ParamSpec(
                name = "old_name",
                type = ParamType.STRING,
                description = "Original identifier name for rename_symbol",
                required = false
            ),
            ParamSpec(
                name = "new_name",
                type = ParamType.STRING,
                description = "New identifier name for rename_symbol",
                required = false
            ),
            ParamSpec(
                name = "allow_collision",
                type = ParamType.BOOLEAN,
                description = "Override symbol collision blocking when renaming",
                required = false,
                defaultValue = false
            ),
            ParamSpec(
                name = "dry_run",
                type = ParamType.BOOLEAN,
                description = "Compute refactor diffs without modifying files",
                required = false,
                defaultValue = false
            )
        ),
        annotations = CapabilityAnnotations(
            title = "Refactor Workspace Code",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Refactor workspace code via '{action}'.",
            spaceHint = LumenSpace.CODE,
            toolLabel = "Code Intelligence"
        ),
        returns = ReturnSchema(
            description = "Refactoring summary, modified file paths, replacement count, and unified diffs",
            fields = listOf(
                ReturnFieldSpec("ok", ParamType.BOOLEAN, "True if refactor succeeded"),
                ReturnFieldSpec("action", ParamType.STRING, "Refactor action executed"),
                ReturnFieldSpec("files_modified", ParamType.ARRAY, "Modified workspace file paths", itemType = ParamType.STRING),
                ReturnFieldSpec("replacements_count", ParamType.INTEGER, "Total identifier/import/file edits"),
                ReturnFieldSpec("dry_run", ParamType.BOOLEAN, "True when preview only"),
                ReturnFieldSpec("mutated", ParamType.BOOLEAN, "True when files were modified"),
                ReturnFieldSpec("snapshot_id", ParamType.STRING, "Pre-refactor snapshot ID", required = false),
                ReturnFieldSpec("diffs", ParamType.ARRAY, "Unified diff or diagnostic summary records", itemType = ParamType.OBJECT),
                ReturnFieldSpec("summary", ParamType.STRING, "Human-readable refactor summary")
            )
        ),
        preconditions = listOf(
            PreconditionRule("action_valid", "Action must be rename_symbol, sort_imports, format_code, or extract_diagnostics_summary.") { _, args ->
                val act = (args["action"] as? String)?.trim()?.lowercase().orEmpty()
                if (act !in setOf("rename_symbol", "sort_imports", "format_code", "extract_diagnostics_summary")) {
                    "Unsupported refactor action '$act'"
                } else null
            },
            PreconditionRule("rename_params_present", "rename_symbol requires non-blank old_name and new_name.") { _, args ->
                val act = (args["action"] as? String)?.trim()?.lowercase().orEmpty()
                if (act == "rename_symbol") {
                    val o = (args["old_name"] as? String)?.trim().orEmpty()
                    val n = (args["new_name"] as? String)?.trim().orEmpty()
                    if (o.isEmpty() || n.isEmpty()) "rename_symbol requires both 'old_name' and 'new_name'." else null
                } else null
            }
        ),
        executor = { ctx, args ->
            val action = (args["action"] as String).trim()
            val path = (args["path"] as? String)?.trim()?.takeIf { it.isNotEmpty() && it != "/" }
            val oldName = args["old_name"] as? String
            val newName = args["new_name"] as? String
            val allowCollision = (args["allow_collision"] as? Boolean) ?: false
            val dryRun = (args["dry_run"] as? Boolean) ?: false

            val outcome = CodeIntelligenceEngine.refactorWorkspace(
                bridge = ctx.bridge,
                action = action,
                targetPath = path,
                oldName = oldName,
                newName = newName,
                allowCollision = allowCollision,
                dryRun = dryRun
            )
            if (!outcome.ok) {
                CapabilityExecutionOutcome.Failure(
                    errorCode = outcome.errorCode ?: "REFACTOR_FAILED",
                    message = outcome.errorMessage ?: outcome.summary
                )
            } else {
                CapabilityExecutionOutcome.Success(
                    summary = outcome.summary,
                    data = outcome.toMap(),
                    mutated = outcome.mutated
                )
            }
        }
    )

    private fun codeEvalTest(): CapabilityDefinition = CapabilityDefinition(
        id = "code.eval_test",
        summary = "Run sandboxed script evaluation and assertions/unit tests with step watchdog",
        description = "Evaluates JS-like source code, workspace file contents, and test assertions (assert, assertEqual, expect().toBe/toEqual/toContain/toThrow, test()) inside a pure-Kotlin sandbox bounded by step and recursion watchdogs.",
        category = "Coding",
        params = listOf(
            ParamSpec(
                name = "script",
                type = ParamType.STRING,
                description = "Inline script and/or assertions to execute",
                required = false
            ),
            ParamSpec(
                name = "target_path",
                type = ParamType.STRING,
                description = "Optional workspace file to load and prepend before tests_script/script",
                required = false
            ),
            ParamSpec(
                name = "tests_script",
                type = ParamType.STRING,
                description = "Optional unit tests / expect() assertions appended after target_path and script",
                required = false
            ),
            ParamSpec(
                name = "max_steps",
                type = ParamType.INTEGER,
                description = "Watchdog execution step cap (100..100000)",
                required = false,
                defaultValue = 10_000
            )
        ),
        annotations = CapabilityAnnotations(
            title = "Evaluate & Test Script",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            spaceHint = LumenSpace.CODE,
            toolLabel = "Code Intelligence"
        ),
        returns = ReturnSchema(
            description = "Structured test execution counts, stdout logs, step telemetry, and pass/fail state",
            fields = listOf(
                ReturnFieldSpec("passed", ParamType.BOOLEAN, "True when all tests and assertions passed without runtime/watchdog error"),
                ReturnFieldSpec("ok", ParamType.BOOLEAN, "Evaluator ok flag"),
                ReturnFieldSpec("passed_count", ParamType.INTEGER, "Number of passed test cases"),
                ReturnFieldSpec("failed_count", ParamType.INTEGER, "Number of failed test cases"),
                ReturnFieldSpec("assertions_passed", ParamType.INTEGER, "Total passing assertions"),
                ReturnFieldSpec("assertions_failed", ParamType.INTEGER, "Total failing assertions"),
                ReturnFieldSpec("steps_executed", ParamType.INTEGER, "Watchdog steps executed"),
                ReturnFieldSpec("max_steps", ParamType.INTEGER, "Configured step limit"),
                ReturnFieldSpec("stdout", ParamType.ARRAY, "Captured console.log output lines", itemType = ParamType.STRING),
                ReturnFieldSpec("tests", ParamType.ARRAY, "Per-test case results", itemType = ParamType.OBJECT),
                ReturnFieldSpec("error_code", ParamType.STRING, "Error/watchdog code if failed", required = false),
                ReturnFieldSpec("summary", ParamType.STRING, "Human-readable evaluation summary")
            )
        ),
        preconditions = listOf(
            PreconditionRule("script_or_target_present", "Provide 'script', 'tests_script', or existing 'target_path'.") { ctx, args ->
                val script = (args["script"] as? String)?.trim().orEmpty()
                val testsScript = (args["tests_script"] as? String)?.trim().orEmpty()
                val targetPath = (args["target_path"] as? String)?.trim().orEmpty()
                if (script.isEmpty() && testsScript.isEmpty() && targetPath.isEmpty()) {
                    return@PreconditionRule "Provide at least one of 'script', 'tests_script', or 'target_path'."
                }
                if (targetPath.isNotEmpty()) {
                    val node = ctx.bridge.resolveNode(targetPath)
                    if (node == null || node.isFolder) {
                        return@PreconditionRule "Target file not found or is a folder: '$targetPath'"
                    }
                }
                null
            },
            PreconditionRule("max_steps_bounds", "max_steps must be between 100 and 100000.") { _, args ->
                val ms = (args["max_steps"] as? Number)?.toInt() ?: 10_000
                if (ms !in 100..100_000) "max_steps out of bounds (100..100000): $ms" else null
            }
        ),
        executor = { ctx, args ->
            val targetPath = (args["target_path"] as? String)?.trim().orEmpty()
            val fileText = if (targetPath.isNotEmpty()) {
                val node = ctx.bridge.resolveNode(targetPath)
                    ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                        "FILE_NOT_FOUND",
                        "Target file not found: '$targetPath'"
                    )
                ctx.bridge.readNodePlainText(node)
            } else ""

            val script = (args["script"] as? String).orEmpty()
            val testsScript = (args["tests_script"] as? String).orEmpty()
            val combinedSource = listOf(fileText, script, testsScript)
                .filter { it.isNotBlank() }
                .joinToString("\n")
            val maxSteps = ((args["max_steps"] as? Number)?.toInt() ?: 10_000).coerceIn(100, 100_000)

            val eval = ScriptTestEvaluator.evaluate(combinedSource, maxSteps = maxSteps)
            val data = eval.toMap().toMutableMap().apply {
                put("passed", eval.ok)
                if (targetPath.isNotEmpty()) put("target_path", targetPath)
            }
            CapabilityExecutionOutcome.Success(
                summary = eval.summary,
                data = data,
                mutated = false,
                warnings = if (!eval.ok) listOf(eval.errorMessage ?: eval.summary) else emptyList()
            )
        }
    )

    private fun codeVerifyAndIterate(): CapabilityDefinition = CapabilityDefinition(
        id = "code.verify_and_iterate",
        summary = "Run code in sandbox, observe actual errors/output, and iterate automatically to a verified fix",
        description = "Executes inline script or workspace file inside Luna's bounded sandbox, inspects runtime/syntax/test failures, applies automated repairs up to max_iterations, and returns real verified stdout/return values.",
        category = "Coding",
        params = listOf(
            ParamSpec("script", ParamType.STRING, "Inline script or snippet to run and verify", required = false),
            ParamSpec("target_path", ParamType.STRING, "Optional workspace file path to load and verify", required = false),
            ParamSpec("tests_script", ParamType.STRING, "Optional test assertions appended to verify behavior", required = false),
            ParamSpec("language", ParamType.STRING, "Optional language hint (js, py, kt)", required = false, defaultValue = "js"),
            ParamSpec("max_iterations", ParamType.INTEGER, "Max automatic fix-and-rerun passes (1..5)", required = false, defaultValue = 3),
            ParamSpec("apply_fix_to_file", ParamType.BOOLEAN, "If true and target_path was repaired to pass, write verified code back", required = false, defaultValue = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Verify & Auto-Iterate in Sandbox",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            spaceHint = LumenSpace.CODE,
            toolLabel = "Sandbox Verifier"
        ),
        returns = ReturnSchema(
            description = "Sandbox verification trace, iteration attempts, observed output, and repaired source",
            fields = listOf(
                ReturnFieldSpec("passed", ParamType.BOOLEAN, "True when sandbox verification passed"),
                ReturnFieldSpec("iterations_used", ParamType.INTEGER, "Total sandbox execution passes performed"),
                ReturnFieldSpec("final_source", ParamType.STRING, "Verified/repaired source code"),
                ReturnFieldSpec("final_stdout", ParamType.ARRAY, "Observed stdout output lines", itemType = ParamType.STRING),
                ReturnFieldSpec("final_return_value", ParamType.STRING, "Observed return value", required = false),
                ReturnFieldSpec("attempts", ParamType.ARRAY, "Per-iteration execution and repair trace", itemType = ParamType.OBJECT),
                ReturnFieldSpec("summary", ParamType.STRING, "Verification summary")
            )
        ),
        preconditions = listOf(
            PreconditionRule("verify_source_present", "Provide 'script' or existing 'target_path'.") { ctx, args ->
                val script = ((args["script"] as? String) ?: (args["source"] as? String))?.trim().orEmpty()
                val targetPath = (args["target_path"] as? String)?.trim().orEmpty()
                if (script.isEmpty() && targetPath.isEmpty()) {
                    "Provide either 'script' or 'target_path'."
                } else if (targetPath.isNotEmpty() && ctx.bridge.resolveNode(targetPath) == null) {
                    "Target file not found: '$targetPath'"
                } else null
            }
        ),
        executor = { ctx, args ->
            val targetPath = (args["target_path"] as? String)?.trim().orEmpty()
            val node = if (targetPath.isNotEmpty()) ctx.bridge.resolveNode(targetPath) else null
            val sourceText = ((args["script"] as? String) ?: (args["source"] as? String))?.takeIf { it.isNotBlank() }
                ?: node?.let { ctx.bridge.readNodePlainText(it) }.orEmpty()
            val testsScript = (args["tests_script"] as? String).orEmpty()
            val langHint = (args["language"] as? String)?.trim().orEmpty().ifBlank { "js" }
            val maxIter = ((args["max_iterations"] as? Number)?.toInt() ?: 3).coerceIn(1, 5)
            val applyFix = (args["apply_fix_to_file"] as? Boolean) ?: false

            val report = com.example.domain.LunaSandboxVerifier.verifyAndIterate(
                source = sourceText,
                languageHint = langHint,
                testsScript = testsScript,
                maxIterations = maxIter
            )
            var mutated = false
            if (applyFix && report.passed && node != null && report.finalSource != sourceText) {
                ctx.bridge.writeFile(
                    rawPath = ctx.bridge.nodePath(node),
                    contentText = report.finalSource,
                    createIfMissing = false,
                    overwrite = true,
                    append = false
                )
                mutated = true
            }
            CapabilityExecutionOutcome.Success(
                summary = report.summary,
                data = report.toMap(),
                mutated = mutated,
                warnings = if (!report.passed) listOf(report.summary) else emptyList()
            )
        }
    )

    private fun diagSelfCheck(): CapabilityDefinition = CapabilityDefinition(
        id = "diag.self_check",
        summary = "Run deep multi-layer self-diagnostic across OS, code, formulas, orchestration, and security",
        description = "Inspects security kill switches, runtime OS/storage/services/IPC/sandboxes, workspace source syntax/balance, spreadsheet formula errors, and active Director failures into a unified SelfDiagnosticReport.",
        category = "Diagnostics",
        params = listOf(
            ParamSpec(
                name = "focus_path",
                type = ParamType.STRING,
                description = "Optional workspace file path to prioritize in code checks",
                required = false
            )
        ),
        annotations = CapabilityAnnotations(
            title = "Deep Self-Diagnostic",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Self-Diagnostics"
        ),
        returns = ReturnSchema(
            description = "Unified multi-layer health score and itemized findings",
            fields = listOf(
                ReturnFieldSpec("report_id", ParamType.STRING, "Diagnostic run ID"),
                ReturnFieldSpec("checked_at_ms", ParamType.INTEGER, "Timestamp epoch milliseconds"),
                ReturnFieldSpec("healthy", ParamType.BOOLEAN, "True when zero findings remain"),
                ReturnFieldSpec("health_score", ParamType.INTEGER, "Normalized health score (0..100)"),
                ReturnFieldSpec("findings_count", ParamType.INTEGER, "Total findings discovered"),
                ReturnFieldSpec("auto_repairable_count", ParamType.INTEGER, "Findings with automatic verified repair strategies"),
                ReturnFieldSpec("findings_by_layer", ParamType.OBJECT, "Counts grouped by diagnostic layer"),
                ReturnFieldSpec("findings", ParamType.ARRAY, "Detailed findings", itemType = ParamType.OBJECT),
                ReturnFieldSpec("summary", ParamType.STRING, "Human-readable diagnostic summary")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val focusPath = (args["focus_path"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val report = SelfDiagnosticRepairEngine.runSelfDiagnostic(
                bridge = ctx.bridge,
                focusPath = focusPath
            )
            ctx.bridge.onSelfDiagnosticUpdated(report)
            CapabilityExecutionOutcome.Success(
                summary = report.summary,
                data = report.toMap(),
                mutated = false
            )
        }
    )

    private fun diagIsolate(): CapabilityDefinition = CapabilityDefinition(
        id = "diag.isolate",
        summary = "Isolate root cause, reproduction evidence, blast radius, and repair candidates for a problem",
        description = "Correlates symptom keywords, target workspace path, failing capability ID, and layer filters against live diagnostics, active failed Director steps, and cross-file references.",
        category = "Diagnostics",
        params = listOf(
            ParamSpec(
                name = "symptom",
                type = ParamType.STRING,
                description = "Observed error message, symptom description, or failing output",
                required = false
            ),
            ParamSpec(
                name = "target_path",
                type = ParamType.STRING,
                description = "Optional workspace file path suspected of failing",
                required = false
            ),
            ParamSpec(
                name = "capability_id",
                type = ParamType.STRING,
                description = "Optional failing capability ID",
                required = false
            ),
            ParamSpec(
                name = "layer",
                type = ParamType.STRING,
                description = "Optional layer filter",
                required = false,
                enumValues = listOf("runtime_os", "workspace_code", "spreadsheet_formulas", "orchestration", "security")
            )
        ),
        annotations = CapabilityAnnotations(
            title = "Isolate Root Cause",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Self-Diagnostics"
        ),
        returns = ReturnSchema(
            description = "Isolated root cause, confidence score, blast radius, and ranked repair actions",
            fields = listOf(
                ReturnFieldSpec("isolated", ParamType.BOOLEAN, "True when root cause was pinpointed"),
                ReturnFieldSpec("primary_component", ParamType.STRING, "Primary failing file, service, or component"),
                ReturnFieldSpec("primary_layer", ParamType.STRING, "Architectural layer of primary fault"),
                ReturnFieldSpec("root_cause", ParamType.STRING, "Concise root-cause diagnosis"),
                ReturnFieldSpec("confidence", ParamType.NUMBER, "Isolation confidence score (0.0..1.0)"),
                ReturnFieldSpec("reproduction_evidence", ParamType.ARRAY, "Ordered diagnostic evidence trail", itemType = ParamType.STRING),
                ReturnFieldSpec("blast_radius", ParamType.ARRAY, "Dependent files/components impacted", itemType = ParamType.STRING),
                ReturnFieldSpec("matched_findings", ParamType.ARRAY, "Correlated findings", itemType = ParamType.OBJECT),
                ReturnFieldSpec("recommended_repairs", ParamType.ARRAY, "Executable capability repair proposals", itemType = ParamType.OBJECT),
                ReturnFieldSpec("summary", ParamType.STRING, "Human-readable isolation summary")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val symptom = args["symptom"] as? String
            val targetPath = args["target_path"] as? String
            val capabilityId = args["capability_id"] as? String
            val layer = args["layer"] as? String
            val isolation = SelfDiagnosticRepairEngine.isolateProblem(
                bridge = ctx.bridge,
                symptom = symptom,
                targetPath = targetPath,
                capabilityId = capabilityId,
                layerFilter = layer
            )
            ctx.bridge.onProblemIsolated(isolation)
            CapabilityExecutionOutcome.Success(
                summary = isolation.summary,
                data = isolation.toMap(),
                mutated = false
            )
        }
    )

    private fun diagRepair(): CapabilityDefinition = CapabilityDefinition(
        id = "diag.repair",
        summary = "Perform snapshot-guarded OS and code self-repair with post-repair verification and auto-rollback",
        description = "Creates a workspace rollback snapshot, runs OS runtime recovery and deterministic syntax/structural repairs for targeted findings, verifies repairs with static analysis and optional verify_script, and automatically rolls back any fix that fails verification.",
        category = "Diagnostics",
        params = listOf(
            ParamSpec(
                name = "target_path",
                type = ParamType.STRING,
                description = "Optional workspace file path to restrict code repairs",
                required = false
            ),
            ParamSpec(
                name = "finding_id",
                type = ParamType.STRING,
                description = "Optional specific DiagnosticFinding ID from diag.self_check",
                required = false
            ),
            ParamSpec(
                name = "include_code_repairs",
                type = ParamType.BOOLEAN,
                description = "Include deterministic workspace code syntax repairs alongside OS recovery",
                required = false,
                defaultValue = true
            ),
            ParamSpec(
                name = "verify_script",
                type = ParamType.STRING,
                description = "Optional JS/test assertion script that repaired code must pass before being kept",
                required = false
            ),
            ParamSpec(
                name = "dry_run",
                type = ParamType.BOOLEAN,
                description = "Preview planned repairs without modifying files or services",
                required = false,
                defaultValue = false
            )
        ),
        annotations = CapabilityAnnotations(
            title = "Verified Auto-Repair",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Run verified self-repair across runtime services and workspace files.",
            toolLabel = "Self-Repair"
        ),
        returns = ReturnSchema(
            description = "Verified self-repair execution, rollback status, and post-repair health telemetry",
            fields = listOf(
                ReturnFieldSpec("ok", ParamType.BOOLEAN, "True if repair verified cleanly without rollback"),
                ReturnFieldSpec("dry_run", ParamType.BOOLEAN, "True when preview only"),
                ReturnFieldSpec("mutated", ParamType.BOOLEAN, "True if runtime/files were modified"),
                ReturnFieldSpec("snapshot_id", ParamType.STRING, "Pre-repair rollback snapshot ID", required = false),
                ReturnFieldSpec("actions_attempted", ParamType.INTEGER, "Number of repair actions attempted"),
                ReturnFieldSpec("actions_verified", ParamType.INTEGER, "Number of repair actions passing verification"),
                ReturnFieldSpec("actions_rolled_back", ParamType.INTEGER, "Number of repairs automatically rolled back on verification failure"),
                ReturnFieldSpec("os_recovery_applied", ParamType.BOOLEAN, "True if OS auto-recovery ran"),
                ReturnFieldSpec("post_health_score", ParamType.INTEGER, "Self-diagnostic health score after repair (0..100)"),
                ReturnFieldSpec("post_healthy", ParamType.BOOLEAN, "True when zero findings remain after repair"),
                ReturnFieldSpec("actions", ParamType.ARRAY, "Detailed repair action records", itemType = ParamType.OBJECT),
                ReturnFieldSpec("summary", ParamType.STRING, "Human-readable repair summary")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val targetPath = (args["target_path"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val findingId = (args["finding_id"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val includeCode = (args["include_code_repairs"] as? Boolean) ?: true
            val verifyScript = (args["verify_script"] as? String)?.takeIf { it.isNotBlank() }
            val dryRun = (args["dry_run"] as? Boolean) ?: false

            val report = SelfDiagnosticRepairEngine.performVerifiedRepair(
                bridge = ctx.bridge,
                targetPath = targetPath,
                findingId = findingId,
                includeCodeRepairs = includeCode,
                verifyScript = verifyScript,
                dryRun = dryRun
            )
            ctx.bridge.onSelfRepairCompleted(report)
            if (!dryRun) {
                val refreshed = SelfDiagnosticRepairEngine.runSelfDiagnostic(ctx.bridge, focusPath = targetPath)
                ctx.bridge.onSelfDiagnosticUpdated(refreshed)
            }
            CapabilityExecutionOutcome.Success(
                summary = report.summary,
                data = report.toMap(),
                mutated = report.mutated,
                warnings = if (report.actionsRolledBack > 0) {
                    listOf("${report.actionsRolledBack} repair action(s) failed post-repair verification and rolled back cleanly.")
                } else emptyList()
            )
        }
    )
}
