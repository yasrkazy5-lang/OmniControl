package com.omnicontrol.mcp

import com.omnicontrol.OmniVersion
import org.json.JSONArray
import org.json.JSONObject

/**
 * Protocol layer for the local loopback MCP endpoint.
 *
 * It implements two MCP eras on the same endpoint:
 *  - modern (2026-07-28): stateless requests that carry `_meta` and use
 *    `server/discover` instead of the `initialize` handshake;
 *  - legacy (2025-03-26 .. 2025-11-25): the `initialize` handshake.
 *
 * Keep this file free of Android APIs. The JVM unit tests in
 * `app/src/test/.../McpProtocolTest.kt` assert the exact JSON that ChatGPT
 * receives, so a schema regression fails the build.
 */
object McpProtocol {
    const val SERVER_NAME = "OmniControl"
    /** Same value as the APK versionName; see OmniVersion. */
    val SERVER_VERSION = OmniVersion.NAME
    const val MODERN_VERSION = "2026-07-28"

    val SUPPORTED_MODERN_VERSIONS = listOf(MODERN_VERSION)
    val SUPPORTED_LEGACY_VERSIONS = listOf("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05")

    private const val META_VERSION = "io.modelcontextprotocol/protocolVersion"
    private const val META_SERVER_INFO = "io.modelcontextprotocol/serverInfo"
    private const val INSTRUCTIONS =
        "OmniControl exposes read and control tools for the connected Android device. " +
            "Device actions stay subject to the safety switches inside the OmniControl app."

    /** One HTTP reply for an MCP POST. A null body means "202 Accepted, no body". */
    class Reply(val status: Int, val body: JSONObject?)

    fun headerProtocolVersion(request: JSONObject): String? {
        val params = request.optJSONObject("params")
        val fromParams = params?.optJSONObject("_meta")?.optString(META_VERSION)
        val fromRoot = request.optJSONObject("_meta")?.optString(META_VERSION)
        return (fromParams ?: fromRoot)?.takeIf { it.isNotBlank() }
    }

    fun dispatch(
        request: JSONObject,
        headerVersion: String?,
        headerMethod: String?,
        headerName: String?,
        tools: JSONArray,
        callTool: (String, JSONObject, Any?) -> JSONObject
    ): Reply {
        val id = request.opt("id")
        val method = request.optString("method", "")
        val params = request.optJSONObject("params") ?: JSONObject()

        if (method.isBlank()) return Reply(400, error(id, -32600, "Invalid Request"))
        if (!headerMethod.isNullOrBlank() && headerMethod != method) {
            return Reply(
                400,
                error(
                    id, -32020,
                    "Header mismatch: Mcp-Method header '$headerMethod' does not match body method '$method'",
                    JSONObject().put("header", "Mcp-Method")
                )
            )
        }

        val modernVersion = headerProtocolVersion(request)
        val modern = modernVersion != null && method != "initialize"
        if (modern) {
            if (!headerVersion.isNullOrBlank() && headerVersion != modernVersion) {
                return Reply(
                    400,
                    error(
                        id, -32020,
                        "Header mismatch: MCP-Protocol-Version header '$headerVersion' does not match _meta '$modernVersion'",
                        JSONObject().put("header", "MCP-Protocol-Version")
                    )
                )
            }
            if (modernVersion !in SUPPORTED_MODERN_VERSIONS) {
                return Reply(
                    400,
                    error(
                        id, -32022, "Unsupported protocol version",
                        JSONObject()
                            .put("supported", JSONArray(SUPPORTED_MODERN_VERSIONS))
                            .put("requested", modernVersion)
                    )
                )
            }
            return when (method) {
                "server/discover" -> Reply(200, result(id, discoverResult()))
                "tools/list" -> Reply(200, result(id, toolsListResult(tools)))
                "tools/call" -> {
                    val name = params.optString("name", "")
                    if (name.isBlank()) return Reply(200, error(id, -32602, "Unknown tool: missing name"))
                    if (!headerName.isNullOrBlank() && headerName != name) {
                        return Reply(
                            400,
                            error(
                                id, -32020,
                                "Header mismatch: Mcp-Name header '$headerName' does not match body name '$name'",
                                JSONObject().put("header", "Mcp-Name")
                            )
                        )
                    }
                    Reply(200, callTool(name, params, id))
                }
                "ping" -> Reply(200, result(id, JSONObject().put("resultType", "complete")))
                "prompts/list" -> Reply(200, result(id, JSONObject().put("resultType", "complete").put("prompts", JSONArray())))
                "resources/list" -> Reply(200, result(id, JSONObject().put("resultType", "complete").put("resources", JSONArray())))
                "notifications/initialized", "notifications/cancelled" -> Reply(202, null)
                else -> Reply(404, error(id, -32601, "Method not found: $method"))
            }
        }

        return when (method) {
            "initialize" -> Reply(200, initializeResult(id, params))
            // A dual-era server may still answer discovery for clients that
            // probe it before falling back to the legacy handshake.
            "server/discover" -> Reply(200, result(id, discoverResult()))
            "tools/list" -> Reply(200, result(id, toolsListResult(tools)))
            "tools/call" -> {
                val name = params.optString("name", "")
                if (name.isBlank()) Reply(200, error(id, -32602, "Unknown tool: missing name"))
                else Reply(200, callTool(name, params, id))
            }
            "ping" -> Reply(200, result(id, JSONObject().put("resultType", "complete")))
            "prompts/list" -> Reply(200, result(id, JSONObject().put("resultType", "complete").put("prompts", JSONArray())))
            "resources/list" -> Reply(200, result(id, JSONObject().put("resultType", "complete").put("resources", JSONArray())))
            "notifications/initialized", "notifications/cancelled" -> Reply(202, null)
            else -> Reply(200, error(id, -32601, "Method not found: $method"))
        }
    }

    /** MCP 2026-07-28 `DiscoverResult`. ChatGPT calls this before any other RPC. */
    fun discoverResult(): JSONObject = JSONObject()
        .put("resultType", "complete")
        .put("supportedVersions", JSONArray(SUPPORTED_MODERN_VERSIONS))
        .put("capabilities", capabilities())
        .put("_meta", JSONObject().put(META_SERVER_INFO, serverInfo()))
        .put("instructions", INSTRUCTIONS)
        .put("ttlMs", 0)
        .put("cacheScope", "private")

    fun initializeResult(id: Any?, params: JSONObject): JSONObject {
        val requested = params.optString("protocolVersion", "")
        val negotiated = requested.takeIf { it in SUPPORTED_LEGACY_VERSIONS }
            ?: SUPPORTED_LEGACY_VERSIONS.first()
        return result(id, JSONObject()
            .put("resultType", "complete")
            .put("protocolVersion", negotiated)
            .put("capabilities", capabilities())
            .put("serverInfo", serverInfo()))
    }

    fun toolsListResult(tools: JSONArray): JSONObject = JSONObject()
        .put("resultType", "complete")
        .put("tools", tools)
        .put("ttlMs", 0)
        .put("cacheScope", "private")

    fun toolResult(id: Any?, text: String, isError: Boolean): JSONObject =
        result(id, JSONObject()
            .put("resultType", "complete")
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
            .put("isError", isError))

    /** Tool reply with a text note plus an inline image (MCP `image` content). */
    fun toolResultWithImage(
        id: Any?,
        text: String,
        mimeType: String,
        base64Data: String,
        isError: Boolean = false
    ): JSONObject = result(id, JSONObject()
        .put("resultType", "complete")
        .put("content", JSONArray()
            .put(JSONObject().put("type", "text").put("text", text))
            .put(JSONObject()
                .put("type", "image")
                .put("mimeType", mimeType)
                .put("data", base64Data)))
        .put("isError", isError))

    fun result(id: Any?, value: JSONObject): JSONObject =
        JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", value)

    fun error(id: Any?, code: Int, message: String, data: JSONObject? = null): JSONObject {
        val error = JSONObject().put("code", code).put("message", message)
        if (data != null) error.put("data", data)
        return JSONObject().put("jsonrpc", "2.0").put("id", id).put("error", error)
    }

    private fun capabilities(): JSONObject =
        JSONObject().put("tools", JSONObject().put("listChanged", false))

    private fun serverInfo(): JSONObject =
        JSONObject().put("name", SERVER_NAME).put("version", SERVER_VERSION)
}
