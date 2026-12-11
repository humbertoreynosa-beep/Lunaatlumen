package com.example.capabilities

import com.example.data.model.LumenSpace

/**
 * Unified UI control, Media image generation (with auto Image tab routing),
 * Declarative Plugin search/install/management, and Remote Access device takeover capabilities.
 */
object LunaControlCapabilities {

    fun createAll(): List<CapabilityDefinition> = listOf(
        uiInspect(),
        uiControl(),
        mediaCreateImage(),
        pluginSearch(),
        pluginList(),
        pluginInstall(),
        pluginManage(),
        remoteStatus(),
        remoteServer(),
        remoteSession(),
        remoteExecute()
    )

    private fun uiInspect(): CapabilityDefinition = CapabilityDefinition(
        id = "ui.inspect",
        summary = "Inspect live Compose UI state, active space/tab, overlays, and theme flags",
        description = "Returns the live UI state across handheld and desktop modes: active space/tab, active file, open ring/fan/palette/tray/settings/inspector overlays, theme/focus/lite/desktop flags, and current slide or sheet cell.",
        category = "UI",
        params = emptyList(),
        annotations = CapabilityAnnotations(
            title = "Inspect Live UI",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "UI"
        ),
        returns = ReturnSchema(
            description = "Live Compose UI state snapshot",
            fields = listOf(
                ReturnFieldSpec("active_space", ParamType.STRING, "Current active UI tab/space key"),
                ReturnFieldSpec("active_file", ParamType.STRING, "Active workspace file path if any", required = false),
                ReturnFieldSpec("ring_mode", ParamType.STRING, "Open floating hub mode or 'closed'"),
                ReturnFieldSpec("palette_open", ParamType.BOOLEAN, "Command palette dialog state"),
                ReturnFieldSpec("tray_open", ParamType.BOOLEAN, "Clipboard tray sheet state"),
                ReturnFieldSpec("settings_open", ParamType.BOOLEAN, "Settings dialog state"),
                ReturnFieldSpec("capabilities_inspector_open", ParamType.BOOLEAN, "Capabilities Inspector dialog state"),
                ReturnFieldSpec("dark_theme", ParamType.BOOLEAN, "Dark glass theme flag"),
                ReturnFieldSpec("focus_mode", ParamType.BOOLEAN, "Focus mode flag"),
                ReturnFieldSpec("desktop_mode", ParamType.BOOLEAN, "Desktop mode active flag")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, _ ->
            val snap = ctx.bridge.uiInspect()
            CapabilityExecutionOutcome.Success(
                summary = "UI active_space=${snap["active_space"]}, ring=${snap["ring_mode"]}, dark=${snap["dark_theme"]}",
                data = snap,
                mutated = false
            )
        }
    )

    private fun uiControl(): CapabilityDefinition = CapabilityDefinition(
        id = "ui.control",
        summary = "Control Luna.OsX Compose UI tabs, floating hub, dialogs, themes, previews, and selections",
        description = "Allows Luna or a remote controller to drive UI navigation, open/close the Space Ring, Fan Overview, Command Palette, Clipboard Tray, Settings, Capabilities Inspector, Code Preview, Desktop Preview, Slides index, Sheet cell focus, and toasts.",
        category = "UI",
        params = listOf(
            ParamSpec(
                name = "action",
                type = ParamType.STRING,
                description = "UI control action",
                required = true,
                enumValues = listOf(
                    "navigate_space",
                    "open_ring",
                    "close_ring",
                    "open_fan",
                    "close_fan",
                    "open_palette",
                    "close_palette",
                    "open_tray",
                    "close_tray",
                    "open_settings",
                    "close_settings",
                    "open_inspector",
                    "close_inspector",
                    "open_assistant",
                    "close_assistant",
                    "toggle_code_preview",
                    "set_desktop_preview",
                    "set_theme",
                    "set_focus_mode",
                    "set_lite_mode",
                    "select_slide",
                    "select_cell",
                    "show_toast"
                )
            ),
            ParamSpec(
                name = "space",
                type = ParamType.STRING,
                description = "Target UI tab/space (home|files|docs|sheets|slides|media|mail|code)",
                required = false,
                enumValues = (LumenSpace.entries.map { it.key } + listOf("media", "image")).distinct()
            ),
            ParamSpec(
                name = "ring_mode",
                type = ParamType.STRING,
                description = "Floating hub mode (spaces|create|core)",
                required = false,
                defaultValue = "spaces",
                enumValues = listOf("spaces", "create", "core")
            ),
            ParamSpec("enabled", ParamType.BOOLEAN, "Boolean target state for toggles", required = false),
            ParamSpec("slide_index", ParamType.INTEGER, "0-based slide index for select_slide", required = false),
            ParamSpec("cell_ref", ParamType.STRING, "Spreadsheet A1 cell ref for select_cell", required = false),
            ParamSpec("tab", ParamType.STRING, "Optional inspector tab for open_inspector", required = false),
            ParamSpec("message", ParamType.STRING, "Toast text for show_toast", required = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Control UI",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "UI"
        ),
        returns = ReturnSchema(
            description = "Resulting live UI state after executing the UI command",
            fields = listOf(
                ReturnFieldSpec("ok", ParamType.BOOLEAN, "Whether UI command succeeded"),
                ReturnFieldSpec("action", ParamType.STRING, "Executed UI action"),
                ReturnFieldSpec("active_space", ParamType.STRING, "Active space after action"),
                ReturnFieldSpec("summary", ParamType.STRING, "Outcome summary")
            )
        ),
        preconditions = listOf(
            PreconditionRule("ui_action_valid", "Parameter 'action' is required.") { _, args ->
                val act = (args["action"] as? String)?.trim().orEmpty()
                if (act.isEmpty()) "Parameter 'action' cannot be blank." else null
            }
        ),
        executor = { ctx, args ->
            val act = (args["action"] as String).trim().lowercase()
            val res = ctx.bridge.uiControl(act, args)
            if (res["ok"] == true) {
                CapabilityExecutionOutcome.Success(
                    summary = (res["summary"] as? String) ?: "UI control '$act' applied",
                    data = res,
                    mutated = true
                )
            } else {
                CapabilityExecutionOutcome.Failure(
                    errorCode = (res["error_code"] as? String) ?: "UI_CONTROL_FAILED",
                    message = (res["error_message"] as? String) ?: "Failed to execute UI action '$act'"
                )
            }
        }
    )

    private fun mediaCreateImage(): CapabilityDefinition = CapabilityDefinition(
        id = "media.create_image",
        summary = "Create artwork or visual asset in Media Studio and open the Image tab",
        description = "Generates a real Android Bitmap PNG artwork in Media Studio and automatically navigates to the Image/Media tab (`media`) when `open_media_tab` is true.",
        category = "Apps",
        params = listOf(
            ParamSpec("name", ParamType.STRING, "Image file name in workspace", required = false, defaultValue = "Luna Artwork.png"),
            ParamSpec("title", ParamType.STRING, "Headline rendered on the artwork canvas", required = false, defaultValue = "Luna Artwork"),
            ParamSpec("prompt", ParamType.STRING, "Visual concept/subtitle description", required = false, defaultValue = "Glass aurora artwork"),
            ParamSpec(
                name = "style",
                type = ParamType.STRING,
                description = "Visual palette style",
                required = false,
                defaultValue = "aurora",
                enumValues = listOf("aurora", "sunset", "geometric", "chart", "grid")
            ),
            ParamSpec("open_media_tab", ParamType.BOOLEAN, "Automatically open the Image/Media tab after creation", required = false, defaultValue = true)
        ),
        annotations = CapabilityAnnotations(
            title = "Create Image Asset",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            spaceHint = LumenSpace.MEDIA,
            toolLabel = "Media"
        ),
        returns = ReturnSchema(
            description = "Created image file details and resulting active UI tab",
            fields = listOf(
                ReturnFieldSpec("id", ParamType.STRING, "Created image node ID"),
                ReturnFieldSpec("name", ParamType.STRING, "Image node name"),
                ReturnFieldSpec("path", ParamType.STRING, "Workspace path"),
                ReturnFieldSpec("active_space", ParamType.STRING, "Active space after creation ('media' when opened)")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val name = (args["name"] as? String)?.trim().orEmpty().ifBlank { "Luna Artwork.png" }
            val title = (args["title"] as? String)?.trim().orEmpty().ifBlank { name.substringBeforeLast('.') }
            val prompt = (args["prompt"] as? String)?.trim().orEmpty()
            val style = (args["style"] as? String)?.trim().orEmpty().ifBlank { "aurora" }
            val openTab = (args["open_media_tab"] as? Boolean) ?: true
            val res = ctx.bridge.createImageAsset(name, title, prompt, style, openTab)
            if (res["ok"] == true) {
                CapabilityExecutionOutcome.Success(
                    summary = (res["summary"] as? String) ?: "Created image '$name' and opened Image tab",
                    data = res,
                    mutated = true
                )
            } else {
                CapabilityExecutionOutcome.Failure(
                    errorCode = (res["error_code"] as? String) ?: "IMAGE_CREATE_FAILED",
                    message = (res["error_message"] as? String) ?: "Failed to create image asset"
                )
            }
        }
    )

    private fun pluginSearch(): CapabilityDefinition = CapabilityDefinition(
        id = "plugin.search",
        summary = "Search built-in catalog, workspace manifests, and installed plugins",
        description = "Discovers declarative Luna.OsX plugins across the curated catalog, workspace `.luna-plugin.json` manifests, and already-installed plugins.",
        category = "Plugins",
        params = listOf(
            ParamSpec("query", ParamType.STRING, "Keyword or capability focus query", required = false, defaultValue = ""),
            ParamSpec(
                name = "category",
                type = ParamType.STRING,
                description = "Optional plugin category filter",
                required = false,
                defaultValue = "all",
                enumValues = listOf("all", "dev", "data", "storage", "office", "ui", "automation")
            )
        ),
        annotations = CapabilityAnnotations(
            title = "Search Plugins",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Plugins"
        ),
        returns = ReturnSchema(
            description = "Matching plugin catalog and discovery results",
            fields = listOf(
                ReturnFieldSpec("total", ParamType.INTEGER, "Number of matching plugins"),
                ReturnFieldSpec("installed_count", ParamType.INTEGER, "Installed plugin count"),
                ReturnFieldSpec("plugins", ParamType.ARRAY, "Matching plugin records", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val q = (args["query"] as? String).orEmpty()
            val cat = (args["category"] as? String).orEmpty()
            val res = ctx.bridge.pluginSearch(q, cat)
            CapabilityExecutionOutcome.Success(
                summary = "Found ${res["total"] ?: 0} plugin(s) matching '${q.ifBlank { "*" }}' (installed=${res["installed_count"] ?: 0})",
                data = res,
                mutated = false
            )
        }
    )

    private fun pluginList(): CapabilityDefinition = CapabilityDefinition(
        id = "plugin.list",
        summary = "List installed Luna.OsX plugins and active aliases/macros",
        description = "Lists all installed declarative plugins with their enabled status, shell aliases, macros, workflow counts, and SHA-256 checksums.",
        category = "Plugins",
        params = emptyList(),
        annotations = CapabilityAnnotations(
            title = "List Installed Plugins",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Plugins"
        ),
        returns = ReturnSchema(
            description = "Installed plugin inventory",
            fields = listOf(
                ReturnFieldSpec("count", ParamType.INTEGER, "Installed plugin count"),
                ReturnFieldSpec("active_aliases", ParamType.OBJECT, "Active plugin aliases"),
                ReturnFieldSpec("active_macros", ParamType.OBJECT, "Active plugin macros"),
                ReturnFieldSpec("plugins", ParamType.ARRAY, "Installed plugin records", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, _ ->
            val res = ctx.bridge.pluginList()
            CapabilityExecutionOutcome.Success(
                summary = "${res["count"] ?: 0} installed plugin(s)",
                data = res,
                mutated = false
            )
        }
    )

    private fun pluginInstall(): CapabilityDefinition = CapabilityDefinition(
        id = "plugin.install",
        summary = "Install a verified declarative plugin from catalog, workspace JSON, or HTTPS manifest URL",
        description = "Validates the declarative plugin manifest (rejecting binary/executable keys per Play policy), verifies its SHA-256 digest, persists it atomically, and activates its aliases, macros, and workflows.",
        category = "Plugins",
        params = listOf(
            ParamSpec("plugin_id", ParamType.STRING, "Catalog or discovered plugin ID", required = false),
            ParamSpec("workspace_path", ParamType.STRING, "Workspace VFS path to `.luna-plugin.json`", required = false),
            ParamSpec("url", ParamType.STRING, "HTTPS URL to a declarative JSON plugin manifest", required = false),
            ParamSpec("manifest_json", ParamType.STRING, "Inline JSON manifest payload", required = false),
            ParamSpec("enable", ParamType.BOOLEAN, "Enable immediately upon installation", required = false, defaultValue = true)
        ),
        annotations = CapabilityAnnotations(
            title = "Install Plugin",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Install declarative plugin '{plugin_id}' into Luna.OsX.",
            toolLabel = "Plugins"
        ),
        returns = ReturnSchema(
            description = "Installed plugin record",
            fields = listOf(
                ReturnFieldSpec("ok", ParamType.BOOLEAN, "Install status"),
                ReturnFieldSpec("summary", ParamType.STRING, "Human-readable install summary"),
                ReturnFieldSpec("plugin", ParamType.OBJECT, "Installed plugin descriptor", required = false)
            )
        ),
        preconditions = listOf(
            PreconditionRule("plugin_source_provided", "Provide plugin_id, workspace_path, url, or manifest_json.") { _, args ->
                val hasSource = listOf("plugin_id", "workspace_path", "url", "manifest_json").any {
                    !(args[it] as? String).isNullOrBlank()
                }
                if (!hasSource) "Provide plugin_id, workspace_path, url, or manifest_json." else null
            }
        ),
        executor = { ctx, args ->
            val pluginId = (args["plugin_id"] as? String)?.trim()?.ifBlank { null }
            val workspacePath = (args["workspace_path"] as? String)?.trim()?.ifBlank { null }
            val url = (args["url"] as? String)?.trim()?.ifBlank { null }
            val manifestJson = (args["manifest_json"] as? String)?.trim()?.ifBlank { null }
            val enable = (args["enable"] as? Boolean) ?: true
            val res = ctx.bridge.pluginInstall(pluginId, manifestJson, workspacePath, url, enable)
            if (res["ok"] == true) {
                CapabilityExecutionOutcome.Success(
                    summary = (res["summary"] as? String) ?: "Installed plugin",
                    data = res,
                    mutated = true
                )
            } else {
                CapabilityExecutionOutcome.Failure(
                    errorCode = (res["error_code"] as? String) ?: "PLUGIN_INSTALL_FAILED",
                    message = (res["error_message"] as? String) ?: "Failed to install plugin"
                )
            }
        }
    )

    private fun pluginManage(): CapabilityDefinition = CapabilityDefinition(
        id = "plugin.manage",
        summary = "Enable, disable, execute workflows for, or uninstall an installed plugin",
        description = "Manages lifecycle actions (`enable`, `disable`, `run`, `uninstall`) on an installed plugin. Uninstall requires `confirm=true`.",
        category = "Plugins",
        params = listOf(
            ParamSpec("plugin_id", ParamType.STRING, "Installed plugin ID", required = true),
            ParamSpec(
                name = "action",
                type = ParamType.STRING,
                description = "Lifecycle action",
                required = true,
                enumValues = listOf("enable", "disable", "run", "uninstall")
            ),
            ParamSpec("confirm", ParamType.BOOLEAN, "Must be true when action=uninstall", required = false, defaultValue = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Manage Plugin",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Plugins"
        ),
        returns = ReturnSchema(
            description = "Plugin lifecycle outcome",
            fields = listOf(
                ReturnFieldSpec("ok", ParamType.BOOLEAN, "Outcome flag"),
                ReturnFieldSpec("action", ParamType.STRING, "Action performed"),
                ReturnFieldSpec("summary", ParamType.STRING, "Outcome summary")
            )
        ),
        preconditions = listOf(
            PreconditionRule("plugin_id_required", "Parameter 'plugin_id' is required.") { _, args ->
                if ((args["plugin_id"] as? String).isNullOrBlank()) "Parameter 'plugin_id' is required." else null
            }
        ),
        executor = { ctx, args ->
            val pluginId = (args["plugin_id"] as String).trim()
            val action = (args["action"] as String).trim().lowercase()
            val confirm = (args["confirm"] as? Boolean) ?: false
            val res = ctx.bridge.pluginManage(pluginId, action, confirm, ctx.channel)
            if (res["ok"] == true) {
                CapabilityExecutionOutcome.Success(
                    summary = (res["summary"] as? String) ?: "Plugin $action completed",
                    data = res,
                    mutated = true
                )
            } else {
                CapabilityExecutionOutcome.Failure(
                    errorCode = (res["error_code"] as? String) ?: "PLUGIN_MANAGE_FAILED",
                    message = (res["error_message"] as? String) ?: "Failed plugin '$action' on '$pluginId'"
                )
            }
        }
    )

    private fun remoteStatus(): CapabilityDefinition = CapabilityDefinition(
        id = "remote.status",
        summary = "Inspect remote access server state, active takeover lease, and audit log",
        description = "Reads embedded HTTP/MCP remote gateway status, pairing token hint, active remote takeover session, lease expiry, emergency stop state, and recent audit events.",
        category = "Remote",
        params = listOf(
            ParamSpec("include_token", ParamType.BOOLEAN, "Include pairing token when invoked locally", required = false, defaultValue = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Remote Access Status",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Remote"
        ),
        returns = ReturnSchema(
            description = "Remote access status and session lease",
            fields = listOf(
                ReturnFieldSpec("server_running", ParamType.BOOLEAN, "HTTP/MCP server running state"),
                ReturnFieldSpec("bind_url", ParamType.STRING, "Bound server URL"),
                ReturnFieldSpec("remote_control_active", ParamType.BOOLEAN, "True when approved takeover session is live"),
                ReturnFieldSpec("session_status", ParamType.STRING, "Session status wire string"),
                ReturnFieldSpec("emergency_stopped", ParamType.BOOLEAN, "Emergency kill-switch flag")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val includeToken = (args["include_token"] as? Boolean) ?: false
            val res = ctx.bridge.remoteStatus(includeToken)
            CapabilityExecutionOutcome.Success(
                summary = "Remote server running=${res["server_running"]}, session=${res["session_status"]}, url=${res["bind_url"] ?: ""}",
                data = res,
                mutated = false
            )
        }
    )

    private fun remoteServer(): CapabilityDefinition = CapabilityDefinition(
        id = "remote.server",
        summary = "Start/stop the embedded remote access HTTP/MCP gateway or rotate pairing token",
        description = "Starts or stops Luna.OsX's token-authenticated HTTP + JSON-RPC/MCP listener for authorized remote UI and device control, or rotates the pairing token.",
        category = "Remote",
        params = listOf(
            ParamSpec(
                name = "action",
                type = ParamType.STRING,
                description = "Server control action",
                required = true,
                enumValues = listOf("start", "stop", "rotate_token", "status")
            ),
            ParamSpec("port", ParamType.INTEGER, "TCP port (0 for ephemeral auto-port, or 1024..65535)", required = false, defaultValue = 8765),
            ParamSpec("host", ParamType.STRING, "Bind host ('127.0.0.1' loopback or '0.0.0.0' LAN)", required = false, defaultValue = "127.0.0.1")
        ),
        annotations = CapabilityAnnotations(
            title = "Control Remote Server",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Perform '{action}' on Luna.OsX remote access server.",
            toolLabel = "Remote"
        ),
        returns = ReturnSchema(
            description = "Server state and pairing URL/token details",
            fields = listOf(
                ReturnFieldSpec("ok", ParamType.BOOLEAN, "Operation status"),
                ReturnFieldSpec("server_running", ParamType.BOOLEAN, "Listener running state"),
                ReturnFieldSpec("bind_url", ParamType.STRING, "Bound HTTP URL"),
                ReturnFieldSpec("port", ParamType.INTEGER, "Bound port"),
                ReturnFieldSpec("pairing_token", ParamType.STRING, "Pairing token when started/rotated", required = false)
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val act = (args["action"] as String).trim().lowercase()
            val port = (args["port"] as? Number)?.toInt() ?: 8765
            val host = (args["host"] as? String)?.trim().orEmpty().ifBlank { "127.0.0.1" }
            val res = ctx.bridge.remoteServerControl(act, port, host)
            if (res["ok"] == true) {
                CapabilityExecutionOutcome.Success(
                    summary = (res["summary"] as? String) ?: "Remote server $act completed",
                    data = res,
                    mutated = act != "status"
                )
            } else {
                CapabilityExecutionOutcome.Failure(
                    errorCode = (res["error_code"] as? String) ?: "REMOTE_SERVER_FAILED",
                    message = (res["error_message"] as? String) ?: "Remote server '$act' failed"
                )
            }
        }
    )

    private fun remoteSession(): CapabilityDefinition = CapabilityDefinition(
        id = "remote.session",
        summary = "Request, approve, deny, revoke, or emergency-stop remote device takeover sessions",
        description = "Manages explicit remote takeover leases across Luna UI tabs and Play-compliant host device controls with time-bounded leases and instant emergency revoke.",
        category = "Remote",
        params = listOf(
            ParamSpec(
                name = "action",
                type = ParamType.STRING,
                description = "Takeover session action",
                required = true,
                enumValues = listOf("request_takeover", "approve", "deny", "revoke", "emergency_stop")
            ),
            ParamSpec("controller_name", ParamType.STRING, "Name of remote operator or workstation", required = false, defaultValue = "Remote Operator"),
            ParamSpec("reason", ParamType.STRING, "Purpose for takeover session", required = false, defaultValue = "Requested remote device control"),
            ParamSpec("session_id", ParamType.STRING, "Optional session ID for approve/deny", required = false),
            ParamSpec("lease_minutes", ParamType.INTEGER, "Lease duration in minutes (1..120)", required = false, defaultValue = 15),
            ParamSpec("allow_ui_control", ParamType.BOOLEAN, "Permit remote UI control capabilities", required = false, defaultValue = true),
            ParamSpec("allow_device_control", ParamType.BOOLEAN, "Permit remote host device controls", required = false, defaultValue = true),
            ParamSpec("auto_approve", ParamType.BOOLEAN, "Immediately activate session when authorized directly by user", required = false, defaultValue = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Manage Remote Takeover Session",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Manage remote device takeover session ({action}).",
            toolLabel = "Remote"
        ),
        returns = ReturnSchema(
            description = "Updated remote session snapshot",
            fields = listOf(
                ReturnFieldSpec("ok", ParamType.BOOLEAN, "Operation success"),
                ReturnFieldSpec("session_status", ParamType.STRING, "Resulting session status"),
                ReturnFieldSpec("remote_control_active", ParamType.BOOLEAN, "Active control flag"),
                ReturnFieldSpec("summary", ParamType.STRING, "Human-readable outcome")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val act = (args["action"] as String).trim().lowercase()
            val res = ctx.bridge.remoteSessionControl(act, args)
            if (res["ok"] == true) {
                CapabilityExecutionOutcome.Success(
                    summary = (res["summary"] as? String) ?: "Remote session '$act' applied",
                    data = res,
                    mutated = true
                )
            } else {
                CapabilityExecutionOutcome.Failure(
                    errorCode = (res["error_code"] as? String) ?: "REMOTE_SESSION_FAILED",
                    message = (res["error_message"] as? String) ?: "Remote session '$act' failed"
                )
            }
        }
    )

    private fun remoteExecute(): CapabilityDefinition = CapabilityDefinition(
        id = "remote.execute",
        summary = "Execute a remote UI/device capability or objective during an active approved takeover session",
        description = "Dispatches a bounded capability call or high-level natural-language objective on behalf of an active approved remote takeover controller, enforcing scope bounds and recording an immutable audit entry.",
        category = "Remote",
        params = listOf(
            ParamSpec("capability", ParamType.STRING, "Optional registered capability ID to invoke remotely", required = false),
            ParamSpec("args", ParamType.OBJECT, "Arguments object for the target capability", required = false, defaultValue = emptyMap<String, Any?>()),
            ParamSpec("prompt", ParamType.STRING, "Optional natural-language objective when capability is omitted", required = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Execute Remote Takeover Command",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Execute remote control action inside active takeover session.",
            toolLabel = "Remote"
        ),
        returns = ReturnSchema(
            description = "Audited remote execution result",
            fields = listOf(
                ReturnFieldSpec("ok", ParamType.BOOLEAN, "Command success"),
                ReturnFieldSpec("summary", ParamType.STRING, "Executed summary"),
                ReturnFieldSpec("session_id", ParamType.STRING, "Executing session ID", required = false)
            )
        ),
        preconditions = listOf(
            PreconditionRule("remote_command_present", "Provide 'capability' or 'prompt'.") { _, args ->
                val hasCap = !(args["capability"] as? String).isNullOrBlank()
                val hasPrompt = !(args["prompt"] as? String).isNullOrBlank()
                if (!hasCap && !hasPrompt) "Provide 'capability' or 'prompt'." else null
            }
        ),
        executor = { ctx, args ->
            val cap = (args["capability"] as? String)?.trim()?.ifBlank { null }
            @Suppress("UNCHECKED_CAST")
            val capArgs = (args["args"] as? Map<String, Any?>) ?: emptyMap()
            val prompt = (args["prompt"] as? String)?.trim()?.ifBlank { null }
            val res = ctx.bridge.remoteExecute(cap, capArgs, prompt)
            if (res["ok"] == true) {
                CapabilityExecutionOutcome.Success(
                    summary = (res["summary"] as? String) ?: "Executed remote command",
                    data = res,
                    mutated = true
                )
            } else {
                CapabilityExecutionOutcome.Failure(
                    errorCode = (res["error_code"] as? String) ?: "REMOTE_EXECUTE_FAILED",
                    message = (res["error_message"] as? String) ?: "Remote command rejected or failed"
                )
            }
        }
    )
}
