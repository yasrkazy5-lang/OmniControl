package com.omnicontrol.mcp

import android.app.Service
import android.content.Intent
import android.os.IBinder
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject

/**
 * First MCP transport milestone.
 *
 * The server binds only to loopback: other devices on Wi-Fi cannot reach it.
 * Remote access will require a separately authenticated TLS relay; never expose this
 * unauthenticated/plain-HTTP endpoint to the public internet.
 */
class McpServerService : Service() {
    private var server: LocalMcpServer? = null

    override fun onCreate() {
        super.onCreate()
        startServer()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startServer()
        return START_STICKY
    }

    private fun startServer() {
        if (server?.isAlive == true) return
        val token = McpCredentialStore(this).getOrCreateToken()
        server = LocalMcpServer(token).also {
            runCatching { it.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false) }
        }
    }

    override fun onDestroy() {
        server?.stop()
        server = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null\n\n    companion object {\n        @Volatile var isRunning: Boolean = false\n            private set\n    }

    private class LocalMcpServer(private val token: String) :
        NanoHTTPD("127.0.0.1", PORT) {

        override fun serve(session: IHTTPSession): Response {
            if (session.method == Method.GET && session.uri == "/health") {
                return json(Response.Status.OK, JSONObject()
                    .put("status", "ok")
                    .put("service", "OmniControl MCP")
                    .put("transport", "local-loopback"))
            }

            if (session.uri != "/mcp" || session.method != Method.POST) {
                return json(Response.Status.NOT_FOUND, errorJson(null, -32600, "Not found"))
            }

            val auth = session.headers["authorization"]
            if (auth != "Bearer $token") {
                return json(Response.Status.UNAUTHORIZED, errorJson(null, -32001, "Unauthorized"))
            }

            val body = runCatching {
                val files = HashMap<String, String>()
                session.parseBody(files)
                files["postData"] ?: ""
            }.getOrElse {
                return json(Response.Status.BAD_REQUEST, errorJson(null, -32700, "Invalid request body"))
            }

            val request = runCatching { JSONObject(body) }.getOrElse {
                return json(Response.Status.BAD_REQUEST, errorJson(null, -32700, "Parse error"))
            }
            val id = request.opt("id")
            val method = request.optString("method")
            val params = request.optJSONObject("params") ?: JSONObject()

            val response = when (method) {
                "initialize" -> JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", id)
                    .put("result", JSONObject()
                        .put("protocolVersion", "2024-11-05")
                        .put("capabilities", JSONObject().put("tools", JSONObject()))
                        .put("serverInfo", JSONObject()
                            .put("name", "OmniControl")
                            .put("version", "0.1.0")))
                "notifications/initialized" -> return newFixedLengthResponse(
                    Response.Status.ACCEPTED, "application/json", ""
                )
                "ping" -> result(id, JSONObject())
                "tools/list" -> result(id, JSONObject().put("tools", JSONArray()
                    .put(JSONObject()
                        .put("name", "omnicontrol_device_status")
                        .put("description", "Returns the connection and permission status of this Android device. Does not control the device.")
                        .put("inputSchema", JSONObject()
                            .put("type", "object")
                            .put("properties", JSONObject())
                            .put("additionalProperties", false)))))
                "tools/call" -> {
                    if (params.optString("name") != "omnicontrol_device_status") {
                        errorJson(id, -32602, "Unknown tool")
                    } else {
                        val status = JSONObject()
                            .put("deviceId", com.omnicontrol.security.DeviceIdentity(this@McpServerService).deviceId)
                            .put("accessibilityEnabled", com.omnicontrol.security.PermissionStatus.accessibilityEnabled(this@McpServerService))
                            .put("overlayGranted", com.omnicontrol.security.PermissionStatus.overlayGranted(this@McpServerService))
                            .put("mcpTransport", "local-loopback")
                        result(id, JSONObject().put("content", JSONArray()
                            .put(JSONObject().put("type", "text").put("text", status.toString())))
                            .put("isError", false))
                    }
                }
                else -> errorJson(id, -32601, "Method not found")
            }

            if (id == null && method.startsWith("notifications/")) {
                return newFixedLengthResponse(Response.Status.ACCEPTED, "application/json", "")
            }
            return json(Response.Status.OK, response)
        }

        private fun result(id: Any?, value: JSONObject) = JSONObject()
            .put("jsonrpc", "2.0").put("id", id).put("result", value)

        private fun errorJson(id: Any?, code: Int, message: String) = JSONObject()
            .put("jsonrpc", "2.0").put("id", id)
            .put("error", JSONObject().put("code", code).put("message", message))

        private fun json(status: Response.IStatus, value: JSONObject): Response =
            newFixedLengthResponse(status, "application/json; charset=utf-8", value.toString())

        companion object {
            const val PORT = 8765
        }
    }
}
