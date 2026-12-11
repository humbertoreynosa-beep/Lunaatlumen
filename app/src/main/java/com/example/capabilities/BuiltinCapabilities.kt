package com.example.capabilities

import com.example.data.model.LumenNode
import com.example.data.model.LumenSpace
import org.json.JSONArray
import org.json.JSONObject

internal object BuiltinCapabilities {

    fun createAll(): List<CapabilityDefinition> = listOf(
        fsReadTree(),
        fsReadFile(),
        fsWriteFile(),
        fsDeleteFile(),
        procSpawn(),
        procStatus(),
        procCancel(),
        procList(),
        planCreate(),
        planInspect(),
        planRevise(),
        workspaceContext(),
        workspaceNavigate(),
        workspaceOpenFile(),
        workspaceSetSetting(),
        workspaceSnapshotCreate(),
        workspaceSnapshotList(),
        workspaceSnapshotDiff(),
        workspaceSnapshotRestore(),
        autonomousStart(),
        autonomousStatus(),
        autonomousControl()
    ) + ExtendedCapabilities.createAll() +
        CodingAndDiagnosticsCapabilities.createAll() +
        OfflineLocalCapabilities.createAll() +
        SecurityPentestCapabilities.createAll() +
        WebGitTerminalScreenCapabilities.createAll() +
        ProjectCapabilities.createAll()

    private fun fsReadTree(): CapabilityDefinition = CapabilityDefinition(
        id = "fs.read_tree",
        summary = "Read Luna.OsX workspace directory tree",
        description = "Inspects the live workspace VFS hierarchy with depth limits, node types, byte sizes, and paths.",
        category = "Filesystem",
        params = listOf(
            ParamSpec(
                name = "path",
                type = ParamType.STRING,
                description = "Starting directory path (defaults to workspace root '/')",
                required = false,
                defaultValue = "/"
            ),
            ParamSpec(
                name = "max_depth",
                type = ParamType.INTEGER,
                description = "Maximum traversal depth (1..12)",
                required = false,
                defaultValue = 4
            ),
            ParamSpec(
                name = "include_trashed",
                type = ParamType.BOOLEAN,
                description = "Include trashed nodes in tree output",
                required = false,
                defaultValue = false
            ),
            ParamSpec(
                name = "type_filter",
                type = ParamType.STRING,
                description = "Filter returned entries by node type",
                required = false,
                defaultValue = "all",
                enumValues = listOf("all", "folder", "doc", "sheet", "slides", "code", "image")
            )
        ),
        annotations = CapabilityAnnotations(
            title = "Read Workspace Tree",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            spaceHint = LumenSpace.FILES,
            toolLabel = "Filesystem"
        ),
        returns = ReturnSchema(
            description = "Structured workspace tree with entry list and counts",
            fields = listOf(
                ReturnFieldSpec("root_path", ParamType.STRING, "Resolved starting path"),
                ReturnFieldSpec("total_nodes", ParamType.INTEGER, "Count of returned entries"),
                ReturnFieldSpec("folders", ParamType.INTEGER, "Count of folders returned"),
                ReturnFieldSpec("files", ParamType.INTEGER, "Count of files returned"),
                ReturnFieldSpec("entries", ParamType.ARRAY, "Flat pre-order tree entries", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = listOf(
            PreconditionRule(
                id = "root_exists_and_is_dir",
                description = "Target path must resolve to root '/' or an existing directory."
            ) { ctx, args ->
                val rawPath = args["path"] as? String ?: "/"
                if (rawPath.trim().isEmpty() || rawPath.trim() == "/" || rawPath.trim() == "~" || rawPath.trim() == ".") {
                    null
                } else {
                    val folderId = ctx.bridge.resolveFolderId(rawPath)
                    if (folderId == null) "Directory not found: $rawPath" else null
                }
            },
            PreconditionRule(
                id = "max_depth_valid",
                description = "max_depth must be between 1 and 12."
            ) { _, args ->
                val d = args["max_depth"] as? Int ?: 4
                if (d !in 1..12) "max_depth ($d) must be in 1..12" else null
            }
        ),
        executor = { ctx, args ->
            val rawPath = (args["path"] as? String ?: "/").trim().ifEmpty { "/" }
            val maxDepth = (args["max_depth"] as? Int) ?: 4
            val includeTrashed = (args["include_trashed"] as? Boolean) ?: false
            val typeFilter = (args["type_filter"] as? String) ?: "all"

            val startFolderId = ctx.bridge.resolveFolderId(rawPath) ?: "root"
            val allNodes = ctx.bridge.listNodes(includeTrashed = includeTrashed)
            val byParent = allNodes.groupBy { it.parent }

            val entries = mutableListOf<Map<String, Any?>>()
            var folderCount = 0
            var fileCount = 0

            fun walk(parentId: String, depth: Int) {
                if (depth > maxDepth) return
                val children = byParent[parentId].orEmpty()
                    .sortedWith(compareByDescending<LumenNode> { it.isFolder }.thenBy { it.name.lowercase() })
                for (child in children) {
                    val matchesFilter = typeFilter == "all" || child.type.equals(typeFilter, ignoreCase = true)
                    if (matchesFilter) {
                        val size = if (child.isFolder) 0 else ctx.bridge.readNodePlainText(child).length
                        entries += mapOf(
                            "id" to child.id,
                            "name" to child.name,
                            "path" to ctx.bridge.nodePath(child),
                            "kind" to child.kind,
                            "type" to child.type,
                            "depth" to depth,
                            "bytes" to size,
                            "favorite" to child.fav,
                            "trashed" to child.trashed
                        )
                        if (child.isFolder) folderCount++ else fileCount++
                    }
                    if (child.isFolder && depth < maxDepth) {
                        walk(child.id, depth + 1)
                    }
                }
            }

            walk(startFolderId, 1)

            val resolvedDisplay = if (startFolderId == "root") "/" else rawPath
            CapabilityExecutionOutcome.Success(
                summary = "Read workspace tree ($folderCount folders, $fileCount files under $resolvedDisplay)",
                data = mapOf(
                    "root_path" to resolvedDisplay,
                    "total_nodes" to entries.size,
                    "folders" to folderCount,
                    "files" to fileCount,
                    "entries" to entries
                ),
                mutated = false
            )
        }
    )

    private fun fsReadFile(): CapabilityDefinition = CapabilityDefinition(
        id = "fs.read_file",
        summary = "Read content and metadata of a workspace file",
        description = "Reads the text representation and metadata of a file by path or filename.",
        category = "Filesystem",
        params = listOf(
            ParamSpec("path", ParamType.STRING, "File path or workspace filename", required = true)
        ),
        annotations = CapabilityAnnotations(
            title = "Read Workspace File",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            spaceHint = LumenSpace.FILES,
            toolLabel = "Filesystem"
        ),
        returns = ReturnSchema(
            description = "File metadata and text payload",
            fields = listOf(
                ReturnFieldSpec("id", ParamType.STRING, "Workspace node ID"),
                ReturnFieldSpec("name", ParamType.STRING, "Filename"),
                ReturnFieldSpec("path", ParamType.STRING, "Resolved relative path"),
                ReturnFieldSpec("node_type", ParamType.STRING, "Node type (doc, sheet, slides, code)"),
                ReturnFieldSpec("bytes", ParamType.INTEGER, "Character length"),
                ReturnFieldSpec("content", ParamType.STRING, "File text content")
            )
        ),
        preconditions = listOf(
            PreconditionRule("path_non_blank", "Parameter 'path' must not be blank.") { _, args ->
                val p = args["path"] as? String
                if (p.isNullOrBlank()) "Parameter 'path' cannot be empty" else null
            },
            PreconditionRule("file_exists_and_not_folder", "Target path must exist and be a file (not a directory).") { ctx, args ->
                val p = args["path"] as? String ?: ""
                val node = ctx.bridge.resolveNode(p)
                when {
                    node == null -> "File not found: $p"
                    node.isFolder -> "'$p' is a directory; use fs.read_tree instead"
                    else -> null
                }
            }
        ),
        executor = { ctx, args ->
            val p = args["path"] as String
            val node = ctx.bridge.resolveNode(p)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure("NOT_FOUND", "File not found: $p")
            val text = ctx.bridge.readNodePlainText(node)
            val resolvedPath = ctx.bridge.nodePath(node)
            CapabilityExecutionOutcome.Success(
                summary = "Read ${node.name} (${text.length} chars)",
                data = mapOf(
                    "id" to node.id,
                    "name" to node.name,
                    "path" to resolvedPath,
                    "node_type" to node.type,
                    "bytes" to text.length,
                    "content" to text
                )
            )
        }
    )

    private fun fsWriteFile(): CapabilityDefinition = CapabilityDefinition(
        id = "fs.write_file",
        summary = "Create or update a file in the Luna.OsX workspace",
        description = "Writes text or code to an existing workspace file or creates a new file with overwrite/append guards.",
        category = "Filesystem",
        params = listOf(
            ParamSpec("path", ParamType.STRING, "Target file path or name", required = true),
            ParamSpec("content", ParamType.STRING, "Content to write into the file", required = true),
            ParamSpec("create_if_missing", ParamType.BOOLEAN, "Create the file if it does not yet exist", defaultValue = true),
            ParamSpec("overwrite", ParamType.BOOLEAN, "Allow replacing an existing file", defaultValue = true),
            ParamSpec("append", ParamType.BOOLEAN, "Append content instead of overwriting", defaultValue = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Write Workspace File",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Will write to workspace file '{path}'",
            spaceHint = LumenSpace.CODE,
            toolLabel = "Filesystem"
        ),
        returns = ReturnSchema(
            description = "Write result with persisted node metadata",
            fields = listOf(
                ReturnFieldSpec("id", ParamType.STRING, "Workspace node ID"),
                ReturnFieldSpec("name", ParamType.STRING, "Filename"),
                ReturnFieldSpec("path", ParamType.STRING, "Resolved workspace path"),
                ReturnFieldSpec("node_type", ParamType.STRING, "Workspace file type"),
                ReturnFieldSpec("created", ParamType.BOOLEAN, "True if a new file was created"),
                ReturnFieldSpec("bytes_written", ParamType.INTEGER, "Size in characters after write")
            )
        ),
        preconditions = listOf(
            PreconditionRule("path_non_blank", "Target file path must not be blank.") { _, args ->
                val p = (args["path"] as? String)?.trim().orEmpty()
                if (p.isEmpty() || p == "/" || p == "." || p == "..") "Invalid file path '$p'" else null
            },
            PreconditionRule("target_not_folder", "Target path must not refer to an existing directory.") { ctx, args ->
                val p = args["path"] as? String ?: ""
                val existing = ctx.bridge.resolveNode(p)
                if (existing != null && existing.isFolder) "Cannot write file contents onto directory '$p'" else null
            },
            PreconditionRule("write_policy_satisfied", "Respects create_if_missing and overwrite/append flags.") { ctx, args ->
                val p = args["path"] as? String ?: ""
                val createIfMissing = (args["create_if_missing"] as? Boolean) ?: true
                val overwrite = (args["overwrite"] as? Boolean) ?: true
                val append = (args["append"] as? Boolean) ?: false
                val existing = ctx.bridge.resolveNode(p)
                when {
                    existing == null && !createIfMissing -> "File '$p' does not exist and create_if_missing=false"
                    existing != null && !overwrite && !append -> "File '$p' already exists and overwrite=false"
                    else -> null
                }
            }
        ),
        executor = { ctx, args ->
            val path = (args["path"] as String).trim()
            val content = args["content"] as String
            val createIfMissing = (args["create_if_missing"] as? Boolean) ?: true
            val overwrite = (args["overwrite"] as? Boolean) ?: true
            val append = (args["append"] as? Boolean) ?: false

            val outcome = ctx.bridge.writeFile(
                rawPath = path,
                contentText = content,
                createIfMissing = createIfMissing,
                overwrite = overwrite,
                append = append
            )
            val verb = if (outcome.created) "Created" else if (append) "Appended to" else "Wrote"
            CapabilityExecutionOutcome.Success(
                summary = "$verb ${outcome.path} (${outcome.bytesWritten} chars)",
                data = mapOf(
                    "id" to outcome.node.id,
                    "name" to outcome.node.name,
                    "path" to outcome.path,
                    "node_type" to outcome.node.type,
                    "created" to outcome.created,
                    "bytes_written" to outcome.bytesWritten
                ),
                mutated = true
            )
        }
    )

    private fun fsDeleteFile(): CapabilityDefinition = CapabilityDefinition(
        id = "fs.delete_file",
        summary = "Move a workspace file or folder to Trash",
        description = "Safely moves an existing workspace node to Trash when explicitly confirmed.",
        category = "Filesystem",
        params = listOf(
            ParamSpec("path", ParamType.STRING, "Path or name of node to move to Trash", required = true),
            ParamSpec("confirm", ParamType.BOOLEAN, "Explicit confirmation guard", required = false, defaultValue = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Delete Workspace File",
            readOnlyHint = false,
            destructiveHint = true,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.DESTRUCTIVE,
            requiresApproval = true,
            permissionReasonTemplate = "Destructive: move '{path}' to Trash",
            spaceHint = LumenSpace.FILES,
            toolLabel = "Filesystem"
        ),
        returns = ReturnSchema(
            description = "Confirmation of node moved to Trash",
            fields = listOf(
                ReturnFieldSpec("id", ParamType.STRING, "Node ID"),
                ReturnFieldSpec("name", ParamType.STRING, "Node name"),
                ReturnFieldSpec("path", ParamType.STRING, "Workspace path"),
                ReturnFieldSpec("moved_to_trash", ParamType.BOOLEAN, "True when moved to Trash")
            )
        ),
        preconditions = listOf(
            PreconditionRule("node_exists", "Target node must exist in active workspace.") { ctx, args ->
                val p = (args["path"] as? String)?.trim().orEmpty()
                if (p.isEmpty() || ctx.bridge.resolveNode(p) == null) "Node not found: $p" else null
            },
            PreconditionRule("confirm_destructive_action", "Requires confirm=true because moving files to Trash is destructive.") { _, args ->
                val confirm = (args["confirm"] as? Boolean) ?: false
                if (!confirm) "Destructive operation blocked: pass confirm=true to delete." else null
            }
        ),
        executor = { ctx, args ->
            val p = args["path"] as String
            val node = ctx.bridge.resolveNode(p)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure("NOT_FOUND", "Node not found: $p")
            val path = ctx.bridge.nodePath(node)
            val trashed = ctx.bridge.trashNode(node)
            CapabilityExecutionOutcome.Success(
                summary = "Moved '$path' to Trash",
                data = mapOf(
                    "id" to node.id,
                    "name" to node.name,
                    "path" to path,
                    "moved_to_trash" to trashed
                ),
                mutated = trashed
            )
        }
    )

    private fun procSpawn(): CapabilityDefinition = CapabilityDefinition(
        id = "proc.spawn",
        summary = "Spawn a real, deliberately sandboxed controlled-runtime process",
        description = "Materializes a consistent workspace snapshot into an isolated jail and executes an allowlisted OS command pipeline with scrubbed env, OS PID tracking, stdout/stderr byte/line caps, timeout watchdog, and cancellation.",
        category = "Process",
        params = listOf(
            ParamSpec("command", ParamType.STRING, "Allowlisted command or pipeline (e.g. 'ls -l', 'cat file | wc -l', 'grep TODO file')", required = true),
            ParamSpec("cwd", ParamType.STRING, "Working directory inside workspace snapshot", defaultValue = "."),
            ParamSpec("timeout_ms", ParamType.INTEGER, "Hard execution timeout in milliseconds (100..30000)", defaultValue = 5000),
            ParamSpec("max_stdout_bytes", ParamType.INTEGER, "Stdout capture byte limit (256..262144)", defaultValue = 65536),
            ParamSpec("max_stderr_bytes", ParamType.INTEGER, "Stderr capture byte limit (256..131072)", defaultValue = 32768),
            ParamSpec("max_output_lines", ParamType.INTEGER, "Max captured output lines per stream (10..2000)", defaultValue = 500),
            ParamSpec("background", ParamType.BOOLEAN, "If true, returns immediately with RUNNING handle for proc.status / proc.cancel", defaultValue = false),
            ParamSpec("sync_back", ParamType.BOOLEAN, "Commit sandbox file changes back to live workspace after clean exit", defaultValue = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Spawn Sandboxed Process",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Will spawn sandboxed runtime command '{command}'",
            spaceHint = LumenSpace.CODE,
            toolLabel = "Process"
        ),
        returns = ReturnSchema(
            description = "Process execution record with OS PID, snapshot ID, status, streams, and resource limits",
            fields = listOf(
                ReturnFieldSpec("pid", ParamType.INTEGER, "Assigned Luna process ID"),
                ReturnFieldSpec("os_pid", ParamType.INTEGER, "Underlying OS process ID", required = false),
                ReturnFieldSpec("runtime", ParamType.STRING, "Controlled runtime identifier"),
                ReturnFieldSpec("snapshot_id", ParamType.STRING, "Point-in-time workspace snapshot ID", required = false),
                ReturnFieldSpec("post_snapshot_id", ParamType.STRING, "Post-execution workspace snapshot ID if synced", required = false),
                ReturnFieldSpec("command", ParamType.STRING, "Executed command line"),
                ReturnFieldSpec("cwd", ParamType.STRING, "Resolved working directory"),
                ReturnFieldSpec("status", ParamType.STRING, "running | exited | failed | timed_out | cancelled | limit_exceeded"),
                ReturnFieldSpec("exit_code", ParamType.INTEGER, "Process exit code (-1 while running)"),
                ReturnFieldSpec("stdout", ParamType.ARRAY, "Standard output lines", itemType = ParamType.STRING),
                ReturnFieldSpec("stderr", ParamType.ARRAY, "Standard error lines", itemType = ParamType.STRING),
                ReturnFieldSpec("stdout_bytes", ParamType.INTEGER, "Captured stdout byte count"),
                ReturnFieldSpec("stderr_bytes", ParamType.INTEGER, "Captured stderr byte count"),
                ReturnFieldSpec("truncated_output", ParamType.BOOLEAN, "True if stdout/stderr hit resource limit"),
                ReturnFieldSpec("changed_files", ParamType.ARRAY, "Files created/modified/deleted inside sandbox", itemType = ParamType.STRING),
                ReturnFieldSpec("duration_ms", ParamType.INTEGER, "Elapsed execution time in ms"),
                ReturnFieldSpec("resource_limits", ParamType.OBJECT, "Active sandbox resource limits", required = false)
            )
        ),
        preconditions = listOf(
            PreconditionRule("command_non_blank", "Parameter 'command' must not be blank.") { _, args ->
                val cmd = (args["command"] as? String)?.trim().orEmpty()
                if (cmd.isEmpty()) "Command cannot be blank" else null
            },
            PreconditionRule("no_recursive_spawn", "Disallows recursive proc.spawn calls inside proc.spawn.") { _, args ->
                val cmd = (args["command"] as? String)?.trim().orEmpty()
                if (cmd.startsWith("app cap proc.spawn") || cmd.startsWith("cap proc.spawn")) {
                    "Recursive proc.spawn invocation is disallowed"
                } else null
            },
            PreconditionRule(
                "controlled_runtime_policy",
                "Rejects unrestricted shell access (sh/bash), host path escapes, and non-allowlisted binaries."
            ) { _, args ->
                val cmd = (args["command"] as? String).orEmpty()
                val res = ControlledRuntimePolicy.validateAndParse(cmd)
                if (!res.ok) res.errorReason else null
            },
            PreconditionRule("cwd_valid", "Working directory 'cwd' must exist and be a folder.") { ctx, args ->
                val cwd = (args["cwd"] as? String)?.trim().orEmpty()
                if (cwd.isEmpty() || cwd == "." || cwd == "/" || cwd == "~") null
                else if (ctx.bridge.resolveFolderId(cwd) == null) "Working directory not found: $cwd"
                else null
            },
            PreconditionRule("timeout_in_bounds", "timeout_ms must be between 100 and 30000.") { _, args ->
                val t = (args["timeout_ms"] as? Int) ?: 5000
                if (t !in 100..30000) "timeout_ms ($t) out of range 100..30000" else null
            },
            PreconditionRule("resource_limits_in_bounds", "Stream byte and line caps must be within safe sandbox bounds.") { _, args ->
                val outBytes = (args["max_stdout_bytes"] as? Int) ?: 65536
                val errBytes = (args["max_stderr_bytes"] as? Int) ?: 32768
                val lines = (args["max_output_lines"] as? Int) ?: 500
                when {
                    outBytes !in 256..262144 -> "max_stdout_bytes ($outBytes) must be in 256..262144"
                    errBytes !in 256..131072 -> "max_stderr_bytes ($errBytes) must be in 256..131072"
                    lines !in 10..2000 -> "max_output_lines ($lines) must be in 10..2000"
                    else -> null
                }
            }
        ),
        executor = { ctx, args ->
            val cmd = (args["command"] as String).trim()
            val cwd = (args["cwd"] as? String)?.trim().takeUnless { it.isNullOrEmpty() || it == "." }
            val timeoutMs = (args["timeout_ms"] as? Int) ?: 5000
            val maxStdoutBytes = (args["max_stdout_bytes"] as? Int) ?: 65536
            val maxStderrBytes = (args["max_stderr_bytes"] as? Int) ?: 32768
            val maxOutputLines = (args["max_output_lines"] as? Int) ?: 500
            val background = (args["background"] as? Boolean) ?: false
            val syncBack = (args["sync_back"] as? Boolean) ?: false

            val rec = ctx.bridge.spawnCommand(
                command = cmd,
                cwdPath = cwd,
                timeoutMs = timeoutMs,
                maxStdoutBytes = maxStdoutBytes,
                maxStderrBytes = maxStderrBytes,
                maxOutputLines = maxOutputLines,
                background = background,
                syncBack = syncBack
            )

            val warnings = buildList {
                if (rec.status == ProcessExecutionStatus.TIMED_OUT.wire) {
                    add("Process timed out after ${timeoutMs}ms")
                } else if (rec.status == ProcessExecutionStatus.LIMIT_EXCEEDED.wire) {
                    add("Resource limit exceeded: ${rec.cancelReason ?: "output/workspace quota"}")
                } else if (rec.status == ProcessExecutionStatus.FAILED.wire) {
                    add("Process exited with code ${rec.exitCode}")
                }
            }

            CapabilityExecutionOutcome.Success(
                summary = "Process #${rec.pid} (os=${rec.osPid ?: "n/a"}) '${rec.command}' -> ${rec.status} (code ${rec.exitCode})",
                data = processRecordToMap(rec),
                mutated = syncBack && rec.changedFiles.isNotEmpty(),
                warnings = warnings
            )
        }
    )

    private fun procStatus(): CapabilityDefinition = CapabilityDefinition(
        id = "proc.status",
        summary = "Inspect live execution status and streams of a sandboxed process",
        description = "Queries a running or finished process by PID for its OS PID, status, live stdout/stderr, resource limits, snapshot ID, and changed files.",
        category = "Process",
        params = listOf(
            ParamSpec("pid", ParamType.INTEGER, "Managed process ID", required = true)
        ),
        annotations = CapabilityAnnotations(
            title = "Get Process Status",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            spaceHint = LumenSpace.CODE,
            toolLabel = "Process"
        ),
        returns = ReturnSchema(
            description = "Current process telemetry, stream captures, and resource limits",
            fields = listOf(
                ReturnFieldSpec("pid", ParamType.INTEGER, "Managed process ID"),
                ReturnFieldSpec("os_pid", ParamType.INTEGER, "Underlying OS process ID", required = false),
                ReturnFieldSpec("status", ParamType.STRING, "Current status"),
                ReturnFieldSpec("exit_code", ParamType.INTEGER, "Exit code (-1 if still running)"),
                ReturnFieldSpec("stdout", ParamType.ARRAY, "Captured stdout lines", itemType = ParamType.STRING),
                ReturnFieldSpec("stderr", ParamType.ARRAY, "Captured stderr lines", itemType = ParamType.STRING),
                ReturnFieldSpec("stdout_bytes", ParamType.INTEGER, "Captured stdout bytes"),
                ReturnFieldSpec("stderr_bytes", ParamType.INTEGER, "Captured stderr bytes"),
                ReturnFieldSpec("truncated_output", ParamType.BOOLEAN, "Whether stream limit truncated output"),
                ReturnFieldSpec("duration_ms", ParamType.INTEGER, "Elapsed milliseconds"),
                ReturnFieldSpec("snapshot_id", ParamType.STRING, "Base workspace snapshot ID", required = false)
            )
        ),
        preconditions = listOf(
            PreconditionRule("process_exists", "A process with the given pid must exist.") { ctx, args ->
                val pid = args["pid"] as? Int ?: -1
                if (ctx.bridge.getProcessStatus(pid) == null) "Process #$pid not found" else null
            }
        ),
        executor = { ctx, args ->
            val pid = args["pid"] as Int
            val rec = ctx.bridge.getProcessStatus(pid)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure("NOT_FOUND", "Process #$pid not found")
            CapabilityExecutionOutcome.Success(
                summary = "Process #$pid is ${rec.status} (${rec.stdoutBytes}B out / ${rec.stderrBytes}B err)",
                data = processRecordToMap(rec)
            )
        }
    )

    private fun procCancel(): CapabilityDefinition = CapabilityDefinition(
        id = "proc.cancel",
        summary = "Cancel a running sandboxed process",
        description = "Sends termination/force-kill to a running sandboxed OS process and records its cancelled exit status.",
        category = "Process",
        params = listOf(
            ParamSpec("pid", ParamType.INTEGER, "PID of process to cancel", required = true),
            ParamSpec("force", ParamType.BOOLEAN, "Force-kill immediately (SIGKILL)", defaultValue = true),
            ParamSpec("reason", ParamType.STRING, "Cancellation audit reason", defaultValue = "Cancelled by caller")
        ),
        annotations = CapabilityAnnotations(
            title = "Cancel Process",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            spaceHint = LumenSpace.CODE,
            toolLabel = "Process"
        ),
        returns = ReturnSchema(
            description = "Final cancelled process record",
            fields = listOf(
                ReturnFieldSpec("pid", ParamType.INTEGER, "Process ID"),
                ReturnFieldSpec("os_pid", ParamType.INTEGER, "OS PID", required = false),
                ReturnFieldSpec("status", ParamType.STRING, "Updated process status"),
                ReturnFieldSpec("exit_code", ParamType.INTEGER, "Exit code"),
                ReturnFieldSpec("cancel_reason", ParamType.STRING, "Cancellation reason", required = false)
            )
        ),
        preconditions = listOf(
            PreconditionRule("process_exists", "Process with given pid must exist.") { ctx, args ->
                val pid = args["pid"] as? Int ?: -1
                if (ctx.bridge.getProcessStatus(pid) == null) "Process #$pid not found" else null
            },
            PreconditionRule("process_running", "Process must still be queued or running to be cancelled.") { ctx, args ->
                val pid = args["pid"] as? Int ?: -1
                val rec = ctx.bridge.getProcessStatus(pid)
                if (rec != null && rec.status !in listOf("running", "queued")) {
                    "Process #$pid already finalized with status '${rec.status}'"
                } else null
            }
        ),
        executor = { ctx, args ->
            val pid = args["pid"] as Int
            val force = (args["force"] as? Boolean) ?: true
            val reason = (args["reason"] as? String)?.trim().orEmpty().ifEmpty { "Cancelled by caller" }
            val updated = ctx.bridge.cancelProcess(pid, force, reason)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure("NOT_FOUND", "Process #$pid not found")
            CapabilityExecutionOutcome.Success(
                summary = "Cancelled process #$pid (os=${updated.osPid ?: "n/a"}, exit=${updated.exitCode})",
                data = processRecordToMap(updated),
                mutated = true
            )
        }
    )

    private fun procList(): CapabilityDefinition = CapabilityDefinition(
        id = "proc.list",
        summary = "List sandboxed workspace processes and resource usage",
        description = "Returns running and recent processes spawned via proc.spawn with Luna PID, OS PID, status, stream byte counts, snapshot ID, and exit code.",
        category = "Process",
        params = listOf(
            ParamSpec("limit", ParamType.INTEGER, "Maximum records to return (1..100)", defaultValue = 20),
            ParamSpec(
                name = "status",
                type = ParamType.STRING,
                description = "Filter by execution status",
                defaultValue = "all",
                enumValues = listOf("all", "queued", "running", "exited", "failed", "timed_out", "cancelled", "limit_exceeded")
            )
        ),
        annotations = CapabilityAnnotations(
            title = "List Spawned Processes",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            spaceHint = LumenSpace.CODE,
            toolLabel = "Process"
        ),
        returns = ReturnSchema(
            description = "Tracked sandbox process table slice",
            fields = listOf(
                ReturnFieldSpec("count", ParamType.INTEGER, "Number of returned process records"),
                ReturnFieldSpec("running_count", ParamType.INTEGER, "Currently running process count"),
                ReturnFieldSpec("processes", ParamType.ARRAY, "Process history records", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = listOf(
            PreconditionRule("limit_positive", "limit must be between 1 and 100.") { _, args ->
                val limit = (args["limit"] as? Int) ?: 20
                if (limit !in 1..100) "limit ($limit) must be in 1..100" else null
            }
        ),
        executor = { ctx, args ->
            val limit = (args["limit"] as? Int) ?: 20
            val statusFilter = args["status"] as? String
            val list = ctx.bridge.listProcesses(limit, statusFilter)
            val runningCount = list.count { it.status == "running" || it.status == "queued" }
            CapabilityExecutionOutcome.Success(
                summary = "${list.size} process record(s) ($runningCount running)",
                data = mapOf(
                    "count" to list.size,
                    "running_count" to runningCount,
                    "processes" to list.map { rec ->
                        mapOf(
                            "pid" to rec.pid,
                            "os_pid" to rec.osPid,
                            "runtime" to rec.runtime,
                            "command" to rec.command,
                            "cwd" to rec.cwd,
                            "status" to rec.status,
                            "exit_code" to rec.exitCode,
                            "duration_ms" to rec.durationMs,
                            "stdout_bytes" to rec.stdoutBytes,
                            "stderr_bytes" to rec.stderrBytes,
                            "snapshot_id" to rec.snapshotId
                        )
                    }
                )
            )
        }
    )

    private fun planCreate(): CapabilityDefinition = CapabilityDefinition(
        id = "plan.create",
        summary = "Create a structured Director orchestration plan",
        description = "Builds an ordered Director execution plan from capability steps with unified authorization classification, baseline precondition checks, and approval gating.",
        category = "Director",
        params = listOf(
            ParamSpec("intent", ParamType.STRING, "User or agent goal statement", required = true),
            ParamSpec("summary", ParamType.STRING, "Concise one-line plan summary", required = false),
            ParamSpec(
                name = "steps",
                type = ParamType.ARRAY,
                description = "Ordered steps: [{step_id, capability, title, detail, args, selected}]",
                itemType = ParamType.OBJECT,
                required = true
            )
        ),
        annotations = CapabilityAnnotations(
            title = "Create Director Plan",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Director"
        ),
        returns = ReturnSchema(
            description = "Created Director plan snapshot awaiting approval or execution",
            fields = listOf(
                ReturnFieldSpec("task_id", ParamType.STRING, "Assigned Director task ID"),
                ReturnFieldSpec("phase", ParamType.STRING, "Director phase"),
                ReturnFieldSpec("plan_summary", ParamType.STRING, "Plan summary"),
                ReturnFieldSpec("step_count", ParamType.INTEGER, "Number of planned steps"),
                ReturnFieldSpec("steps", ParamType.ARRAY, "Planned steps with auth_category", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = listOf(
            PreconditionRule("intent_non_blank", "Parameter 'intent' must not be blank.") { _, args ->
                val intent = (args["intent"] as? String)?.trim().orEmpty()
                if (intent.isEmpty()) "Parameter 'intent' cannot be empty" else null
            },
            PreconditionRule("steps_valid", "At least one step referencing a registered capability is required.") { _, args ->
                val rawSteps = args["steps"]
                val actions = parseStepCreateActions(rawSteps)
                if (actions.isEmpty()) {
                    "At least one step is required"
                } else {
                    val invalid = actions.firstOrNull {
                        it.capabilityId.isNullOrBlank() || CapabilityRegistry.get(it.capabilityId) == null
                    }
                    if (invalid != null) "Unregistered capability '${invalid.capabilityId.orEmpty()}'" else null
                }
            }
        ),
        executor = { ctx, args ->
            val intent = (args["intent"] as String).trim()
            val summary = (args["summary"] as? String)?.trim().orEmpty().ifEmpty { intent }
            val actions = parseStepCreateActions(args["steps"])
            val created = ctx.bridge.createPlan(intent = intent, summary = summary, actions = actions)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                    "PLAN_CREATE_FAILED",
                    "Runtime bridge could not initialize a Director plan"
                )
            CapabilityExecutionOutcome.Success(
                summary = "Created Director plan (${created.steps.size} steps, phase=${created.phase})",
                data = planSnapshotToMap(created) + mapOf("plan_summary" to created.summary),
                mutated = true
            )
        }
    )

    private fun planInspect(): CapabilityDefinition = CapabilityDefinition(
        id = "plan.inspect",
        summary = "Inspect live Director plan, step authorization, and recovery state",
        description = "Returns the current Director task ID, orchestration phase, loop cycle, baseline snapshot, step statuses/attempts, and execution log.",
        category = "Director",
        params = emptyList(),
        annotations = CapabilityAnnotations(
            title = "Inspect Director Progress",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Director"
        ),
        returns = ReturnSchema(
            description = "Live Director orchestration state and per-step telemetry",
            fields = listOf(
                ReturnFieldSpec("has_active_plan", ParamType.BOOLEAN, "True if a plan or recovery checkpoint exists"),
                ReturnFieldSpec("task_id", ParamType.STRING, "Active task ID", required = false),
                ReturnFieldSpec("phase", ParamType.STRING, "idle | awaiting_approval | executing | recovery_needed | completed"),
                ReturnFieldSpec("cycle", ParamType.INTEGER, "Current replanning/execution cycle"),
                ReturnFieldSpec("revision_count", ParamType.INTEGER, "Number of revisions"),
                ReturnFieldSpec("step_count", ParamType.INTEGER, "Step count"),
                ReturnFieldSpec("steps", ParamType.ARRAY, "Ordered plan steps", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, _ ->
            val cur = ctx.bridge.currentPlan()
            if (cur == null) {
                CapabilityExecutionOutcome.Success(
                    summary = "Director is idle (no active plan)",
                    data = mapOf(
                        "has_active_plan" to false,
                        "task_id" to "",
                        "phase" to "idle",
                        "cycle" to 0,
                        "revision_count" to 0,
                        "step_count" to 0,
                        "steps" to emptyList<Any?>(),
                        "execution_log" to emptyList<String>()
                    )
                )
            } else {
                CapabilityExecutionOutcome.Success(
                    summary = "Director [${cur.phase}] cycle=${cur.cycle} (${cur.steps.size} steps): ${cur.summary}",
                    data = mapOf("has_active_plan" to true) + planSnapshotToMap(cur)
                )
            }
        }
    )

    private fun planRevise(): CapabilityDefinition = CapabilityDefinition(
        id = "plan.revise",
        summary = "Inspect or revise the active Luna director plan",
        description = "Allows the internal director loop, CLI, or external MCP agents to update summary, append/remove/reorder/reset steps, retry failed steps, or toggle step selection with precondition re-verification.",
        category = "Director",
        params = listOf(
            ParamSpec("reason", ParamType.STRING, "Rationale for revising the current orchestration plan", required = true),
            ParamSpec("summary", ParamType.STRING, "Optional replacement summary for the active plan"),
            ParamSpec(
                name = "actions",
                type = ParamType.ARRAY,
                description = "Revision action objects: [{action: 'add|remove|toggle|reorder|retry_failed|reset_step', step_id, capability, title, detail, args, selected}]",
                itemType = ParamType.OBJECT,
                defaultValue = emptyList<Any?>()
            ),
            ParamSpec("inspect_only", ParamType.BOOLEAN, "Return current plan state if true without mutating steps", defaultValue = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Revise Director Plan",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Director"
        ),
        returns = ReturnSchema(
            description = "Updated director plan snapshot and revision counter",
            fields = listOf(
                ReturnFieldSpec("revised", ParamType.BOOLEAN, "True if plan was modified"),
                ReturnFieldSpec("reason", ParamType.STRING, "Recorded revision reason"),
                ReturnFieldSpec("phase", ParamType.STRING, "Current Director phase"),
                ReturnFieldSpec("plan_summary", ParamType.STRING, "Active plan summary"),
                ReturnFieldSpec("revision_count", ParamType.INTEGER, "Cumulative revision count"),
                ReturnFieldSpec("step_count", ParamType.INTEGER, "Number of steps in revised plan"),
                ReturnFieldSpec("steps", ParamType.ARRAY, "Ordered plan steps", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = listOf(
            PreconditionRule("reason_non_blank", "A non-empty revision reason is required for auditability.") { _, args ->
                val r = (args["reason"] as? String)?.trim().orEmpty()
                if (r.isEmpty()) "Parameter 'reason' cannot be empty" else null
            },
            PreconditionRule("referenced_capabilities_valid", "Any added step must reference a registered capability ID.") { _, args ->
                val actions = parseRevisionActions(args["actions"])
                for (act in actions) {
                    if (act.action.equals("add", ignoreCase = true)) {
                        val cid = act.capabilityId?.trim().orEmpty()
                        if (cid.isEmpty() || CapabilityRegistry.get(cid) == null) {
                            return@PreconditionRule "Cannot add step with unregistered capability '$cid'"
                        }
                    }
                }
                null
            }
        ),
        executor = { ctx, args ->
            val reason = (args["reason"] as String).trim()
            val newSummary = (args["summary"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val inspectOnly = (args["inspect_only"] as? Boolean) ?: false
            val actions = if (inspectOnly) emptyList() else parseRevisionActions(args["actions"])

            val updated = if (inspectOnly) {
                ctx.bridge.currentPlan()
            } else {
                ctx.bridge.revisePlan(reason = reason, newSummary = newSummary, actions = actions)
            }

            if (updated == null) {
                CapabilityExecutionOutcome.Success(
                    summary = "No active director plan; recorded revision note ($reason)",
                    data = mapOf(
                        "revised" to false,
                        "reason" to reason,
                        "phase" to "idle",
                        "plan_summary" to (newSummary ?: "(none)"),
                        "revision_count" to 0,
                        "step_count" to 0,
                        "steps" to emptyList<Any?>()
                    ),
                    mutated = false
                )
            } else {
                val mutated = !inspectOnly && (newSummary != null || actions.isNotEmpty())
                CapabilityExecutionOutcome.Success(
                    summary = if (mutated) {
                        "Revised director plan (#${updated.revisionCount}, ${updated.steps.size} steps): $reason"
                    } else {
                        "Inspected director plan (${updated.steps.size} steps)"
                    },
                    data = mapOf(
                        "revised" to mutated,
                        "reason" to reason,
                        "plan_summary" to updated.summary
                    ) + planSnapshotToMap(updated),
                    mutated = mutated
                )
            }
        }
    )

    private fun workspaceContext(): CapabilityDefinition = CapabilityDefinition(
        id = "workspace.context",
        summary = "Read active Luna.OsX workspace telemetry and context",
        description = "Returns active space, active file, theme/focus/lite/desktop flags, git branch, and active director plan.",
        category = "Workspace",
        params = emptyList(),
        annotations = CapabilityAnnotations(
            title = "Workspace Context",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            toolLabel = "Workspace"
        ),
        returns = ReturnSchema(
            description = "Current workspace state snapshot",
            fields = listOf(
                ReturnFieldSpec("active_space", ParamType.STRING, "Current active space key"),
                ReturnFieldSpec("active_file", ParamType.STRING, "Active file name if any", required = false),
                ReturnFieldSpec("dark_theme", ParamType.BOOLEAN, "Dark glass theme flag"),
                ReturnFieldSpec("focus_mode", ParamType.BOOLEAN, "Focus mode enabled"),
                ReturnFieldSpec("lite_mode", ParamType.BOOLEAN, "Lite performance mode enabled"),
                ReturnFieldSpec("desktop_mode", ParamType.BOOLEAN, "External display / desktop shell state"),
                ReturnFieldSpec("git_branch", ParamType.STRING, "Current terminal git branch"),
                ReturnFieldSpec("cwd", ParamType.STRING, "Terminal current working directory")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, _ ->
            val b = ctx.bridge
            CapabilityExecutionOutcome.Success(
                summary = "Space: ${b.activeSpace.label}, branch: ${b.gitBranch}",
                data = mapOf(
                    "active_space" to b.activeSpace.key,
                    "active_file" to (b.activeNode?.name ?: ""),
                    "dark_theme" to b.isDarkTheme,
                    "focus_mode" to b.focusMode,
                    "lite_mode" to b.liteMode,
                    "desktop_mode" to b.desktopModeActive,
                    "git_branch" to b.gitBranch,
                    "cwd" to b.cwdPath,
                    "has_active_plan" to (b.currentPlan() != null)
                )
            )
        }
    )

    private fun workspaceNavigate(): CapabilityDefinition = CapabilityDefinition(
        id = "workspace.navigate",
        summary = "Navigate to a Luna.OsX workspace space",
        description = "Switches the active Luna.OsX surface to home, files, docs, sheets, slides, media, mail, or code.",
        category = "Workspace",
        params = listOf(
            ParamSpec(
                name = "space",
                type = ParamType.STRING,
                description = "Target space key or alias (home|files|docs|sheets|slides|media|crop|mail|code)",
                required = true,
                enumValues = listOf("home", "files", "docs", "sheets", "slides", "media", "crop", "image", "mail", "code")
            )
        ),
        annotations = CapabilityAnnotations(
            title = "Navigate Space",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            toolLabel = "Spaces"
        ),
        returns = ReturnSchema(
            description = "Navigation outcome",
            fields = listOf(
                ReturnFieldSpec("space", ParamType.STRING, "Navigated space key"),
                ReturnFieldSpec("navigated", ParamType.BOOLEAN, "True when space switched")
            )
        ),
        preconditions = listOf(
            PreconditionRule("space_valid", "Space must be a recognized Luna.OsX space.") { _, args ->
                val s = (args["space"] as? String).orEmpty()
                if (LumenSpace.resolve(s) == null) {
                    "Unknown space '$s'"
                } else null
            }
        ),
        executor = { ctx, args ->
            val raw = (args["space"] as String).lowercase()
            val resolved = LumenSpace.resolve(raw)
            val spaceKey = resolved?.key ?: raw
            val ok = ctx.bridge.navigateSpace(spaceKey)
            CapabilityExecutionOutcome.Success(
                summary = "Switched to ${resolved?.label ?: spaceKey}",
                data = mapOf("space" to spaceKey, "navigated" to ok),
                mutated = ok
            )
        }
    )

    private fun workspaceOpenFile(): CapabilityDefinition = CapabilityDefinition(
        id = "workspace.open_file",
        summary = "Open a workspace file in its editor",
        description = "Resolves a file by path or name and opens it in the matching Docs, Sheets, Slides, Media, or Code space.",
        category = "Workspace",
        params = listOf(
            ParamSpec("path", ParamType.STRING, "Path or file name to open", required = true)
        ),
        annotations = CapabilityAnnotations(
            title = "Open Workspace File",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            spaceHint = LumenSpace.FILES,
            toolLabel = "Files"
        ),
        returns = ReturnSchema(
            description = "Opened file summary",
            fields = listOf(
                ReturnFieldSpec("id", ParamType.STRING, "Opened node ID"),
                ReturnFieldSpec("name", ParamType.STRING, "Opened node name"),
                ReturnFieldSpec("type", ParamType.STRING, "Workspace node type")
            )
        ),
        preconditions = listOf(
            PreconditionRule("target_file_exists", "Target file must exist in workspace.") { ctx, args ->
                val p = (args["path"] as? String)?.trim().orEmpty()
                if (p.isEmpty() || ctx.bridge.resolveNode(p) == null) "File not found: $p" else null
            }
        ),
        executor = { ctx, args ->
            val p = (args["path"] as String).trim()
            val node = ctx.bridge.resolveNode(p)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure("NOT_FOUND", "File not found: $p")
            ctx.bridge.openNode(node)
            CapabilityExecutionOutcome.Success(
                summary = "Opened ${node.name}",
                data = mapOf("id" to node.id, "name" to node.name, "type" to node.type),
                mutated = true
            )
        }
    )

    private fun workspaceSetSetting(): CapabilityDefinition = CapabilityDefinition(
        id = "workspace.set_setting",
        summary = "Update a Luna.OsX workspace display/mode setting",
        description = "Toggles or explicitly sets dark_theme, focus_mode, lite_mode, or desktop_preview.",
        category = "Workspace",
        params = listOf(
            ParamSpec(
                name = "setting",
                type = ParamType.STRING,
                description = "Workspace setting key",
                required = true,
                enumValues = listOf("dark_theme", "focus_mode", "lite_mode", "desktop_preview")
            ),
            ParamSpec("enabled", ParamType.BOOLEAN, "Target value (omit to toggle)", required = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Set Workspace Setting",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            toolLabel = "Workspace"
        ),
        returns = ReturnSchema(
            description = "Setting update summary",
            fields = listOf(
                ReturnFieldSpec("setting", ParamType.STRING, "Setting key"),
                ReturnFieldSpec("result", ParamType.STRING, "Updated setting status")
            )
        ),
        preconditions = listOf(
            PreconditionRule("setting_supported", "Setting key must be supported.") { _, args ->
                val s = (args["setting"] as? String).orEmpty()
                if (s !in listOf("dark_theme", "focus_mode", "lite_mode", "desktop_preview")) {
                    "Unsupported setting: $s"
                } else null
            }
        ),
        executor = { ctx, args ->
            val setting = args["setting"] as String
            val enabled = args["enabled"] as? Boolean
            val res = ctx.bridge.setWorkspaceSetting(setting, enabled)
            CapabilityExecutionOutcome.Success(
                summary = res,
                data = mapOf("setting" to setting, "result" to res),
                mutated = true
            )
        }
    )

    private fun workspaceSnapshotCreate(): CapabilityDefinition = CapabilityDefinition(
        id = "workspace.snapshot_create",
        summary = "Capture an immutable point-in-time workspace snapshot",
        description = "Creates a SHA-256 hashed snapshot across all active Docs, Sheets, Slides, Code, and Folder nodes so all applications and processes observe consistent state.",
        category = "Snapshots",
        params = listOf(
            ParamSpec("label", ParamType.STRING, "Human-readable snapshot label", defaultValue = "manual"),
            ParamSpec("materialize", ParamType.BOOLEAN, "Materialize snapshot directory in private sandbox storage", defaultValue = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Create Workspace Snapshot",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            spaceHint = LumenSpace.FILES,
            toolLabel = "Snapshots"
        ),
        returns = ReturnSchema(
            description = "Captured point-in-time snapshot summary",
            fields = listOf(
                ReturnFieldSpec("snapshot_id", ParamType.STRING, "Unique snapshot identifier"),
                ReturnFieldSpec("root_hash", ParamType.STRING, "SHA-256 Merkle digest of workspace contents"),
                ReturnFieldSpec("file_count", ParamType.INTEGER, "Number of files captured"),
                ReturnFieldSpec("total_bytes", ParamType.INTEGER, "Total bytes captured"),
                ReturnFieldSpec("branch", ParamType.STRING, "Active terminal git branch"),
                ReturnFieldSpec("created_at_ms", ParamType.INTEGER, "Snapshot timestamp")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val label = (args["label"] as? String)?.trim().orEmpty().ifEmpty { "manual" }
            val materialize = (args["materialize"] as? Boolean) ?: false
            val snap = ctx.bridge.createWorkspaceSnapshot(label = label, channel = ctx.channel, materialize = materialize)
            CapabilityExecutionOutcome.Success(
                summary = "Captured ${snap.snapshotId} (${snap.files.size} files, sha256:${snap.rootHash.take(10)})",
                data = mapOf(
                    "snapshot_id" to snap.snapshotId,
                    "label" to snap.label,
                    "channel" to snap.channel,
                    "branch" to snap.branch,
                    "root_hash" to snap.rootHash,
                    "file_count" to snap.files.size,
                    "directory_count" to snap.directories.size,
                    "total_bytes" to snap.totalBytes,
                    "created_at_ms" to snap.createdAtMs,
                    "files" to snap.files.keys.sorted()
                ),
                mutated = false
            )
        }
    )

    private fun workspaceSnapshotList(): CapabilityDefinition = CapabilityDefinition(
        id = "workspace.snapshot_list",
        summary = "List captured workspace snapshots",
        description = "Lists recent point-in-time workspace snapshots with root SHA-256 digests and file counts.",
        category = "Snapshots",
        params = listOf(
            ParamSpec("limit", ParamType.INTEGER, "Maximum snapshots to return (1..32)", defaultValue = 20)
        ),
        annotations = CapabilityAnnotations(
            title = "List Workspace Snapshots",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            spaceHint = LumenSpace.FILES,
            toolLabel = "Snapshots"
        ),
        returns = ReturnSchema(
            description = "List of retained workspace snapshots",
            fields = listOf(
                ReturnFieldSpec("count", ParamType.INTEGER, "Number of snapshots returned"),
                ReturnFieldSpec("snapshots", ParamType.ARRAY, "Snapshot descriptors", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = listOf(
            PreconditionRule("limit_valid", "limit must be between 1 and 32.") { _, args ->
                val l = (args["limit"] as? Int) ?: 20
                if (l !in 1..32) "limit ($l) must be in 1..32" else null
            }
        ),
        executor = { ctx, args ->
            val limit = (args["limit"] as? Int) ?: 20
            val snaps = ctx.bridge.listWorkspaceSnapshots(limit)
            CapabilityExecutionOutcome.Success(
                summary = "${snaps.size} workspace snapshot(s)",
                data = mapOf(
                    "count" to snaps.size,
                    "snapshots" to snaps.map { s ->
                        mapOf(
                            "snapshot_id" to s.snapshotId,
                            "label" to s.label,
                            "channel" to s.channel,
                            "branch" to s.branch,
                            "root_hash" to s.rootHash,
                            "file_count" to s.files.size,
                            "total_bytes" to s.totalBytes,
                            "created_at_ms" to s.createdAtMs
                        )
                    }
                )
            )
        }
    )

    private fun workspaceSnapshotDiff(): CapabilityDefinition = CapabilityDefinition(
        id = "workspace.snapshot_diff",
        summary = "Diff a workspace snapshot against another snapshot or live workspace",
        description = "Computes added, modified, and deleted paths between two snapshots or between a snapshot and current workspace state.",
        category = "Snapshots",
        params = listOf(
            ParamSpec("from_snapshot_id", ParamType.STRING, "Base snapshot ID", required = true),
            ParamSpec("to_snapshot_id", ParamType.STRING, "Target snapshot ID (omit to diff against live workspace)", required = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Diff Workspace Snapshot",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            spaceHint = LumenSpace.FILES,
            toolLabel = "Snapshots"
        ),
        returns = ReturnSchema(
            description = "File path diff between snapshots",
            fields = listOf(
                ReturnFieldSpec("from_snapshot_id", ParamType.STRING, "Base snapshot ID"),
                ReturnFieldSpec("to_target", ParamType.STRING, "Comparison target ID or live_workspace"),
                ReturnFieldSpec("added", ParamType.ARRAY, "Paths added", itemType = ParamType.STRING),
                ReturnFieldSpec("modified", ParamType.ARRAY, "Paths modified", itemType = ParamType.STRING),
                ReturnFieldSpec("deleted", ParamType.ARRAY, "Paths removed", itemType = ParamType.STRING),
                ReturnFieldSpec("unchanged_count", ParamType.INTEGER, "Count of unchanged files")
            )
        ),
        preconditions = listOf(
            PreconditionRule("from_snapshot_exists", "Base snapshot ID must exist.") { ctx, args ->
                val fromId = (args["from_snapshot_id"] as? String)?.trim().orEmpty()
                if (fromId.isEmpty() || ctx.bridge.listWorkspaceSnapshots(32).none { it.snapshotId == fromId }) {
                    "Snapshot not found: $fromId"
                } else null
            }
        ),
        executor = { ctx, args ->
            val fromId = (args["from_snapshot_id"] as String).trim()
            val toId = (args["to_snapshot_id"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val diff = ctx.bridge.diffWorkspaceSnapshot(fromId, toId)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure("NOT_FOUND", "Target snapshot not found")
            CapabilityExecutionOutcome.Success(
                summary = "Diff $fromId -> ${diff.toTarget}: +${diff.added.size} ~${diff.modified.size} -${diff.deleted.size}",
                data = mapOf(
                    "from_snapshot_id" to diff.fromSnapshotId,
                    "to_target" to diff.toTarget,
                    "added" to diff.added,
                    "modified" to diff.modified,
                    "deleted" to diff.deleted,
                    "unchanged_count" to diff.unchangedCount
                )
            )
        }
    )

    private fun workspaceSnapshotRestore(): CapabilityDefinition = CapabilityDefinition(
        id = "workspace.snapshot_restore",
        summary = "Atomically restore live workspace files to a snapshot",
        description = "Reverts workspace files across all applications to the exact contents recorded in a snapshot and archives post-snapshot extras to Trash.",
        category = "Snapshots",
        params = listOf(
            ParamSpec("snapshot_id", ParamType.STRING, "Snapshot ID to restore", required = true),
            ParamSpec("confirm", ParamType.BOOLEAN, "Explicit confirmation guard", defaultValue = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Restore Workspace Snapshot",
            readOnlyHint = false,
            destructiveHint = true,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.DESTRUCTIVE,
            requiresApproval = true,
            permissionReasonTemplate = "Will revert live workspace files to snapshot '{snapshot_id}'",
            spaceHint = LumenSpace.FILES,
            toolLabel = "Snapshots"
        ),
        returns = ReturnSchema(
            description = "Restore outcome and verification snapshot ID",
            fields = listOf(
                ReturnFieldSpec("snapshot_id", ParamType.STRING, "Restored snapshot ID"),
                ReturnFieldSpec("root_hash", ParamType.STRING, "Restored Merkle hash"),
                ReturnFieldSpec("restored_files", ParamType.INTEGER, "Files restored/updated"),
                ReturnFieldSpec("trashed_extras", ParamType.INTEGER, "Post-snapshot files moved to Trash"),
                ReturnFieldSpec("post_snapshot_id", ParamType.STRING, "Follow-up consistency snapshot ID")
            )
        ),
        preconditions = listOf(
            PreconditionRule("snapshot_exists", "Snapshot ID must exist.") { ctx, args ->
                val id = (args["snapshot_id"] as? String)?.trim().orEmpty()
                if (id.isEmpty() || ctx.bridge.listWorkspaceSnapshots(32).none { it.snapshotId == id }) {
                    "Snapshot not found: $id"
                } else null
            },
            PreconditionRule("confirm_snapshot_restore", "Requires confirm=true because restoring a snapshot overwrites workspace edits.") { _, args ->
                val confirm = (args["confirm"] as? Boolean) ?: false
                if (!confirm) "Snapshot restore blocked: pass confirm=true to proceed." else null
            }
        ),
        executor = { ctx, args ->
            val id = (args["snapshot_id"] as String).trim()
            val out = ctx.bridge.restoreWorkspaceSnapshot(id)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure("NOT_FOUND", "Snapshot not found: $id")
            CapabilityExecutionOutcome.Success(
                summary = "Restored snapshot $id (${out.restoredFiles} files, ${out.trashedExtras} trashed)",
                data = mapOf(
                    "snapshot_id" to out.snapshotId,
                    "root_hash" to out.rootHash,
                    "restored_files" to out.restoredFiles,
                    "trashed_extras" to out.trashedExtras,
                    "post_snapshot_id" to out.postSnapshotId
                ),
                mutated = true
            )
        }
    )

    private fun autonomousStart(): CapabilityDefinition = CapabilityDefinition(
        id = "autonomous.start",
        summary = "Start a bounded multi-round autonomous Director mission",
        description = "Launches an observe-decide-act-verify autonomous loop constrained by policy boundaries and round/operation budgets.",
        category = "Autonomous",
        params = listOf(
            ParamSpec("goal", ParamType.STRING, "Goal statement for autonomous execution", required = true),
            ParamSpec(
                name = "policy",
                type = ParamType.STRING,
                description = "Autonomy authorization policy",
                defaultValue = "bounded_workspace",
                enumValues = listOf("safe_local_only", "bounded_workspace", "copilot_approve_all")
            ),
            ParamSpec("max_rounds", ParamType.INTEGER, "Maximum autonomous rounds (1..12)", defaultValue = 5),
            ParamSpec("max_operations", ParamType.INTEGER, "Maximum operations across rounds (1..40)", defaultValue = 18)
        ),
        annotations = CapabilityAnnotations(
            title = "Start Autonomous Mission",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Will start bounded autonomous execution for '{goal}' under policy '{policy}'",
            toolLabel = "Autonomy"
        ),
        returns = ReturnSchema(
            description = "Autonomous mission telemetry",
            fields = listOf(
                ReturnFieldSpec("mission_id", ParamType.STRING, "Assigned mission ID"),
                ReturnFieldSpec("phase", ParamType.STRING, "Current autonomous phase"),
                ReturnFieldSpec("policy", ParamType.STRING, "Active autonomy policy"),
                ReturnFieldSpec("goal", ParamType.STRING, "Autonomous goal")
            )
        ),
        preconditions = listOf(
            PreconditionRule("goal_non_blank", "Parameter 'goal' must not be empty.") { _, args ->
                if ((args["goal"] as? String)?.trim().isNullOrEmpty()) "Parameter 'goal' cannot be empty" else null
            }
        ),
        executor = { ctx, args ->
            val goal = (args["goal"] as String).trim()
            val policy = (args["policy"] as? String)?.trim().orEmpty().ifEmpty { "bounded_workspace" }
            val maxRounds = ((args["max_rounds"] as? Number)?.toInt() ?: 5).coerceIn(1, 12)
            val maxOps = ((args["max_operations"] as? Number)?.toInt() ?: 18).coerceIn(1, 40)
            val data = ctx.bridge.startAutonomousMission(goal, policy, maxRounds, maxOps)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                    "AUTONOMY_UNAVAILABLE",
                    "Runtime bridge does not host autonomous mission execution."
                )
            CapabilityExecutionOutcome.Success(
                summary = "Autonomous mission ${data["mission_id"] ?: ""} [${data["phase"] ?: "running"}]: $goal",
                data = data,
                mutated = true
            )
        }
    )

    private fun autonomousStatus(): CapabilityDefinition = CapabilityDefinition(
        id = "autonomous.status",
        summary = "Inspect live autonomous mission status, budget, and active watchers",
        description = "Returns the current autonomous phase, policy, round/operation counters, active workspace watchers, and mission decision log.",
        category = "Autonomous",
        params = emptyList(),
        annotations = CapabilityAnnotations(
            title = "Inspect Autonomous Status",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            toolLabel = "Autonomy"
        ),
        returns = ReturnSchema(
            description = "Live autonomous mission and watcher status",
            fields = listOf(
                ReturnFieldSpec("phase", ParamType.STRING, "Current autonomous phase"),
                ReturnFieldSpec("policy", ParamType.STRING, "Configured autonomy policy"),
                ReturnFieldSpec("current_round", ParamType.INTEGER, "Completed or active rounds"),
                ReturnFieldSpec("operations_executed", ParamType.INTEGER, "Cumulative operations executed"),
                ReturnFieldSpec("enabled_watchers", ParamType.ARRAY, "Enabled proactive watcher IDs", itemType = ParamType.STRING),
                ReturnFieldSpec("mission_log", ParamType.ARRAY, "Recent autonomous log entries", itemType = ParamType.STRING)
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, _ ->
            val st = ctx.bridge.autonomousStatus()
            CapabilityExecutionOutcome.Success(
                summary = "Autonomy [${st["phase"] ?: "idle"}] round=${st["current_round"] ?: 0}, ops=${st["operations_executed"] ?: 0}",
                data = st
            )
        }
    )

    private fun autonomousControl(): CapabilityDefinition = CapabilityDefinition(
        id = "autonomous.control",
        summary = "Pause, resume, stop, or toggle watchers on the autonomous Director",
        description = "Controls active autonomous missions (pause | resume | stop | emergency_kill) or toggles workspace watchers (toggle_watcher).",
        category = "Autonomous",
        params = listOf(
            ParamSpec(
                name = "action",
                type = ParamType.STRING,
                description = "Control action",
                required = true,
                enumValues = listOf("pause", "resume", "stop", "emergency_kill", "toggle_watcher")
            ),
            ParamSpec("watcher_id", ParamType.STRING, "Watcher ID when action=toggle_watcher (snapshot_guard | code_health_audit)"),
            ParamSpec("reason", ParamType.STRING, "Optional rationale recorded in mission log")
        ),
        annotations = CapabilityAnnotations(
            title = "Control Autonomous Mission",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            toolLabel = "Autonomy"
        ),
        returns = ReturnSchema(
            description = "Updated autonomous mission state",
            fields = listOf(
                ReturnFieldSpec("phase", ParamType.STRING, "Updated autonomous phase"),
                ReturnFieldSpec("policy", ParamType.STRING, "Active autonomy policy"),
                ReturnFieldSpec("enabled_watchers", ParamType.ARRAY, "Armed watchers", itemType = ParamType.STRING)
            )
        ),
        preconditions = listOf(
            PreconditionRule("action_valid", "Control action must be supported.") { _, args ->
                val act = (args["action"] as? String)?.trim()?.lowercase().orEmpty()
                if (act !in listOf("pause", "resume", "stop", "emergency_kill", "toggle_watcher")) {
                    "Unsupported autonomous control action: $act"
                } else null
            }
        ),
        executor = { ctx, args ->
            val act = (args["action"] as String).trim().lowercase()
            val watcherId = (args["watcher_id"] as? String)?.trim()
            val reason = (args["reason"] as? String)?.trim()
            val out = ctx.bridge.controlAutonomousMission(act, watcherId, reason)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                    "AUTONOMY_UNAVAILABLE",
                    "Runtime bridge does not host autonomous mission control."
                )
            CapabilityExecutionOutcome.Success(
                summary = "Autonomous control '$act' -> phase=${out["phase"] ?: "unknown"}",
                data = out,
                mutated = true
            )
        }
    )

    private fun processRecordToMap(rec: SpawnedProcessRecord): Map<String, Any?> = mapOf(
        "pid" to rec.pid,
        "os_pid" to rec.osPid,
        "runtime" to rec.runtime,
        "snapshot_id" to rec.snapshotId,
        "post_snapshot_id" to rec.postSnapshotId,
        "command" to rec.command,
        "cwd" to rec.cwd,
        "status" to rec.status,
        "exit_code" to rec.exitCode,
        "stdout" to rec.stdout,
        "stderr" to rec.stderr,
        "stdout_bytes" to rec.stdoutBytes,
        "stderr_bytes" to rec.stderrBytes,
        "truncated_output" to rec.truncatedOutput,
        "cancel_reason" to rec.cancelReason,
        "changed_files" to rec.changedFiles,
        "duration_ms" to rec.durationMs,
        "resource_limits" to rec.resourceLimits?.let { lim ->
            mapOf(
                "timeout_ms" to lim.timeoutMs,
                "max_stdout_bytes" to lim.maxStdoutBytes,
                "max_stderr_bytes" to lim.maxStderrBytes,
                "max_output_lines" to lim.maxOutputLines,
                "max_workspace_bytes" to lim.maxWorkspaceBytes,
                "max_workspace_files" to lim.maxWorkspaceFiles,
                "max_concurrent_processes" to lim.maxConcurrentProcesses
            )
        }
    )

    private fun parseRevisionActions(raw: Any?): List<PlanRevisionAction> {
        val list = when (raw) {
            is List<*> -> raw
            is JSONArray -> (0 until raw.length()).map { unwrapJsonValue(raw.opt(it)) }
            is String -> runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).map { unwrapJsonValue(arr.opt(it)) }
            }.getOrDefault(emptyList())
            else -> emptyList()
        }
        return list.mapNotNull { item ->
            val map = when (item) {
                is Map<*, *> -> item
                is JSONObject -> jsonObjectToMap(item)
                else -> null
            } ?: return@mapNotNull null
            val action = map["action"]?.toString()?.trim()?.lowercase().orEmpty()
            if (action.isEmpty()) return@mapNotNull null
            val argsMap = when (val a = map["args"]) {
                is Map<*, *> -> a.entries.associate { (k, v) -> k.toString() to v }
                is JSONObject -> jsonObjectToMap(a)
                else -> emptyMap()
            }
            PlanRevisionAction(
                action = action,
                stepId = map["step_id"]?.toString() ?: map["stepId"]?.toString(),
                capabilityId = map["capability"]?.toString() ?: map["capabilityId"]?.toString(),
                title = map["title"]?.toString(),
                detail = map["detail"]?.toString(),
                args = argsMap,
                selected = map["selected"] as? Boolean,
                insertAt = (map["insert_at"] as? Number)?.toInt()
            )
        }
    }

    private fun parseStepCreateActions(raw: Any?): List<PlanRevisionAction> {
        val list = when (raw) {
            is List<*> -> raw
            is JSONArray -> (0 until raw.length()).map { unwrapJsonValue(raw.opt(it)) }
            is String -> runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).map { unwrapJsonValue(arr.opt(it)) }
            }.getOrDefault(emptyList())
            else -> emptyList()
        }
        return list.mapIndexedNotNull { idx, item ->
            val map = when (item) {
                is Map<*, *> -> item
                is JSONObject -> jsonObjectToMap(item)
                else -> null
            } ?: return@mapIndexedNotNull null
            val capId = map["capability"]?.toString()?.trim()
                ?: map["capabilityId"]?.toString()?.trim()
                ?: ""
            if (capId.isEmpty()) return@mapIndexedNotNull null
            val argsMap = when (val a = map["args"]) {
                is Map<*, *> -> a.entries.associate { (k, v) -> k.toString() to v }
                is JSONObject -> jsonObjectToMap(a)
                else -> emptyMap()
            }
            PlanRevisionAction(
                action = "add",
                stepId = map["step_id"]?.toString() ?: map["stepId"]?.toString() ?: "step_$idx",
                capabilityId = capId,
                title = map["title"]?.toString(),
                detail = map["detail"]?.toString(),
                args = argsMap,
                selected = (map["selected"] as? Boolean) ?: true
            )
        }
    }

    private fun planSnapshotToMap(plan: DirectorPlanSnapshot): Map<String, Any?> = mapOf(
        "task_id" to plan.taskId,
        "intent" to plan.intent,
        "summary" to plan.summary,
        "phase" to plan.phase,
        "cycle" to plan.cycle,
        "revision_count" to plan.revisionCount,
        "baseline_snapshot_id" to plan.baselineSnapshotId,
        "step_count" to plan.steps.size,
        "execution_log" to plan.executionLog,
        "steps" to plan.steps.map { step ->
            mapOf(
                "id" to step.id,
                "capability" to step.capabilityId,
                "title" to step.title,
                "detail" to step.detail,
                "risk_level" to step.riskLevel,
                "auth_category" to step.authCategory,
                "auth_status" to step.authStatus,
                "selected" to step.selected,
                "status" to step.status,
                "attempt_count" to step.attemptCount,
                "last_error" to step.lastError
            )
        }
    )
}
