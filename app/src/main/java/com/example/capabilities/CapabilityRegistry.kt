package com.example.capabilities

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/**
 * Single source of truth for all Luna.OsX capabilities.
 *
 * Every registered capability defines:
 *   - params        (typed parameter schema + defaults)
 *   - annotations   (MCP behavioral hints, risk classification, approval gate metadata)
 *   - returns       (structured output contract)
 *   - preconditions (machine-verified runtime invariants evaluated before execution)
 *
 * All runtime surfaces (Applications, Terminal/CLI `app cap ...`, Director Internal Harness,
 * External Agents / MCP `tools/list` & `tools/call`, and Background Workers)
 * read and execute exclusively through this registry and publish to the shared event bus.
 */
object CapabilityRegistry {

    private val eventSeq = AtomicLong(0L)
    private val _eventsFlow = MutableStateFlow<List<CapabilityInvocationEvent>>(emptyList())
    val eventsFlow: StateFlow<List<CapabilityInvocationEvent>> = _eventsFlow.asStateFlow()

    private val definitions: List<CapabilityDefinition> by lazy { BuiltinCapabilities.createAll() }
    private val byId: Map<String, CapabilityDefinition> by lazy { definitions.associateBy { it.id } }

    fun all(): List<CapabilityDefinition> = definitions

    fun ids(): List<String> = definitions.map { it.id }

    fun get(id: String): CapabilityDefinition? = byId[id]

    fun recentEvents(limit: Int = 50, channel: CapabilityChannel? = null): List<CapabilityInvocationEvent> {
        val cur = _eventsFlow.value
        val filtered = if (channel == null) cur else cur.filter { it.channel == channel }
        return filtered.take(limit.coerceIn(1, 200))
    }

    fun clearEvents() {
        _eventsFlow.value = emptyList()
    }

    private fun recordEvent(
        capabilityId: String,
        channel: CapabilityChannel,
        result: CapabilityResult,
        durationMs: Long,
        args: Map<String, Any?>
    ): CapabilityResult {
        val argsSummary = args.entries.take(3).joinToString(", ") { (k, v) ->
            val txt = v?.toString().orEmpty().replace('\n', ' ')
            "$k=${if (txt.length > 28) txt.take(28) + "…" else txt}"
        }
        val ev = CapabilityInvocationEvent(
            id = "cev_${eventSeq.incrementAndGet()}",
            timestampMs = System.currentTimeMillis(),
            capabilityId = capabilityId,
            channel = channel,
            ok = result.ok,
            mutated = result.mutated,
            durationMs = durationMs.coerceAtLeast(0L),
            summary = result.summary,
            errorCode = result.errorCode,
            argsSummary = argsSummary
        )
        synchronized(_eventsFlow) {
            _eventsFlow.value = (listOf(ev) + _eventsFlow.value).take(200)
        }
        return result
    }

    fun listSummaryJson(): JSONObject = JSONObject().apply {
        put("source_of_truth", "capabilities/")
        put("count", definitions.size)
        put(
            "capabilities",
            JSONArray().apply {
                definitions.forEach { put(it.toDescriptorJson()) }
            }
        )
    }

    sealed interface CanonicalArgsResolution {
        data class Valid(
            val definition: CapabilityDefinition,
            val normalizedArgs: Map<String, Any?>
        ) : CanonicalArgsResolution

        data class Invalid(
            val errorCode: String,
            val reason: String
        ) : CanonicalArgsResolution
    }

    /**
     * Single canonical capability & argument resolution strategy used across planning,
     * grant minting, pre-execution authorization checks, and runtime invocation.
     */
    fun resolveCanonicalArgs(
        capabilityId: String,
        rawArgs: Map<String, Any?>
    ): CanonicalArgsResolution {
        val cleanId = capabilityId.trim()
        val def = byId[cleanId]
            ?: return CanonicalArgsResolution.Invalid(
                errorCode = "UNKNOWN_CAPABILITY",
                reason = "Capability '$capabilityId' is not registered. Run 'app cap --list' to inspect valid IDs."
            )
        val (normalized, validationError) = normalizeAndValidateArgs(def, rawArgs)
        if (validationError != null) {
            return CanonicalArgsResolution.Invalid(
                errorCode = "INVALID_PARAMS",
                reason = validationError
            )
        }
        return CanonicalArgsResolution.Valid(def, normalized)
    }

    /**
     * Coerces raw arguments from any consumer (Applications, CLI flags, MCP JSON arguments,
     * Internal Harness map, Background Workers), fills declared defaults, validates required fields
     * and enum constraints, evaluates all declared preconditions, invokes the capability executor,
     * and records an audit event onto the shared capability bus.
     */
    suspend fun invoke(
        capabilityId: String,
        rawArgs: Map<String, Any?>,
        context: CapabilityInvocationContext
    ): CapabilityResult {
        val startMs = System.currentTimeMillis()
        val resolution = resolveCanonicalArgs(capabilityId, rawArgs)
        if (resolution is CanonicalArgsResolution.Invalid) {
            val res = CapabilityResult(
                ok = false,
                capabilityId = capabilityId.trim(),
                summary = if (resolution.errorCode == "UNKNOWN_CAPABILITY") "Unknown capability: $capabilityId" else resolution.reason,
                errorCode = resolution.errorCode,
                errorMessage = resolution.reason
            )
            return recordEvent(capabilityId.trim(), context.channel, res, System.currentTimeMillis() - startMs, rawArgs)
        }
        val (def, normalized) = resolution as CanonicalArgsResolution.Valid

        val authDecision = com.example.os.UnifiedAuthorizationAuthority.authorize(def, normalized, context)
        if (!authDecision.allowed) {
            val res = CapabilityResult(
                ok = false,
                capabilityId = def.id,
                summary = authDecision.reason ?: "Authorization denied (${authDecision.errorCode ?: "UNAUTHORIZED"})",
                errorCode = authDecision.errorCode ?: "UNAUTHORIZED",
                errorMessage = authDecision.reason ?: "Authorization denied for '${def.id}'."
            )
            return recordEvent(def.id, context.channel, res, System.currentTimeMillis() - startMs, normalized)
        }

        // Enforce all declared preconditions before running executor
        for (rule in def.preconditions) {
            val failureReason = runCatching { rule.check(context, normalized) }
                .getOrElse { ex -> ex.localizedMessage ?: "Precondition check crashed" }
            if (failureReason != null) {
                val res = CapabilityResult(
                    ok = false,
                    capabilityId = def.id,
                    summary = "Precondition '${rule.id}' failed: $failureReason",
                    errorCode = "PRECONDITION_FAILED",
                    errorMessage = failureReason,
                    failedPrecondition = rule.id
                )
                return recordEvent(def.id, context.channel, res, System.currentTimeMillis() - startMs, normalized)
            }
        }

        val outcomeResult = try {
            when (val outcome = def.executor(context, normalized)) {
                is CapabilityExecutionOutcome.Success -> CapabilityResult(
                    ok = true,
                    capabilityId = def.id,
                    summary = outcome.summary,
                    data = outcome.data,
                    warnings = outcome.warnings,
                    mutated = outcome.mutated
                )
                is CapabilityExecutionOutcome.Failure -> CapabilityResult(
                    ok = false,
                    capabilityId = def.id,
                    summary = outcome.message,
                    errorCode = outcome.errorCode,
                    errorMessage = outcome.message,
                    failedPrecondition = outcome.failedPrecondition
                )
            }
        } catch (e: Exception) {
            CapabilityResult(
                ok = false,
                capabilityId = def.id,
                summary = e.localizedMessage ?: "Capability execution failed",
                errorCode = "EXECUTION_ERROR",
                errorMessage = e.localizedMessage ?: e.javaClass.simpleName
            )
        }
        return recordEvent(def.id, context.channel, outcomeResult, System.currentTimeMillis() - startMs, normalized)
    }

    fun normalizeAndValidateArgs(
        def: CapabilityDefinition,
        rawArgs: Map<String, Any?>
    ): Pair<Map<String, Any?>, String?> {
        val out = linkedMapOf<String, Any?>()
        val declaredNames = def.params.map { it.name }.toSet()

        rawArgs.keys.firstOrNull { it !in declaredNames }?.let { extra ->
            return emptyMap<String, Any?>() to "Unknown parameter '$extra' for capability '${def.id}'."
        }

        for (spec in def.params) {
            val hasRaw = rawArgs.containsKey(spec.name) && rawArgs[spec.name] != null
            val rawValue = if (hasRaw) rawArgs[spec.name] else spec.defaultValue

            if (rawValue == null) {
                if (spec.required) {
                    return emptyMap<String, Any?>() to "Missing required parameter '${spec.name}' for '${def.id}'."
                }
                continue
            }

            val coerced = coerceValue(spec, rawValue)
                ?: return emptyMap<String, Any?>() to "Parameter '${spec.name}' expected ${spec.type.jsonSchemaType}, got '${rawValue}'."

            if (spec.enumValues.isNotEmpty()) {
                val asStr = coerced.toString()
                if (spec.enumValues.none { it.equals(asStr, ignoreCase = false) }) {
                    return emptyMap<String, Any?>() to "Parameter '${spec.name}' must be one of ${spec.enumValues.joinToString(", ")} (got '$asStr')."
                }
            }

            out[spec.name] = coerced
        }

        return out to null
    }

    private fun coerceValue(spec: ParamSpec, raw: Any): Any? = when (spec.type) {
        ParamType.STRING -> raw.toString()
        ParamType.BOOLEAN -> when (raw) {
            is Boolean -> raw
            is String -> when (raw.trim().lowercase()) {
                "true", "1", "yes", "on" -> true
                "false", "0", "no", "off" -> false
                else -> null
            }
            is Number -> raw.toInt() != 0
            else -> null
        }
        ParamType.INTEGER -> when (raw) {
            is Int -> raw
            is Long -> raw.toInt()
            is Number -> raw.toInt()
            is String -> raw.trim().toIntOrNull()
            else -> null
        }
        ParamType.NUMBER -> when (raw) {
            is Number -> raw.toDouble()
            is String -> raw.trim().toDoubleOrNull()
            else -> null
        }
        ParamType.ARRAY -> when (raw) {
            is List<*> -> raw
            is JSONArray -> unwrapJsonValue(raw)
            is String -> runCatching {
                val trimmed = raw.trim()
                if (trimmed.startsWith("[")) unwrapJsonValue(JSONArray(trimmed))
                else trimmed.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            }.getOrNull()
            else -> null
        }
        ParamType.OBJECT -> when (raw) {
            is Map<*, *> -> raw
            is JSONObject -> unwrapJsonValue(raw)
            is String -> runCatching { unwrapJsonValue(JSONObject(raw)) }.getOrNull()
            else -> null
        }
    }
}
