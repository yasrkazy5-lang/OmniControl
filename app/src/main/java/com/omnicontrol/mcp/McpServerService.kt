package com.omnicontrol.mcp

import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.omnicontrol.accessibility.AccessibilityController
import com.omnicontrol.overlay.FloatingControlService
import com.omnicontrol.overlay.OverlayCommandBus
import com.omnicontrol.security.ActionApprovalManager
import com.omnicontrol.security.ControlSafetyState
import com.omnicontrol.security.DeviceIdentity
import com.omnicontrol.security.PermissionStatus
import com.omnicontrol.showOngoingControlNotification
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject

/**
 * Stateless MCP HTTP endpoint bound exclusively to 127.0.0.1.
 * Bearer authentication is required. Do not expose this plain-HTTP loopback
 * server to another device or the public internet; remote access needs a TLS relay.
 */
class McpServerService : Service() {
    private var server: LocalMcpServer? = null

    override fun onCreate() {
        super.onCreate()
        showOngoingControlNotification(4101, "OmniControl MCP active", "Secure local MCP connection is running")
        startServer()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startServer()
        return START_STICKY
    }

    private fun startServer() {
        if (server?.isAlive == true) {
            isRunning = true
            return
        }
        val token = McpCredentialStore(this).getOrCreateToken()
        val candidate = LocalMcpServer(token)
        try {
            candidate.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
            server = candidate
            isRunning = candidate.isAlive
        } catch (_: Exception) {
            server = null
            isRunning = false
        }
    }

    override fun onDestroy() {
        server?.stop()
        server = null
        isRunning = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile var isRunning: Boolean = false
            private set
        private const val PORT = 8765
    }

    private inner class LocalMcpServer(private val token: String) :
        NanoHTTPD("127.0.0.1", PORT) {

        override fun serve(session: IHTTPSession): Response {
            if (session.method == Method.GET && session.uri == "/health") {
                return json(Response.Status.OK, JSONObject()
                    .put("status", "ok")
                    .put("service", "OmniControl MCP")
                    .put("transport", "local-loopback"))
            }
            if (session.uri == "/mcp" && session.method != Method.POST) {
                return json(
                    Response.Status.METHOD_NOT_ALLOWED,
                    errorJson(null, -32600, "Only POST is supported on this stateless MCP endpoint")
                )
            }
            if (session.uri != "/mcp") {
                return json(Response.Status.NOT_FOUND, errorJson(null, -32600, "Not found"))
            }
            if (session.headers["authorization"] != "Bearer $token") {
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
            val requestedProtocolVersion = params.optString("protocolVersion", "2024-11-05")

            val response = when (method) {
                "server/discover" -> result(id, JSONObject().put("tools", buildTools()))
                "initialize" -> {
                    val clientName = params.optJSONObject("clientInfo")
                        ?.optString("name")
                        ?.takeIf { it.isNotBlank() }
                        ?: "AI"
                    this@McpServerService.getSharedPreferences("mcp_client", MODE_PRIVATE)
                        .edit().putString("name", clientName.take(48)).apply()
                    OverlayCommandBus.publishClientIdentity(this@McpServerService, clientName)
                    JSONObject()
                        .put("jsonrpc", "2.0")
                        .put("id", id)
                        .put("result", JSONObject()
                            .put("protocolVersion", requestedProtocolVersion)
                            .put("capabilities", JSONObject().put("tools", JSONObject()))
                            .put("serverInfo", JSONObject().put("name", "OmniControl").put("version", "0.1.0")))
                }
                "notifications/initialized" -> return newFixedLengthResponse(
                    Response.Status.ACCEPTED, "application/json", ""
                )
                "ping" -> result(id, JSONObject())
                "tools/list" -> result(id, JSONObject().put("tools", buildTools()))
                "tools/call" -> handleToolCall(id, params)
                else -> errorJson(id, -32601, "Method not found")
            }

            if (id == null && method.startsWith("notifications/")) {
                return newFixedLengthResponse(Response.Status.ACCEPTED, "application/json", "")
            }
            return json(Response.Status.OK, response)
        }

        private fun buildTools(): JSONArray {
            val tools = JSONArray()
            tools.put(toolDefinition(
                "omnicontrol_read_screen",
                "Reads visible accessibility text, editable fields, clickable labels, and screen bounds. Requires Accessibility permission; may expose private on-screen content to the connected AI.",
                objectSchema(JSONObject())
            ))
            tools.put(toolDefinition(
                "omnicontrol_device_status",
                "Returns this Android device identity and permission status. Read-only.",
                objectSchema(JSONObject())
            ))
            tools.put(toolDefinition(
                "omnicontrol_set_task_status",
                "Shows a short task-progress message in the OmniControl floating bubble. It does not perform phone actions.",
                objectSchema(
                    JSONObject()
                        .put("state", JSONObject().put("type", "string")
                            .put("enum", JSONArray().put("THINKING").put("WORKING").put("WAITING").put("DONE").put("ERROR")))
                        .put("message", JSONObject().put("type", "string").put("maxLength", 240)),
                    JSONArray().put("message")
                )
            ))
            tools.put(toolDefinition(
                "omnicontrol_move_pointer",
                "Moves the visible green pointer overlay. The pressed flag only animates the pointer; it does not tap the screen.",
                objectSchema(
                    JSONObject()
                        .put("x", numberSchema())
                        .put("y", numberSchema())
                        .put("pressed", JSONObject().put("type", "boolean"))
                        .put("visible", JSONObject().put("type", "boolean")),
                    JSONArray().put("x").put("y")
                )
            ))
            tools.put(toolDefinition(
                "omnicontrol_list_apps",
                "Lists launchable apps installed on this Android device with their package names.",
                objectSchema(JSONObject())
            ))
            tools.put(toolDefinition(
                "omnicontrol_launch_app",
                "Launches an installed Android app by package name.",
                objectSchema(
                    JSONObject().put("packageName", JSONObject().put("type", "string")),
                    JSONArray().put("packageName")
                )
            ))
            tools.put(toolDefinition(
                "omnicontrol_tap",
                "Performs one screen tap through the user-enabled Accessibility Service. Set sensitive=true for actions that send, delete, purchase, or publish; OmniControl will request approval on the phone.",
                objectSchema(
                    JSONObject()
                        .put("x", numberSchema())
                        .put("y", numberSchema())
                        .put("sensitive", JSONObject().put("type", "boolean")),
                    JSONArray().put("x").put("y")
                )
            ))
            tools.put(toolDefinition(
                "omnicontrol_type_text",
                "Types into the currently focused non-password field. Sensitive text actions require approval on the phone.",
                objectSchema(
                    JSONObject()
                        .put("text", JSONObject().put("type", "string").put("maxLength", 2000))
                        .put("sensitive", JSONObject().put("type", "boolean")),
                    JSONArray().put("text")
                )
            ))
            tools.put(toolDefinition(
                "omnicontrol_go_back",
                "Performs Android's Back action using the user-enabled Accessibility Service.",
                objectSchema(JSONObject())
            ))
            return tools
        }

        private fun objectSchema(properties: JSONObject, required: JSONArray = JSONArray()) =
            JSONObject().put("type", "object")
                .put("properties", properties)
                .put("required", required)
                .put("additionalProperties", false)

        private fun numberSchema() = JSONObject()
            .put("type", "number").put("minimum", 0).put("maximum", 1)

        private fun toolDefinition(name: String, description: String, schema: JSONObject) =
            JSONObject().put("name", name).put("description", description).put("inputSchema", schema)

        private fun handleToolCall(id: Any?, params: JSONObject): JSONObject {
            val name = params.optString("name")
            val args = params.optJSONObject("arguments") ?: JSONObject()
            if (name != "omnicontrol_device_status" && !ControlSafetyState.isEnabled(this@McpServerService)) {
                return toolError(id, "Emergency stop is active. Re-enable remote control in OmniControl before running actions.")
            }
            return when (name) {
                "omnicontrol_read_screen" -> {
                    if (!AccessibilityController.isConnected()) {
                        toolError(id, "Enable OmniControl Accessibility in Android settings first")
                    } else {
                        toolResult(id, AccessibilityController.readScreen())
                    }
                }
                "omnicontrol_device_status" -> {
                    val status = JSONObject()
                        .put("deviceId", DeviceIdentity(this@McpServerService).deviceId)
                        .put("accessibilityEnabled", PermissionStatus.accessibilityEnabled(this@McpServerService))
                        .put("accessibilityConnected", AccessibilityController.isConnected())
                        .put("overlayGranted", PermissionStatus.overlayGranted(this@McpServerService))
                        .put("overlayRunning", FloatingControlService.isRunning)
                        .put("remoteControlEnabled", ControlSafetyState.isEnabled(this@McpServerService))
                        .put("mcpTransport", "local-loopback")
                    toolResult(id, status.toString())
                }
                "omnicontrol_set_task_status" -> {
                    val message = args.optString("message").take(240)
                    if (message.isBlank()) {
                        toolError(id, "A non-empty status message is required")
                    } else {
                        val state = args.optString("state", "WORKING").uppercase().take(40)
                        OverlayCommandBus.publishStatus(this@McpServerService, state, message)
                        toolResult(id, "Floating status updated")
                    }
                }
                "omnicontrol_move_pointer" -> {
                    if (!PermissionStatus.overlayGranted(this@McpServerService) ||
                        !FloatingControlService.isRunning
                    ) {
                        toolError(id, "Enable the floating AI bubble and grant display-over-other-apps permission first")
                    } else {
                        OverlayCommandBus.publishPointer(
                            this@McpServerService,
                            args.optDouble("x", 0.5),
                            args.optDouble("y", 0.5),
                            args.optBoolean("pressed", false),
                            args.optBoolean("visible", true)
                        )
                        toolResult(id, "Pointer overlay updated")
                    }
                }
                "omnicontrol_list_apps" -> {
                    val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    val apps = packageManager.queryIntentActivities(launcherIntent, 0)
                        .map { it.activityInfo }
                        .distinctBy { it.packageName }
                        .sortedBy { it.loadLabel(packageManager).toString().lowercase() }
                        .take(200)
                    val result = JSONArray()
                    apps.forEach { info ->
                        result.put(JSONObject()
                            .put("name", info.loadLabel(packageManager).toString())
                            .put("packageName", info.packageName))
                    }
                    toolResult(id, result.toString())
                }
                "omnicontrol_launch_app" -> {
                    val packageName = args.optString("packageName")
                    if (!packageName.matches(Regex("[A-Za-z0-9_.]+"))) {
                        toolError(id, "Invalid Android package name")
                    } else {
                        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
                        if (launchIntent == null) {
                            toolError(id, "App is not installed or has no launch activity")
                        } else {
                            runCatching {
                                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                startActivity(launchIntent)
                            }.fold(
                                onSuccess = { toolResult(id, "App launch requested: $packageName") },
                                onFailure = { toolError(id, "Android blocked app launch: ${it.message ?: "unknown error"}") }
                            )
                        }
                    }
                }
                "omnicontrol_tap" -> {
                    val x = args.optDouble("x", 0.5).coerceIn(0.0, 1.0)
                    val y = args.optDouble("y", 0.5).coerceIn(0.0, 1.0)
                    val metrics = resources.displayMetrics
                    val connected = AccessibilityController.isConnected()
                    val sensitiveTarget = connected && AccessibilityController.isSensitiveTarget(
                        x, y, metrics.widthPixels, metrics.heightPixels
                    )
                    val needsApproval = args.optBoolean("sensitive", false) || sensitiveTarget
                    val approved = !needsApproval || ActionApprovalManager.request(
                        this@McpServerService,
                        "AI requests a tap on a potentially sensitive control. Review the screen before approving."
                    )
                    if (!approved) {
                        toolError(id, "Sensitive tap was denied, timed out, or no approval overlay is active")
                    } else if (!connected) {
                        toolError(id, "Enable OmniControl Accessibility in Android settings first")
                    } else {
                        if (FloatingControlService.isRunning) {
                            OverlayCommandBus.publishPointer(this@McpServerService, x, y, true, true)
                        }
                        val success = AccessibilityController.tap(x, y, metrics.widthPixels, metrics.heightPixels)
                        if (FloatingControlService.isRunning) {
                            OverlayCommandBus.publishPointer(this@McpServerService, x, y, false, true)
                        }
                        if (success) toolResult(id, "Tap dispatched")
                        else toolError(id, "Android did not complete the tap gesture")
                    }
                }
                "omnicontrol_type_text" -> {
                    val sensitive = args.optBoolean("sensitive", false)
                    val approved = !sensitive || ActionApprovalManager.request(
                        this@McpServerService,
                        "AI requests sensitive text entry in the currently focused field."
                    )
                    if (!approved) {
                        toolError(id, "Sensitive text entry was denied, timed out, or no approval overlay is active")
                    } else if (!AccessibilityController.isConnected()) {
                        toolError(id, "Enable OmniControl Accessibility in Android settings first")
                    } else {
                        val text = args.optString("text").take(2000)
                        if (AccessibilityController.setFocusedText(text)) toolResult(id, "Text entered in focused field")
                        else toolError(id, "No editable non-password field is focused")
                    }
                }
                "omnicontrol_go_back" -> {
                    if (!AccessibilityController.isConnected()) {
                        toolError(id, "Enable OmniControl Accessibility in Android settings first")
                    } else if (AccessibilityController.goBack()) {
                        toolResult(id, "Back action completed")
                    } else {
                        toolError(id, "Android did not perform the Back action")
                    }
                }
                else -> errorJson(id, -32602, "Unknown tool")
            }
        }

        private fun toolResult(id: Any?, text: String): JSONObject =
            result(id, JSONObject()
                .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
                .put("isError", false))

        private fun toolError(id: Any?, message: String): JSONObject =
            result(id, JSONObject()
                .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", message)))
                .put("isError", true))

        private fun result(id: Any?, value: JSONObject): JSONObject =
            JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", value)

        private fun errorJson(id: Any?, code: Int, message: String): JSONObject =
            JSONObject().put("jsonrpc", "2.0").put("id", id)
                .put("error", JSONObject().put("code", code).put("message", message))

        private fun json(status: Response.IStatus, value: JSONObject): Response =
            newFixedLengthResponse(status, "application/json; charset=utf-8", value.toString())
    }
}
