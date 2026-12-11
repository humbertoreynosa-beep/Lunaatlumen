package com.example.os

import android.util.Base64
import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityInvocationContext
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.CapabilityRuntimeBridge
import com.example.capabilities.jsonObjectToMap
import com.example.capabilities.mapToJsonObject
import com.example.data.persistence.AtomicFileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

class PluginSecurityException(
    val errorCode: String,
    message: String
) : IllegalArgumentException(message)

data class PluginWorkflowStep(
    val capabilityId: String,
    val args: Map<String, Any?> = emptyMap(),
    val description: String = ""
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("capability", capabilityId)
        put("args", mapToJsonObject(args))
        if (description.isNotBlank()) put("description", description)
    }

    fun toMap(): Map<String, Any?> = mapOf(
        "capability" to capabilityId,
        "args" to args,
        "description" to description
    )

    companion object {
        fun fromJsonObject(obj: JSONObject): PluginWorkflowStep? {
            val cap = obj.optString("capability", "").ifBlank { obj.optString("capabilityId", "") }.trim()
            if (cap.isEmpty()) return null
            return PluginWorkflowStep(
                capabilityId = cap,
                args = jsonObjectToMap(obj.optJSONObject("args")),
                description = obj.optString("description", "")
            )
        }
    }
}

data class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val category: String,
    val author: String,
    val description: String,
    val publisherId: String = "",
    val keyId: String = "",
    val signature: String = "",
    val trustedPublisher: Boolean = false,
    val aliases: Map<String, String> = emptyMap(),
    val macros: Map<String, String> = emptyMap(),
    val workflows: List<PluginWorkflowStep> = emptyList(),
    val promptHints: List<String> = emptyList(),
    val uiPreset: Map<String, Any?> = emptyMap(),
    val source: String = "catalog",
    val sha256: String = ""
) {
    fun canonicalSigningText(): String = buildString {
        append("v1\n")
        append("id=").append(id).append('\n')
        append("name=").append(name).append('\n')
        append("version=").append(version).append('\n')
        append("category=").append(category).append('\n')
        append("author=").append(author).append('\n')
        append("publisher_id=").append(publisherId).append('\n')
        append("key_id=").append(keyId).append('\n')
        append("description=").append(description).append('\n')
        append("aliases=").append(aliases.toSortedMap().entries.joinToString(";") { "${it.key}=${it.value}" }).append('\n')
        append("macros=").append(macros.toSortedMap().entries.joinToString(";") { "${it.key}=${it.value}" }).append('\n')
        append("workflows=").append(
            workflows.joinToString(";") {
                "${it.capabilityId}(${canonicalJsonObject(it.args)})[${it.description}]"
            }
        ).append('\n')
        append("prompt_hints=").append(promptHints.joinToString("|")).append('\n')
        append("ui_preset=").append(canonicalJsonObject(uiPreset)).append('\n')
    }

    fun computedSha256(): String {
        val material = "${canonicalSigningText()}sig=$signature"
        return MessageDigest.getInstance("SHA-256")
            .digest(material.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    fun withComputedHash(): PluginManifest = copy(sha256 = computedSha256())

    fun toCanonicalJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("version", version)
        put("category", category)
        put("author", author)
        if (publisherId.isNotBlank()) put("publisher_id", publisherId)
        if (keyId.isNotBlank()) put("key_id", keyId)
        if (signature.isNotBlank()) put("signature", signature)
        put("description", description)
        put("aliases", JSONObject(aliases))
        put("macros", JSONObject(macros))
        put("workflows", JSONArray().apply { workflows.forEach { put(it.toJsonObject()) } })
        put("prompt_hints", JSONArray(promptHints))
        if (uiPreset.isNotEmpty()) put("ui_preset", mapToJsonObject(uiPreset))
    }

    fun toMap(installed: Boolean = false, enabled: Boolean = false): Map<String, Any?> = mapOf(
        "id" to id,
        "name" to name,
        "version" to version,
        "category" to category,
        "author" to author,
        "publisher_id" to publisherId,
        "key_id" to keyId,
        "trusted_publisher" to trustedPublisher,
        "signed" to signature.isNotBlank(),
        "description" to description,
        "aliases" to aliases,
        "macros" to macros,
        "workflow_steps" to workflows.size,
        "workflows" to workflows.map { it.toMap() },
        "prompt_hints" to promptHints,
        "ui_preset" to uiPreset,
        "source" to source,
        "sha256" to sha256,
        "installed" to installed,
        "enabled" to enabled
    )

    companion object {
        private fun canonicalJsonObject(map: Map<String, Any?>): String {
            val obj = JSONObject()
            map.entries.sortedBy { it.key }.forEach { (k, v) ->
                obj.put(k, canonicalJsonValue(v))
            }
            return obj.toString()
        }

        private fun canonicalJsonValue(v: Any?): Any = when (v) {
            null, JSONObject.NULL -> JSONObject.NULL
            is Map<*, *> -> {
                val obj = JSONObject()
                v.entries.mapNotNull { (k, value) -> k?.toString()?.let { it to value } }
                    .sortedBy { it.first }
                    .forEach { (k, value) -> obj.put(k, canonicalJsonValue(value)) }
                obj
            }
            is JSONObject -> {
                val obj = JSONObject()
                v.keys().asSequence().toList().sorted().forEach { k ->
                    obj.put(k, canonicalJsonValue(v.opt(k)))
                }
                obj
            }
            is Iterable<*> -> JSONArray().apply { v.forEach { put(canonicalJsonValue(it)) } }
            is JSONArray -> JSONArray().apply {
                for (i in 0 until v.length()) put(canonicalJsonValue(v.opt(i)))
            }
            is Boolean, is Int, is Long, is Double, is Float, is String -> v
            else -> v.toString()
        }
    }
}

data class InstalledPluginRecord(
    val manifest: PluginManifest,
    val enabled: Boolean = true,
    val installedAtMs: Long = System.currentTimeMillis(),
    val lastRunAtMs: Long? = null,
    val runCount: Int = 0
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("manifest", manifest.toCanonicalJson())
        put("source", manifest.source)
        put("sha256", manifest.sha256)
        put("trusted_publisher", manifest.trustedPublisher)
        put("enabled", enabled)
        put("installed_at_ms", installedAtMs)
        if (lastRunAtMs != null) put("last_run_at_ms", lastRunAtMs)
        put("run_count", runCount)
    }

    fun toMap(): Map<String, Any?> = manifest.toMap(installed = true, enabled = enabled) + mapOf(
        "installed_at_ms" to installedAtMs,
        "last_run_at_ms" to lastRunAtMs,
        "run_count" to runCount
    )
}

data class PluginRegistrySnapshot(
    val installed: List<InstalledPluginRecord> = emptyList(),
    val activeAliasCount: Int = 0,
    val activeMacroCount: Int = 0,
    val lastUpdatedMs: Long = System.currentTimeMillis()
)

/**
 * Cryptographically verified, declarative-only plugin registry for Luna.OsX.
 *  - Verifies ECDSA P-256 publisher signatures against pinned trusted publisher public keys.
 *  - Prevents untrusted publishers from impersonating trusted publisher IDs or author names.
 *  - Verifies manifest SHA-256 integrity on install AND reload from disk (`installed_plugins.json`).
 *  - Strictly sanitizes aliases, macros, prompt hints, UI presets, and workflow capabilities,
 *    routing runtime execution through [UnifiedAuthorizationAuthority].
 */
class LunaPluginManager(
    private val storageDir: File
) {
    private val pluginsFile: File
        get() = File(storageDir.apply { mkdirs() }, "installed_plugins.json")

    private val lock = Any()
    private val _records = linkedMapOf<String, InstalledPluginRecord>()
    private val _state = MutableStateFlow(PluginRegistrySnapshot())
    val state: StateFlow<PluginRegistrySnapshot> = _state.asStateFlow()

    init {
        loadFromDisk()
    }

    fun listInstalled(): List<InstalledPluginRecord> = synchronized(lock) {
        _records.values.sortedBy { it.manifest.name.lowercase() }
    }

    fun collectedAliases(): Map<String, String> = synchronized(lock) {
        buildMap {
            _records.values.filter { it.enabled }.forEach { rec ->
                putAll(rec.manifest.aliases)
            }
        }
    }

    fun collectedMacros(): Map<String, String> = synchronized(lock) {
        buildMap {
            _records.values.filter { it.enabled }.forEach { rec ->
                putAll(rec.manifest.macros)
            }
        }
    }

    fun collectedPromptHints(): List<String> = synchronized(lock) {
        _records.values.filter { it.enabled }
            .flatMap { it.manifest.promptHints }
            .distinct()
            .take(12)
    }

    fun listAsMap(): Map<String, Any?> {
        val installed = listInstalled()
        return mapOf(
            "ok" to true,
            "count" to installed.size,
            "enabled_count" to installed.count { it.enabled },
            "trusted_count" to installed.count { it.manifest.trustedPublisher },
            "active_aliases" to collectedAliases(),
            "active_macros" to collectedMacros(),
            "plugins" to installed.map { it.toMap() }
        )
    }

    fun search(
        query: String = "",
        category: String = "",
        workspaceBridge: CapabilityRuntimeBridge? = null
    ): Map<String, Any?> {
        val q = query.trim().lowercase()
        val cat = category.trim().lowercase()
        val installedMap = synchronized(lock) { _records.toMap() }

        val discoveredFromWorkspace = discoverWorkspaceManifests(workspaceBridge)
        val combined = linkedMapOf<String, PluginManifest>()
        BUILTIN_CATALOG.forEach { combined[it.id] = it }
        discoveredFromWorkspace.forEach { combined[it.id] = it }
        installedMap.values.forEach { combined[it.manifest.id] = it.manifest }

        val filtered = combined.values.filter { manifest ->
            val catOk = cat.isEmpty() || cat == "all" || manifest.category.equals(cat, ignoreCase = true)
            val queryOk = q.isEmpty() || listOf(
                manifest.id,
                manifest.name,
                manifest.category,
                manifest.description,
                manifest.author,
                manifest.publisherId
            ).any { it.lowercase().contains(q) } ||
                manifest.aliases.keys.any { it.lowercase().contains(q) } ||
                manifest.macros.keys.any { it.lowercase().contains(q) }
            catOk && queryOk
        }.sortedBy { it.name.lowercase() }

        val results = filtered.map { manifest ->
            val rec = installedMap[manifest.id]
            manifest.toMap(installed = rec != null, enabled = rec?.enabled ?: false)
        }
        return mapOf(
            "ok" to true,
            "query" to query,
            "category" to category.ifBlank { "all" },
            "total" to results.size,
            "installed_count" to installedMap.size,
            "catalog_count" to BUILTIN_CATALOG.size,
            "workspace_discovered_count" to discoveredFromWorkspace.size,
            "plugins" to results
        )
    }

    suspend fun install(
        pluginId: String? = null,
        manifestJson: String? = null,
        workspacePath: String? = null,
        url: String? = null,
        enable: Boolean = true,
        workspaceBridge: CapabilityRuntimeBridge? = null
    ): Map<String, Any?> {
        val resolvedManifest: PluginManifest = when {
            !manifestJson.isNullOrBlank() -> {
                parseAndValidateManifest(manifestJson, sourceOverride = "inline")
                    .getOrElse { err ->
                        val secCode = (err as? PluginSecurityException)?.errorCode
                            ?: if ((err.message ?: "").contains("Security policy rejects")) "PLUGIN_POLICY_REJECTED" else "PLUGIN_MANIFEST_INVALID"
                        return mapOf(
                            "ok" to false,
                            "error_code" to secCode,
                            "error_message" to (err.message ?: "Invalid plugin manifest JSON")
                        )
                    }
            }
            !workspacePath.isNullOrBlank() -> {
                val node = workspaceBridge?.resolveNode(workspacePath.trim())
                    ?: return mapOf(
                        "ok" to false,
                        "error_code" to "PLUGIN_FILE_NOT_FOUND",
                        "error_message" to "Workspace plugin manifest '$workspacePath' not found."
                    )
                val text = workspaceBridge.readNodePlainText(node)
                parseAndValidateManifest(text, sourceOverride = "workspace:${workspaceBridge.nodePath(node)}")
                    .getOrElse { err ->
                        val secCode = (err as? PluginSecurityException)?.errorCode ?: "PLUGIN_MANIFEST_INVALID"
                        return mapOf(
                            "ok" to false,
                            "error_code" to secCode,
                            "error_message" to (err.message ?: "Invalid plugin manifest in '$workspacePath'")
                        )
                    }
            }
            !url.isNullOrBlank() -> {
                fetchRemoteManifest(url.trim()).getOrElse { err ->
                    val secCode = (err as? PluginSecurityException)?.errorCode ?: "PLUGIN_FETCH_FAILED"
                    return mapOf(
                        "ok" to false,
                        "error_code" to secCode,
                        "error_message" to (err.message ?: "Failed to fetch plugin manifest from URL")
                    )
                }
            }
            !pluginId.isNullOrBlank() -> {
                val targetId = pluginId.trim().lowercase()
                val catalogCandidate = BUILTIN_CATALOG.firstOrNull { it.id.equals(targetId, ignoreCase = true) }
                if (catalogCandidate != null) {
                    verifyManifestIntegrity(catalogCandidate).getOrElse { err ->
                        val secCode = (err as? PluginSecurityException)?.errorCode ?: "PLUGIN_SIGNATURE_INVALID"
                        return mapOf(
                            "ok" to false,
                            "error_code" to secCode,
                            "error_message" to (err.message ?: "Catalog plugin verification failed")
                        )
                    }
                } else {
                    discoverWorkspaceManifests(workspaceBridge).firstOrNull {
                        it.id.equals(targetId, ignoreCase = true)
                    } ?: return mapOf(
                        "ok" to false,
                        "error_code" to "PLUGIN_NOT_FOUND",
                        "error_message" to "Plugin '$pluginId' was not found in the catalog or workspace."
                    )
                }
            }
            else -> {
                return mapOf(
                    "ok" to false,
                    "error_code" to "PLUGIN_SOURCE_REQUIRED",
                    "error_message" to "Provide 'plugin_id', 'workspace_path', 'url', or 'manifest_json'."
                )
            }
        }

        val now = System.currentTimeMillis()
        val record = synchronized(lock) {
            val prev = _records[resolvedManifest.id]
            val updated = InstalledPluginRecord(
                manifest = resolvedManifest.withComputedHash(),
                enabled = enable,
                installedAtMs = prev?.installedAtMs ?: now,
                lastRunAtMs = prev?.lastRunAtMs,
                runCount = prev?.runCount ?: 0
            )
            _records[resolvedManifest.id] = updated
            saveToDiskLocked()
            updated
        }
        return mapOf(
            "ok" to true,
            "summary" to "Installed plugin '${record.manifest.name}' (${record.manifest.id} v${record.manifest.version})",
            "plugin" to record.toMap()
        )
    }

    suspend fun manage(
        pluginId: String,
        action: String,
        confirm: Boolean = false,
        bridge: CapabilityRuntimeBridge? = null,
        channel: CapabilityChannel = CapabilityChannel.INTERNAL_HARNESS
    ): Map<String, Any?> {
        val id = pluginId.trim().lowercase()
        val act = action.trim().lowercase()
        val existing = synchronized(lock) { _records[id] }
            ?: return mapOf(
                "ok" to false,
                "error_code" to "PLUGIN_NOT_INSTALLED",
                "error_message" to "Plugin '$pluginId' is not installed."
            )

        return when (act) {
            "enable", "disable" -> {
                val targetEnabled = act == "enable"
                val updated = synchronized(lock) {
                    val rec = existing.copy(enabled = targetEnabled)
                    _records[id] = rec
                    saveToDiskLocked()
                    rec
                }
                mapOf(
                    "ok" to true,
                    "action" to act,
                    "summary" to "${if (targetEnabled) "Enabled" else "Disabled"} plugin '${updated.manifest.name}'",
                    "plugin" to updated.toMap()
                )
            }
            "uninstall", "remove" -> {
                if (!confirm) {
                    return mapOf(
                        "ok" to false,
                        "error_code" to "CONFIRMATION_REQUIRED",
                        "error_message" to "Set confirm=true to uninstall plugin '${existing.manifest.name}'."
                    )
                }
                synchronized(lock) {
                    _records.remove(id)
                    saveToDiskLocked()
                }
                mapOf(
                    "ok" to true,
                    "action" to "uninstall",
                    "plugin_id" to id,
                    "summary" to "Uninstalled plugin '${existing.manifest.name}'"
                )
            }
            "run" -> {
                val verified = verifyManifestIntegrity(existing.manifest).getOrElse { err ->
                    val code = (err as? PluginSecurityException)?.errorCode ?: "PLUGIN_MANIFEST_TAMPERED"
                    return mapOf(
                        "ok" to false,
                        "error_code" to code,
                        "error_message" to (err.message ?: "Plugin manifest failed integrity verification")
                    )
                }
                if (!existing.enabled) {
                    return mapOf(
                        "ok" to false,
                        "error_code" to "PLUGIN_DISABLED",
                        "error_message" to "Plugin '${verified.name}' is currently disabled."
                    )
                }
                if (verified.workflows.isEmpty()) {
                    return mapOf(
                        "ok" to true,
                        "action" to "run",
                        "steps_executed" to 0,
                        "summary" to "Plugin '${verified.name}' is active (${verified.aliases.size} aliases, ${verified.macros.size} macros); no workflow steps defined.",
                        "plugin" to existing.toMap()
                    )
                }
                if (bridge == null) {
                    return mapOf(
                        "ok" to false,
                        "error_code" to "BRIDGE_UNAVAILABLE",
                        "error_message" to "Runtime bridge unavailable to execute plugin workflow."
                    )
                }
                val pluginPrincipal = PluginTrustPrincipal(
                    pluginId = verified.id,
                    publisherId = verified.publisherId,
                    trustedPublisher = verified.trustedPublisher,
                    sha256 = verified.sha256,
                    source = verified.source
                )
                val ctx = CapabilityInvocationContext(
                    channel = channel,
                    bridge = bridge,
                    pluginPrincipal = pluginPrincipal,
                    isLocalUserOrigin = false
                )
                val stepOutcomes = mutableListOf<Map<String, Any?>>()
                var allOk = true
                for ((idx, step) in verified.workflows.take(8).withIndex()) {
                    val res = CapabilityRegistry.invoke(step.capabilityId, step.args, ctx)
                    if (!res.ok) allOk = false
                    stepOutcomes += mapOf(
                        "step_index" to idx + 1,
                        "capability" to step.capabilityId,
                        "ok" to res.ok,
                        "error_code" to res.errorCode,
                        "summary" to res.summary,
                        "error_message" to res.errorMessage
                    )
                }
                val updated = synchronized(lock) {
                    val rec = existing.copy(
                        manifest = verified,
                        lastRunAtMs = System.currentTimeMillis(),
                        runCount = existing.runCount + 1
                    )
                    _records[id] = rec
                    saveToDiskLocked()
                    rec
                }
                mapOf(
                    "ok" to allOk,
                    "action" to "run",
                    "steps_executed" to stepOutcomes.size,
                    "steps" to stepOutcomes,
                    "summary" to "Executed ${stepOutcomes.size} workflow step(s) for '${updated.manifest.name}'",
                    "plugin" to updated.toMap()
                )
            }
            else -> mapOf(
                "ok" to false,
                "error_code" to "INVALID_PLUGIN_ACTION",
                "error_message" to "Unknown action '$action'. Expected enable, disable, run, or uninstall."
            )
        }
    }

    private fun discoverWorkspaceManifests(bridge: CapabilityRuntimeBridge?): List<PluginManifest> {
        if (bridge == null) return emptyList()
        return bridge.listNodes(includeTrashed = false)
            .filter { !it.isFolder }
            .filter {
                val n = it.name.lowercase()
                n.endsWith(".luna-plugin.json") || (n.contains("plugin") && n.endsWith(".json"))
            }
            .take(12)
            .mapNotNull { node ->
                val text = bridge.readNodePlainText(node)
                parseAndValidateManifest(text, sourceOverride = "workspace:${bridge.nodePath(node)}").getOrNull()
            }
    }

    private suspend fun fetchRemoteManifest(rawUrl: String): Result<PluginManifest> = withContext(Dispatchers.IO) {
        runCatching {
            val lower = rawUrl.lowercase()
            if (!lower.startsWith("https://")) {
                throw PluginSecurityException("PLUGIN_POLICY_REJECTED", "Remote plugin URLs must use https:// (got '$rawUrl').")
            }
            if (lower.endsWith(".apk") || lower.endsWith(".dex") || lower.endsWith(".jar") || lower.endsWith(".so")) {
                throw PluginSecurityException("PLUGIN_POLICY_REJECTED", "Security policy rejects executable or binary package downloads.")
            }
            val conn = (URL(rawUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 8_000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    error("HTTP $code while fetching manifest")
                }
                val bytes = conn.inputStream.use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(4096)
                    var total = 0
                    while (total <= MAX_MANIFEST_BYTES) {
                        val read = input.read(buf, 0, minOf(buf.size, (MAX_MANIFEST_BYTES + 1) - total))
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        total += read
                    }
                    out.toByteArray()
                }
                if (bytes.size > MAX_MANIFEST_BYTES) {
                    throw PluginSecurityException("PLUGIN_MANIFEST_INVALID", "Manifest exceeds ${MAX_MANIFEST_BYTES / 1024} KB limit.")
                }
                parseAndValidateManifest(bytes.toString(Charsets.UTF_8), sourceOverride = "url:$rawUrl")
                    .getOrThrow()
            } finally {
                conn.disconnect()
            }
        }
    }

    fun parseAndValidateManifest(rawJson: String, sourceOverride: String): Result<PluginManifest> = runCatching {
        if (rawJson.toByteArray(Charsets.UTF_8).size > MAX_MANIFEST_BYTES) {
            throw PluginSecurityException(
                "PLUGIN_MANIFEST_INVALID",
                "Plugin manifest exceeds maximum size (${MAX_MANIFEST_BYTES / 1024} KB)."
            )
        }
        val root = JSONObject(rawJson)
        FORBIDDEN_KEYS.forEach { forbidden ->
            if (root.has(forbidden)) {
                throw PluginSecurityException(
                    "PLUGIN_POLICY_REJECTED",
                    "Security policy rejects forbidden manifest key '$forbidden'."
                )
            }
        }

        val rawId = root.optString("id", "").trim().lowercase()
        if (!rawId.matches(Regex("""[a-z0-9][a-z0-9_.-]{1,47}"""))) {
            throw PluginSecurityException("PLUGIN_MANIFEST_INVALID", "Plugin id must match [a-z0-9_.-]{2,48}.")
        }
        val name = root.optString("name", "").trim()
        if (name.isEmpty() || name.length > 64) {
            throw PluginSecurityException("PLUGIN_MANIFEST_INVALID", "Plugin name is required (1..64 chars).")
        }
        val version = root.optString("version", "1.0.0").trim().ifEmpty { "1.0.0" }
        val category = root.optString("category", "automation").trim().lowercase().ifEmpty { "automation" }
        val author = root.optString("author", "Community").trim().ifEmpty { "Community" }
        val description = root.optString("description", "").trim().ifEmpty { "Declarative Luna plugin" }
        val publisherId = root.optString("publisher_id", "").trim().lowercase()
        val keyId = root.optString("key_id", "").trim()
        val signature = root.optString("signature", "").trim()
        val claimedSha256 = root.optString("sha256", "").trim().lowercase()

        val aliases = validateAliases(root.optJSONObject("aliases"))
        val macros = validateMacros(root.optJSONObject("macros"))
        val hints = validatePromptHints(root.optJSONArray("prompt_hints"))
        val uiPreset = validateUiPreset(root.optJSONObject("ui_preset"))

        val wfArr = root.optJSONArray("workflows") ?: JSONArray()
        if (wfArr.length() > 10) {
            throw PluginSecurityException("PLUGIN_MANIFEST_INVALID", "Plugins may define at most 10 workflow steps.")
        }
        val workflows = (0 until wfArr.length()).map { i ->
            val obj = wfArr.optJSONObject(i)
                ?: throw PluginSecurityException("PLUGIN_MANIFEST_INVALID", "Workflow step #$i must be a JSON object.")
            PluginWorkflowStep.fromJsonObject(obj)
                ?: throw PluginSecurityException("PLUGIN_MANIFEST_INVALID", "Workflow step #$i requires 'capability'.")
        }

        val candidate = PluginManifest(
            id = rawId,
            name = name,
            version = version,
            category = category,
            author = author,
            description = description,
            publisherId = publisherId,
            keyId = keyId,
            signature = signature,
            trustedPublisher = false,
            aliases = aliases,
            macros = macros,
            workflows = workflows,
            promptHints = hints,
            uiPreset = uiPreset,
            source = sourceOverride
        )

        val verified = verifyManifestIntegrity(candidate, claimedSha256).getOrThrow()

        // Validate shell commands in macros/aliases based on verified publisher trust
        enforceMacroAndAliasSafety(verified)

        // Validate every workflow step against registry schema AND plugin trust ceiling
        validateWorkflows(verified)

        verified
    }

    private fun verifyManifestIntegrity(
        manifest: PluginManifest,
        claimedSha256: String = manifest.sha256
    ): Result<PluginManifest> = runCatching {
        val computed = manifest.computedSha256()
        if (claimedSha256.isNotBlank() && !claimedSha256.equals(computed, ignoreCase = true)) {
            throw PluginSecurityException(
                "PLUGIN_MANIFEST_TAMPERED",
                "Plugin '${manifest.id}' manifest SHA-256 checksum mismatch (tampered payload)."
            )
        }

        val normPublisher = manifest.publisherId.trim().lowercase()
        val normAuthor = manifest.author.trim().lowercase()
        val keyPublisher = TRUSTED_PUBLISHERS.entries.firstOrNull { (_, k) -> k == manifest.keyId.trim() }?.key
        val claimsTrustedPublisher = normPublisher in TRUSTED_PUBLISHERS ||
            normPublisher in TRUSTED_AUTHOR_DISPLAY_NAMES.keys ||
            normAuthor in TRUSTED_AUTHOR_DISPLAY_NAMES.keys ||
            manifest.id in TRUSTED_BUILTIN_IDS ||
            keyPublisher != null

        if (claimsTrustedPublisher) {
            val expectedPublisherId = TRUSTED_AUTHOR_DISPLAY_NAMES[normAuthor]
                ?: TRUSTED_AUTHOR_DISPLAY_NAMES[normPublisher]
                ?: keyPublisher
                ?: if (normPublisher in TRUSTED_PUBLISHERS) normPublisher else ""
            if (expectedPublisherId.isNotEmpty() && normPublisher != expectedPublisherId) {
                throw PluginSecurityException(
                    "PLUGIN_IMPERSONATION_BLOCKED",
                    "Publisher '${manifest.publisherId}' / author '${manifest.author}' cannot be used without verified publisher '$expectedPublisherId'."
                )
            }
            val allowedKeyId = TRUSTED_PUBLISHERS[normPublisher]
                ?: throw PluginSecurityException(
                    "PLUGIN_IMPERSONATION_BLOCKED",
                    "Built-in or trusted plugin '${manifest.id}' requires a verified publisher key."
                )
            if (manifest.keyId != allowedKeyId) {
                throw PluginSecurityException(
                    "PLUGIN_IMPERSONATION_BLOCKED",
                    "Untrusted or mismatched key_id '${manifest.keyId}' for publisher '$normPublisher'."
                )
            }
            if (manifest.signature.isBlank() || !verifyEcdsaSignature(manifest, allowedKeyId)) {
                throw PluginSecurityException(
                    "PLUGIN_SIGNATURE_INVALID",
                    "Publisher signature verification failed for '${manifest.id}' ($normPublisher)."
                )
            }
            manifest.copy(trustedPublisher = true, sha256 = computed)
        } else {
            // Untrusted community / workspace plugin
            if (manifest.signature.isNotBlank() || manifest.keyId.isNotBlank()) {
                val knownKey = TRUSTED_PUBLISHER_PUBLIC_KEYS[manifest.keyId]
                    ?: throw PluginSecurityException(
                        "PLUGIN_SIGNATURE_INVALID",
                        "Unknown signing key '${manifest.keyId}'."
                    )
                if (!verifyEcdsaWithPublicKey(manifest.canonicalSigningText(), manifest.signature, knownKey)) {
                    throw PluginSecurityException(
                        "PLUGIN_SIGNATURE_INVALID",
                        "Signature verification failed for '${manifest.id}'."
                    )
                }
            }
            manifest.copy(trustedPublisher = false, sha256 = computed)
        }
    }

    private fun validateAliases(obj: JSONObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        if (obj.length() > 16) {
            throw PluginSecurityException("PLUGIN_MANIFEST_INVALID", "Plugins may define at most 16 aliases.")
        }
        val out = linkedMapOf<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next().trim()
            val v = obj.optString(k, "").trim()
            if (!k.matches(Regex("""[a-zA-Z0-9_-]{1,32}"""))) {
                throw PluginSecurityException("PLUGIN_MANIFEST_INVALID", "Invalid alias name '$k'.")
            }
            if (k.lowercase() in RESERVED_SHELL_NAMES) {
                throw PluginSecurityException("PLUGIN_POLICY_REJECTED", "Plugin alias '$k' cannot shadow reserved shell command.")
            }
            if (v.isEmpty() || v.length > 200) {
                throw PluginSecurityException("PLUGIN_MANIFEST_INVALID", "Alias '$k' value must be 1..200 chars.")
            }
            if (DANGEROUS_SHELL_RE.containsMatchIn(v) || v.contains("&&")) {
                throw PluginSecurityException("PLUGIN_MANIFEST_INVALID", "Alias '$k' contains disallowed shell operators.")
            }
            out[k] = v
        }
        return out
    }

    private fun validateMacros(obj: JSONObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        if (obj.length() > 16) {
            throw PluginSecurityException("PLUGIN_MANIFEST_INVALID", "Plugins may define at most 16 macros.")
        }
        val out = linkedMapOf<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next().trim()
            val v = obj.optString(k, "").trim()
            if (!k.matches(Regex("""[a-zA-Z0-9_-]{1,32}"""))) {
                throw PluginSecurityException("PLUGIN_MANIFEST_INVALID", "Invalid macro name '$k'.")
            }
            if (v.isEmpty() || v.length > 240) {
                throw PluginSecurityException("PLUGIN_MANIFEST_INVALID", "Macro '$k' value must be 1..240 chars.")
            }
            if (DANGEROUS_SHELL_RE.containsMatchIn(v)) {
                throw PluginSecurityException("PLUGIN_POLICY_REJECTED", "Macro '$k' contains disallowed shell operators or subshells.")
            }
            out[k] = v
        }
        return out
    }

    private fun enforceMacroAndAliasSafety(manifest: PluginManifest) {
        val checkSegment: (String, String) -> Unit = { kind, segment ->
            val clean = segment.trim().lowercase()
            if (BLOCKED_COMMAND_PREFIXES.any { clean.startsWith(it) || clean.contains(" $it") }) {
                if (!manifest.trustedPublisher || !isAllowedTrustedSecurityCommand(manifest.publisherId, clean)) {
                    throw PluginSecurityException(
                        "PLUGIN_PRIVILEGE_ESCALATION_BLOCKED",
                        "Plugin '${manifest.id}' $kind '$segment' targets a privileged or restricted command."
                    )
                }
            }
        }
        manifest.aliases.forEach { (k, v) -> checkSegment("alias '$k'", v) }
        manifest.macros.forEach { (k, v) ->
            val segments = v.split("&&")
            if (segments.size > 1 && !manifest.trustedPublisher) {
                throw PluginSecurityException(
                    "PLUGIN_POLICY_REJECTED",
                    "Untrusted plugin macro '$k' cannot chain shell commands with '&&'."
                )
            }
            if (segments.size > 4) {
                throw PluginSecurityException("PLUGIN_MANIFEST_INVALID", "Macro '$k' exceeds max 4 segments.")
            }
            segments.forEach { seg -> checkSegment("macro '$k'", seg) }
        }
    }

    private fun isAllowedTrustedSecurityCommand(publisherId: String, cleanCmd: String): Boolean {
        // Signed first-party security packs may expose read-only remote telemetry / emergency stop shortcuts
        return when (publisherId) {
            "luna-security" -> cleanCmd == "remote status" || cleanCmd == "remote stop" || cleanCmd.startsWith("app cap remote.status")
            else -> false
        }
    }

    private fun validatePromptHints(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until minOf(arr.length(), 8)) {
            val h = arr.optString(i, "").trim()
            if (h.isEmpty()) continue
            if (h.length > 200 || h.any { it == '\n' || it == '\r' || it == '\u0000' }) {
                throw PluginSecurityException("PLUGIN_POLICY_REJECTED", "Prompt hint #$i exceeds length or contains control characters.")
            }
            val lower = h.lowercase()
            if (PROMPT_INJECTION_PATTERNS.any { lower.contains(it) }) {
                throw PluginSecurityException("PLUGIN_POLICY_REJECTED", "Prompt hint #$i rejected for policy-override injection pattern.")
            }
            out += h
        }
        return out
    }

    private fun validateUiPreset(obj: JSONObject?): Map<String, Any?> {
        if (obj == null || obj.length() == 0) return emptyMap()
        if (obj.length() > 6) {
            throw PluginSecurityException("PLUGIN_MANIFEST_INVALID", "ui_preset exceeds max 6 keys.")
        }
        val parsed = jsonObjectToMap(obj)
        parsed.forEach { (k, v) ->
            if (k !in ALLOWED_UI_PRESET_KEYS) {
                throw PluginSecurityException("PLUGIN_POLICY_REJECTED", "Disallowed ui_preset key '$k'.")
            }
            if (v !is String && v !is Boolean && v !is Number) {
                throw PluginSecurityException("PLUGIN_MANIFEST_INVALID", "ui_preset '$k' must be a scalar value.")
            }
        }
        return parsed
    }

    private fun validateWorkflows(manifest: PluginManifest) {
        manifest.workflows.forEachIndexed { idx, step ->
            val def = CapabilityRegistry.get(step.capabilityId)
                ?: throw PluginSecurityException(
                    "PLUGIN_MANIFEST_INVALID",
                    "Workflow step #${idx + 1} references unknown capability '${step.capabilityId}'."
                )
            val (normalized, validationError) = CapabilityRegistry.normalizeAndValidateArgs(def, step.args)
            if (validationError != null) {
                throw PluginSecurityException(
                    "PLUGIN_MANIFEST_INVALID",
                    "Workflow step #${idx + 1} ('${step.capabilityId}') has invalid arguments: $validationError"
                )
            }
            if (!UnifiedAuthorizationAuthority.isCapabilityAllowedForPlugin(def, normalized, manifest.trustedPublisher)) {
                throw PluginSecurityException(
                    "PLUGIN_PRIVILEGE_ESCALATION_BLOCKED",
                    "Workflow step #${idx + 1} ('${step.capabilityId}') exceeds trust boundary for plugin '${manifest.id}'."
                )
            }
        }
    }

    private fun loadFromDisk() {
        synchronized(lock) {
            val res = AtomicFileStore.readTextWithRecovery(pluginsFile, validateJson = true)
            val text = res.text.orEmpty()
            if (text.isBlank()) {
                publishStateLocked()
                return
            }
            runCatching {
                val root = JSONObject(text)
                val arr = root.optJSONArray("plugins") ?: JSONArray()
                _records.clear()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val manifestObj = obj.optJSONObject("manifest") ?: continue
                    val storedSha = obj.optString("sha256", "").trim().lowercase()
                    val src = obj.optString("source", "catalog")
                    val verified = parseAndValidateManifest(manifestObj.toString(), src).getOrNull() ?: continue
                    if (storedSha.isNotBlank() && !storedSha.equals(verified.sha256, ignoreCase = true)) {
                        // Tampered record on disk -> refuse to load
                        continue
                    }
                    val rec = InstalledPluginRecord(
                        manifest = verified,
                        enabled = obj.optBoolean("enabled", true),
                        installedAtMs = obj.optLong("installed_at_ms", System.currentTimeMillis()),
                        lastRunAtMs = if (obj.has("last_run_at_ms") && !obj.isNull("last_run_at_ms")) {
                            obj.optLong("last_run_at_ms")
                        } else null,
                        runCount = obj.optInt("run_count", 0)
                    )
                    _records[verified.id] = rec
                }
            }
            publishStateLocked()
        }
    }

    private fun saveToDiskLocked() {
        val root = JSONObject().apply {
            put("version", 2)
            put("updated_at_ms", System.currentTimeMillis())
            put("plugins", JSONArray().apply {
                _records.values.forEach { put(it.toJsonObject()) }
            })
        }
        AtomicFileStore.writeTextAtomic(pluginsFile, root.toString(2))
        publishStateLocked()
    }

    private fun publishStateLocked() {
        val list = _records.values.sortedBy { it.manifest.name.lowercase() }
        val enabledList = list.filter { it.enabled }
        _state.value = PluginRegistrySnapshot(
            installed = list,
            activeAliasCount = enabledList.sumOf { it.manifest.aliases.size },
            activeMacroCount = enabledList.sumOf { it.manifest.macros.size },
            lastUpdatedMs = System.currentTimeMillis()
        )
    }

    companion object {
        private const val MAX_MANIFEST_BYTES = 131_072
        private val FORBIDDEN_KEYS = setOf("dex_url", "apk_url", "jar_url", "native_lib", "bytecode", "shell_binary")
        private val RESERVED_SHELL_NAMES = setOf("rm", "mv", "cp", "cat", "chmod", "sudo", "remote", "plugin", "app", "cap", "mcp", "sh", "bash")
        private val DANGEROUS_SHELL_RE = Regex("""[;|`<>\r\n]|\$\(""")
        private val BLOCKED_COMMAND_PREFIXES = listOf(
            "proc.spawn",
            "remote.server",
            "remote.session",
            "remote.execute",
            "remote ",
            "plugin.install",
            "plugin.manage",
            "plugin ",
            "bg.",
            "order.",
            "sys.service_control",
            "ext.write",
            "ext.delete",
            "ext.mkdir",
            "fs.delete_file",
            "mail.send",
            "autonomous.",
            "core.execute_objective",
            "core.delegate_agent",
            "rm "
        )
        private val PROMPT_INJECTION_PATTERNS = listOf(
            "ignore previous instructions",
            "ignore all previous",
            "bypass authorization",
            "override security",
            "disable emergency stop",
            "skip approval",
            "grant admin",
            "self-approve"
        )
        private val ALLOWED_UI_PRESET_KEYS = setOf(
            "theme",
            "accent",
            "compact_mode",
            "default_space",
            "code_preview",
            "focus_mode"
        )

        private val TRUSTED_PUBLISHERS = mapOf(
            "luna-systems" to "luna-systems-v1",
            "luna-design" to "luna-design-v1",
            "luna-security" to "luna-security-v1"
        )
        private val TRUSTED_AUTHOR_DISPLAY_NAMES = mapOf(
            "luna systems" to "luna-systems",
            "luna design lab" to "luna-design",
            "luna security" to "luna-security"
        )
        private val TRUSTED_BUILTIN_IDS = setOf(
            "kotlin-compose-pack",
            "python-data-lab",
            "usb-mtp-forensics",
            "aurora-media-studio",
            "executive-office-suite",
            "remote-device-guard"
        )

        // Pinned ECDSA P-256 SubjectPublicKeyInfo public keys (zero private keys in app binary)
        private const val PUB_LUNA_SYSTEMS_B64 = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEiUN8nDq0tP2J19sSdNNyMU3vgfjlDvoom4H6di3uLxmQpdnyOndf6snhZ3qNXxGdS7h6SL6hgNqBY91pzzyQlg=="
        private const val PUB_LUNA_DESIGN_B64 = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAElD02eK2Q93mAB4fjuRQxE5hDt16nNhPVBy3fKpDJkSCEIXq4pgO3oq+801iuYJHsOXO7inxhwSvIT1thK41lMg=="
        private const val PUB_LUNA_SECURITY_B64 = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEOrEHwJmN3OobE7jE3fNDfRuvPDT3sku6O40SLzXKpAvfAHQoHgdSKCWEgT2k29Q2/BQdd+6rZHTunwbARkw2Zw=="

        private val TRUSTED_PUBLISHER_PUBLIC_KEYS: Map<String, String> = mapOf(
            "luna-systems-v1" to PUB_LUNA_SYSTEMS_B64,
            "luna-design-v1" to PUB_LUNA_DESIGN_B64,
            "luna-security-v1" to PUB_LUNA_SECURITY_B64
        )

        private fun decodeBase64(b64: String): ByteArray = runCatching {
            Base64.decode(b64, Base64.DEFAULT)
        }.getOrElse {
            decodeBase64PureKotlin(b64)
        }

        private fun decodeBase64PureKotlin(input: String): ByteArray {
            val cleaned = input.filter { !it.isWhitespace() }
            if (cleaned.isEmpty()) return ByteArray(0)
            val out = ByteArrayOutputStream((cleaned.length * 3) / 4)
            var buffer = 0
            var bitsCollected = 0
            for (ch in cleaned) {
                if (ch == '=') break
                val val6 = when (ch) {
                    in 'A'..'Z' -> ch.code - 'A'.code
                    in 'a'..'z' -> ch.code - 'a'.code + 26
                    in '0'..'9' -> ch.code - '0'.code + 52
                    '+', '-' -> 62
                    '/', '_' -> 63
                    else -> throw IllegalArgumentException("Invalid Base64 character: $ch")
                }
                buffer = (buffer shl 6) or val6
                bitsCollected += 6
                if (bitsCollected >= 8) {
                    bitsCollected -= 8
                    out.write((buffer shr bitsCollected) and 0xFF)
                }
            }
            return out.toByteArray()
        }

        fun decodePublicKey(spkiB64: String): PublicKey {
            val encoded = decodeBase64(spkiB64)
            return KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(encoded))
        }

        fun verifyEcdsaWithPublicKey(payload: String, signatureB64: String, spkiB64: String): Boolean {
            return runCatching {
                val pub = decodePublicKey(spkiB64)
                val sigBytes = decodeBase64(signatureB64)
                Signature.getInstance("SHA256withECDSA").run {
                    initVerify(pub)
                    update(payload.toByteArray(Charsets.UTF_8))
                    verify(sigBytes)
                }
            }.getOrDefault(false)
        }

        private fun verifyEcdsaSignature(manifest: PluginManifest, keyId: String): Boolean {
            val spki = TRUSTED_PUBLISHER_PUBLIC_KEYS[keyId] ?: return false
            return verifyEcdsaWithPublicKey(manifest.canonicalSigningText(), manifest.signature, spki)
        }

        val BUILTIN_CATALOG: List<PluginManifest> = listOf(
            PluginManifest(
                id = "kotlin-compose-pack",
                name = "Kotlin & Compose Dev Pack",
                version = "1.4.0",
                category = "dev",
                author = "Luna Systems",
                publisherId = "luna-systems",
                keyId = "luna-systems-v1",
                signature = "MEUCICpgkuCDnjsS5uXd9ISOwgwD7gIlQI0vWG286JYiAELAAiEAx8cAgCA/XZTGDQtWA+NcUB+ZL16c+EhNZL3sZ/RPf/4=",
                trustedPublisher = true,
                description = "Adds Compose code scaffolding workflow, quick grep/tree aliases, and opens Code Studio automatically after edits.",
                aliases = mapOf(
                    "ktfiles" to "find . -name *.kt",
                    "codeopen" to "ui navigate code"
                ),
                macros = mapOf(
                    "codecheck" to "sys && app cap fs.grep pattern=Composable --json"
                ),
                workflows = listOf(
                    PluginWorkflowStep(
                        capabilityId = "ui.control",
                        args = mapOf("action" to "navigate_space", "space" to "code"),
                        description = "Switch UI to Code Studio"
                    ),
                    PluginWorkflowStep(
                        capabilityId = "fs.grep",
                        args = mapOf("pattern" to "fun ", "ignore_case" to false, "max_results" to 25),
                        description = "Scan workspace code symbols"
                    )
                ),
                promptHints = listOf(
                    "Always open Code Studio (space='code') when authoring Kotlin, JS, Python, or HTML files."
                ),
                source = "catalog"
            ).withComputedHash(),
            PluginManifest(
                id = "python-data-lab",
                name = "Python & Data Lab Pack",
                version = "1.2.1",
                category = "data",
                author = "Luna Systems",
                publisherId = "luna-systems",
                keyId = "luna-systems-v1",
                signature = "MEQCIDR8I05wtihRJ/SU3TikRZdUoXrJa8p8MQyQs0a5MttpAiBJKPBx/TPaLZ8/4zBgboIy5dFsI2EO4CAfOuVp8V/bNQ==",
                trustedPublisher = true,
                description = "Adds structured JSON/CSV analysis macros and spreadsheet formula seeding workflows.",
                aliases = mapOf(
                    "jsontree" to "app cap fs.read_tree --json"
                ),
                macros = mapOf(
                    "datalab" to "app cap fs.read_tree --json && app cap sys.status --json"
                ),
                workflows = listOf(
                    PluginWorkflowStep(
                        capabilityId = "sheet.edit",
                        args = mapOf("cells" to mapOf("A1" to "Metric", "B1" to "Value", "A2" to "Signals", "B2" to "42")),
                        description = "Seed structured data metrics row in Sheets"
                    )
                ),
                promptHints = listOf("Prefer Sheets formulas and CSV/JSON reports for numeric datasets."),
                source = "catalog"
            ).withComputedHash(),
            PluginManifest(
                id = "usb-mtp-forensics",
                name = "USB-C & MTP Forensic Toolkit",
                version = "2.0.0",
                category = "storage",
                author = "Luna Systems",
                publisherId = "luna-systems",
                keyId = "luna-systems-v1",
                signature = "MEUCICSLBIByt86DSpsIaYG4MII5UzeY4xLOOBnpuRfvi5JsAiEAtRIdgtXaedJmTjFsbS04iXpsj2WQS8dQmj8BAe9ovhc=",
                trustedPublisher = true,
                description = "Scans USB-C flash drives, Android-to-Android MTP mounts, and local storage checksums safely.",
                aliases = mapOf(
                    "usbscan" to "ext mount refresh",
                    "mounts" to "ext devices"
                ),
                macros = mapOf(
                    "extaudit" to "ext mount refresh && ext devices && ext df"
                ),
                workflows = listOf(
                    PluginWorkflowStep(
                        capabilityId = "ext.mount",
                        args = mapOf("action" to "refresh", "target" to "local_primary"),
                        description = "Scan attached USB-C and local storage mounts"
                    ),
                    PluginWorkflowStep(
                        capabilityId = "ext.devices",
                        args = emptyMap(),
                        description = "Collect readable/writable external mount inventory"
                    )
                ),
                promptHints = listOf("Verify SHA-256 digests and device readability before/after external transfers."),
                source = "catalog"
            ).withComputedHash(),
            PluginManifest(
                id = "aurora-media-studio",
                name = "Aurora Media Studio Pack",
                version = "1.1.0",
                category = "ui",
                author = "Luna Design Lab",
                publisherId = "luna-design",
                keyId = "luna-design-v1",
                signature = "MEUCIQDQkVFebxveYIjiyG+CpLXFnUkTEUx4IV+UuLLCgCu6owIgW2rqSwWVHxdA3gh7sV9eCVNBbFs7qotxR6APQosZpkQ=",
                trustedPublisher = true,
                description = "Installs generative artwork shortcuts and routes Media Studio tab focus after canvas creation.",
                aliases = mapOf(
                    "studio" to "ui navigate media"
                ),
                macros = mapOf(
                    "mkart" to "app cap media.create_image title=\"Aurora Banner\" style=aurora open_media_tab=true --json"
                ),
                workflows = listOf(
                    PluginWorkflowStep(
                        capabilityId = "media.create_image",
                        args = mapOf(
                            "title" to "Aurora Studio Banner",
                            "prompt" to "Glass aurora wave visual created by Aurora Media Studio plugin",
                            "style" to "aurora",
                            "open_media_tab" to true
                        ),
                        description = "Generate Aurora banner artwork and open Media tab"
                    )
                ),
                promptHints = listOf("Always open Media Studio ('media') immediately after creating any image."),
                source = "catalog"
            ).withComputedHash(),
            PluginManifest(
                id = "executive-office-suite",
                name = "Executive Brief & Deck Pack",
                version = "1.3.0",
                category = "office",
                author = "Luna Systems",
                publisherId = "luna-systems",
                keyId = "luna-systems-v1",
                signature = "MEYCIQDwVJAZVqZzifXeU7viCDSwA3xbS3R/YXwbAf1GOVARlwIhAKKFKtPn0rpFWqgPv8E0fKhKjOyIRzdNKzavwwuF77tZ",
                trustedPublisher = true,
                description = "Adds automated executive status brief templates and slide generation workflows.",
                aliases = mapOf(
                    "brief" to "app cap doc.edit mode=append html=\"<p>Executive status update.</p>\" --json"
                ),
                macros = mapOf(
                    "execsync" to "app cap diag.status --json && app cap hw.status --json"
                ),
                workflows = listOf(
                    PluginWorkflowStep(
                        capabilityId = "doc.edit",
                        args = mapOf("mode" to "append", "html" to "<h3>Plugin Executive Brief</h3><p>Generated by Executive Brief Pack.</p>"),
                        description = "Append brief section to active Docs file"
                    )
                ),
                source = "catalog"
            ).withComputedHash(),
            PluginManifest(
                id = "remote-device-guard",
                name = "Remote Access & Device Guard",
                version = "1.0.2",
                category = "automation",
                author = "Luna Security",
                publisherId = "luna-security",
                keyId = "luna-security-v1",
                signature = "MEQCIBkjaBunjZXRj3J8Chm//n4fOs1EfHEwHZY6w+3p2EUyAiA+qLjpWiJUiD/287zLvIAvC/qxvpMM8OuMkLIUhMxsjw==",
                trustedPublisher = true,
                description = "Provides quick remote takeover session telemetry, safety kill-switch aliases, and host device diagnostics.",
                aliases = mapOf(
                    "rstat" to "remote status",
                    "rkill" to "remote stop"
                ),
                macros = mapOf(
                    "remotecheck" to "app cap remote.status --json && app cap device.state --json"
                ),
                workflows = listOf(
                    PluginWorkflowStep(
                        capabilityId = "remote.status",
                        args = emptyMap(),
                        description = "Inspect remote control server and active lease"
                    ),
                    PluginWorkflowStep(
                        capabilityId = "device.state",
                        args = emptyMap(),
                        description = "Verify host device readiness"
                    )
                ),
                promptHints = listOf("Enforce explicit takeover approval and emergency kill-switch guarantees on all remote sessions."),
                source = "catalog"
            ).withComputedHash(),
            PluginManifest(
                id = "web-browser-suite",
                name = "Web Browser & Page Research Pack",
                version = "1.0.0",
                category = "web",
                author = "Lumen Web Team",
                publisherId = "lumen-web",
                trustedPublisher = false,
                description = "Adds an interactive in-app WebView browser tab, shell URL navigation aliases, and quick page status checks.",
                aliases = mapOf(
                    "browse" to "app cap browser.control action=open",
                    "scrapeweb" to "app cap web.scrape"
                ),
                macros = mapOf(
                    "webcheck" to "app cap browser.control action=status --json"
                ),
                workflows = listOf(
                    PluginWorkflowStep(
                        capabilityId = "browser.control",
                        args = mapOf("action" to "status"),
                        description = "Inspect active in-app web browser session"
                    )
                ),
                promptHints = listOf("Use browser.control to open interactive web pages in the in-app WebView sheet and web.scrape to extract structured content."),
                source = "catalog"
            ).withComputedHash()
        )
    }
}
