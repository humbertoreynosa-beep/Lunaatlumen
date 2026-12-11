package com.example.capabilities

/**
 * Single-source-of-truth capability definitions for Play-compliant Android Host Device Interaction
 * (`device.*`) and Durable Unattended Order Execution (`order.*`).
 */
object DeviceInteractionCapabilities {

    fun createAll(): List<CapabilityDefinition> = listOf(
        deviceState(),
        deviceClipboard(),
        deviceNotify(),
        deviceAudio(),
        deviceOpen(),
        orderSubmit(),
        orderList(),
        orderControl()
    )

    private fun deviceState(): CapabilityDefinition = CapabilityDefinition(
        id = "device.state",
        summary = "Inspect Android host screen lock, foreground state, audio levels, clipboard presence, and alerts",
        description = "Reads screen interactive/keyguard lock status, app foreground visibility, audio stream volume percentages, clipboard summary, notification readiness, and TTS engine state.",
        category = "Device",
        params = emptyList(),
        annotations = CapabilityAnnotations(
            title = "Inspect Device State",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Device Bridge"
        ),
        returns = ReturnSchema(
            description = "Host Android device interaction telemetry",
            fields = listOf(
                ReturnFieldSpec("is_interactive", ParamType.BOOLEAN, "Whether screen is interactive"),
                ReturnFieldSpec("is_keyguard_locked", ParamType.BOOLEAN, "Whether device keyguard/lockscreen is locked"),
                ReturnFieldSpec("is_app_in_foreground", ParamType.BOOLEAN, "Whether Luna.OsX UI is currently foregrounded"),
                ReturnFieldSpec("notifications_enabled", ParamType.BOOLEAN, "Whether notifications are permitted"),
                ReturnFieldSpec("music_volume_pct", ParamType.INTEGER, "Media stream volume %"),
                ReturnFieldSpec("clipboard_has_text", ParamType.BOOLEAN, "Whether clipboard contains text"),
                ReturnFieldSpec("tts_ready", ParamType.BOOLEAN, "Whether Text-to-Speech engine is ready")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, _ ->
            val st = ctx.bridge.deviceStateSnapshot()
            val locked = st["is_keyguard_locked"] == true
            val interactive = st["is_interactive"] == true
            val vol = st["music_volume_pct"] ?: 0
            CapabilityExecutionOutcome.Success(
                summary = "Device: interactive=$interactive, locked=$locked, media_vol=$vol%, notif=${st["notifications_enabled"]}",
                data = st,
                mutated = false
            )
        }
    )

    private fun deviceClipboard(): CapabilityDefinition = CapabilityDefinition(
        id = "device.clipboard",
        summary = "Read or write plain text on the Android system clipboard",
        description = "Reads the Android system clipboard (respecting Android 10+ background privacy policies) or writes plain text into ClipboardManager.",
        category = "Device",
        params = listOf(
            ParamSpec(
                name = "action",
                type = ParamType.STRING,
                description = "Clipboard action",
                required = true,
                defaultValue = "read",
                enumValues = listOf("read", "write")
            ),
            ParamSpec("text", ParamType.STRING, "Plain text to copy when action=write", required = false, defaultValue = ""),
            ParamSpec("label", ParamType.STRING, "ClipData label when action=write", required = false, defaultValue = "Luna.OsX")
        ),
        annotations = CapabilityAnnotations(
            title = "Device Clipboard",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = false,
            permissionReasonTemplate = "Perform clipboard '{action}' on Android device.",
            toolLabel = "Device Bridge"
        ),
        returns = ReturnSchema(
            description = "Clipboard operation result",
            fields = listOf(
                ReturnFieldSpec("action", ParamType.STRING, "Action performed"),
                ReturnFieldSpec("text", ParamType.STRING, "Clipboard text payload", required = false),
                ReturnFieldSpec("char_count", ParamType.INTEGER, "Character length")
            )
        ),
        preconditions = listOf(
            PreconditionRule(
                id = "write_requires_text",
                description = "Parameter 'text' must be non-empty when action=write."
            ) { _, args ->
                val act = (args["action"] as? String)?.trim()?.lowercase().orEmpty()
                val text = args["text"] as? String
                if (act == "write" && text.isNullOrEmpty()) {
                    "Parameter 'text' must be provided and non-empty when action=write."
                } else null
            }
        ),
        executor = { ctx, args ->
            val act = (args["action"] as? String)?.trim()?.lowercase() ?: "read"
            val text = (args["text"] as? String).orEmpty()
            val label = (args["label"] as? String)?.ifBlank { "Luna.OsX" } ?: "Luna.OsX"
            val out = ctx.bridge.deviceClipboard(act, text, label)
            if (out["ok"] == false) {
                CapabilityExecutionOutcome.Failure(
                    errorCode = (out["error_code"] as? String) ?: "CLIPBOARD_FAILED",
                    message = (out["error_message"] as? String) ?: "Clipboard operation failed."
                )
            } else {
                CapabilityExecutionOutcome.Success(
                    summary = (out["summary"] as? String) ?: "Clipboard $act succeeded",
                    data = out,
                    mutated = act == "write"
                )
            }
        }
    )

    private fun deviceNotify(): CapabilityDefinition = CapabilityDefinition(
        id = "device.notify",
        summary = "Post an actionable Android system notification to the user",
        description = "Delivers a local high/default/low priority notification on the Luna Device Alerts channel with tap-to-open intent.",
        category = "Device",
        params = listOf(
            ParamSpec("title", ParamType.STRING, "Notification title", required = true),
            ParamSpec("message", ParamType.STRING, "Notification body message", required = true),
            ParamSpec(
                name = "priority",
                type = ParamType.STRING,
                description = "Notification priority",
                required = false,
                defaultValue = "default",
                enumValues = listOf("low", "default", "high")
            )
        ),
        annotations = CapabilityAnnotations(
            title = "Post Notification",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Device Bridge"
        ),
        returns = ReturnSchema(
            description = "Notification delivery outcome",
            fields = listOf(
                ReturnFieldSpec("posted", ParamType.BOOLEAN, "True when notification was posted"),
                ReturnFieldSpec("notification_id", ParamType.INTEGER, "Android notification ID", required = false),
                ReturnFieldSpec("title", ParamType.STRING, "Notification title")
            )
        ),
        preconditions = listOf(
            PreconditionRule(
                id = "notification_non_blank",
                description = "Notification title and message must not be blank."
            ) { _, args ->
                when {
                    (args["title"] as? String).isNullOrBlank() -> "Parameter 'title' cannot be blank."
                    (args["message"] as? String).isNullOrBlank() -> "Parameter 'message' cannot be blank."
                    else -> null
                }
            }
        ),
        executor = { ctx, args ->
            val title = (args["title"] as String).trim()
            val message = (args["message"] as String).trim()
            val priority = (args["priority"] as? String)?.trim()?.lowercase() ?: "default"
            val out = ctx.bridge.devicePostNotification(title, message, priority)
            if (out["ok"] == false) {
                CapabilityExecutionOutcome.Failure(
                    errorCode = (out["error_code"] as? String) ?: "NOTIFICATION_FAILED",
                    message = (out["error_message"] as? String) ?: "Could not post notification."
                )
            } else {
                CapabilityExecutionOutcome.Success(
                    summary = (out["summary"] as? String) ?: "Posted notification '$title'",
                    data = out,
                    mutated = true
                )
            }
        }
    )

    private fun deviceAudio(): CapabilityDefinition = CapabilityDefinition(
        id = "device.audio",
        summary = "Inspect audio streams, adjust stream volume, or speak text via Android TextToSpeech",
        description = "Controls Android AudioManager stream levels (music, alarm, ring, notification) or queues local spoken audio using TextToSpeech.",
        category = "Device",
        params = listOf(
            ParamSpec(
                name = "action",
                type = ParamType.STRING,
                description = "Audio control action",
                required = true,
                defaultValue = "status",
                enumValues = listOf("status", "set_volume", "speak")
            ),
            ParamSpec(
                name = "stream",
                type = ParamType.STRING,
                description = "Target AudioManager stream when action=set_volume",
                required = false,
                defaultValue = "music",
                enumValues = listOf("music", "alarm", "ring", "notification")
            ),
            ParamSpec("volume_pct", ParamType.INTEGER, "Target volume percentage (0..100) for set_volume", required = false),
            ParamSpec("speak_text", ParamType.STRING, "Spoken text when action=speak", required = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Audio & Voice Control",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = false,
            permissionReasonTemplate = "Perform device audio action '{action}'.",
            toolLabel = "Device Bridge"
        ),
        returns = ReturnSchema(
            description = "Audio telemetry or voice synthesis outcome",
            fields = listOf(
                ReturnFieldSpec("action", ParamType.STRING, "Action performed"),
                ReturnFieldSpec("ringer_mode", ParamType.STRING, "Device ringer mode", required = false),
                ReturnFieldSpec("streams", ParamType.ARRAY, "Audio stream levels", required = false, itemType = ParamType.OBJECT)
            )
        ),
        preconditions = listOf(
            PreconditionRule(
                id = "valid_audio_args",
                description = "Validate volume_pct (0..100) for set_volume and speak_text for speak."
            ) { _, args ->
                val act = (args["action"] as? String)?.trim()?.lowercase().orEmpty()
                when (act) {
                    "set_volume" -> {
                        val pct = args["volume_pct"] as? Int
                        when {
                            pct == null -> "Parameter 'volume_pct' is required when action=set_volume."
                            pct !in 0..100 -> "volume_pct ($pct) must be between 0 and 100."
                            else -> null
                        }
                    }
                    "speak" -> {
                        if ((args["speak_text"] as? String).isNullOrBlank()) {
                            "Parameter 'speak_text' is required when action=speak."
                        } else null
                    }
                    else -> null
                }
            }
        ),
        executor = { ctx, args ->
            val act = (args["action"] as? String)?.trim()?.lowercase() ?: "status"
            val stream = (args["stream"] as? String)?.trim()?.lowercase() ?: "music"
            val pct = args["volume_pct"] as? Int
            val speakText = args["speak_text"] as? String
            val out = ctx.bridge.deviceAudioControl(act, stream, pct, speakText)
            if (out["ok"] == false) {
                CapabilityExecutionOutcome.Failure(
                    errorCode = (out["error_code"] as? String) ?: "AUDIO_FAILED",
                    message = (out["error_message"] as? String) ?: "Device audio operation failed."
                )
            } else {
                CapabilityExecutionOutcome.Success(
                    summary = (out["summary"] as? String) ?: "Device audio '$act' completed",
                    data = out,
                    mutated = act != "status"
                )
            }
        }
    )

    private fun deviceOpen(): CapabilityDefinition = CapabilityDefinition(
        id = "device.open",
        summary = "Open phone web browser, dialer, SMS, camera, settings, or any installed app on the device",
        description = "Launches validated zero-permission Android Intents (web browser/URL/search, Phone dialer/number, SMS, Email, Camera, Maps, Calculator, Calendar, Clock, Gallery, Music, Files, System Settings, Share chooser, or any installed app by name/package) when interactive, or hands off via notification if locked/backgrounded.",
        category = "Device",
        params = listOf(
            ParamSpec(
                name = "target",
                type = ParamType.STRING,
                description = "Android target category or app launcher",
                required = true,
                enumValues = listOf(
                    "url", "browser", "web", "search",
                    "dial", "phone", "call", "dialer",
                    "sms", "message", "messages", "email", "mail_app",
                    "camera", "calculator", "calendar", "contacts",
                    "gallery", "photos", "music", "maps", "navigation",
                    "clock", "alarm", "files", "settings", "share", "app", "launch"
                )
            ),
            ParamSpec("value", ParamType.STRING, "Optional URL, search query, phone number, app name/package, or settings panel name", required = false, defaultValue = ""),
            ParamSpec("title", ParamType.STRING, "Optional subject, SMS body, or notification title", required = false, defaultValue = "")
        ),
        annotations = CapabilityAnnotations(
            title = "Open Phone App or Target",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = true,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Open Android '{target}' ({value}).",
            toolLabel = "Device Bridge"
        ),
        returns = ReturnSchema(
            description = "Intent launch or notification handoff result",
            fields = listOf(
                ReturnFieldSpec("target", ParamType.STRING, "Target type"),
                ReturnFieldSpec("value", ParamType.STRING, "Target value"),
                ReturnFieldSpec("launched", ParamType.BOOLEAN, "True if Activity launched immediately"),
                ReturnFieldSpec("deferred_via_notification", ParamType.BOOLEAN, "True if delivered via notification due to lockscreen/background")
            )
        ),
        preconditions = listOf(
            PreconditionRule(
                id = "value_valid_for_target",
                description = "App name, search text, or share text must be provided for app/launch/search/share targets."
            ) { _, args ->
                val target = (args["target"] as? String)?.trim()?.lowercase().orEmpty()
                val value = (args["value"] as? String)?.trim().orEmpty()
                if (target in setOf("share", "app", "launch", "search") && value.isEmpty()) {
                    "Parameter 'value' must be non-empty for target '$target'."
                } else null
            }
        ),
        executor = { ctx, args ->
            val target = (args["target"] as String).trim().lowercase()
            val value = (args["value"] as? String)?.trim().orEmpty()
            val title = (args["title"] as? String)?.trim().orEmpty()
            val out = ctx.bridge.deviceOpenTarget(target, value, title)
            if (out["ok"] == false) {
                CapabilityExecutionOutcome.Failure(
                    errorCode = (out["error_code"] as? String) ?: "INTENT_FAILED",
                    message = (out["error_message"] as? String) ?: "Could not open target '$target'."
                )
            } else {
                CapabilityExecutionOutcome.Success(
                    summary = (out["summary"] as? String) ?: "Opened '$target'",
                    data = out,
                    mutated = true
                )
            }
        }
    )

    private fun orderSubmit(): CapabilityDefinition = CapabilityDefinition(
        id = "order.submit",
        summary = "Submit a durable unattended prompt/order for Lumen to complete in the background",
        description = "Queues a natural-language order on the durable LumenOrderCoordinator so it executes through WorkManager/Daemon even when the user closes or leaves the app.",
        category = "Orders",
        params = listOf(
            ParamSpec("prompt", ParamType.STRING, "Order or goal prompt for Lumen to execute autonomously", required = true),
            ParamSpec("source", ParamType.STRING, "Origin channel label", required = false, defaultValue = "capability"),
            ParamSpec(
                name = "policy",
                type = ParamType.STRING,
                description = "Execution authorization policy",
                required = false,
                defaultValue = "bounded_workspace",
                enumValues = listOf("copilot_approve_all", "safe_local_only", "bounded_workspace")
            ),
            ParamSpec("pre_authorized", ParamType.BOOLEAN, "Allow external/sensitive capabilities without pausing", required = false, defaultValue = false),
            ParamSpec("notify_on_complete", ParamType.BOOLEAN, "Post device notification upon completion or approval need", required = false, defaultValue = true),
            ParamSpec("speak_on_complete", ParamType.BOOLEAN, "Speak summary via TTS upon completion", required = false, defaultValue = false),
            ParamSpec("max_rounds", ParamType.INTEGER, "Maximum autonomous planning rounds (1..10)", required = false, defaultValue = 5)
        ),
        annotations = CapabilityAnnotations(
            title = "Submit Unattended Order",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Order Coordinator"
        ),
        returns = ReturnSchema(
            description = "Queued unattended order record",
            fields = listOf(
                ReturnFieldSpec("order_id", ParamType.STRING, "Unique durable order ID"),
                ReturnFieldSpec("status", ParamType.STRING, "Initial order status (queued)"),
                ReturnFieldSpec("prompt", ParamType.STRING, "Order prompt")
            )
        ),
        preconditions = listOf(
            PreconditionRule(
                id = "order_prompt_valid",
                description = "Order prompt must not be blank and max_rounds must be in 1..10."
            ) { _, args ->
                val prompt = (args["prompt"] as? String)?.trim().orEmpty()
                val rounds = (args["max_rounds"] as? Int) ?: 5
                when {
                    prompt.isEmpty() -> "Parameter 'prompt' cannot be blank."
                    rounds !in 1..10 -> "max_rounds ($rounds) must be between 1 and 10."
                    else -> null
                }
            }
        ),
        executor = { ctx, args ->
            val prompt = (args["prompt"] as String).trim()
            val source = (args["source"] as? String)?.trim()?.ifBlank { ctx.channel.wire } ?: ctx.channel.wire
            val policy = (args["policy"] as? String)?.trim()?.ifBlank { "bounded_workspace" } ?: "bounded_workspace"
            val preAuth = (args["pre_authorized"] as? Boolean) ?: false
            val notify = (args["notify_on_complete"] as? Boolean) ?: true
            val speak = (args["speak_on_complete"] as? Boolean) ?: false
            val maxRounds = ((args["max_rounds"] as? Int) ?: 5).coerceIn(1, 10)
            val created = ctx.bridge.submitUnattendedOrder(
                prompt = prompt,
                source = source,
                policyWire = policy,
                preAuthorized = preAuth,
                notifyOnComplete = notify,
                speakOnComplete = speak,
                maxRounds = maxRounds
            ) ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                "ORDER_COORDINATOR_UNAVAILABLE",
                "Unattended Order Coordinator is unavailable in this runtime bridge."
            )
            CapabilityExecutionOutcome.Success(
                summary = "Queued order ${created["order_id"]} (${created["status"]}) from $source",
                data = created,
                mutated = true
            )
        }
    )

    private fun orderList(): CapabilityDefinition = CapabilityDefinition(
        id = "order.list",
        summary = "List unattended Lumen orders, statuses, deliverables, and execution logs",
        description = "Inspects persisted unattended orders managed by LumenOrderCoordinator.",
        category = "Orders",
        params = listOf(
            ParamSpec(
                name = "status",
                type = ParamType.STRING,
                description = "Optional status filter",
                required = false,
                enumValues = listOf("queued", "planning", "running", "awaiting_approval", "completed", "failed", "cancelled")
            ),
            ParamSpec("limit", ParamType.INTEGER, "Maximum orders to return (1..50)", required = false, defaultValue = 25)
        ),
        annotations = CapabilityAnnotations(
            title = "List Unattended Orders",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Order Coordinator"
        ),
        returns = ReturnSchema(
            description = "Persisted order list and queue summary",
            fields = listOf(
                ReturnFieldSpec("total", ParamType.INTEGER, "Matching order count"),
                ReturnFieldSpec("active_count", ParamType.INTEGER, "Queued/Planning/Running count"),
                ReturnFieldSpec("awaiting_approval_count", ParamType.INTEGER, "Orders paused for approval"),
                ReturnFieldSpec("orders", ParamType.ARRAY, "Order records", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val status = (args["status"] as? String)?.trim()?.ifBlank { null }
            val limit = ((args["limit"] as? Int) ?: 25).coerceIn(1, 50)
            val res = ctx.bridge.listUnattendedOrders(status, limit)
            CapabilityExecutionOutcome.Success(
                summary = "Orders: total=${res["total"] ?: 0}, active=${res["active_count"] ?: 0}, approval=${res["awaiting_approval_count"] ?: 0}",
                data = res,
                mutated = false
            )
        }
    )

    private fun orderControl(): CapabilityDefinition = CapabilityDefinition(
        id = "order.control",
        summary = "Approve, cancel, retry, or drain pending unattended Lumen orders",
        description = "Manages persisted unattended order lifecycles including security-boundary approval, cancellation, retry, or immediate queue execution.",
        category = "Orders",
        params = listOf(
            ParamSpec("order_id", ParamType.STRING, "Target order ID (required for approve, cancel, retry)", required = false, defaultValue = ""),
            ParamSpec(
                name = "action",
                type = ParamType.STRING,
                description = "Lifecycle control action",
                required = true,
                enumValues = listOf("approve", "cancel", "retry", "run_pending")
            )
        ),
        annotations = CapabilityAnnotations(
            title = "Control Unattended Order",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Order Coordinator"
        ),
        returns = ReturnSchema(
            description = "Updated order or queue execution outcome",
            fields = listOf(
                ReturnFieldSpec("action", ParamType.STRING, "Action performed"),
                ReturnFieldSpec("order_id", ParamType.STRING, "Target order ID", required = false),
                ReturnFieldSpec("status", ParamType.STRING, "Updated status", required = false),
                ReturnFieldSpec("processed_count", ParamType.INTEGER, "Orders processed (for run_pending)", required = false)
            )
        ),
        preconditions = listOf(
            PreconditionRule(
                id = "order_id_required_for_target_action",
                description = "order_id is required unless action=run_pending."
            ) { _, args ->
                val act = (args["action"] as? String)?.trim()?.lowercase().orEmpty()
                val oid = (args["order_id"] as? String)?.trim().orEmpty()
                if (act != "run_pending" && oid.isEmpty()) {
                    "Parameter 'order_id' is required for action '$act'."
                } else null
            }
        ),
        executor = { ctx, args ->
            val act = (args["action"] as String).trim().lowercase()
            val oid = (args["order_id"] as? String)?.trim().orEmpty()
            val out = ctx.bridge.controlUnattendedOrder(oid, act)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                    "ORDER_CONTROL_FAILED",
                    "Order '$oid' not found or Order Coordinator unavailable."
                )
            if (out["ok"] == false) {
                CapabilityExecutionOutcome.Failure(
                    errorCode = (out["error_code"] as? String) ?: "ORDER_CONTROL_FAILED",
                    message = (out["error_message"] as? String) ?: "Failed to $act order '$oid'."
                )
            } else {
                CapabilityExecutionOutcome.Success(
                    summary = (out["summary"] as? String) ?: "Order '$act' completed",
                    data = out,
                    mutated = true
                )
            }
        }
    )
}
