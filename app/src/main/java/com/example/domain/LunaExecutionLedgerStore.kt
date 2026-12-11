package com.example.domain

import com.example.data.persistence.AtomicFileStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Full 7-dimension accountability record for every action Luna delegates or executes:
 * 1. Initiating objective (`initiatingObjectiveId`, `initiatingObjective`)
 * 2. Specialist performer (`specialistRole`, `specialistLabel`, `capabilityId`)
 * 3. Resources accessed (`resourcesAccessed`)
 * 4. Authorization basis (`authorizationCategory`, `authorizationPermitted`, `authorizationBasis`, `authorizationChannel`)
 * 5. State changes (`mutated`, `changesSummary`, `changedArtifacts`, `sha256`)
 * 6. Verification outcome (`verified`, `verificationDetail`)
 * 7. Unfinished work (`unfinishedAtRecord`)
 */
data class LunaActionAccountRecord(
    val actionId: String,
    val stepIndex: Int,
    val initiatingObjectiveId: String,
    val initiatingObjective: String,
    val specialistRole: String,
    val specialistLabel: String,
    val capabilityId: String,
    val resourcesAccessed: List<String>,
    val authorizationCategory: String,
    val authorizationPermitted: Boolean,
    val authorizationBasis: String,
    val authorizationChannel: String,
    val mutated: Boolean,
    val changesSummary: String,
    val changedArtifacts: List<String>,
    val sha256: String? = null,
    val verified: Boolean,
    val verificationDetail: String,
    val unfinishedAtRecord: List<String> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis()
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "action_id" to actionId,
        "step_index" to stepIndex,
        "initiating_objective_id" to initiatingObjectiveId,
        "initiating_objective" to initiatingObjective,
        "specialist_role" to specialistRole,
        "specialist_label" to specialistLabel,
        "capability_id" to capabilityId,
        "resources_accessed" to resourcesAccessed,
        "authorization" to mapOf(
            "category" to authorizationCategory,
            "permitted" to authorizationPermitted,
            "basis" to authorizationBasis,
            "channel" to authorizationChannel
        ),
        "mutated" to mutated,
        "changes_summary" to changesSummary,
        "changed_artifacts" to changedArtifacts,
        "sha256" to sha256,
        "verified" to verified,
        "verification_detail" to verificationDetail,
        "unfinished_at_record" to unfinishedAtRecord,
        "timestamp_ms" to timestampMs
    )

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("action_id", actionId)
        put("step_index", stepIndex)
        put("initiating_objective_id", initiatingObjectiveId)
        put("initiating_objective", initiatingObjective)
        put("specialist_role", specialistRole)
        put("specialist_label", specialistLabel)
        put("capability_id", capabilityId)
        put("resources_accessed", JSONArray(resourcesAccessed))
        put("authorization_category", authorizationCategory)
        put("authorization_permitted", authorizationPermitted)
        put("authorization_basis", authorizationBasis)
        put("authorization_channel", authorizationChannel)
        put("mutated", mutated)
        put("changes_summary", changesSummary)
        put("changed_artifacts", JSONArray(changedArtifacts))
        if (sha256 != null) put("sha256", sha256)
        put("verified", verified)
        put("verification_detail", verificationDetail)
        put("unfinished_at_record", JSONArray(unfinishedAtRecord))
        put("timestamp_ms", timestampMs)
    }

    fun toNaturalExplanation(): String = buildString {
        appendLine("• Action #$stepIndex [$capabilityId]")
        appendLine("  1) Objective: \"$initiatingObjective\" (id=$initiatingObjectiveId)")
        appendLine("  2) Specialist: $specialistLabel ($specialistRole)")
        appendLine("  3) Resources Accessed: ${if (resourcesAccessed.isEmpty()) "none" else resourcesAccessed.joinToString(", ")}")
        appendLine("  4) Authorization: permitted=$authorizationPermitted [$authorizationCategory via $authorizationChannel] — $authorizationBasis")
        appendLine("  5) Changed: mutated=$mutated — $changesSummary${if (changedArtifacts.isNotEmpty()) " [artifacts=${changedArtifacts.joinToString(", ")}]" else ""}${if (!sha256.isNullOrBlank()) " (sha256=${sha256.take(12)})" else ""}")
        appendLine("  6) Verified: $verified — $verificationDetail")
        appendLine("  7) Unfinished After Step: ${if (unfinishedAtRecord.isEmpty()) "None" else unfinishedAtRecord.joinToString("; ")}")
    }.trimEnd()

    companion object {
        fun fromJsonObject(obj: JSONObject): LunaActionAccountRecord = LunaActionAccountRecord(
            actionId = obj.optString("action_id", ""),
            stepIndex = obj.optInt("step_index", 1),
            initiatingObjectiveId = obj.optString("initiating_objective_id", ""),
            initiatingObjective = obj.optString("initiating_objective", ""),
            specialistRole = obj.optString("specialist_role", ""),
            specialistLabel = obj.optString("specialist_label", ""),
            capabilityId = obj.optString("capability_id", ""),
            resourcesAccessed = jsonArrayToStringList(obj.optJSONArray("resources_accessed")),
            authorizationCategory = obj.optString("authorization_category", "safe_local"),
            authorizationPermitted = obj.optBoolean("authorization_permitted", false),
            authorizationBasis = obj.optString("authorization_basis", ""),
            authorizationChannel = obj.optString("authorization_channel", "internal_harness"),
            mutated = obj.optBoolean("mutated", false),
            changesSummary = obj.optString("changes_summary", ""),
            changedArtifacts = jsonArrayToStringList(obj.optJSONArray("changed_artifacts")),
            sha256 = obj.optString("sha256", "").ifBlank { null },
            verified = obj.optBoolean("verified", false),
            verificationDetail = obj.optString("verification_detail", ""),
            unfinishedAtRecord = jsonArrayToStringList(obj.optJSONArray("unfinished_at_record")),
            timestampMs = obj.optLong("timestamp_ms", 0L)
        )
    }
}

data class UnfinishedStepInfo(
    val stepIndex: Int,
    val role: String,
    val capabilityId: String,
    val rationale: String,
    val reason: String // not_yet_executed | interrupted | failed | awaiting_approval
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "step_index" to stepIndex,
        "role" to role,
        "capability_id" to capabilityId,
        "rationale" to rationale,
        "reason" to reason
    )

    fun toJsonObject(): JSONObject = JSONObject()
        .put("step_index", stepIndex)
        .put("role", role)
        .put("capability_id", capabilityId)
        .put("rationale", rationale)
        .put("reason", reason)

    companion object {
        fun fromJsonObject(obj: JSONObject): UnfinishedStepInfo = UnfinishedStepInfo(
            stepIndex = obj.optInt("step_index", 0),
            role = obj.optString("role", ""),
            capabilityId = obj.optString("capability_id", ""),
            rationale = obj.optString("rationale", ""),
            reason = obj.optString("reason", "not_yet_executed")
        )
    }
}

data class DelegationLedgerEntry(
    val idempotencyKey: String,
    val roleWire: String,
    val capabilityId: String,
    val argsDigest: String,
    val mutating: Boolean,
    val ok: Boolean,
    val report: AgentExecutionReport,
    val actionRecord: LunaActionAccountRecord? = null,
    val recordedAtMs: Long = System.currentTimeMillis()
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("idempotency_key", idempotencyKey)
        put("role_wire", roleWire)
        put("capability_id", capabilityId)
        put("args_digest", argsDigest)
        put("mutating", mutating)
        put("ok", ok)
        put("report", reportToJson(report))
        if (actionRecord != null) put("action_record", actionRecord.toJsonObject())
        put("recorded_at_ms", recordedAtMs)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): DelegationLedgerEntry? {
            val reportJson = obj.optJSONObject("report") ?: return null
            val rep = reportFromJson(reportJson) ?: return null
            val accJson = obj.optJSONObject("action_record")
            return DelegationLedgerEntry(
                idempotencyKey = obj.optString("idempotency_key", ""),
                roleWire = obj.optString("role_wire", rep.role.wire),
                capabilityId = obj.optString("capability_id", rep.capabilityId),
                argsDigest = obj.optString("args_digest", ""),
                mutating = obj.optBoolean("mutating", rep.mutated),
                ok = obj.optBoolean("ok", rep.ok),
                report = rep,
                actionRecord = accJson?.let { LunaActionAccountRecord.fromJsonObject(it) },
                recordedAtMs = obj.optLong("recorded_at_ms", 0L)
            )
        }
    }
}

data class ObjectiveCheckpointRecord(
    val objectiveId: String,
    val objective: String,
    val status: String, // in_progress | interrupted | partial | completed | awaiting_approval | failed
    val bounds: LunaParameterBounds,
    val selectedStrategy: String,
    val confidence: Double,
    val detectedIntents: List<String>,
    val assignments: List<AgentAssignment>,
    val completedStepIndices: Set<Int>,
    val stepReports: Map<Int, AgentExecutionReport>,
    val actionRecords: List<LunaActionAccountRecord>,
    val externalWriteCount: Int = 0,
    val roundsCompleted: Int = 2,
    val deliverablePath: String? = null,
    val lastError: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    fun unfinishedSteps(): List<UnfinishedStepInfo> = assignments
        .filter { it.stepIndex !in completedStepIndices }
        .map { a ->
            val existingRep = stepReports[a.stepIndex]
            val reason = when {
                existingRep?.blockedByPolicy == true -> "awaiting_approval"
                existingRep != null && !existingRep.ok -> "failed"
                status == "interrupted" -> "interrupted"
                else -> "not_yet_executed"
            }
            UnfinishedStepInfo(
                stepIndex = a.stepIndex,
                role = a.role.wire,
                capabilityId = a.capabilityId,
                rationale = a.rationale,
                reason = reason
            )
        }

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("objective_id", objectiveId)
        put("objective", objective)
        put("status", status)
        put("bounds", ledgerMapToJson(bounds.toMap()))
        put("selected_strategy", selectedStrategy)
        put("confidence", confidence)
        put("detected_intents", JSONArray(detectedIntents))
        put(
            "assignments",
            JSONArray().apply {
                assignments.forEach { a ->
                    put(
                        JSONObject()
                            .put("step_index", a.stepIndex)
                            .put("role", a.role.wire)
                            .put("capability_id", a.capabilityId)
                            .put("args", ledgerMapToJson(a.args))
                            .put("rationale", a.rationale)
                            .put("depends_on_step", a.dependsOnStep ?: JSONObject.NULL)
                            .put("auth_category", a.authCategory.wire)
                    )
                }
            }
        )
        put("completed_step_indices", JSONArray(completedStepIndices.sorted()))
        put(
            "step_reports",
            JSONObject().apply {
                stepReports.forEach { (idx, rep) ->
                    put(idx.toString(), reportToJson(rep))
                }
            }
        )
        put(
            "action_records",
            JSONArray().apply {
                actionRecords.forEach { put(it.toJsonObject()) }
            }
        )
        put("external_write_count", externalWriteCount)
        put("rounds_completed", roundsCompleted)
        if (deliverablePath != null) put("deliverable_path", deliverablePath)
        if (lastError != null) put("last_error", lastError)
        put("created_at_ms", createdAtMs)
        put("updated_at_ms", updatedAtMs)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): ObjectiveCheckpointRecord? {
            val objId = obj.optString("objective_id", "").ifBlank { return null }
            val bounds = obj.optJSONObject("bounds")?.let { LunaParameterBounds.fromMap(ledgerJsonToMap(it)) }
                ?: LunaParameterBounds()
            val assignArr = obj.optJSONArray("assignments") ?: JSONArray()
            val assignments = mutableListOf<AgentAssignment>()
            for (i in 0 until assignArr.length()) {
                val item = assignArr.optJSONObject(i) ?: continue
                val role = SpecialistAgentRole.fromWire(item.optString("role")) ?: continue
                val catWire = item.optString("auth_category", "safe_local")
                val cat = AuthorizationCategory.entries.firstOrNull { it.wire == catWire }
                    ?: AuthorizationCategory.SAFE_LOCAL
                val depVal = if (item.isNull("depends_on_step")) null else item.optInt("depends_on_step")
                assignments += AgentAssignment(
                    stepIndex = item.optInt("step_index", i + 1),
                    role = role,
                    capabilityId = item.optString("capability_id", ""),
                    args = ledgerJsonToMap(item.optJSONObject("args")),
                    rationale = item.optString("rationale", ""),
                    dependsOnStep = depVal,
                    authCategory = cat
                )
            }
            val completedArr = obj.optJSONArray("completed_step_indices") ?: JSONArray()
            val completed = linkedSetOf<Int>()
            for (i in 0 until completedArr.length()) {
                completed += completedArr.optInt(i)
            }
            val reportsObj = obj.optJSONObject("step_reports") ?: JSONObject()
            val reportsMap = linkedMapOf<Int, AgentExecutionReport>()
            val repKeys = reportsObj.keys()
            while (repKeys.hasNext()) {
                val k = repKeys.next()
                val idx = k.toIntOrNull() ?: continue
                val rep = reportsObj.optJSONObject(k)?.let { reportFromJson(it) } ?: continue
                reportsMap[idx] = rep
            }
            val accArr = obj.optJSONArray("action_records") ?: JSONArray()
            val actions = mutableListOf<LunaActionAccountRecord>()
            for (i in 0 until accArr.length()) {
                accArr.optJSONObject(i)?.let { actions += LunaActionAccountRecord.fromJsonObject(it) }
            }
            return ObjectiveCheckpointRecord(
                objectiveId = objId,
                objective = obj.optString("objective", ""),
                status = obj.optString("status", "in_progress"),
                bounds = bounds,
                selectedStrategy = obj.optString("selected_strategy", ""),
                confidence = obj.optDouble("confidence", 0.0),
                detectedIntents = jsonArrayToStringList(obj.optJSONArray("detected_intents")),
                assignments = assignments,
                completedStepIndices = completed,
                stepReports = reportsMap,
                actionRecords = actions,
                externalWriteCount = obj.optInt("external_write_count", 0),
                roundsCompleted = obj.optInt("rounds_completed", 2),
                deliverablePath = obj.optString("deliverable_path", "").ifBlank { null },
                lastError = obj.optString("last_error", "").ifBlank { null },
                createdAtMs = obj.optLong("created_at_ms", 0L),
                updatedAtMs = obj.optLong("updated_at_ms", 0L)
            )
        }
    }
}

/**
 * Crash-safe execution ledger persisting specialist delegation idempotency entries,
 * interrupted/resumable multi-step objective checkpoints, and Luna's 7-field
 * action accountability audit trail using [AtomicFileStore].
 */
class LunaExecutionLedgerStore(
    storageDir: File? = null,
    preloadOnInit: Boolean = true
) {
    private val storageDirectory: File? = storageDir
    private val ledgerFile: File? = storageDir?.let { File(it, "luna_execution_ledger.json") }
    private val lock = Any()

    private val delegations = linkedMapOf<String, DelegationLedgerEntry>()
    private val objectives = linkedMapOf<String, ObjectiveCheckpointRecord>()
    private val recentActions = mutableListOf<LunaActionAccountRecord>()
    private var lastLoadedFileStamp: String = ""

    init {
        if (preloadOnInit) {
            warm()
        }
    }

    fun warm() {
        synchronized(lock) {
            storageDirectory?.mkdirs()
            loadFromDiskLocked()
        }
    }

    fun findDelegation(idempotencyKey: String): DelegationLedgerEntry? {
        if (idempotencyKey.isBlank()) return null
        return synchronized(lock) {
            reloadIfChangedLocked()
            delegations[idempotencyKey]
        }
    }

    fun recordDelegation(entry: DelegationLedgerEntry) {
        synchronized(lock) {
            reloadIfChangedLocked()
            if (entry.idempotencyKey.isNotBlank()) {
                delegations[entry.idempotencyKey] = entry
                if (delegations.size > MAX_DELEGATION_ENTRIES) {
                    val oldestKey = delegations.keys.first()
                    delegations.remove(oldestKey)
                }
            }
            entry.actionRecord?.let { appendActionRecordLocked(it) }
            persistLocked()
        }
    }

    fun recordStandaloneAction(record: LunaActionAccountRecord) {
        synchronized(lock) {
            reloadIfChangedLocked()
            appendActionRecordLocked(record)
            persistLocked()
        }
    }

    fun saveObjectiveCheckpoint(checkpoint: ObjectiveCheckpointRecord) {
        synchronized(lock) {
            reloadIfChangedLocked()
            objectives[checkpoint.objectiveId] = checkpoint
            if (objectives.size > MAX_OBJECTIVE_CHECKPOINTS) {
                val oldestKey = objectives.keys.first()
                objectives.remove(oldestKey)
            }
            checkpoint.actionRecords.forEach { rec ->
                if (recentActions.none { it.actionId == rec.actionId }) {
                    appendActionRecordLocked(rec)
                }
            }
            persistLocked()
        }
    }

    fun loadObjectiveCheckpoint(objectiveId: String): ObjectiveCheckpointRecord? = synchronized(lock) {
        reloadIfChangedLocked()
        objectives[objectiveId]
    }

    fun latestUnfinishedObjective(): ObjectiveCheckpointRecord? = synchronized(lock) {
        reloadIfChangedLocked()
        objectives.values.lastOrNull { cp ->
            cp.status != "completed" && cp.unfinishedSteps().isNotEmpty()
        }
    }

    fun latestObjective(): ObjectiveCheckpointRecord? = synchronized(lock) {
        reloadIfChangedLocked()
        objectives.values.lastOrNull()
    }

    fun recentActionRecords(limit: Int = 20): List<LunaActionAccountRecord> = synchronized(lock) {
        reloadIfChangedLocked()
        recentActions.takeLast(limit.coerceIn(1, MAX_ACTION_RECORDS))
    }

    fun explain(objectiveId: String? = null, limit: Int = 20): Map<String, Any?> = synchronized(lock) {
        reloadIfChangedLocked()
        val targetCp = when {
            !objectiveId.isNullOrBlank() -> objectives[objectiveId]
            else -> objectives.values.lastOrNull()
        }
        val records = when {
            targetCp != null -> targetCp.actionRecords.takeLast(limit.coerceIn(1, MAX_ACTION_RECORDS))
            else -> recentActions.takeLast(limit.coerceIn(1, MAX_ACTION_RECORDS))
        }
        val unfinished = targetCp?.unfinishedSteps()?.map { it.toMap() }
            ?: records.lastOrNull()?.unfinishedAtRecord?.map { label ->
                mapOf(
                    "step_index" to 0,
                    "role" to "",
                    "capability_id" to "",
                    "rationale" to label,
                    "reason" to "unfinished"
                )
            }
            ?: emptyList()

        val explanationText = buildString {
            if (targetCp != null) {
                appendLine("Luna Accountability Report — Objective '${targetCp.objective}' (id=${targetCp.objectiveId}, status=${targetCp.status})")
                appendLine("Completed steps: ${targetCp.completedStepIndices.sorted()} of ${targetCp.assignments.size}")
            } else {
                appendLine("Luna Accountability Report — Recent Actions (${records.size})")
            }
            if (records.isEmpty()) {
                appendLine("No recorded specialist actions yet.")
            } else {
                records.forEach { appendLine(it.toNaturalExplanation()) }
            }
            if (unfinished.isNotEmpty()) {
                appendLine("Remaining Unfinished Work:")
                unfinished.forEach { u ->
                    appendLine("  - Step ${u["step_index"]} [${u["role"]}] ${u["capability_id"]} (${u["reason"]}): ${u["rationale"]}")
                }
            } else {
                appendLine("Remaining Unfinished Work: None (all planned steps resolved)")
            }
        }.trim()

        mapOf(
            "ok" to true,
            "objective_id" to (targetCp?.objectiveId ?: ""),
            "objective" to (targetCp?.objective ?: records.lastOrNull()?.initiatingObjective ?: ""),
            "status" to (targetCp?.status ?: if (records.isEmpty()) "idle" else "recorded"),
            "action_count" to records.size,
            "actions" to records.map { it.toMap() },
            "unfinished_count" to unfinished.size,
            "unfinished_steps" to unfinished,
            "accountability_text" to explanationText
        )
    }

    private fun appendActionRecordLocked(rec: LunaActionAccountRecord) {
        val idx = recentActions.indexOfFirst { it.actionId == rec.actionId }
        if (idx >= 0) {
            recentActions[idx] = rec
        } else {
            recentActions += rec
            while (recentActions.size > MAX_ACTION_RECORDS) {
                recentActions.removeAt(0)
            }
        }
    }

    private fun currentFileStamp(): String {
        val f = ledgerFile ?: return ""
        return if (f.exists()) "${f.lastModified()}:${f.length()}" else ""
    }

    private fun reloadIfChangedLocked() {
        val stamp = currentFileStamp()
        if (stamp.isNotEmpty() && stamp != lastLoadedFileStamp) {
            loadFromDiskLocked()
        }
    }

    private fun loadFromDiskLocked() {
        val f = ledgerFile ?: return
        val raw = AtomicFileStore.readTextOrNull(f) ?: run {
            lastLoadedFileStamp = currentFileStamp()
            return
        }
        runCatching {
            val root = JSONObject(raw)
            delegations.clear()
            objectives.clear()
            recentActions.clear()
            val delArr = root.optJSONArray("delegations") ?: JSONArray()
            for (i in 0 until delArr.length()) {
                val item = delArr.optJSONObject(i) ?: continue
                val entry = DelegationLedgerEntry.fromJsonObject(item) ?: continue
                if (entry.idempotencyKey.isNotBlank()) {
                    delegations[entry.idempotencyKey] = entry
                }
            }
            val objArr = root.optJSONArray("objectives") ?: JSONArray()
            for (i in 0 until objArr.length()) {
                val item = objArr.optJSONObject(i) ?: continue
                val cp = ObjectiveCheckpointRecord.fromJsonObject(item) ?: continue
                objectives[cp.objectiveId] = cp
            }
            val actArr = root.optJSONArray("recent_actions") ?: JSONArray()
            for (i in 0 until actArr.length()) {
                val item = actArr.optJSONObject(i) ?: continue
                recentActions += LunaActionAccountRecord.fromJsonObject(item)
            }
            lastLoadedFileStamp = currentFileStamp()
        }
    }

    private fun persistLocked() {
        val f = ledgerFile ?: return
        val root = JSONObject().apply {
            put("delegations", JSONArray().apply { delegations.values.forEach { put(it.toJsonObject()) } })
            put("objectives", JSONArray().apply { objectives.values.forEach { put(it.toJsonObject()) } })
            put("recent_actions", JSONArray().apply { recentActions.forEach { put(it.toJsonObject()) } })
        }
        AtomicFileStore.writeTextAtomic(f, root.toString(2))
        lastLoadedFileStamp = currentFileStamp()
    }

    companion object {
        private const val MAX_DELEGATION_ENTRIES = 120
        private const val MAX_OBJECTIVE_CHECKPOINTS = 40
        private const val MAX_ACTION_RECORDS = 150

        fun newObjectiveId(): String = "obj_${UUID.randomUUID().toString().take(8)}"
        fun newActionId(): String = "act_${UUID.randomUUID().toString().take(10)}"
    }
}

private fun jsonArrayToStringList(arr: JSONArray?): List<String> {
    if (arr == null) return emptyList()
    return (0 until arr.length()).mapNotNull { arr.optString(it, null) }
}

private fun ledgerJsonValue(value: Any?): Any = when (value) {
    null -> JSONObject.NULL
    is JSONObject, is JSONArray -> value
    is Boolean, is Int, is Long, is Double, is Float, is String -> value
    is Map<*, *> -> ledgerMapToJson(value)
    is Iterable<*> -> JSONArray().apply { value.forEach { put(ledgerJsonValue(it)) } }
    else -> value.toString()
}

private fun ledgerMapToJson(map: Map<*, *>): JSONObject = JSONObject().apply {
    map.forEach { (k, v) -> if (k != null) put(k.toString(), ledgerJsonValue(v)) }
}

private fun ledgerJsonToMap(obj: JSONObject?): Map<String, Any?> {
    if (obj == null) return emptyMap()
    val out = linkedMapOf<String, Any?>()
    val keys = obj.keys()
    while (keys.hasNext()) {
        val k = keys.next()
        out[k] = ledgerUnwrapJson(obj.opt(k))
    }
    return out
}

private fun ledgerUnwrapJson(v: Any?): Any? = when (v) {
    null, JSONObject.NULL -> null
    is JSONObject -> ledgerJsonToMap(v)
    is JSONArray -> (0 until v.length()).map { ledgerUnwrapJson(v.opt(it)) }
    else -> v
}

private fun reportToJson(rep: AgentExecutionReport): JSONObject = JSONObject().apply {
    put("step_index", rep.stepIndex)
    put("role", rep.role.wire)
    put("capability_id", rep.capabilityId)
    put("ok", rep.ok)
    put("mutated", rep.mutated)
    put("summary", rep.summary)
    put("recovered", rep.recovered)
    put("blocked_by_policy", rep.blockedByPolicy)
    put("deduplicated", rep.deduplicated)
    if (rep.idempotencyKey != null) put("idempotency_key", rep.idempotencyKey)
    put("data", ledgerMapToJson(rep.data))
    if (rep.accountability != null) put("accountability", rep.accountability.toJsonObject())
}

private fun reportFromJson(obj: JSONObject): AgentExecutionReport? {
    val role = SpecialistAgentRole.fromWire(obj.optString("role")) ?: return null
    return AgentExecutionReport(
        stepIndex = obj.optInt("step_index", 1),
        role = role,
        capabilityId = obj.optString("capability_id", ""),
        ok = obj.optBoolean("ok", false),
        mutated = obj.optBoolean("mutated", false),
        summary = obj.optString("summary", ""),
        recovered = obj.optBoolean("recovered", false),
        blockedByPolicy = obj.optBoolean("blocked_by_policy", false),
        deduplicated = obj.optBoolean("deduplicated", false),
        idempotencyKey = obj.optString("idempotency_key", "").ifBlank { null },
        data = ledgerJsonToMap(obj.optJSONObject("data")),
        accountability = obj.optJSONObject("accountability")?.let { LunaActionAccountRecord.fromJsonObject(it) }
    )
}
