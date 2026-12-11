package com.example.capabilities

import org.json.JSONArray
import org.json.JSONObject

data class CliExecutionOutput(
    val stdout: List<String>,
    val stderr: List<String> = emptyList(),
    val exitCode: Int = 0
)

/**
 * CLI adapter derived strictly from CapabilityRegistry.
 *
 * Supported invocations in Luna.OsX Terminal:
 *   app cap --list [--json]
 *   app cap list [--json]
 *   app cap describe <capability_id> [--json]
 *   app cap <capability_id> [--param=val | --param val | param=val | '<json>'] [--json]
 *   app mcp tools/list
 *   app mcp tools/call <capability_id> [args...]
 *   app mcp '<json-rpc-2.0-request>'
 *
 * Shorthand `cap ...` maps identically to `app cap ...`.
 */
object CapabilityCliAdapter {

    suspend fun executeCli(
        subArgs: List<String>,
        bridge: CapabilityRuntimeBridge
    ): CliExecutionOutput {
        if (subArgs.isEmpty()) {
            return CliExecutionOutput(stdout = usageLines())
        }

        val head = subArgs.first()
        val tail = subArgs.drop(1)

        return when (head.lowercase()) {
            "cap" -> handleCapCommand(tail, bridge)
            "mcp" -> handleMcpCliCommand(tail, bridge)
            "--help", "-h", "help" -> CliExecutionOutput(stdout = usageLines())
            else -> {
                // Support direct `cap <...>` or `app fs.read_tree ...`
                if (CapabilityRegistry.get(head) != null || head in listOf("list", "--list", "describe", "schema")) {
                    handleCapCommand(subArgs, bridge)
                } else {
                    CliExecutionOutput(
                        stdout = emptyList(),
                        stderr = listOf("app: unknown subcommand '$head'. Try 'app cap --list --json' or 'app mcp tools/list'."),
                        exitCode = 2
                    )
                }
            }
        }
    }

    suspend fun handleCapCommand(
        args: List<String>,
        bridge: CapabilityRuntimeBridge
    ): CliExecutionOutput {
        val jsonMode = args.any { it == "--json" || it == "-j" }
        val filtered = args.filterNot { it == "--json" || it == "-j" }

        if (filtered.isEmpty() || filtered.first() in listOf("help", "--help", "-h")) {
            return CliExecutionOutput(stdout = usageLines())
        }

        val first = filtered.first()
        if (first == "--list" || first == "list") {
            return if (jsonMode) {
                CliExecutionOutput(stdout = CapabilityRegistry.listSummaryJson().toString(2).lines())
            } else {
                val lines = mutableListOf("Registered Capabilities (capabilities/ ← single source of truth):")
                CapabilityRegistry.all().forEach { def ->
                    val flags = buildList {
                        if (def.annotations.readOnlyHint) add("ro")
                        if (def.annotations.destructiveHint) add("destructive")
                        if (def.annotations.requiresApproval) add("gated")
                        if (def.preconditions.isNotEmpty()) add("${def.preconditions.size} pre")
                    }.joinToString(",")
                    lines += "  ${def.id.padEnd(20)} [$flags]  ${def.summary}"
                }
                lines += "Tip: app cap describe <id> --json | app cap fs.read_tree --json"
                CliExecutionOutput(stdout = lines)
            }
        }

        if (first == "describe" || first == "schema") {
            val targetId = filtered.getOrNull(1)
                ?: return CliExecutionOutput(
                    stdout = emptyList(),
                    stderr = listOf("Usage: app cap describe <capability_id> [--json]"),
                    exitCode = 2
                )
            val def = CapabilityRegistry.get(targetId)
                ?: return CliExecutionOutput(
                    stdout = emptyList(),
                    stderr = listOf("Unknown capability '$targetId'. Run 'app cap --list'."),
                    exitCode = 1
                )
            return if (jsonMode) {
                CliExecutionOutput(stdout = def.toDescriptorJson().toString(2).lines())
            } else {
                val lines = mutableListOf(
                    "${def.id} — ${def.summary}",
                    "Category: ${def.category} | Risk: ${def.annotations.riskLevel.label} | readOnly=${def.annotations.readOnlyHint} destructive=${def.annotations.destructiveHint}",
                    "Params:"
                )
                if (def.params.isEmpty()) {
                    lines += "  (none)"
                } else {
                    def.params.forEach { p ->
                        val reqTag = if (p.required) "*" else ""
                        val defTag = p.defaultValue?.let { " [default=$it]" } ?: ""
                        lines += "  --${p.name}$reqTag (${p.type.jsonSchemaType})$defTag: ${p.description}"
                    }
                }
                lines += "Preconditions:"
                if (def.preconditions.isEmpty()) lines += "  (none)"
                else def.preconditions.forEach { rule -> lines += "  - ${rule.id}: ${rule.description}" }
                lines += "Returns:"
                def.returns.fields.forEach { rf ->
                    lines += "  ${rf.name} (${rf.type.jsonSchemaType}): ${rf.description}"
                }
                CliExecutionOutput(stdout = lines)
            }
        }

        val capId = first
        val def = CapabilityRegistry.get(capId)
            ?: return CliExecutionOutput(
                stdout = emptyList(),
                stderr = listOf("Unknown capability '$capId'. Run 'app cap --list'."),
                exitCode = 1
            )

        val (parsedArgs, parseErr) = parseFlagArgs(def, filtered.drop(1))
        if (parseErr != null) {
            return if (jsonMode) {
                val errRes = CapabilityResult(
                    ok = false,
                    capabilityId = capId,
                    summary = parseErr,
                    errorCode = "CLI_PARSE_ERROR",
                    errorMessage = parseErr
                )
                CliExecutionOutput(stdout = errRes.toJsonObject().toString(2).lines(), exitCode = 2)
            } else {
                CliExecutionOutput(stdout = emptyList(), stderr = listOf(parseErr), exitCode = 2)
            }
        }

        val ctx = CapabilityInvocationContext(
            channel = CapabilityChannel.CLI,
            bridge = bridge,
            remotePrincipal = com.example.os.UnifiedAuthorizationAuthority.activeRemotePrincipal(),
            isLocalUserOrigin = false
        )
        val result = CapabilityRegistry.invoke(capId, parsedArgs, ctx)

        return if (jsonMode) {
            CliExecutionOutput(
                stdout = result.toJsonObject().toString(2).lines(),
                exitCode = if (result.ok) 0 else 1
            )
        } else if (result.ok) {
            val lines = mutableListOf("[ok] ${result.capabilityId}: ${result.summary}")
            val formattedData = mapToJsonObject(result.data).toString(2)
            lines.addAll(formattedData.lines())
            CliExecutionOutput(stdout = lines, exitCode = 0)
        } else {
            val preTag = result.failedPrecondition?.let { " [precondition:$it]" } ?: ""
            CliExecutionOutput(
                stdout = emptyList(),
                stderr = listOf("[error$preTag] ${result.errorMessage ?: result.summary}"),
                exitCode = 1
            )
        }
    }

    private suspend fun handleMcpCliCommand(
        args: List<String>,
        bridge: CapabilityRuntimeBridge
    ): CliExecutionOutput {
        if (args.isEmpty()) {
            return CliExecutionOutput(
                stdout = listOf(
                    "MCP Server CLI (backed by capabilities/):",
                    "  app mcp tools/list",
                    "  app mcp tools/call <capability_id> [args...]",
                    "  app mcp '{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}'"
                )
            )
        }

        val joined = args.joinToString(" ").trim()
        if (joined.startsWith("{")) {
            val rpcResponse = McpCapabilityServer.handleJsonRpc(joined, bridge, CapabilityChannel.CLI)
            return CliExecutionOutput(stdout = JSONObject(rpcResponse).toString(2).lines())
        }

        return when (args.first().lowercase()) {
            "tools/list", "list" -> {
                val rpcReq = JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", 1)
                    .put("method", "tools/list")
                    .toString()
                val res = McpCapabilityServer.handleJsonRpc(rpcReq, bridge, CapabilityChannel.CLI)
                CliExecutionOutput(stdout = JSONObject(res).toString(2).lines())
            }
            "tools/call", "call" -> {
                val capId = args.getOrNull(1)
                    ?: return CliExecutionOutput(
                        stdout = emptyList(),
                        stderr = listOf("Usage: app mcp tools/call <capability_id> [args...]"),
                        exitCode = 2
                    )
                val def = CapabilityRegistry.get(capId)
                    ?: return CliExecutionOutput(
                        stdout = emptyList(),
                        stderr = listOf("Unknown capability '$capId'"),
                        exitCode = 1
                    )
                val (parsedArgs, err) = parseFlagArgs(def, args.drop(2))
                if (err != null) {
                    return CliExecutionOutput(stdout = emptyList(), stderr = listOf(err), exitCode = 2)
                }
                val rpcReq = JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", 1)
                    .put("method", "tools/call")
                    .put(
                        "params",
                        JSONObject()
                            .put("name", capId)
                            .put("arguments", mapToJsonObject(parsedArgs))
                    )
                    .toString()
                val res = McpCapabilityServer.handleJsonRpc(rpcReq, bridge, CapabilityChannel.CLI)
                CliExecutionOutput(stdout = JSONObject(res).toString(2).lines())
            }
            else -> CliExecutionOutput(
                stdout = emptyList(),
                stderr = listOf("Unknown mcp subcommand '${args.first()}'. Try 'app mcp tools/list'."),
                exitCode = 2
            )
        }
    }

    fun parseFlagArgs(
        def: CapabilityDefinition,
        tokens: List<String>
    ): Pair<Map<String, Any?>, String?> {
        val out = linkedMapOf<String, Any?>()
        if (tokens.isEmpty()) return out to null

        // Single JSON payload token support: app cap fs.write_file '{"path":"notes.txt","content":"hi"}'
        if (tokens.size == 1 && tokens.first().trim().startsWith("{")) {
            return try {
                jsonObjectToMap(JSONObject(tokens.first().trim())) to null
            } catch (e: Exception) {
                emptyMap<String, Any?>() to "Invalid JSON arguments: ${e.localizedMessage}"
            }
        }

        val positional = mutableListOf<String>()
        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            when {
                tok.startsWith("--") -> {
                    val body = tok.removePrefix("--")
                    val eqIdx = body.indexOf('=')
                    if (eqIdx >= 0) {
                        val key = body.substring(0, eqIdx).trim()
                        val valStr = body.substring(eqIdx + 1)
                        out[key] = valStr
                        i++
                    } else {
                        val key = body.trim()
                        val paramSpec = def.params.firstOrNull { it.name == key }
                        val nextTok = tokens.getOrNull(i + 1)
                        if (paramSpec?.type == ParamType.BOOLEAN && (nextTok == null || nextTok.startsWith("--"))) {
                            out[key] = true
                            i++
                        } else if (nextTok != null) {
                            out[key] = nextTok
                            i += 2
                        } else {
                            return emptyMap<String, Any?>() to "Flag '--$key' expects a value."
                        }
                    }
                }
                tok.contains('=') && !tok.startsWith("=") -> {
                    val eqIdx = tok.indexOf('=')
                    val key = tok.substring(0, eqIdx).trim()
                    val valStr = tok.substring(eqIdx + 1)
                    out[key] = valStr
                    i++
                }
                else -> {
                    positional += tok
                    i++
                }
            }
        }

        // Map any remaining positional args sequentially to declared params not already filled
        if (positional.isNotEmpty()) {
            val unfilled = def.params.filter { !out.containsKey(it.name) }
            positional.forEachIndexed { idx, value ->
                if (idx < unfilled.size) {
                    out[unfilled[idx].name] = value
                } else {
                    return emptyMap<String, Any?>() to "Unexpected positional argument '$value' for '${def.id}'."
                }
            }
        }

        return out to null
    }

    private fun usageLines(): List<String> = listOf(
        "Luna.OsX Capabilities CLI (capabilities/ ← single source of truth)",
        "  app cap --list [--json]                     List all capabilities",
        "  app cap describe <id> [--json]              Inspect params/annotations/returns/preconditions",
        "  app cap <id> [--arg val] [--json]           Execute capability directly",
        "  app cap fs.read_tree --path=/ --json        Example: inspect workspace tree as JSON",
        "  app cap fs.write_file path=a.js content=... Example: write workspace file",
        "  app cap proc.spawn command=\"git status\"     Example: spawn sandboxed shell command",
        "  app cap plan.revise reason=\"...\"            Example: inspect or revise active plan",
        "  app mcp tools/list                          Emit MCP JSON-RPC tools/list manifest"
    )
}
