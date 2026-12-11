package com.example.capabilities

/**
 * Built-in single-source-of-truth capabilities for System Services, Reliable IPC,
 * Hardware & Sensors Integration, and Diagnostics / Auto-Recovery.
 */
object SystemOsCapabilities {

    fun createAll(): List<CapabilityDefinition> = listOf(
        sysServices(),
        sysServiceControl(),
        ipcSend(),
        ipcPoll(),
        ipcStatus(),
        hwStatus(),
        hwSensors(),
        hwHaptics(),
        diagStatus(),
        diagRecover()
    )

    private fun sysServices(): CapabilityDefinition = CapabilityDefinition(
        id = "sys.services",
        summary = "List managed Luna.OsX system services and their lifecycle states",
        description = "Inspects registered OS subsystems (persistence, IPC, hardware monitor, recovery watchdog, WorkManager, daemon, desktop compositor), dependency graph, and health heartbeats.",
        category = "System",
        params = emptyList(),
        annotations = CapabilityAnnotations(
            title = "System Services",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            toolLabel = "Service Supervisor"
        ),
        returns = ReturnSchema(
            description = "System service supervisor registry snapshot",
            fields = listOf(
                ReturnFieldSpec("total", ParamType.INTEGER, "Total managed services"),
                ReturnFieldSpec("running", ParamType.INTEGER, "Currently running services"),
                ReturnFieldSpec("degraded", ParamType.INTEGER, "Degraded services"),
                ReturnFieldSpec("services", ParamType.ARRAY, "Service records", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, _ ->
            val st = ctx.bridge.listSystemServices()
            CapabilityExecutionOutcome.Success(
                summary = "Services: ${st["running"] ?: 0}/${st["total"] ?: 0} running (degraded=${st["degraded"] ?: 0})",
                data = st,
                mutated = false
            )
        }
    )

    private fun sysServiceControl(): CapabilityDefinition = CapabilityDefinition(
        id = "sys.service_control",
        summary = "Start, stop, restart, or health-probe a managed system service",
        description = "Controls managed OS service lifecycles cleanly while respecting service dependencies.",
        category = "System",
        params = listOf(
            ParamSpec(
                name = "service_id",
                type = ParamType.STRING,
                description = "Service ID (e.g. ipc.bus, hardware.monitor, recovery.watchdog) or 'all' for probe",
                required = true
            ),
            ParamSpec(
                name = "action",
                type = ParamType.STRING,
                description = "Lifecycle action to perform",
                required = true,
                enumValues = listOf("start", "stop", "restart", "probe")
            )
        ),
        annotations = CapabilityAnnotations(
            title = "Control System Service",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            toolLabel = "Service Supervisor"
        ),
        returns = ReturnSchema(
            description = "Updated service supervisor status",
            fields = listOf(
                ReturnFieldSpec("service_id", ParamType.STRING, "Targeted service ID"),
                ReturnFieldSpec("action", ParamType.STRING, "Action performed"),
                ReturnFieldSpec("services", ParamType.ARRAY, "Updated services list", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = listOf(
            PreconditionRule(
                id = "non_blank_service_id",
                description = "service_id must be non-blank"
            ) { _, args ->
                if ((args["service_id"] as? String).isNullOrBlank()) "service_id must not be blank" else null
            }
        ),
        executor = { ctx, args ->
            val sid = (args["service_id"] as String).trim()
            val action = (args["action"] as String).trim().lowercase()
            val out = ctx.bridge.controlSystemService(sid, action)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                    "SERVICE_NOT_FOUND",
                    "Unknown system service '$sid' or supervisor unavailable."
                )
            CapabilityExecutionOutcome.Success(
                summary = "Service '$sid' action '$action' -> running=${out["running"]}/${out["total"]}",
                data = out,
                mutated = action != "probe"
            )
        }
    )

    private fun ipcSend(): CapabilityDefinition = CapabilityDefinition(
        id = "ipc.send",
        summary = "Send a reliable persisted IPC envelope across Luna.OsX components",
        description = "Queues a durable IPC envelope with monotonic sequence ID and correlation tracking between UI, Daemon, and WorkManager.",
        category = "IPC",
        params = listOf(
            ParamSpec(name = "recipient", type = ParamType.STRING, description = "Target recipient (ui, daemon, worker, or *)", required = true),
            ParamSpec(name = "topic", type = ParamType.STRING, description = "IPC topic name", required = true),
            ParamSpec(name = "payload", type = ParamType.STRING, description = "JSON payload string", required = false, defaultValue = "{}"),
            ParamSpec(name = "sender", type = ParamType.STRING, description = "Sender identifier", required = false, defaultValue = "capability"),
            ParamSpec(name = "correlation_id", type = ParamType.STRING, description = "Optional correlation ID", required = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Send IPC Message",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            toolLabel = "IPC Bus"
        ),
        returns = ReturnSchema(
            description = "Queued IPC envelope metadata",
            fields = listOf(
                ReturnFieldSpec("id", ParamType.STRING, "Envelope ID"),
                ReturnFieldSpec("seq", ParamType.INTEGER, "Monotonic sequence number"),
                ReturnFieldSpec("status", ParamType.STRING, "Envelope delivery status")
            )
        ),
        preconditions = listOf(
            PreconditionRule(
                id = "valid_ipc_routing",
                description = "recipient and topic must be non-blank"
            ) { _, args ->
                when {
                    (args["recipient"] as? String).isNullOrBlank() -> "recipient must not be blank"
                    (args["topic"] as? String).isNullOrBlank() -> "topic must not be blank"
                    else -> null
                }
            }
        ),
        executor = { ctx, args ->
            val recipient = (args["recipient"] as String).trim()
            val topic = (args["topic"] as String).trim()
            val payload = (args["payload"] as? String) ?: "{}"
            val sender = (args["sender"] as? String)?.ifBlank { "capability" } ?: "capability"
            val corr = (args["correlation_id"] as? String)?.ifBlank { null }
            val out = ctx.bridge.sendIpcMessage(sender, recipient, topic, payload, corr)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                    "IPC_UNAVAILABLE",
                    "IPC bus unavailable in current runtime bridge."
                )
            CapabilityExecutionOutcome.Success(
                summary = "IPC #${out["seq"]} sent to '$recipient' ($topic)",
                data = out,
                mutated = true
            )
        }
    )

    private fun ipcPoll(): CapabilityDefinition = CapabilityDefinition(
        id = "ipc.poll",
        summary = "Poll or acknowledge reliable IPC envelopes on the bus",
        description = "Retrieves pending/delivered envelopes for a recipient/topic and optionally acknowledges an envelope ID.",
        category = "IPC",
        params = listOf(
            ParamSpec(name = "recipient", type = ParamType.STRING, description = "Filter by recipient", required = false),
            ParamSpec(name = "topic", type = ParamType.STRING, description = "Filter by topic", required = false),
            ParamSpec(name = "ack_id", type = ParamType.STRING, description = "Envelope ID to acknowledge", required = false),
            ParamSpec(name = "limit", type = ParamType.INTEGER, description = "Max envelopes to inspect", required = false, defaultValue = 20)
        ),
        annotations = CapabilityAnnotations(
            title = "Poll / ACK IPC Bus",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            toolLabel = "IPC Bus"
        ),
        returns = ReturnSchema(
            description = "Matched IPC envelopes and queue counts",
            fields = listOf(
                ReturnFieldSpec("pending", ParamType.INTEGER, "Pending count"),
                ReturnFieldSpec("dead_letter", ParamType.INTEGER, "Dead letter count"),
                ReturnFieldSpec("envelopes", ParamType.ARRAY, "Matched envelopes", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val recipient = (args["recipient"] as? String)?.ifBlank { null }
            val topic = (args["topic"] as? String)?.ifBlank { null }
            val ackId = (args["ack_id"] as? String)?.ifBlank { null }
            val limit = (args["limit"] as? Int) ?: 20
            val out = ctx.bridge.pollIpcMessages(recipient, topic, ackId, limit)
            CapabilityExecutionOutcome.Success(
                summary = "IPC poll: ${(out["envelopes"] as? List<*>)?.size ?: 0} matched · pending=${out["pending"] ?: 0}",
                data = out,
                mutated = ackId != null
            )
        }
    )

    private fun ipcStatus(): CapabilityDefinition = CapabilityDefinition(
        id = "ipc.status",
        summary = "Inspect reliable IPC bus queue counters and bound service state",
        description = "Returns pending, delivered, acknowledged, dead-letter counts and recent IPC envelopes.",
        category = "IPC",
        params = emptyList(),
        annotations = CapabilityAnnotations(
            title = "IPC Bus Status",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            toolLabel = "IPC Bus"
        ),
        returns = ReturnSchema(
            description = "IPC bus snapshot",
            fields = listOf(
                ReturnFieldSpec("total", ParamType.INTEGER, "Total retained envelopes"),
                ReturnFieldSpec("pending", ParamType.INTEGER, "Pending envelopes"),
                ReturnFieldSpec("acknowledged", ParamType.INTEGER, "Acknowledged envelopes"),
                ReturnFieldSpec("dead_letter", ParamType.INTEGER, "Dead-letter envelopes"),
                ReturnFieldSpec("bound_service_connected", ParamType.BOOLEAN, "Messenger service bound state")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, _ ->
            val st = ctx.bridge.ipcStatus()
            CapabilityExecutionOutcome.Success(
                summary = "IPC: total=${st["total"] ?: 0} pending=${st["pending"] ?: 0} ack=${st["acknowledged"] ?: 0} dead=${st["dead_letter"] ?: 0}",
                data = st,
                mutated = false
            )
        }
    )

    private fun hwStatus(): CapabilityDefinition = CapabilityDefinition(
        id = "hw.status",
        summary = "Read real Android hardware telemetry (battery, network, memory, storage, displays, input devices)",
        description = "Queries BatteryManager, PowerManager thermal state, ConnectivityManager, StatFs, MemoryInfo, DisplayManager, InputManager, and SensorManager.",
        category = "Hardware",
        params = emptyList(),
        annotations = CapabilityAnnotations(
            title = "Hardware Telemetry",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            toolLabel = "Hardware Monitor"
        ),
        returns = ReturnSchema(
            description = "Live device hardware telemetry",
            fields = listOf(
                ReturnFieldSpec("battery_pct", ParamType.INTEGER, "Battery percentage"),
                ReturnFieldSpec("network_transport", ParamType.STRING, "Active network transport"),
                ReturnFieldSpec("thermal_status", ParamType.STRING, "Thermal status label"),
                ReturnFieldSpec("ram_avail_mb", ParamType.INTEGER, "Available RAM (MB)"),
                ReturnFieldSpec("storage_free_mb", ParamType.INTEGER, "Free internal storage (MB)")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, _ ->
            val hw = ctx.bridge.hardwareTelemetry()
            CapabilityExecutionOutcome.Success(
                summary = "HW: bat=${hw["battery_pct"]}% net=${hw["network_transport"]} ram=${hw["ram_avail_mb"]}MB disk=${hw["storage_free_mb"]}MB",
                data = hw,
                mutated = false
            )
        }
    )

    private fun hwSensors(): CapabilityDefinition = CapabilityDefinition(
        id = "hw.sensors",
        summary = "Inspect hardware sensors and capture an on-demand live reading",
        description = "Enumerates physical device sensors via SensorManager and samples available environmental/motion sensors briefly.",
        category = "Hardware",
        params = emptyList(),
        annotations = CapabilityAnnotations(
            title = "Hardware Sensors",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            toolLabel = "Sensor Manager"
        ),
        returns = ReturnSchema(
            description = "Sensor inventory and brief sampled readings",
            fields = listOf(
                ReturnFieldSpec("sensors", ParamType.ARRAY, "Detected hardware sensors", itemType = ParamType.OBJECT),
                ReturnFieldSpec("live_samples", ParamType.OBJECT, "Live values by sensor axis")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, _ ->
            val out = ctx.bridge.sampleHardwareSensors()
            val count = (out["sensors"] as? List<*>)?.size ?: 0
            val sampled = (out["live_samples"] as? Map<*, *>)?.size ?: 0
            CapabilityExecutionOutcome.Success(
                summary = "Sensors: $count available ($sampled live sample(s))",
                data = out,
                mutated = false
            )
        }
    )

    private fun hwHaptics(): CapabilityDefinition = CapabilityDefinition(
        id = "hw.haptics",
        summary = "Trigger haptic vibration feedback on the device",
        description = "Uses Android Vibrator / VibratorManager with VIBRATE normal permission.",
        category = "Hardware",
        params = listOf(
            ParamSpec(
                name = "pattern",
                type = ParamType.STRING,
                description = "Haptic pattern (tick, confirm, double)",
                required = false,
                defaultValue = "tick",
                enumValues = listOf("tick", "confirm", "double")
            )
        ),
        annotations = CapabilityAnnotations(
            title = "Trigger Haptic Pulse",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            toolLabel = "Haptics"
        ),
        returns = ReturnSchema(
            description = "Haptic execution outcome",
            fields = listOf(
                ReturnFieldSpec("triggered", ParamType.BOOLEAN, "Whether vibrator hardware fired"),
                ReturnFieldSpec("pattern", ParamType.STRING, "Requested haptic pattern")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val pattern = (args["pattern"] as? String)?.ifBlank { "tick" } ?: "tick"
            val out = ctx.bridge.triggerHardwareHaptic(pattern)
            CapabilityExecutionOutcome.Success(
                summary = "Haptic '$pattern': triggered=${out["triggered"]}",
                data = out,
                mutated = false
            )
        }
    )

    private fun diagStatus(): CapabilityDefinition = CapabilityDefinition(
        id = "diag.status",
        summary = "Run non-destructive health diagnostics across storage, sandboxes, services, IPC, and crash journal",
        description = "Verifies JSON checksums/backups, scans for orphan temp/sandbox dirs, checks degraded services and IPC dead letters, and reports crash breadcrumbs.",
        category = "Diagnostics",
        params = emptyList(),
        annotations = CapabilityAnnotations(
            title = "System Diagnostics",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            toolLabel = "Diagnostics Engine"
        ),
        returns = ReturnSchema(
            description = "Full diagnostic health report",
            fields = listOf(
                ReturnFieldSpec("healthy", ParamType.BOOLEAN, "True when zero active faults detected"),
                ReturnFieldSpec("corrupt_files", ParamType.INTEGER, "Corrupt files count"),
                ReturnFieldSpec("orphan_sandbox_dirs", ParamType.INTEGER, "Orphaned sandbox folders"),
                ReturnFieldSpec("crash_breadcrumbs", ParamType.INTEGER, "Recorded crash breadcrumbs"),
                ReturnFieldSpec("issues", ParamType.ARRAY, "Detected issues", itemType = ParamType.STRING)
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, _ ->
            val report = ctx.bridge.diagnosticStatus()
            val ok = report["healthy"] == true
            val issueCount = (report["issues"] as? List<*>)?.size ?: 0
            CapabilityExecutionOutcome.Success(
                summary = if (ok) "Diagnostics: ALL HEALTHY (0 issues)" else "Diagnostics: $issueCount issue(s) detected",
                data = report,
                mutated = false
            )
        }
    )

    private fun diagRecover(): CapabilityDefinition = CapabilityDefinition(
        id = "diag.recover",
        summary = "Perform automated recovery across corrupt stores, orphan sandboxes, IPC dead-letters, and services",
        description = "Repairs damaged JSON from .bak shadow copies, cleans orphan .tmp and proc_* folders, sweeps expired IPC envelopes, fixes stale daemon flags, and restarts degraded services.",
        category = "Diagnostics",
        params = emptyList(),
        annotations = CapabilityAnnotations(
            title = "Auto-Recover System",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            toolLabel = "Recovery Engine"
        ),
        returns = ReturnSchema(
            description = "Recovery execution summary",
            fields = listOf(
                ReturnFieldSpec("recovered_files_from_backup", ParamType.INTEGER, "Files restored from .bak"),
                ReturnFieldSpec("orphan_temp_cleaned", ParamType.INTEGER, "Orphan .tmp files deleted"),
                ReturnFieldSpec("orphan_sandboxes_reaped", ParamType.INTEGER, "Orphan proc_* sandboxes deleted"),
                ReturnFieldSpec("services_restarted", ParamType.INTEGER, "Degraded services restarted"),
                ReturnFieldSpec("post_check_healthy", ParamType.BOOLEAN, "Post-recovery health status")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, _ ->
            val out = ctx.bridge.performAutoRecovery()
            CapabilityExecutionOutcome.Success(
                summary = (out["summary"] as? String) ?: "Auto-recovery completed",
                data = out,
                mutated = true
            )
        }
    )
}
