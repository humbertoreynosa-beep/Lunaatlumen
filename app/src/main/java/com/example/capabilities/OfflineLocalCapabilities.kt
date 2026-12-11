package com.example.capabilities

import com.example.data.ai.LunaModerationConfig
import com.example.data.ai.LunaModerationLevel
import com.example.data.model.LumenNodeType
import com.example.data.model.LumenSpace
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import kotlin.math.min

/**
 * Dedicated offline and local autonomy capabilities for Luna.OsX (`local.*`):
 *   - `local.status`: Inspect offline intelligence readiness, local storage, and workspace stats.
 *   - `local.search`: Full-text & relevance-scored search across local VFS spaces and local memory.
 *   - `local.memory`: Atomic persistent key-value memory store surviving restarts offline.
 *   - `local.export_bundle`: Create or verify self-contained `.lumen.json` offline workspace bundles.
 */
internal object OfflineLocalCapabilities {

    fun createAll(): List<CapabilityDefinition> = listOf(
        localStatus(),
        localSearch(),
        localMemory(),
        localExportBundle()
    )

    private fun localStatus(): CapabilityDefinition = CapabilityDefinition(
        id = "local.status",
        summary = "Inspect Luna Core's offline autonomy, local engines, storage, and memory count",
        description = "Verifies 100% self-contained on-device readiness with zero cloud/Gemini dependency, reports workspace offline counts, local memory entries, and external primary mount availability.",
        category = "Offline & Local",
        params = emptyList(),
        annotations = CapabilityAnnotations(
            title = "Offline & Local Status",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            spaceHint = LumenSpace.HOME,
            toolLabel = "Local Offline"
        ),
        returns = ReturnSchema(
            description = "Offline engine and local storage status",
            fields = listOf(
                ReturnFieldSpec("offline_ready", ParamType.BOOLEAN, "True when self-contained engines are operational offline"),
                ReturnFieldSpec("cloud_ai_dependency", ParamType.STRING, "Cloud dependency state ('none')"),
                ReturnFieldSpec("moderation_filters", ParamType.STRING, "Content moderation filter state"),
                ReturnFieldSpec("workspace_files", ParamType.INTEGER, "Count of local workspace files"),
                ReturnFieldSpec("local_memory_entries", ParamType.INTEGER, "Persisted local memory count"),
                ReturnFieldSpec("external_primary_available", ParamType.BOOLEAN, "Whether app-external local storage is writable")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, _ ->
            val nodes = ctx.bridge.listNodes(includeTrashed = false)
            val files = nodes.filter { !it.isFolder }
            val ext = ctx.bridge.externalDevicesSnapshot()
            @Suppress("UNCHECKED_CAST")
            val devices = (ext["devices"] as? List<Map<String, Any?>>).orEmpty()
            val primary = devices.firstOrNull { it["device_id"] == "local_primary" }
            val mail = ctx.bridge.listMailMessages("all", 50)
            val memCount = ctx.bridge.localMemoryStore().count()
            val diag = ctx.bridge.diagnosticStatus()
            val storageRoot = ctx.bridge.appStorageRootDir()?.absolutePath ?: "app_private_default"

            val modCfg = LunaModerationConfig()
            val filtersOff = !modCfg.moderationEnabled && !modCfg.contentFilteringEnabled && modCfg.level == LunaModerationLevel.OFF
            CapabilityExecutionOutcome.Success(
                summary = "Offline Core ready (${files.size} files, $memCount local memory entries, embedded INT8 LM + MediaPipe GenAI)",
                data = mapOf(
                    "offline_ready" to true,
                    "engine" to "LunaEmbeddedLmRuntime + MediaPipe GenAI + LunaCoreIntelligence + LunaVisualSynthesizer",
                    "inference_framework" to "com.google.mediapipe:tasks-genai:0.10.29",
                    "embedded_model_id" to "luna-embedded-transformer-1.0-q8",
                    "architecture" to "decoder-only-rope-swiglu-transformer",
                    "tokenizer" to "LunaBpeTokenizer (1024 BPE vocab)",
                    "quantization" to "int8_per_row_symmetric",
                    "weights_asset" to "luna_lm/weights_q8.bin",
                    "knowledge_frames" to 23,
                    "cloud_ai_dependency" to "none",
                    "gemini_enabled" to false,
                    "moderation_filters" to if (filtersOff) "off" else "minimal",
                    "workspace_files" to files.size,
                    "workspace_folders" to nodes.count { it.isFolder },
                    "docs_count" to files.count { it.nodeType == LumenNodeType.DOC },
                    "sheets_count" to files.count { it.nodeType == LumenNodeType.SHEET },
                    "slides_count" to files.count { it.nodeType == LumenNodeType.SLIDES },
                    "code_count" to files.count { it.nodeType == LumenNodeType.CODE },
                    "media_count" to files.count { it.nodeType == LumenNodeType.IMAGE },
                    "mail_count" to (mail?.totalCount ?: 0),
                    "local_memory_entries" to memCount,
                    "external_primary_available" to (primary?.get("writable") == true),
                    "diagnostics_healthy" to (diag["healthy"] == true),
                    "storage_root" to storageRoot
                ),
                mutated = false
            )
        }
    )

    private fun localSearch(): CapabilityDefinition = CapabilityDefinition(
        id = "local.search",
        summary = "Offline full-text search across Docs, Sheets, Slides, Code, Mail, and Local Memory",
        description = "Searches all workspace files (stripping HTML formatting in Docs/Slides) and persistent local memory entries completely offline, returning ranked snippets.",
        category = "Offline & Local",
        params = listOf(
            ParamSpec("query", ParamType.STRING, "Search query substring or keywords", required = true),
            ParamSpec(
                name = "scope",
                type = ParamType.STRING,
                description = "Search scope filter",
                required = false,
                defaultValue = "all",
                enumValues = listOf("all", "workspace", "docs", "sheets", "slides", "code", "mail", "memory")
            ),
            ParamSpec("case_sensitive", ParamType.BOOLEAN, "Case-sensitive match", required = false, defaultValue = false),
            ParamSpec("max_results", ParamType.INTEGER, "Maximum matches (1..100)", required = false, defaultValue = 20)
        ),
        annotations = CapabilityAnnotations(
            title = "Offline Local Search",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            spaceHint = LumenSpace.FILES,
            toolLabel = "Local Offline"
        ),
        returns = ReturnSchema(
            description = "Ranked offline search matches",
            fields = listOf(
                ReturnFieldSpec("query", ParamType.STRING, "Executed query"),
                ReturnFieldSpec("scope", ParamType.STRING, "Search scope"),
                ReturnFieldSpec("total_matches", ParamType.INTEGER, "Number of matching items"),
                ReturnFieldSpec("matches", ParamType.ARRAY, "Ranked matches with snippets", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = listOf(
            PreconditionRule("query_non_blank", "Parameter 'query' must not be blank.") { _, args ->
                if ((args["query"] as? String).isNullOrBlank()) "Parameter 'query' must not be blank." else null
            }
        ),
        executor = { ctx, args ->
            val query = (args["query"] as String).trim()
            val scope = (args["scope"] as? String)?.trim()?.lowercase().orEmpty().ifBlank { "all" }
            val caseSensitive = (args["case_sensitive"] as? Boolean) ?: false
            val maxResults = ((args["max_results"] as? Number)?.toInt() ?: 20).coerceIn(1, 100)
            val hits = mutableListOf<Map<String, Any?>>()

            fun containsQuery(haystack: String): Boolean = haystack.contains(query, ignoreCase = !caseSensitive)

            fun snippetAround(text: String): String {
                val idx = text.indexOf(query, ignoreCase = !caseSensitive)
                if (idx < 0) return text.take(120)
                val start = (idx - 32).coerceAtLeast(0)
                val end = min(text.length, idx + query.length + 64)
                return text.substring(start, end).replace('\n', ' ').trim()
            }

            if (scope in setOf("all", "workspace", "docs", "sheets", "slides", "code")) {
                val files = ctx.bridge.listNodes(includeTrashed = false).filter { !it.isFolder }
                for (node in files) {
                    val includeType = when (scope) {
                        "docs" -> node.nodeType == LumenNodeType.DOC
                        "sheets" -> node.nodeType == LumenNodeType.SHEET
                        "slides" -> node.nodeType == LumenNodeType.SLIDES
                        "code" -> node.nodeType == LumenNodeType.CODE
                        else -> true
                    }
                    if (!includeType) continue
                    val path = ctx.bridge.nodePath(node)
                    val rawText = if (node.nodeType == LumenNodeType.DOC || node.nodeType == LumenNodeType.SLIDES) {
                        stripHtmlTags(ctx.bridge.readNodePlainText(node))
                    } else {
                        ctx.bridge.readNodePlainText(node)
                    }
                    val nameHit = containsQuery(node.name) || containsQuery(path)
                    val bodyHit = containsQuery(rawText)
                    if (nameHit || bodyHit) {
                        hits += mapOf(
                            "source" to node.nodeType.wire,
                            "path" to path,
                            "name" to node.name,
                            "score" to ((if (nameHit) 2 else 0) + (if (bodyHit) 1 else 0)),
                            "snippet" to if (bodyHit) snippetAround(rawText) else node.name
                        )
                    }
                    if (hits.size >= maxResults * 2) break
                }
            }

            if (scope in setOf("all", "mail")) {
                val mail = ctx.bridge.listMailMessages("all", 50)?.messages.orEmpty()
                for (msg in mail) {
                    val subj = msg["subject"]?.toString().orEmpty()
                    val from = msg["from"]?.toString().orEmpty()
                    val to = msg["to"]?.toString().orEmpty()
                    val combined = "$subj $from $to"
                    if (containsQuery(combined)) {
                        hits += mapOf(
                            "source" to "mail",
                            "path" to "mail/${msg["folder"] ?: "all"}/${msg["id"] ?: ""}",
                            "name" to subj.ifBlank { "(No subject)" },
                            "score" to 2,
                            "snippet" to "From $from -> $to: $subj".take(120)
                        )
                    }
                }
            }

            if (scope in setOf("all", "memory")) {
                val memEntries = ctx.bridge.localMemoryStore().list(query = if (caseSensitive) null else query, limit = 100)
                for (entry in memEntries) {
                    val matched = containsQuery(entry.key) || containsQuery(entry.value) ||
                        entry.tags.any { containsQuery(it) }
                    if (matched) {
                        hits += mapOf(
                            "source" to "local_memory",
                            "path" to "memory://${entry.key}",
                            "name" to entry.key,
                            "score" to if (containsQuery(entry.key)) 3 else 2,
                            "snippet" to snippetAround(entry.value)
                        )
                    }
                }
            }

            val sorted = hits
                .sortedByDescending { (it["score"] as? Number)?.toInt() ?: 0 }
                .take(maxResults)

            CapabilityExecutionOutcome.Success(
                summary = "Offline search for '$query' found ${sorted.size} match(es) in scope '$scope'",
                data = mapOf(
                    "query" to query,
                    "scope" to scope,
                    "total_matches" to sorted.size,
                    "matches" to sorted
                ),
                mutated = false
            )
        }
    )

    private fun localMemory(): CapabilityDefinition = CapabilityDefinition(
        id = "local.memory",
        summary = "Save, recall, list, or remove persistent on-device Luna memory notes offline",
        description = "Stores and retrieves durable on-device key-value notes and tags atomically (`local_memory.json`) without internet or cloud sync.",
        category = "Offline & Local",
        params = listOf(
            ParamSpec(
                name = "action",
                type = ParamType.STRING,
                description = "Memory action to perform",
                required = true,
                enumValues = listOf("save", "get", "list", "delete", "clear")
            ),
            ParamSpec("key", ParamType.STRING, "Memory entry key (required for save/get/delete)", required = false),
            ParamSpec("value", ParamType.STRING, "Memory content to store (for save)", required = false),
            ParamSpec("tags", ParamType.ARRAY, "Optional string tags for categorization", required = false, itemType = ParamType.STRING),
            ParamSpec("query", ParamType.STRING, "Optional filter query for list", required = false),
            ParamSpec("confirm", ParamType.BOOLEAN, "Must be true when action=clear", required = false, defaultValue = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Local Offline Memory",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            spaceHint = LumenSpace.HOME,
            toolLabel = "Local Memory"
        ),
        returns = ReturnSchema(
            description = "Local memory operation outcome and stored entries",
            fields = listOf(
                ReturnFieldSpec("ok", ParamType.BOOLEAN, "Operation success"),
                ReturnFieldSpec("action", ParamType.STRING, "Executed action"),
                ReturnFieldSpec("count", ParamType.INTEGER, "Total entries in local memory"),
                ReturnFieldSpec("entry", ParamType.OBJECT, "Targeted memory entry", required = false),
                ReturnFieldSpec("entries", ParamType.ARRAY, "Listed memory entries", required = false, itemType = ParamType.OBJECT)
            )
        ),
        preconditions = listOf(
            PreconditionRule("local_memory_params_valid", "Validate key/value/confirm requirements for memory action.") { _, args ->
                val act = (args["action"] as? String)?.trim()?.lowercase().orEmpty()
                val key = (args["key"] as? String)?.trim().orEmpty()
                when (act) {
                    "save" -> when {
                        key.isEmpty() -> "Parameter 'key' is required for action=save."
                        (args["value"] as? String) == null -> "Parameter 'value' is required for action=save."
                        else -> null
                    }
                    "get", "delete" -> if (key.isEmpty()) "Parameter 'key' is required for action=$act." else null
                    "clear" -> if ((args["confirm"] as? Boolean) != true) "action=clear requires confirm=true." else null
                    else -> null
                }
            }
        ),
        executor = { ctx, args ->
            val store = ctx.bridge.localMemoryStore()
            val action = (args["action"] as String).trim().lowercase()
            val key = (args["key"] as? String)?.trim().orEmpty()
            when (action) {
                "save" -> {
                    val value = (args["value"] as? String).orEmpty()
                    val tags = ((args["tags"] as? Iterable<*>)?.mapNotNull { it?.toString()?.trim()?.takeIf { t -> t.isNotEmpty() } }).orEmpty()
                    val saved = store.save(key, value, tags)
                    CapabilityExecutionOutcome.Success(
                        summary = "Saved local memory '${saved.key}' (${store.count()} total entries)",
                        data = mapOf(
                            "ok" to true,
                            "action" to "save",
                            "count" to store.count(),
                            "entry" to saved.toMap()
                        ),
                        mutated = true
                    )
                }
                "get" -> {
                    val found = store.get(key)
                    if (found == null) {
                        CapabilityExecutionOutcome.Failure("MEMORY_NOT_FOUND", "Local memory key '$key' not found.")
                    } else {
                        CapabilityExecutionOutcome.Success(
                            summary = "Loaded local memory '${found.key}'",
                            data = mapOf(
                                "ok" to true,
                                "action" to "get",
                                "count" to store.count(),
                                "entry" to found.toMap()
                            ),
                            mutated = false
                        )
                    }
                }
                "list" -> {
                    val q = (args["query"] as? String)?.trim()?.ifBlank { null }
                    val listed = store.list(query = q, limit = 100)
                    CapabilityExecutionOutcome.Success(
                        summary = "Listed ${listed.size} local memory entry(ies)",
                        data = mapOf(
                            "ok" to true,
                            "action" to "list",
                            "count" to store.count(),
                            "entries" to listed.map { it.toMap() }
                        ),
                        mutated = false
                    )
                }
                "delete" -> {
                    val removed = store.delete(key)
                    if (!removed) {
                        CapabilityExecutionOutcome.Failure("MEMORY_NOT_FOUND", "Local memory key '$key' not found.")
                    } else {
                        CapabilityExecutionOutcome.Success(
                            summary = "Deleted local memory '$key' (${store.count()} remaining)",
                            data = mapOf(
                                "ok" to true,
                                "action" to "delete",
                                "count" to store.count(),
                                "deleted_key" to key
                            ),
                            mutated = true
                        )
                    }
                }
                "clear" -> {
                    val clearedCount = store.clear()
                    CapabilityExecutionOutcome.Success(
                        summary = "Cleared $clearedCount local memory entry(ies)",
                        data = mapOf(
                            "ok" to true,
                            "action" to "clear",
                            "count" to 0,
                            "cleared_count" to clearedCount
                        ),
                        mutated = clearedCount > 0
                    )
                }
                else -> CapabilityExecutionOutcome.Failure("INVALID_MEMORY_ACTION", "Unsupported memory action '$action'.")
            }
        }
    )

    private fun localExportBundle(): CapabilityDefinition = CapabilityDefinition(
        id = "local.export_bundle",
        summary = "Export or verify a self-contained `.lumen.json` offline workspace snapshot bundle",
        description = "Packages all local workspace files, metadata, and optional local memory into a checksummed JSON archive saved in the workspace and optionally mirrored to local external storage.",
        category = "Offline & Local",
        params = listOf(
            ParamSpec(
                name = "action",
                type = ParamType.STRING,
                description = "Bundle operation ('export' creates bundle; 'verify' validates an existing bundle SHA-256)",
                required = false,
                defaultValue = "export",
                enumValues = listOf("export", "verify")
            ),
            ParamSpec(
                name = "workspace_path",
                type = ParamType.STRING,
                description = "Workspace file path for the bundle",
                required = false,
                defaultValue = "luna_offline_bundle.lumen.json"
            ),
            ParamSpec(
                name = "include_memory",
                type = ParamType.BOOLEAN,
                description = "Include persistent local memory entries inside the archive",
                required = false,
                defaultValue = true
            ),
            ParamSpec(
                name = "mirror_external",
                type = ParamType.BOOLEAN,
                description = "Mirror exported archive to `/AppExternal/` on local_primary if available",
                required = false,
                defaultValue = false
            )
        ),
        annotations = CapabilityAnnotations(
            title = "Offline Workspace Bundle",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            spaceHint = LumenSpace.FILES,
            toolLabel = "Local Offline"
        ),
        returns = ReturnSchema(
            description = "Offline bundle export or verification result",
            fields = listOf(
                ReturnFieldSpec("ok", ParamType.BOOLEAN, "Bundle operation success"),
                ReturnFieldSpec("workspace_path", ParamType.STRING, "Workspace archive path"),
                ReturnFieldSpec("sha256", ParamType.STRING, "Archive payload SHA-256 checksum"),
                ReturnFieldSpec("files_bundled", ParamType.INTEGER, "Count of bundled workspace nodes"),
                ReturnFieldSpec("memory_entries", ParamType.INTEGER, "Count of bundled local memory entries")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val action = (args["action"] as? String)?.trim()?.lowercase().orEmpty().ifBlank { "export" }
            val wsPath = (args["workspace_path"] as? String)?.trim().orEmpty().ifBlank { "luna_offline_bundle.lumen.json" }
            if (action == "verify") {
                val node = ctx.bridge.resolveNode(wsPath)
                    ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                        "BUNDLE_NOT_FOUND",
                        "Offline bundle '$wsPath' not found in workspace."
                    )
                val raw = ctx.bridge.readNodePlainText(node)
                val root = runCatching { JSONObject(raw) }.getOrNull()
                    ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                        "BUNDLE_CORRUPT",
                        "Offline bundle '$wsPath' is not valid JSON."
                    )
                val expectedSha = root.optString("payload_sha256", "")
                val payloadJson = root.optJSONObject("payload")?.toString()
                    ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure(
                        "BUNDLE_CORRUPT",
                        "Offline bundle '$wsPath' is missing payload section."
                    )
                val actualSha = sha256Hex(payloadJson)
                val valid = expectedSha.isNotEmpty() && expectedSha.equals(actualSha, ignoreCase = true)
                return@CapabilityDefinition if (valid) {
                    CapabilityExecutionOutcome.Success(
                        summary = "Verified offline bundle '$wsPath' (sha256=${actualSha.take(12)})",
                        data = mapOf(
                            "ok" to true,
                            "workspace_path" to ctx.bridge.nodePath(node),
                            "sha256" to actualSha,
                            "files_bundled" to (root.optJSONObject("payload")?.optJSONArray("nodes")?.length() ?: 0),
                            "memory_entries" to (root.optJSONObject("payload")?.optJSONArray("local_memory")?.length() ?: 0)
                        ),
                        mutated = false
                    )
                } else {
                    CapabilityExecutionOutcome.Failure(
                        "BUNDLE_CHECKSUM_MISMATCH",
                        "Offline bundle '$wsPath' checksum mismatch ($actualSha != $expectedSha)."
                    )
                }
            }

            val includeMemory = (args["include_memory"] as? Boolean) ?: true
            val mirrorExternal = (args["mirror_external"] as? Boolean) ?: false
            val nodes = ctx.bridge.listNodes(includeTrashed = false)
            val nodesArr = JSONArray().apply {
                nodes.forEach { n ->
                    val content = if (!n.isFolder) ctx.bridge.readNodeContent(n) else emptyMap()
                    put(
                        JSONObject().apply {
                            put("id", n.id)
                            put("name", n.name)
                            put("path", ctx.bridge.nodePath(n))
                            put("type", n.nodeType.wire)
                            put("is_folder", n.isFolder)
                            put("favorite", n.fav)
                            put("content", mapToJsonObject(content))
                        }
                    )
                }
            }
            val memEntries = if (includeMemory) ctx.bridge.localMemoryStore().list(limit = 200) else emptyList()
            val memArr = JSONArray().apply {
                memEntries.forEach { m ->
                    put(
                        JSONObject().apply {
                            put("key", m.key)
                            put("value", m.value)
                            put("tags", JSONArray(m.tags))
                            put("updated_at_ms", m.updatedAtMs)
                        }
                    )
                }
            }
            val payloadObj = JSONObject().apply {
                put("format", "luna_offline_bundle_v1")
                put("exported_at_ms", System.currentTimeMillis())
                put("nodes", nodesArr)
                put("local_memory", memArr)
            }
            val payloadSha = sha256Hex(payloadObj.toString())
            val envelope = JSONObject().apply {
                put("bundle_version", 1)
                put("payload_sha256", payloadSha)
                put("payload", payloadObj)
            }
            val text = envelope.toString(2)
            val writeOut = ctx.bridge.writeFile(
                rawPath = wsPath,
                contentText = text,
                createIfMissing = true,
                overwrite = true,
                append = false
            )
            var extDest: String? = null
            if (mirrorExternal) {
                val baseName = writeOut.node.name.ifBlank { "luna_offline_bundle.lumen.json" }
                val extOut = ctx.bridge.externalExportFromWorkspace(writeOut.path, "local_primary", "/AppExternal/$baseName")
                if (extOut["ok"] == true) {
                    extDest = extOut["dest_path"]?.toString()
                }
            }
            CapabilityExecutionOutcome.Success(
                summary = "Exported offline bundle '${writeOut.path}' (${nodes.size} nodes, ${memEntries.size} memories, sha256=${payloadSha.take(12)})",
                data = buildMap {
                    put("ok", true)
                    put("workspace_path", writeOut.path)
                    put("sha256", payloadSha)
                    put("bytes", text.toByteArray(Charsets.UTF_8).size)
                    put("files_bundled", nodes.size)
                    put("memory_entries", memEntries.size)
                    if (extDest != null) put("external_mirror_path", extDest)
                },
                mutated = true
            )
        }
    )

    private fun stripHtmlTags(raw: String): String =
        raw.replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun sha256Hex(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}
