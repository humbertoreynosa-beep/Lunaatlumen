package com.example.capabilities

import org.json.JSONArray
import org.json.JSONObject

/**
 * Model Context Protocol (MCP) JSON-RPC 2.0 adapter derived directly from CapabilityRegistry.
 * External agents inspect tools via `tools/list` and execute them via `tools/call` against
 * the exact same param schemas, annotations, preconditions, and executors as Internal Harness & CLI.
 */
object McpCapabilityServer {

    const val PROTOCOL_VERSION = "2024-11-05"
    const val SERVER_NAME = "luna-osx-capabilities"
    const val SERVER_VERSION = "2.0.0"

    fun buildToolsListResult(): JSONObject {
        val toolsArray = JSONArray()
        CapabilityRegistry.all().forEach { def ->
            toolsArray.put(def.toMcpToolJson())
        }
        return JSONObject().apply {
            put("tools", toolsArray)
            put("_source_of_truth", "capabilities/")
        }
    }

    fun buildToolsListJsonRpc(requestId: Any = 1): JSONObject =
        jsonRpcSuccess(requestId, buildToolsListResult())

    suspend fun callTool(
        toolName: String,
        arguments: Map<String, Any?>,
        bridge: CapabilityRuntimeBridge,
        channel: CapabilityChannel = CapabilityChannel.MCP,
        remotePrincipal: com.example.os.RemoteLeasePrincipal? = null
    ): JSONObject {
        val ctx = CapabilityInvocationContext(
            channel = channel,
            bridge = bridge,
            remotePrincipal = remotePrincipal,
            isLocalUserOrigin = false
        )
        val result = CapabilityRegistry.invoke(toolName, arguments, ctx)
        val payloadJson = result.toJsonObject()

        return JSONObject().apply {
            put(
                "content",
                JSONArray().put(
                    JSONObject()
                        .put("type", "text")
                        .put("text", payloadJson.toString(2))
                )
            )
            put("structuredContent", payloadJson)
            put("isError", !result.ok)
        }
    }

    suspend fun handleJsonRpc(
        rawRequestJson: String,
        bridge: CapabilityRuntimeBridge,
        channel: CapabilityChannel = CapabilityChannel.MCP,
        remotePrincipal: com.example.os.RemoteLeasePrincipal? = null
    ): String {
        val req = try {
            JSONObject(rawRequestJson)
        } catch (e: Exception) {
            return jsonRpcError(
                id = JSONObject.NULL,
                code = -32700,
                message = "Parse error: ${e.localizedMessage ?: "Invalid JSON"}"
            ).toString(2)
        }

        val id: Any = if (req.has("id")) req.opt("id") ?: JSONObject.NULL else JSONObject.NULL
        val method = req.optString("method", "").trim()
        val params = req.optJSONObject("params") ?: JSONObject()

        val response = when (method) {
            "initialize" -> jsonRpcSuccess(
                id,
                JSONObject().apply {
                    put("protocolVersion", PROTOCOL_VERSION)
                    put(
                        "capabilities",
                        JSONObject().put("tools", JSONObject().put("listChanged", false))
                    )
                    put(
                        "serverInfo",
                        JSONObject()
                            .put("name", SERVER_NAME)
                            .put("version", SERVER_VERSION)
                    )
                }
            )
            "ping", "notifications/initialized" -> jsonRpcSuccess(id, JSONObject())
            "tools/list" -> jsonRpcSuccess(id, buildToolsListResult())
            "tools/call" -> {
                val toolName = params.optString("name", "").trim()
                if (toolName.isEmpty()) {
                    jsonRpcError(id, -32602, "Invalid params: 'name' is required for tools/call")
                } else {
                    val argsMap = jsonObjectToMap(params.optJSONObject("arguments"))
                    val toolOutcome = callTool(toolName, argsMap, bridge, channel, remotePrincipal)
                    jsonRpcSuccess(id, toolOutcome)
                }
            }
            else -> jsonRpcError(id, -32601, "Method not found: $method")
        }

        return response.toString(2)
    }

    private fun jsonRpcSuccess(id: Any, result: JSONObject): JSONObject = JSONObject().apply {
        put("jsonrpc", "2.0")
        put("id", id)
        put("result", result)
    }

    private fun jsonRpcError(id: Any, code: Int, message: String): JSONObject = JSONObject().apply {
        put("jsonrpc", "2.0")
        put("id", id)
        put("error", JSONObject().put("code", code).put("message", message))
    }
}
