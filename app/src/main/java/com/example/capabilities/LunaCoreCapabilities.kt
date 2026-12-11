package com.example.capabilities

import com.example.domain.SpecialistAgentRole

/**
 * Unified `core.*` capability definitions exposing Luna's advanced reasoning,
 * bounded resource collection, and 7-specialist multi-agent orchestration across
 * Luna UI, CLI, MCP JSON-RPC, Autonomous Director, and unattended orders.
 */
object LunaCoreCapabilities {

    fun createAll(): List<CapabilityDefinition> = listOf(
        coreCollectResources(),
        coreReason(),
        coreDelegateAgent(),
        coreExecuteObjective(),
        coreResumeObjective(),
        coreExplain(),
        coreAgentStatus()
    )

    private fun coreCollectResources(): CapabilityDefinition = CapabilityDefinition(
        id = "core.collect_resources",
        summary = "Collect bounded workspace files, external device inventories, mail, and OS telemetry",
        description = "Gathers a bounded context snapshot across Workspace VFS files/excerpts, connected USB-C & local external mounts, mail summary, device state, hardware, system services, diagnostics, IPC, and sandboxed processes.",
        category = "Luna",
        params = listOf(
            ParamSpec("query", ParamType.STRING, "Optional search/relevance focus query", required = false, defaultValue = ""),
            ParamSpec("max_files_scanned", ParamType.INTEGER, "Max workspace files to sample (clamped 1..80)", required = false, defaultValue = 40),
            ParamSpec("max_bytes_per_read", ParamType.INTEGER, "Max bytes sampled per file (clamped 1024..262144)", required = false, defaultValue = 65536),
            ParamSpec("include_external", ParamType.BOOLEAN, "Sample external device root listings", required = false, defaultValue = true)
        ),
        annotations = CapabilityAnnotations(
            title = "Collect Luna Resources",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Luna"
        ),
        returns = ReturnSchema(
            description = "Bounded multi-source resource bundle",
            fields = listOf(
                ReturnFieldSpec("workspace_files_count", ParamType.INTEGER, "Total workspace files"),
                ReturnFieldSpec("sampled_file_count", ParamType.INTEGER, "Files sampled within bounds"),
                ReturnFieldSpec("external_device_count", ParamType.INTEGER, "External devices inspected"),
                ReturnFieldSpec("total_resource_signals", ParamType.INTEGER, "Aggregated resource signal count"),
                ReturnFieldSpec("diagnostics_healthy", ParamType.BOOLEAN, "Kernel diagnostics health flag")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val query = (args["query"] as? String).orEmpty()
            val res = ctx.bridge.coreCollectResources(query, args)
            CapabilityExecutionOutcome.Success(
                summary = "Collected ${res["total_resource_signals"] ?: 0} signals (${res["sampled_file_count"] ?: 0} files, ${res["external_device_count"] ?: 0} external mounts)",
                data = res,
                mutated = false
            )
        }
    )

    private fun coreReason(): CapabilityDefinition = CapabilityDefinition(
        id = "core.reason",
        summary = "Run structured multi-hypothesis reasoning and specialist agent decomposition for a goal",
        description = "Evaluates competing strategies, checks preconditions and parameter bounds, computes confidence scoring, and produces a dependency-ordered specialist squad plan.",
        category = "Luna",
        params = listOf(
            ParamSpec("goal", ParamType.STRING, "Objective or problem statement to analyze", required = true),
            ParamSpec("max_sub_steps", ParamType.INTEGER, "Max specialist sub-steps (clamped 1..16)", required = false, defaultValue = 12),
            ParamSpec("allow_external_write", ParamType.BOOLEAN, "Permit external storage writes if needed", required = false, defaultValue = true),
            ParamSpec("allow_external_comms", ParamType.BOOLEAN, "Permit external communication steps", required = false, defaultValue = false),
            ParamSpec("allow_destructive", ParamType.BOOLEAN, "Permit destructive deletion steps", required = false, defaultValue = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Luna Multi-Stage Reasoning",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Luna"
        ),
        returns = ReturnSchema(
            description = "Structured hypotheses, selected strategy, confidence, and specialist plan",
            fields = listOf(
                ReturnFieldSpec("selected_strategy", ParamType.STRING, "Winning strategy hypothesis"),
                ReturnFieldSpec("confidence", ParamType.NUMBER, "Confidence score 0.0..1.0"),
                ReturnFieldSpec("step_count", ParamType.INTEGER, "Planned specialist sub-steps"),
                ReturnFieldSpec("hypotheses", ParamType.ARRAY, "Evaluated competing strategies", itemType = ParamType.OBJECT),
                ReturnFieldSpec("assignments", ParamType.ARRAY, "Ordered specialist assignments", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = listOf(
            PreconditionRule("reason_goal_required", "Parameter 'goal' cannot be blank.") { _, args ->
                if ((args["goal"] as? String).isNullOrBlank()) "Parameter 'goal' cannot be blank." else null
            }
        ),
        executor = { ctx, args ->
            val goal = (args["goal"] as String).trim()
            val res = ctx.bridge.coreReason(goal, args)
            CapabilityExecutionOutcome.Success(
                summary = "Reasoned '${res["selected_strategy"]}' (confidence=${res["confidence"]}, steps=${res["step_count"]})",
                data = res,
                mutated = false
            )
        }
    )

    private fun coreDelegateAgent(): CapabilityDefinition = CapabilityDefinition(
        id = "core.delegate_agent",
        summary = "Delegate a focused sub-task to one of Luna's 7 specialist agents within bounded parameters",
        description = "Dispatches a task to Researcher, Reasoner, Coder Engineer, Office Producer, External Bridge, System Ops, or Communications within role-scoped capability and safety bounds.",
        category = "Luna",
        params = listOf(
            ParamSpec(
                name = "role",
                type = ParamType.STRING,
                description = "Specialist agent role",
                required = true,
                enumValues = SpecialistAgentRole.entries.map { it.wire }
            ),
            ParamSpec("task", ParamType.STRING, "Sub-task instruction for the specialist agent", required = true),
            ParamSpec("capability_id", ParamType.STRING, "Optional specific registered capability ID to invoke", required = false, defaultValue = ""),
            ParamSpec("capability_args", ParamType.OBJECT, "Optional JSON object arguments for the capability", required = false, defaultValue = emptyMap<String, Any?>()),
            ParamSpec("idempotency_key", ParamType.STRING, "Optional deduplication key preventing duplicate side effects on retry", required = false, defaultValue = ""),
            ParamSpec("allow_external_write", ParamType.BOOLEAN, "Permit external storage writes", required = false, defaultValue = true),
            ParamSpec("allow_external_comms", ParamType.BOOLEAN, "Permit external communications", required = false, defaultValue = false),
            ParamSpec("allow_destructive", ParamType.BOOLEAN, "Permit destructive operations", required = false, defaultValue = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Delegate to Specialist Agent",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = false,
            permissionReasonTemplate = "Delegate sub-task to Luna specialist '{role}'.",
            toolLabel = "Luna"
        ),
        returns = ReturnSchema(
            description = "Specialist execution report with accountability",
            fields = listOf(
                ReturnFieldSpec("role", ParamType.STRING, "Specialist role wire name"),
                ReturnFieldSpec("capability_id", ParamType.STRING, "Invoked capability ID"),
                ReturnFieldSpec("ok", ParamType.BOOLEAN, "Execution status"),
                ReturnFieldSpec("deduplicated", ParamType.BOOLEAN, "True if skipped as duplicate side effect", required = false),
                ReturnFieldSpec("idempotency_key", ParamType.STRING, "Idempotency key if supplied", required = false),
                ReturnFieldSpec("summary", ParamType.STRING, "Human-readable execution outcome"),
                ReturnFieldSpec("accountability", ParamType.OBJECT, "7-field action accountability record", required = false)
            )
        ),
        preconditions = listOf(
            PreconditionRule("delegate_role_required", "Parameter 'role' cannot be blank.") { _, args ->
                if ((args["role"] as? String).isNullOrBlank()) "Parameter 'role' cannot be blank." else null
            },
            PreconditionRule("delegate_task_required", "Parameter 'task' cannot be blank.") { _, args ->
                if ((args["task"] as? String).isNullOrBlank()) "Parameter 'task' cannot be blank." else null
            }
        ),
        executor = { ctx, args ->
            val role = (args["role"] as String).trim()
            val task = (args["task"] as String).trim()
            val capId = (args["capability_id"] as? String)?.trim()?.ifBlank { null }
            @Suppress("UNCHECKED_CAST")
            val capArgs = (args["capability_args"] as? Map<String, Any?>) ?: emptyMap()
            val res = ctx.bridge.coreDelegateAgent(role, task, capId, capArgs, args, ctx.channel)
            if (res["ok"] == true) {
                CapabilityExecutionOutcome.Success(
                    summary = "[${res["role"]}] ${res["summary"]}",
                    data = res,
                    mutated = res["mutated"] == true
                )
            } else {
                CapabilityExecutionOutcome.Failure(
                    errorCode = (res["error_code"] as? String) ?: if (res["blocked_by_policy"] == true) "POLICY_BLOCKED" else "AGENT_DELEGATION_FAILED",
                    message = (res["error_message"] as? String) ?: (res["summary"] as? String) ?: "Agent delegation failed"
                )
            }
        }
    )

    private fun coreExecuteObjective(): CapabilityDefinition = CapabilityDefinition(
        id = "core.execute_objective",
        summary = "Autonomously complete a full objective by orchestrating all Luna specialist agents within reasonable bounds",
        description = "Runs the full Luna loop (collect resources -> multi-hypothesis reasoning -> specialist squad execution -> verify & recover -> deliverable synthesis) while enforcing parameter caps and approval boundaries.",
        category = "Luna",
        params = listOf(
            ParamSpec("objective", ParamType.STRING, "High-level user objective for Luna to complete", required = true),
            ParamSpec("objective_id", ParamType.STRING, "Optional checkpoint/objective ID (resumes existing checkpoint if present)", required = false, defaultValue = ""),
            ParamSpec("max_sub_steps", ParamType.INTEGER, "Max sub-steps (clamped 1..16)", required = false, defaultValue = 12),
            ParamSpec("max_rounds", ParamType.INTEGER, "Max execution/recovery rounds (clamped 1..6)", required = false, defaultValue = 4),
            ParamSpec("max_files_scanned", ParamType.INTEGER, "Max workspace files scanned (clamped 1..80)", required = false, defaultValue = 40),
            ParamSpec("max_external_writes", ParamType.INTEGER, "Max external device writes (clamped 0..8)", required = false, defaultValue = 4),
            ParamSpec("allow_external_write", ParamType.BOOLEAN, "Permit external storage writes", required = false, defaultValue = true),
            ParamSpec("allow_external_comms", ParamType.BOOLEAN, "Permit outbound mail/sharing", required = false, defaultValue = false),
            ParamSpec("allow_destructive", ParamType.BOOLEAN, "Permit destructive delete operations", required = false, defaultValue = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Execute Luna Objective",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = false,
            permissionReasonTemplate = "Orchestrate Luna specialists to complete objective within bounded parameters.",
            toolLabel = "Luna"
        ),
        returns = ReturnSchema(
            description = "End-to-end Luna orchestration report with checkpoint & accountability",
            fields = listOf(
                ReturnFieldSpec("ok", ParamType.BOOLEAN, "True if non-blocked steps succeeded"),
                ReturnFieldSpec("objective_id", ParamType.STRING, "Durable objective checkpoint ID"),
                ReturnFieldSpec("status", ParamType.STRING, "Objective lifecycle status (completed, partial, interrupted, awaiting_approval)"),
                ReturnFieldSpec("summary", ParamType.STRING, "Outcome overview"),
                ReturnFieldSpec("agents_engaged", ParamType.ARRAY, "Specialist roles utilized", itemType = ParamType.STRING),
                ReturnFieldSpec("steps_executed", ParamType.INTEGER, "Sub-steps attempted"),
                ReturnFieldSpec("escalation_required", ParamType.BOOLEAN, "True if gated actions require user approval"),
                ReturnFieldSpec("unfinished_count", ParamType.INTEGER, "Remaining unfinished steps count"),
                ReturnFieldSpec("deliverable_path", ParamType.STRING, "Synthesized deliverable path", required = false)
            )
        ),
        preconditions = listOf(
            PreconditionRule("objective_required", "Parameter 'objective' cannot be blank.") { _, args ->
                if ((args["objective"] as? String).isNullOrBlank()) "Parameter 'objective' cannot be blank." else null
            }
        ),
        executor = { ctx, args ->
            val objective = (args["objective"] as String).trim()
            val res = ctx.bridge.coreExecuteObjective(objective, args, ctx.channel)
            if (res["ok"] == true) {
                CapabilityExecutionOutcome.Success(
                    summary = (res["summary"] as? String) ?: "Completed Luna objective",
                    data = res,
                    mutated = res["mutated"] == true
                )
            } else {
                CapabilityExecutionOutcome.Failure(
                    errorCode = "OBJECTIVE_PARTIAL_FAILURE",
                    message = (res["summary"] as? String) ?: "Objective encountered unrecovered errors"
                )
            }
        }
    )

    private fun coreResumeObjective(): CapabilityDefinition = CapabilityDefinition(
        id = "core.resume_objective",
        summary = "Resume an interrupted or partial Luna objective checkpoint without repeating completed actions",
        description = "Loads a saved objective checkpoint from Luna's durable execution ledger, skips already-completed specialist steps cleanly via idempotency keys, executes only remaining unfinished steps, and returns updated accountability.",
        category = "Luna",
        params = listOf(
            ParamSpec("objective_id", ParamType.STRING, "Optional objective ID to resume (defaults to latest unfinished objective)", required = false, defaultValue = ""),
            ParamSpec("max_sub_steps", ParamType.INTEGER, "Optional override for max sub-steps (1..16)", required = false, defaultValue = 12),
            ParamSpec("max_rounds", ParamType.INTEGER, "Optional override for max rounds (1..6)", required = false, defaultValue = 4),
            ParamSpec("allow_external_write", ParamType.BOOLEAN, "Permit external storage writes", required = false, defaultValue = true),
            ParamSpec("allow_external_comms", ParamType.BOOLEAN, "Permit outbound mail/sharing", required = false, defaultValue = false),
            ParamSpec("allow_destructive", ParamType.BOOLEAN, "Permit destructive delete operations", required = false, defaultValue = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Resume Luna Objective",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = false,
            permissionReasonTemplate = "Resume interrupted Luna objective checkpoint without repeating completed actions.",
            toolLabel = "Luna"
        ),
        returns = ReturnSchema(
            description = "Resumed objective execution outcome and remaining unfinished count",
            fields = listOf(
                ReturnFieldSpec("ok", ParamType.BOOLEAN, "True if remaining steps succeeded"),
                ReturnFieldSpec("objective_id", ParamType.STRING, "Resumed objective checkpoint ID"),
                ReturnFieldSpec("status", ParamType.STRING, "Final objective status"),
                ReturnFieldSpec("resumed", ParamType.BOOLEAN, "Always true when resuming from checkpoint"),
                ReturnFieldSpec("skipped_completed_steps", ParamType.ARRAY, "Step indices skipped because already completed", itemType = ParamType.INTEGER),
                ReturnFieldSpec("unfinished_count", ParamType.INTEGER, "Count of still-unfinished steps"),
                ReturnFieldSpec("summary", ParamType.STRING, "Human-readable resume summary")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val objId = (args["objective_id"] as? String)?.trim()?.ifBlank { null }
            val res = ctx.bridge.coreResumeObjective(objId, args, ctx.channel)
            if (res["status"] == "not_found") {
                CapabilityExecutionOutcome.Failure(
                    errorCode = "CHECKPOINT_NOT_FOUND",
                    message = (res["summary"] as? String) ?: "No objective checkpoint available to resume."
                )
            } else if (res["ok"] == true) {
                CapabilityExecutionOutcome.Success(
                    summary = (res["summary"] as? String) ?: "Resumed Luna objective",
                    data = res,
                    mutated = res["mutated"] == true
                )
            } else {
                CapabilityExecutionOutcome.Failure(
                    errorCode = "RESUME_PARTIAL_FAILURE",
                    message = (res["summary"] as? String) ?: "Resumed objective still has unfinished steps"
                )
            }
        }
    )

    private fun coreExplain(): CapabilityDefinition = CapabilityDefinition(
        id = "core.explain",
        summary = "Explain and account for every action Luna took, who performed it, authorization, verification, and unfinished work",
        description = "Returns the structured 7-dimension audit trail for a specific objective or recent actions: initiating objective, specialist performer, resources accessed, authorization basis, state changes, verification result, and remaining unfinished work.",
        category = "Luna",
        params = listOf(
            ParamSpec("objective_id", ParamType.STRING, "Optional objective ID to explain (defaults to latest objective/actions)", required = false, defaultValue = ""),
            ParamSpec("limit", ParamType.INTEGER, "Max action records returned (1..100)", required = false, defaultValue = 20)
        ),
        annotations = CapabilityAnnotations(
            title = "Explain Luna Actions",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Luna"
        ),
        returns = ReturnSchema(
            description = "Full 7-dimension Luna action accountability report",
            fields = listOf(
                ReturnFieldSpec("objective_id", ParamType.STRING, "Objective ID covered"),
                ReturnFieldSpec("objective", ParamType.STRING, "Initiating objective text"),
                ReturnFieldSpec("status", ParamType.STRING, "Objective status"),
                ReturnFieldSpec("action_count", ParamType.INTEGER, "Number of accounted action records"),
                ReturnFieldSpec("unfinished_count", ParamType.INTEGER, "Remaining unfinished steps"),
                ReturnFieldSpec("actions", ParamType.ARRAY, "Detailed action accountability records", itemType = ParamType.OBJECT),
                ReturnFieldSpec("unfinished_steps", ParamType.ARRAY, "Remaining unfinished step descriptors", itemType = ParamType.OBJECT),
                ReturnFieldSpec("accountability_text", ParamType.STRING, "Formatted human-readable 7-part explanation")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val objId = (args["objective_id"] as? String)?.trim()?.ifBlank { null }
            val limit = ((args["limit"] as? Number)?.toInt() ?: 20).coerceIn(1, 100)
            val res = ctx.bridge.coreExplainActions(objId, limit)
            CapabilityExecutionOutcome.Success(
                summary = "Accounted for ${res["action_count"] ?: 0} action(s), unfinished=${res["unfinished_count"] ?: 0} (status=${res["status"]})",
                data = res,
                mutated = false
            )
        }
    )

    private fun coreAgentStatus(): CapabilityDefinition = CapabilityDefinition(
        id = "core.agent_status",
        summary = "Inspect Luna's 7 specialist agents, allowed capabilities, and default parameter bounds",
        description = "Lists all specialist agents at Luna's disposal alongside their permitted capability sets and operating bounds.",
        category = "Luna",
        params = emptyList(),
        annotations = CapabilityAnnotations(
            title = "Inspect Luna Agents",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Luna"
        ),
        returns = ReturnSchema(
            description = "Specialist roster and operating parameter envelope",
            fields = listOf(
                ReturnFieldSpec("agent_count", ParamType.INTEGER, "Total specialist agents"),
                ReturnFieldSpec("default_bounds", ParamType.OBJECT, "Default parameter bounds"),
                ReturnFieldSpec("agents", ParamType.ARRAY, "Specialist agent descriptors", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, _ ->
            val res = ctx.bridge.coreAgentStatus()
            CapabilityExecutionOutcome.Success(
                summary = "Luna Squad ready (${res["agent_count"] ?: 7} specialists available)",
                data = res,
                mutated = false
            )
        }
    )
}
