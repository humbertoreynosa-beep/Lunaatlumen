package com.example.capabilities

import com.example.data.model.LumenSpace

internal object ExtendedCapabilities {

    fun createAll(): List<CapabilityDefinition> = listOf(
        fsMkdir(),
        fsMoveRename(),
        fsToggleFavorite(),
        fsGrep(),
        docEdit(),
        sheetEdit(),
        slidesEdit(),
        mailList(),
        mailSend(),
        bgSchedule(),
        bgList(),
        bgControl(),
        sysStatus()
    ) + SystemOsCapabilities.createAll() + DeviceInteractionCapabilities.createAll() +
        ExternalStorageCapabilities.createAll() + LunaCoreCapabilities.createAll() +
        LunaControlCapabilities.createAll()

    private fun fsMkdir(): CapabilityDefinition = CapabilityDefinition(
        id = "fs.mkdir",
        summary = "Create a folder in the Luna.OsX workspace",
        description = "Creates a workspace folder at the specified path (idempotent if it already exists).",
        category = "Filesystem",
        params = listOf(
            ParamSpec("path", ParamType.STRING, "Folder name or relative path", required = true)
        ),
        annotations = CapabilityAnnotations(
            title = "Create Folder",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            spaceHint = LumenSpace.FILES,
            toolLabel = "Filesystem"
        ),
        returns = ReturnSchema(
            description = "Created or existing folder details",
            fields = listOf(
                ReturnFieldSpec("id", ParamType.STRING, "Folder node ID"),
                ReturnFieldSpec("name", ParamType.STRING, "Folder name"),
                ReturnFieldSpec("path", ParamType.STRING, "Resolved workspace path"),
                ReturnFieldSpec("created", ParamType.BOOLEAN, "True if newly created")
            )
        ),
        preconditions = listOf(
            PreconditionRule("path_non_blank", "Folder path must not be blank.") { _, args ->
                val p = (args["path"] as? String)?.trim().orEmpty()
                if (p.isEmpty() || p == "/" || p == "~") "Invalid folder path: '$p'" else null
            }
        ),
        executor = { ctx, args ->
            val rawPath = (args["path"] as String).trim()
            val outcome = ctx.bridge.createDirectory(rawPath)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                    "MKDIR_UNAVAILABLE",
                    "Could not create directory '$rawPath'."
                )
            CapabilityExecutionOutcome.Success(
                summary = if (outcome.created) "Created folder ${outcome.path}" else "Folder already exists: ${outcome.path}",
                data = mapOf(
                    "id" to outcome.folder.id,
                    "name" to outcome.folder.name,
                    "path" to outcome.path,
                    "created" to outcome.created
                ),
                mutated = outcome.created
            )
        }
    )

    private fun fsMoveRename(): CapabilityDefinition = CapabilityDefinition(
        id = "fs.move_rename",
        summary = "Rename or move a workspace file or folder",
        description = "Renames a workspace node or moves it into another folder while preserving contents.",
        category = "Filesystem",
        params = listOf(
            ParamSpec("source_path", ParamType.STRING, "Existing file/folder path or name", required = true),
            ParamSpec("target_path", ParamType.STRING, "Destination path, folder path, or new name", required = true)
        ),
        annotations = CapabilityAnnotations(
            title = "Move / Rename Node",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Move or rename '{source_path}' to '{target_path}'.",
            spaceHint = LumenSpace.FILES,
            toolLabel = "Filesystem"
        ),
        returns = ReturnSchema(
            description = "Move/rename outcome",
            fields = listOf(
                ReturnFieldSpec("id", ParamType.STRING, "Node ID"),
                ReturnFieldSpec("from_path", ParamType.STRING, "Previous path"),
                ReturnFieldSpec("to_path", ParamType.STRING, "New path")
            )
        ),
        preconditions = listOf(
            PreconditionRule("source_exists", "Source file or folder must exist.") { ctx, args ->
                val src = (args["source_path"] as? String)?.trim().orEmpty()
                if (src.isEmpty() || ctx.bridge.resolveNode(src) == null) "Source not found: $src" else null
            },
            PreconditionRule("target_non_blank", "Destination path or name cannot be blank.") { _, args ->
                val dst = (args["target_path"] as? String)?.trim().orEmpty()
                if (dst.isEmpty()) "Target path cannot be empty" else null
            }
        ),
        executor = { ctx, args ->
            val src = (args["source_path"] as String).trim()
            val dst = (args["target_path"] as String).trim()
            val out = ctx.bridge.moveOrRenameNode(src, dst)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                    "MOVE_FAILED",
                    "Failed to move '$src' to '$dst'."
                )
            CapabilityExecutionOutcome.Success(
                summary = "Moved ${out.fromPath} -> ${out.toPath}",
                data = mapOf(
                    "id" to out.node.id,
                    "name" to out.node.name,
                    "from_path" to out.fromPath,
                    "to_path" to out.toPath
                ),
                mutated = true
            )
        }
    )

    private fun fsToggleFavorite(): CapabilityDefinition = CapabilityDefinition(
        id = "fs.toggle_favorite",
        summary = "Star or unstar a workspace file or folder",
        description = "Sets or toggles the favorite star flag on any workspace node.",
        category = "Filesystem",
        params = listOf(
            ParamSpec("path", ParamType.STRING, "Target file or folder path", required = true),
            ParamSpec("favorite", ParamType.BOOLEAN, "Explicit star state (omit to toggle)", required = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Toggle Favorite",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            spaceHint = LumenSpace.FILES,
            toolLabel = "Filesystem"
        ),
        returns = ReturnSchema(
            description = "Updated favorite flag",
            fields = listOf(
                ReturnFieldSpec("id", ParamType.STRING, "Node ID"),
                ReturnFieldSpec("path", ParamType.STRING, "Node path"),
                ReturnFieldSpec("favorite", ParamType.BOOLEAN, "Resulting favorite state")
            )
        ),
        preconditions = listOf(
            PreconditionRule("node_exists", "Target node must exist.") { ctx, args ->
                val p = (args["path"] as? String)?.trim().orEmpty()
                if (p.isEmpty() || ctx.bridge.resolveNode(p) == null) "Node not found: $p" else null
            }
        ),
        executor = { ctx, args ->
            val p = (args["path"] as String).trim()
            val explicit = args["favorite"] as? Boolean
            val res = ctx.bridge.setNodeFavorite(p, explicit)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                    "FAV_FAILED",
                    "Could not toggle favorite on '$p'."
                )
            val (node, fav) = res
            CapabilityExecutionOutcome.Success(
                summary = if (fav) "Starred ${node.name}" else "Unstarred ${node.name}",
                data = mapOf(
                    "id" to node.id,
                    "path" to ctx.bridge.nodePath(node),
                    "favorite" to fav
                ),
                mutated = true
            )
        }
    )

    private fun fsGrep(): CapabilityDefinition = CapabilityDefinition(
        id = "fs.grep",
        summary = "Search workspace files using pattern matching",
        description = "Searches Docs, Sheets, Slides, and Code files for matching lines and line numbers.",
        category = "Filesystem",
        params = listOf(
            ParamSpec("pattern", ParamType.STRING, "Search text or regular expression", required = true),
            ParamSpec("path", ParamType.STRING, "Optional file or folder scope", required = false),
            ParamSpec("ignore_case", ParamType.BOOLEAN, "Case-insensitive search", defaultValue = false),
            ParamSpec("max_results", ParamType.INTEGER, "Maximum matching lines (1..200)", defaultValue = 50)
        ),
        annotations = CapabilityAnnotations(
            title = "Search Workspace (grep)",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            spaceHint = LumenSpace.FILES,
            toolLabel = "Search"
        ),
        returns = ReturnSchema(
            description = "Structured search matches",
            fields = listOf(
                ReturnFieldSpec("pattern", ParamType.STRING, "Pattern searched"),
                ReturnFieldSpec("match_count", ParamType.INTEGER, "Total matches returned"),
                ReturnFieldSpec("matches", ParamType.ARRAY, "Matched line objects", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = listOf(
            PreconditionRule("pattern_non_blank", "Search pattern must not be blank.") { _, args ->
                if ((args["pattern"] as? String).isNullOrBlank()) "Search pattern cannot be empty" else null
            },
            PreconditionRule("max_results_valid", "max_results must be between 1 and 200.") { _, args ->
                val max = (args["max_results"] as? Int) ?: 50
                if (max !in 1..200) "max_results ($max) must be in 1..200" else null
            }
        ),
        executor = { ctx, args ->
            val pattern = args["pattern"] as String
            val path = (args["path"] as? String)?.trim()?.ifEmpty { null }
            val ignoreCase = (args["ignore_case"] as? Boolean) ?: false
            val maxResults = (args["max_results"] as? Int) ?: 50
            val matches = ctx.bridge.grepWorkspace(pattern, path, ignoreCase, maxResults)
            CapabilityExecutionOutcome.Success(
                summary = "Found ${matches.size} match(es) for '$pattern'",
                data = mapOf(
                    "pattern" to pattern,
                    "match_count" to matches.size,
                    "matches" to matches.map { m ->
                        mapOf("path" to m.path, "line" to m.lineNumber, "text" to m.lineText)
                    }
                ),
                mutated = false
            )
        }
    )

    private fun docEdit(): CapabilityDefinition = CapabilityDefinition(
        id = "doc.edit",
        summary = "Edit rich HTML content in a Luna Docs file",
        description = "Appends or replaces sanitized HTML blocks in the active or named Docs document.",
        category = "Apps",
        params = listOf(
            ParamSpec("path", ParamType.STRING, "Optional Docs path/name (defaults to active doc)", required = false),
            ParamSpec(
                name = "mode",
                type = ParamType.STRING,
                description = "Edit mode",
                defaultValue = "append",
                enumValues = listOf("replace", "append")
            ),
            ParamSpec("html", ParamType.STRING, "HTML snippet or document body", required = true)
        ),
        annotations = CapabilityAnnotations(
            title = "Edit Document",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            spaceHint = LumenSpace.DOCS,
            toolLabel = "Docs"
        ),
        returns = ReturnSchema(
            description = "Updated document metadata",
            fields = listOf(
                ReturnFieldSpec("id", ParamType.STRING, "Document node ID"),
                ReturnFieldSpec("name", ParamType.STRING, "Document name"),
                ReturnFieldSpec("bytes", ParamType.INTEGER, "Resulting HTML length")
            )
        ),
        preconditions = listOf(
            PreconditionRule("html_non_blank", "Parameter 'html' must not be blank.") { _, args ->
                if ((args["html"] as? String).isNullOrBlank()) "Document html content cannot be empty" else null
            }
        ),
        executor = { ctx, args ->
            val path = (args["path"] as? String)?.trim()?.ifEmpty { null }
            val mode = (args["mode"] as? String) ?: "append"
            val html = args["html"] as String
            val res = ctx.bridge.editDocument(path, mode, html)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                    "DOC_NOT_FOUND",
                    "No target Docs document found."
                )
            val (node, finalHtml) = res
            CapabilityExecutionOutcome.Success(
                summary = "Updated document ${node.name} ($mode)",
                data = mapOf(
                    "id" to node.id,
                    "name" to node.name,
                    "path" to ctx.bridge.nodePath(node),
                    "bytes" to finalHtml.length
                ),
                mutated = true
            )
        }
    )

    private fun sheetEdit(): CapabilityDefinition = CapabilityDefinition(
        id = "sheet.edit",
        summary = "Update or clear spreadsheet cells with formula evaluation",
        description = "Sets values or formulas (e.g. =SUM(B2:B5)) and clears specified cells in Luna Sheets.",
        category = "Apps",
        params = listOf(
            ParamSpec("path", ParamType.STRING, "Optional Sheet path/name (defaults to active sheet)", required = false),
            ParamSpec("cells", ParamType.OBJECT, "Map of cell ref (e.g. A1) to formula/value", defaultValue = emptyMap<String, Any?>()),
            ParamSpec("clear_refs", ParamType.ARRAY, "Optional cell references to clear", itemType = ParamType.STRING, defaultValue = emptyList<String>())
        ),
        annotations = CapabilityAnnotations(
            title = "Edit Spreadsheet",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            spaceHint = LumenSpace.SHEETS,
            toolLabel = "Sheets"
        ),
        returns = ReturnSchema(
            description = "Evaluated spreadsheet result",
            fields = listOf(
                ReturnFieldSpec("id", ParamType.STRING, "Sheet node ID"),
                ReturnFieldSpec("name", ParamType.STRING, "Sheet name"),
                ReturnFieldSpec("evaluated", ParamType.OBJECT, "Evaluated cell map")
            )
        ),
        preconditions = listOf(
            PreconditionRule("has_mutation", "Provide at least one cell update or clear_refs entry.") { _, args ->
                val cells = args["cells"] as? Map<*, *>
                val clears = args["clear_refs"] as? List<*>
                if (cells.isNullOrEmpty() && clears.isNullOrEmpty()) {
                    "Must provide non-empty 'cells' or 'clear_refs'."
                } else null
            }
        ),
        executor = { ctx, args ->
            val path = (args["path"] as? String)?.trim()?.ifEmpty { null }
            val rawCells = (args["cells"] as? Map<*, *>).orEmpty()
                .entries.associate { (k, v) -> k.toString() to (v?.toString() ?: "") }
            val clears = (args["clear_refs"] as? List<*>).orEmpty()
                .mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }
            val res = ctx.bridge.editSheetCells(path, rawCells, clears)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                    "SHEET_NOT_FOUND",
                    "No target Sheet found."
                )
            val (node, evaluated) = res
            CapabilityExecutionOutcome.Success(
                summary = "Updated ${node.name} (${rawCells.size} set, ${clears.size} cleared)",
                data = mapOf(
                    "id" to node.id,
                    "name" to node.name,
                    "path" to ctx.bridge.nodePath(node),
                    "evaluated" to evaluated
                ),
                mutated = true
            )
        }
    )

    private fun slidesEdit(): CapabilityDefinition = CapabilityDefinition(
        id = "slides.edit",
        summary = "Add slides or update deck theme in Luna Slides",
        description = "Appends a new titled slide with bullets or updates the deck visual theme.",
        category = "Apps",
        params = listOf(
            ParamSpec("path", ParamType.STRING, "Optional Slides deck path/name", required = false),
            ParamSpec(
                name = "action",
                type = ParamType.STRING,
                description = "Deck edit operation",
                defaultValue = "add_slide",
                enumValues = listOf("add_slide", "set_theme")
            ),
            ParamSpec("title", ParamType.STRING, "Slide title (when action=add_slide)", required = false),
            ParamSpec("bullets", ParamType.ARRAY, "Slide bullet lines", itemType = ParamType.STRING, defaultValue = emptyList<String>()),
            ParamSpec("theme", ParamType.STRING, "Deck theme name (when action=set_theme)", required = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Edit Presentation",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            spaceHint = LumenSpace.SLIDES,
            toolLabel = "Slides"
        ),
        returns = ReturnSchema(
            description = "Presentation edit summary",
            fields = listOf(
                ReturnFieldSpec("id", ParamType.STRING, "Deck node ID"),
                ReturnFieldSpec("name", ParamType.STRING, "Deck name"),
                ReturnFieldSpec("detail", ParamType.STRING, "Action summary")
            )
        ),
        preconditions = listOf(
            PreconditionRule("valid_slides_action", "Theme is required for set_theme; title recommended for add_slide.") { _, args ->
                val act = (args["action"] as? String) ?: "add_slide"
                if (act == "set_theme" && (args["theme"] as? String).isNullOrBlank()) {
                    "Parameter 'theme' is required when action=set_theme"
                } else null
            }
        ),
        executor = { ctx, args ->
            val path = (args["path"] as? String)?.trim()?.ifEmpty { null }
            val action = (args["action"] as? String) ?: "add_slide"
            val title = args["title"] as? String
            val bullets = (args["bullets"] as? List<*>).orEmpty().mapNotNull { it?.toString() }
            val theme = args["theme"] as? String
            val res = ctx.bridge.editSlidesDeck(path, action, title, bullets, theme)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                    "SLIDES_NOT_FOUND",
                    "No target Slides deck found."
                )
            val (node, detail) = res
            CapabilityExecutionOutcome.Success(
                summary = detail,
                data = mapOf(
                    "id" to node.id,
                    "name" to node.name,
                    "path" to ctx.bridge.nodePath(node),
                    "detail" to detail
                ),
                mutated = true
            )
        }
    )

    private fun mailList(): CapabilityDefinition = CapabilityDefinition(
        id = "mail.list",
        summary = "List messages in Luna Mail",
        description = "Reads inbox, sent, drafts, or trash messages from the active mailbox.",
        category = "Apps",
        params = listOf(
            ParamSpec(
                name = "folder",
                type = ParamType.STRING,
                description = "Mailbox folder",
                defaultValue = "all",
                enumValues = listOf("all", "inbox", "sent", "drafts", "trash")
            ),
            ParamSpec("limit", ParamType.INTEGER, "Maximum messages (1..50)", defaultValue = 20)
        ),
        annotations = CapabilityAnnotations(
            title = "List Mail",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            spaceHint = LumenSpace.MAIL,
            toolLabel = "Mail"
        ),
        returns = ReturnSchema(
            description = "Mailbox messages and unread counts",
            fields = listOf(
                ReturnFieldSpec("folder", ParamType.STRING, "Queried folder"),
                ReturnFieldSpec("total_count", ParamType.INTEGER, "Total messages in folder"),
                ReturnFieldSpec("unread_count", ParamType.INTEGER, "Unread count"),
                ReturnFieldSpec("messages", ParamType.ARRAY, "Message summaries", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val folder = (args["folder"] as? String) ?: "all"
            val limit = ((args["limit"] as? Int) ?: 20).coerceIn(1, 50)
            val res = ctx.bridge.listMailMessages(folder, limit)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                    "MAIL_UNAVAILABLE",
                    "Mailbox is not attached to this runtime bridge."
                )
            CapabilityExecutionOutcome.Success(
                summary = "Listed ${res.messages.size} mail message(s) (${res.unreadCount} unread)",
                data = mapOf(
                    "folder" to res.folder,
                    "total_count" to res.totalCount,
                    "unread_count" to res.unreadCount,
                    "messages" to res.messages
                ),
                mutated = false
            )
        }
    )

    private fun mailSend(): CapabilityDefinition = CapabilityDefinition(
        id = "mail.send",
        summary = "Send an email from Luna Mail",
        description = "Dispatches an in-app Lumen message or prepares an external email handoff.",
        category = "Apps",
        params = listOf(
            ParamSpec("to", ParamType.STRING, "Recipient email or @lumen.com handle", required = true),
            ParamSpec("subject", ParamType.STRING, "Email subject line", required = true),
            ParamSpec("body", ParamType.STRING, "Plain-text email body", required = true)
        ),
        annotations = CapabilityAnnotations(
            title = "Send Email",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = true,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Send email to '{to}' with subject '{subject}'.",
            spaceHint = LumenSpace.MAIL,
            toolLabel = "Mail"
        ),
        returns = ReturnSchema(
            description = "Email dispatch result",
            fields = listOf(
                ReturnFieldSpec("status", ParamType.STRING, "Delivery status"),
                ReturnFieldSpec("recipient", ParamType.STRING, "Resolved recipient email"),
                ReturnFieldSpec("external_handoff", ParamType.BOOLEAN, "True if handed off externally")
            )
        ),
        preconditions = listOf(
            PreconditionRule("to_non_blank", "Recipient address must not be blank.") { _, args ->
                if ((args["to"] as? String).isNullOrBlank()) "Recipient 'to' cannot be empty" else null
            }
        ),
        executor = { ctx, args ->
            val to = (args["to"] as String).trim()
            val subject = (args["subject"] as String).trim().ifEmpty { "(no subject)" }
            val body = (args["body"] as String)
            val outcome = ctx.bridge.sendMailMessage(to, subject, body)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                    "MAIL_UNAVAILABLE",
                    "Mailbox is unavailable in this runtime."
                )
            if (!outcome.ok) {
                CapabilityExecutionOutcome.Failure(outcome.status.uppercase(), outcome.message)
            } else {
                CapabilityExecutionOutcome.Success(
                    summary = outcome.message,
                    data = mapOf(
                        "status" to outcome.status,
                        "recipient" to outcome.recipientEmail,
                        "external_handoff" to outcome.externalHandoff
                    ),
                    mutated = true
                )
            }
        }
    )

    private fun bgSchedule(): CapabilityDefinition = CapabilityDefinition(
        id = "bg.schedule",
        summary = "Schedule a persistent recurring background capability job",
        description = "Registers a capability invocation to run persistently in the background via WorkManager and LunaDaemonService.",
        category = "Background",
        params = listOf(
            ParamSpec("capability", ParamType.STRING, "Registered capability ID to run", required = true),
            ParamSpec("args", ParamType.OBJECT, "Arguments passed to the capability", defaultValue = emptyMap<String, Any?>()),
            ParamSpec("interval_minutes", ParamType.INTEGER, "Cadence in minutes (15..720)", defaultValue = 15),
            ParamSpec("label", ParamType.STRING, "Optional human label", defaultValue = "")
        ),
        annotations = CapabilityAnnotations(
            title = "Schedule Background Job",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            toolLabel = "Background OS"
        ),
        returns = ReturnSchema(
            description = "Scheduled background job snapshot",
            fields = listOf(
                ReturnFieldSpec("created_job_id", ParamType.STRING, "Scheduled job ID"),
                ReturnFieldSpec("enabled", ParamType.BOOLEAN, "Persistent background flag"),
                ReturnFieldSpec("jobs", ParamType.ARRAY, "Active background jobs", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = listOf(
            PreconditionRule("capability_registered", "Target capability must exist in CapabilityRegistry.") { _, args ->
                val cap = (args["capability"] as? String)?.trim().orEmpty()
                when {
                    cap.isEmpty() -> "Capability ID cannot be empty"
                    cap == "bg.schedule" -> "Cannot recursively schedule bg.schedule"
                    CapabilityRegistry.get(cap) == null -> "Unknown capability '$cap'"
                    else -> null
                }
            },
            PreconditionRule("interval_valid", "interval_minutes must be between 15 and 720.") { _, args ->
                val iv = (args["interval_minutes"] as? Int) ?: 15
                if (iv !in 15..720) "interval_minutes ($iv) must be between 15 and 720" else null
            }
        ),
        executor = { ctx, args ->
            val cap = (args["capability"] as String).trim()
            val rawArgs = (args["args"] as? Map<*, *>).orEmpty()
                .entries.associate { (k, v) -> k.toString() to v }
            val interval = ((args["interval_minutes"] as? Int) ?: 15).coerceIn(15, 720)
            val label = (args["label"] as? String)?.trim().orEmpty()
            val out = ctx.bridge.scheduleBackgroundJob(cap, rawArgs, interval, label)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                    "BG_UNAVAILABLE",
                    "Background runtime is unavailable."
                )
            CapabilityExecutionOutcome.Success(
                summary = "Scheduled '$cap' every ${interval}m (${out["created_job_id"] ?: "ok"})",
                data = out,
                mutated = true
            )
        }
    )

    private fun bgList(): CapabilityDefinition = CapabilityDefinition(
        id = "bg.list",
        summary = "Inspect persistent background service, WorkManager schedule, and jobs",
        description = "Returns persistent operating state, scheduled WorkManager status, daemon status, active jobs, and recent execution logs.",
        category = "Background",
        params = emptyList(),
        annotations = CapabilityAnnotations(
            title = "List Background Operations",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            toolLabel = "Background OS"
        ),
        returns = ReturnSchema(
            description = "Persistent background runtime state",
            fields = listOf(
                ReturnFieldSpec("enabled", ParamType.BOOLEAN, "Persistent background operation active"),
                ReturnFieldSpec("daemon_running", ParamType.BOOLEAN, "Foreground daemon active"),
                ReturnFieldSpec("interval_minutes", ParamType.INTEGER, "Sweep cadence in minutes"),
                ReturnFieldSpec("jobs", ParamType.ARRAY, "Scheduled jobs", itemType = ParamType.OBJECT),
                ReturnFieldSpec("executions", ParamType.ARRAY, "Recent execution records", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, _ ->
            val data = ctx.bridge.listBackgroundJobs()
            val enabled = data["enabled"] as? Boolean ?: false
            val jobs = (data["jobs"] as? List<*>)?.size ?: 0
            CapabilityExecutionOutcome.Success(
                summary = "Background OS ${if (enabled) "ACTIVE" else "IDLE"} ($jobs job(s))",
                data = data,
                mutated = false
            )
        }
    )

    private fun bgControl(): CapabilityDefinition = CapabilityDefinition(
        id = "bg.control",
        summary = "Start, stop, trigger sweeps, or manage persistent background jobs",
        description = "Controls WorkManager persistence, the dataSync foreground daemon, immediate maintenance sweeps, and scheduled jobs.",
        category = "Background",
        params = listOf(
            ParamSpec(
                name = "action",
                type = ParamType.STRING,
                description = "Background control action",
                required = true,
                enumValues = listOf(
                    "enable_persistent",
                    "disable_persistent",
                    "start_daemon",
                    "stop_daemon",
                    "run_sweep_now",
                    "enqueue_workmanager",
                    "cancel_job",
                    "toggle_job"
                )
            ),
            ParamSpec("job_id", ParamType.STRING, "Job ID when action=cancel_job or toggle_job", required = false),
            ParamSpec("interval_minutes", ParamType.INTEGER, "Sweep interval (15..720)", required = false),
            ParamSpec("daemon_enabled", ParamType.BOOLEAN, "Optionally toggle foreground daemon", required = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Control Background Operations",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            toolLabel = "Background OS"
        ),
        returns = ReturnSchema(
            description = "Updated background runtime state",
            fields = listOf(
                ReturnFieldSpec("enabled", ParamType.BOOLEAN, "Persistent background flag"),
                ReturnFieldSpec("daemon_running", ParamType.BOOLEAN, "Daemon service state"),
                ReturnFieldSpec("jobs", ParamType.ARRAY, "Configured jobs", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = listOf(
            PreconditionRule("job_id_required_when_needed", "job_id is required for cancel_job and toggle_job.") { _, args ->
                val act = (args["action"] as? String)?.lowercase().orEmpty()
                if ((act == "cancel_job" || act == "toggle_job") && (args["job_id"] as? String).isNullOrBlank()) {
                    "Parameter 'job_id' is required for action '$act'"
                } else null
            }
        ),
        executor = { ctx, args ->
            val act = (args["action"] as String).trim().lowercase()
            val jobId = (args["job_id"] as? String)?.trim()?.ifEmpty { null }
            val interval = args["interval_minutes"] as? Int
            val daemon = args["daemon_enabled"] as? Boolean
            val out = ctx.bridge.controlBackgroundOperation(act, jobId, interval, daemon, null)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                    "BG_UNAVAILABLE",
                    "Background runtime control unavailable."
                )
            CapabilityExecutionOutcome.Success(
                summary = "Background '$act' -> enabled=${out["enabled"]}, daemon=${out["daemon_running"]}",
                data = out,
                mutated = true
            )
        }
    )

    private fun sysStatus(): CapabilityDefinition = CapabilityDefinition(
        id = "sys.status",
        summary = "Inspect full Luna.OsX operating environment status",
        description = "Returns OS identity, active workspace state, file/folder counts, processes, snapshots, autonomy, background state, and shared OS environment.",
        category = "System",
        params = emptyList(),
        annotations = CapabilityAnnotations(
            title = "System Status",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            toolLabel = "Luna.OsX"
        ),
        returns = ReturnSchema(
            description = "Full Luna.OsX environment telemetry",
            fields = listOf(
                ReturnFieldSpec("os", ParamType.STRING, "Operating environment banner"),
                ReturnFieldSpec("files_count", ParamType.INTEGER, "Active files count"),
                ReturnFieldSpec("running_processes", ParamType.INTEGER, "Live sandbox processes"),
                ReturnFieldSpec("snapshots_count", ParamType.INTEGER, "Captured workspace snapshots"),
                ReturnFieldSpec("background", ParamType.OBJECT, "Persistent background summary"),
                ReturnFieldSpec("env", ParamType.OBJECT, "Shared OS environment variables")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, _ ->
            val st = ctx.bridge.systemStatus()
            val files = st["files_count"] ?: 0
            val procs = st["running_processes"] ?: 0
            val snaps = st["snapshots_count"] ?: 0
            CapabilityExecutionOutcome.Success(
                summary = "${st["os"] ?: "Luna.OsX"} · files=$files · live_proc=$procs · snaps=$snaps",
                data = st,
                mutated = false
            )
        }
    )
}
