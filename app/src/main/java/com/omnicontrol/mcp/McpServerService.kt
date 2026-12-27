package com.omnicontrol.mcp

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import com.omnicontrol.accessibility.AccessibilityController
import com.omnicontrol.capture.OcrProcessor
import com.omnicontrol.capture.ScreenCaptureService
import com.omnicontrol.capture.ScreenCaptureState
import com.omnicontrol.capture.ScreenshotStore
import com.omnicontrol.capture.ScreenshotStoreHolder
import com.omnicontrol.diagnostics.ActivityOutcome
import com.omnicontrol.diagnostics.ActivityRedaction
import com.omnicontrol.diagnostics.Diagnostics
import com.omnicontrol.engine.ActionPreviewBuilder
import com.omnicontrol.engine.Gestures
import com.omnicontrol.engine.ScreenDiff
import com.omnicontrol.engine.ScreenSnapshot
import com.omnicontrol.engine.ScreenUnderstanding
import com.omnicontrol.engine.ScreenWaiter
import com.omnicontrol.engine.TaskParser
import com.omnicontrol.engine.TextEngine
import com.omnicontrol.overlay.FloatingControlService
import com.omnicontrol.overlay.OverlayCommandBus
import com.omnicontrol.security.ActionApprovalManager
import com.omnicontrol.security.AutoExecutionState
import com.omnicontrol.security.ControlSafetyState
import com.omnicontrol.security.DeviceIdentity
import com.omnicontrol.security.ExecutionApprovalPolicy
import com.omnicontrol.security.PermissionStatus
import com.omnicontrol.security.PreviewApprovalRegistry
import com.omnicontrol.security.SafetySettings
import com.omnicontrol.security.TrustedExecutionMode
import com.omnicontrol.showOngoingControlNotification
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * Stateless MCP HTTP endpoint bound exclusively to 127.0.0.1.
 * Bearer authentication is required. Do not expose this plain-HTTP loopback
 * server to another device or the public internet; remote access needs a TLS relay.
 */
class McpServerService : Service() {
    private var server: LocalMcpServer? = null
    private lateinit var tasks: TaskManager
    /** Live streamed-command sessions; each keeps its unfinished JSON tail. */
    private val streams = CommandStreams()
    private val startedAt = System.currentTimeMillis()

    @Volatile private var lastRequestAt = 0L
    @Volatile private var samplesSincePersist = 0

    override fun onCreate() {
        super.onCreate()
        instance = this
        tasks = TaskRuntime.get(applicationContext)
        Diagnostics.activityLog(applicationContext)
        val strings = com.omnicontrol.i18n.Strings(
            com.omnicontrol.i18n.LanguageSettings(applicationContext).language
        )
        showOngoingControlNotification(
            4101,
            strings.bubbleNotificationTitle + " · MCP",
            strings.mcpRunningLocal
        )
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
        Diagnostics.persistPerformance()
        if (instance === this) instance = null
        server?.stop()
        server = null
        isRunning = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "OmniControlMcp"
        /** Keep one reply under the relay's 1 MiB WebSocket message ceiling. */
        /**
         * Never block a tool call for seconds on a static screen. The capture
         * service returns the newest frame at once when it is still young.
         */
        private const val FAST_CAPTURE_TIMEOUT_MS = 1_800L
        /**
         * read_screen starts its frame request before it walks the tree, so
         * this wait runs in parallel with the tree read. A short ceiling keeps
         * a static screen from adding its full wait to the reply.
         */
        private const val READ_SCREEN_CAPTURE_TIMEOUT_MS = 600L
        /** Same text ceiling as the legacy screen text, used for the size budget. */
        private const val READ_SCREEN_TEXT_CHARS = 15_000
        private const val MAX_MCP_REPLY_BYTES = 1_000_000
        @Volatile var isRunning: Boolean = false
            private set
        @Volatile private var instance: McpServerService? = null
        private const val PORT = 8765

        /** Cancels every running task and turns remote control off. */
        fun emergencyStop(): Int {
            val running = instance ?: return 0
            running.tasks.emergencyStop()
            return 1
        }

        /**
         * The quick stop of no-approval mode: cancels the running tasks and
         * blocks every following step until the owner selects the mode again.
         */
        fun stopAutomaticExecution(): Int {
            AutoExecutionState.stop()
            val running = instance ?: return 0
            return running.tasks.cancelAll()
        }
    }

    private inner class LocalMcpServer(private val token: String) :
        NanoHTTPD("127.0.0.1", PORT) {

        override fun serve(session: IHTTPSession): Response {
            if (session.method == Method.GET && session.uri == "/health") {
                return json(Response.Status.OK, JSONObject()
                    .put("status", "ok")
                    .put("service", "OmniControl MCP")
                    .put("version", McpProtocol.SERVER_VERSION)
                    .put("transport", "local-loopback")
                    .put("uptimeMs", System.currentTimeMillis() - startedAt)
                    .put("lastRequestAt", lastRequestAt)
                    .put("accessibilityConnected", AccessibilityController.isConnected())
                    .put("screenCapture", ScreenCaptureState.statusJson()))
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
            lastRequestAt = System.currentTimeMillis()

            val method = request.optString("method")
            val params = request.optJSONObject("params") ?: JSONObject()

            if (method == "initialize") {
                val clientName = params.optJSONObject("clientInfo")
                    ?.optString("name")
                    ?.takeIf { it.isNotBlank() }
                    ?: "AI"
                this@McpServerService.getSharedPreferences("mcp_client", MODE_PRIVATE)
                    .edit().putString("name", clientName.take(48)).apply()
                OverlayCommandBus.publishClientIdentity(this@McpServerService, clientName)
            }

            // Dual-era MCP: modern 2026-07-28 requests (server/discover) and
            // legacy initialize-based clients both use this endpoint.
            val reply = McpProtocol.dispatch(
                request = request,
                headerVersion = session.headers["mcp-protocol-version"],
                headerMethod = session.headers["mcp-method"],
                headerName = session.headers["mcp-name"],
                tools = McpToolCatalog.build()
            ) { name, callParams, callId -> handleToolCall(callId, callParams) }

            if (reply.status == 202 || reply.body == null) {
                return newFixedLengthResponse(Response.Status.ACCEPTED, "application/json", "")
            }
            val status = Response.Status.lookup(reply.status) ?: Response.Status.BAD_REQUEST
            return json(status, reply.body)
        }

        private fun handleToolCall(id: Any?, params: JSONObject): JSONObject {
            val name = params.optString("name")
            val args = params.optJSONObject("arguments") ?: JSONObject()
            if (name !in alwaysAllowedTools && !ControlSafetyState.isEnabled(this@McpServerService)) {
                return toolError(id, "Emergency stop is active. Re-enable remote control in OmniControl before running actions.")
            }
            sensitiveGate(name, args)?.let { gate ->
                val approved = ActionApprovalManager.request(this@McpServerService, gate.prompt)
                audit(gate.action, gate.risk, gate.mode, gate.reason, approved, "tool")
                if (!approved) {
                    return toolError(
                        id,
                        "The sensitive action needs an explicit approval on the phone. Nothing ran."
                    )
                }
            }
            modeGate(name, args)?.let { gate ->
                if (gate.reason == com.omnicontrol.security.ApprovalReason.NO_APPROVAL_STOPPED) {
                    audit(gate.action, gate.risk, gate.mode, gate.reason, false, "tool")
                    return toolError(
                        id,
                        "Automatic execution is stopped. Nothing ran. Select the approval mode again on the phone to re-arm it."
                    )
                }
                val approved = ActionApprovalManager.request(this@McpServerService, gate.prompt)
                audit(gate.action, gate.risk, gate.mode, gate.reason, approved, "tool")
                if (!approved) {
                    return toolError(id, "The action was denied or the approval overlay is not active. Nothing ran.")
                }
            }
            auditAutomaticRun(name, args)
            val startedAtMs = System.currentTimeMillis()
            val result = runCatching { route(id, name, args) }.getOrElse { error ->
                toolError(id, "Tool '${name.ifBlank { "? " }}' failed: ${error.message ?: "unknown error"}")
            }
            logToolCall(name, args, result, System.currentTimeMillis() - startedAtMs)
            return result
        }

        private fun strings() = com.omnicontrol.i18n.Strings(
            com.omnicontrol.i18n.LanguageSettings(this@McpServerService).language
        )

        private fun audit(
            action: String,
            risk: com.omnicontrol.security.ActionRisk,
            mode: com.omnicontrol.security.ApprovalMode,
            reason: com.omnicontrol.security.ApprovalReason,
            approved: Boolean,
            source: String,
            decision: String = if (approved) "approved" else "denied"
        ) {
            com.omnicontrol.security.ApprovalAuditLog(this@McpServerService).record(
                com.omnicontrol.security.ApprovalAuditEntry(
                    at = System.currentTimeMillis(),
                    action = action,
                    risk = risk,
                    mode = mode,
                    reason = reason,
                    decision = decision,
                    source = source
                )
            )
        }

        /**
         * One gate for sensitive tools that do not ask in their own handler.
         * It asks in every mode, including no-approval mode.
         */
        private fun sensitiveGate(name: String, args: JSONObject): ModeGate? {
            if (name in selfSensitiveTools) return null
            if (ExecutionApprovalPolicy.riskForTool(name, args) != com.omnicontrol.security.ActionRisk.SENSITIVE) {
                return null
            }
            val rules = com.omnicontrol.security.ApprovalSettings(this@McpServerService).rules
            val kind = gateKind(name)
            return ModeGate(
                prompt = strings().stepPrompt(kind, sensitive = true),
                action = strings().action(kind, sensitive = true),
                risk = com.omnicontrol.security.ActionRisk.SENSITIVE,
                mode = rules.mode,
                reason = com.omnicontrol.security.ApprovalReason.SENSITIVE_PROTECTED
            )
        }

        /** Handlers that already ask before a sensitive action. */
        private val selfSensitiveTools = setOf(
            "omnicontrol_tap",
            "omnicontrol_type_text",
            "omnicontrol_long_press",
            "omnicontrol_tap_element",
            "omnicontrol_task_start"
        )

        /**
         * Applies the owner's approval mode to direct tool calls that do not
         * have their own sensitive check. Sensitive actions are never gated
         * here: their handlers always ask.
         */
        private fun modeGate(name: String, args: JSONObject): ModeGate? {
            if (name !in modeGatedTools) return null
            val risk = ExecutionApprovalPolicy.riskForTool(name, args)
            if (risk == com.omnicontrol.security.ActionRisk.SENSITIVE) return null
            val rules = com.omnicontrol.security.ApprovalSettings(this@McpServerService).rules
            val decision = rules.decision(
                risk,
                trustedMode = TrustedExecutionMode(this@McpServerService).enabled,
                confirmConsequential = SafetySettings(this@McpServerService).confirmConsequential,
                stopped = AutoExecutionState.stopped
            )
            if (!decision.required) return null
            val kind = gateKind(name)
            return ModeGate(
                prompt = strings().stepPrompt(kind),
                action = strings().action(kind),
                risk = risk,
                mode = rules.mode,
                reason = decision.reason
            )
        }

        /**
         * No-approval mode runs this tool with no prompt, so the owner still
         * gets one record of what the app did and why it did not ask.
         */
        private fun auditAutomaticRun(name: String, args: JSONObject) {
            val risk = ExecutionApprovalPolicy.riskForTool(name, args)
            if (risk == com.omnicontrol.security.ActionRisk.READ_ONLY ||
                risk == com.omnicontrol.security.ActionRisk.SENSITIVE
            ) return
            val rules = com.omnicontrol.security.ApprovalSettings(this@McpServerService).rules
            if (rules.mode != com.omnicontrol.security.ApprovalMode.NO_APPROVAL) return
            if (AutoExecutionState.stopped) return
            val kind = gateKind(name)
            audit(
                strings().action(kind),
                risk,
                rules.mode,
                com.omnicontrol.security.ApprovalReason.MODE_NO_APPROVAL,
                approved = true,
                source = "tool",
                decision = "auto"
            )
        }

        private fun gateKind(name: String): String = when (name.removePrefix("omnicontrol_")) {
            "tap_element" -> "tap"
            "go_back" -> "back"
            "long_press", "double_tap", "swipe", "scroll", "press_key", "launch_app" ->
                name.removePrefix("omnicontrol_")
            else -> "tap"
        }

        private val modeGatedTools = setOf(
            "omnicontrol_tap_element",
            "omnicontrol_long_press",
            "omnicontrol_double_tap",
            "omnicontrol_swipe",
            "omnicontrol_scroll",
            "omnicontrol_press_key",
            "omnicontrol_launch_app",
            "omnicontrol_go_back"
        )

        /**
         * Records one real measurement plus a sanitized activity entry. A
         * logging failure is swallowed: it must never break the tool call.
         */
        private fun logToolCall(name: String, args: JSONObject, result: JSONObject, elapsedMs: Long) {
            runCatching {
                val isError = result.has("error") ||
                    result.optJSONObject("result")?.optBoolean("isError") == true
                val message = result.optJSONObject("error")?.optString("message").orEmpty()
                    .ifBlank {
                        result.optJSONObject("result")
                            ?.optJSONArray("content")
                            ?.optJSONObject(0)
                            ?.optString("text")
                            .orEmpty()
                    }
                Diagnostics.record(
                    context = this@McpServerService.applicationContext,
                    operation = name.removePrefix("omnicontrol_").ifBlank { "unknown" },
                    durationMs = elapsedMs,
                    success = !isError,
                    target = ActivityRedaction.safeTarget(name, args),
                    outcome = if (isError) ActivityOutcome.FAILURE else ActivityOutcome.SUCCESS,
                    detail = if (isError) ActivityRedaction.safeFailure(message) else "",
                    taskId = args.optString("taskId")
                )
                samplesSincePersist++
                if (samplesSincePersist >= 20) {
                    Diagnostics.persistPerformance()
                    samplesSincePersist = 0
                }
            }
        }

        private val alwaysAllowedTools = setOf(
            "omnicontrol_device_status",
            "omnicontrol_activity_log",
            "omnicontrol_performance_report",
            "omnicontrol_task_wait"
        )

        private fun route(id: Any?, name: String, args: JSONObject): JSONObject = when (name) {
            "omnicontrol_read_screen" -> {
                if (!AccessibilityController.isConnected()) {
                    toolError(id, "Enable OmniControl Accessibility in Android settings first")
                } else {
                    // Clients that cached the old tool list can only call this
                    // tool, so the real screen image travels with the text.
                    // Set includeImage=false to get text only.
                    // The frame request starts first, so the tree walk and the
                    // frame wait overlap instead of adding up.
                    val capture = startReadScreenCapture(args)
                    val textStartedAt = SystemClock.elapsedRealtime()
                    val text = AccessibilityController.readScreen()
                    val textMs = SystemClock.elapsedRealtime() - textStartedAt
                    Diagnostics.performance.record("read_screen_text", textMs.coerceAtLeast(1), true)
                    screenTextWithImage(id, text, args, capture, textMs)
                }
            }
            "omnicontrol_device_status" -> toolResult(id, deviceStatus().toString())
            "omnicontrol_set_task_status" -> {
                val message = args.optString("message").take(240)
                if (message.isBlank()) toolError(id, "A non-empty status message is required")
                else {
                    val state = args.optString("state", "WORKING").uppercase().take(40)
                    OverlayCommandBus.publishStatus(this@McpServerService, state, message)
                    toolResult(id, "Floating status updated")
                }
            }
            "omnicontrol_move_pointer" -> {
                if (!PermissionStatus.overlayGranted(this@McpServerService) || !FloatingControlService.isRunning) {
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
            "omnicontrol_list_apps" -> toolResult(id, listApps().toString())
            "omnicontrol_launch_app" -> {
                val packageName = args.optString("packageName")
                if (!packageName.matches(Regex("[A-Za-z0-9_.]+"))) {
                    toolError(id, "Invalid Android package name")
                } else {
                    val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
                    if (launchIntent == null) toolError(id, "App is not installed or has no launch activity")
                    else runCatching {
                        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(launchIntent)
                    }.fold(
                        onSuccess = { toolResult(id, "App launch requested: $packageName") },
                        onFailure = { toolError(id, "Android blocked app launch: ${it.message ?: "unknown error"}") }
                    )
                }
            }
            "omnicontrol_tap" -> tapTool(id, args)
            "omnicontrol_type_text" -> typeText(id, args)
            "omnicontrol_go_back" -> {
                if (!AccessibilityController.isConnected()) toolError(id, "Enable OmniControl Accessibility in Android settings first")
                else if (AccessibilityController.goBack()) toolResult(id, "Back action completed")
                else toolError(id, "Android did not perform the Back action")
            }

            // ---- structured screen ----
            "omnicontrol_screen_snapshot" -> {
                val snapshot = AccessibilityController.snapshot()
                    ?: return toolError(id, "Enable OmniControl Accessibility in Android settings first")
                val json = snapshot.toJson(includeElements = args.optBoolean("includeElements", true))
                json.put("understanding", ScreenUnderstanding.analyze(snapshot).toJson())
                addDrawingIfAny(json, snapshot)
                if (args.optBoolean("includeOcr", false)) {
                    json.put("ocr", ocrNow(80))
                }
                screenWithOptionalImage(id, json, args)
            }
            "omnicontrol_find_element" -> {
                val query = args.optString("text")
                val snapshot = AccessibilityController.snapshot()
                    ?: return toolError(id, "Enable OmniControl Accessibility in Android settings first")
                val matches = snapshot.findAll(query, args.optBoolean("exact", false))
                    .filter { !args.optBoolean("clickableOnly", false) || it.clickable }
                val array = JSONArray()
                matches.forEach { array.put(it.toJson()) }
                toolResult(id, JSONObject()
                    .put("query", query)
                    .put("count", matches.size)
                    .put("elements", array).toString())
            }
            "omnicontrol_understand_screen" -> {
                val snapshot = AccessibilityController.snapshot()
                    ?: return toolError(id, "Enable OmniControl Accessibility in Android settings first")
                val json = ScreenUnderstanding.analyze(snapshot).toJson()
                addDrawingIfAny(json, snapshot)
                screenWithOptionalImage(id, json, args)
            }
            "omnicontrol_wait_for_change" -> waitTool(id, args)
            "omnicontrol_screen_ocr" -> toolResult(id, ocrNow(args.optInt("quality", 80)).toString())

            // ---- gestures ----
            "omnicontrol_tap_element" -> tapElement(id, args)
            "omnicontrol_long_press" -> {
                val metrics = resources.displayMetrics
                val sensitive = args.optBoolean("sensitive", false)
                if (!sensitiveApproved(sensitive, "AI wants to long-press a sensitive control.")) {
                    toolError(id, "Long press was denied on the phone")
                } else if (!AccessibilityController.isConnected()) {
                    toolError(id, "Enable OmniControl Accessibility in Android settings first")
                } else {
                    val token = AccessibilityController.changeToken()
                    val completed = AccessibilityController.longPress(
                        args.optDouble("x", 0.5), args.optDouble("y", 0.5),
                        metrics.widthPixels, metrics.heightPixels,
                        Gestures.duration(args.optLong("durationMs", Gestures.LONG_PRESS_MS), Gestures.LONG_PRESS_MS)
                    )
                    gestureResult(id, "long press", token, completed)
                }
            }
            "omnicontrol_double_tap" -> {
                val metrics = resources.displayMetrics
                if (!AccessibilityController.isConnected()) toolError(id, "Enable OmniControl Accessibility in Android settings first")
                else {
                    val token = AccessibilityController.changeToken()
                    val completed = AccessibilityController.doubleTap(
                        args.optDouble("x", 0.5), args.optDouble("y", 0.5),
                        metrics.widthPixels, metrics.heightPixels
                    )
                    gestureResult(id, "double tap", token, completed)
                }
            }
            "omnicontrol_swipe" -> {
                val metrics = resources.displayMetrics
                if (!AccessibilityController.isConnected()) toolError(id, "Enable OmniControl Accessibility in Android settings first")
                else {
                    val token = AccessibilityController.changeToken()
                    val completed = AccessibilityController.swipe(
                        args.optDouble("startX", 0.5), args.optDouble("startY", 0.8),
                        args.optDouble("endX", 0.5), args.optDouble("endY", 0.2),
                        metrics.widthPixels, metrics.heightPixels,
                        Gestures.duration(args.optLong("durationMs", Gestures.DEFAULT_SWIPE_MS), Gestures.DEFAULT_SWIPE_MS)
                    )
                    gestureResult(id, "swipe", token, completed)
                }
            }
            "omnicontrol_scroll" -> {
                val metrics = resources.displayMetrics
                val direction = args.optString("direction", "DOWN")
                if (!AccessibilityController.isConnected()) toolError(id, "Enable OmniControl Accessibility in Android settings first")
                else if (direction.uppercase() !in Gestures.directions) toolError(id, "Direction must be one of ${Gestures.directions.joinToString()}")
                else {
                    val token = AccessibilityController.changeToken()
                    val completed = AccessibilityController.scroll(
                        direction, Gestures.amount(args.optDouble("amount", 0.6)),
                        metrics.widthPixels, metrics.heightPixels
                    )
                    gestureResult(id, "scroll ${direction.uppercase()}", token, completed)
                }
            }
            "omnicontrol_press_key" -> {
                val key = TextEngine.normalizeKey(args.optString("key")) ?: args.optString("key").uppercase()
                if (!AccessibilityController.isConnected()) toolError(id, "Enable OmniControl Accessibility in Android settings first")
                else if (AccessibilityController.pressKey(key)) toolResult(id, "Key handled: $key")
                else toolError(id, "Android could not handle key '$key'")
            }

            // ---- screenshots & streaming ----
            "omnicontrol_capture_status" -> toolResult(id, ScreenCaptureState.statusJson()
                .put("mediaProjectionConsent", ScreenCaptureState.running || ScreenCaptureState.captureRequest != null)
                .put("note", "Streaming is change-driven frame polling, not continuous video")
                .toString())
            // omnicontrol_get_screenshot is the dedicated visual tool;
            // omnicontrol_screenshot stays as a compatible alias.
            "omnicontrol_get_screenshot", "omnicontrol_screenshot" -> screenshotTool(id, args)
            "omnicontrol_stream_start" -> {
                if (!ScreenCaptureState.running) {
                    toolError(id, "Screen capture is not running. Ask the phone owner to grant screen capture in OmniControl.")
                } else {
                    ScreenCaptureState.streamFps = args.optDouble("fps", 1.0).coerceIn(0.2, 2.0)
                    ScreenCaptureState.streamQuality = args.optInt("quality", 70).coerceIn(30, 95)
                    ScreenCaptureService.setStream(this@McpServerService, ScreenCaptureState.streamFps, ScreenCaptureState.streamQuality)
                    toolResult(id, ScreenCaptureState.statusJson()
                        .put("note", "Change-driven streaming started; poll omnicontrol_stream_frame")
                        .toString())
                }
            }
            "omnicontrol_stream_frame" -> streamFrame(id, args)
            "omnicontrol_stream_stop" -> {
                ScreenCaptureState.streamFps = 0.0
                ScreenCaptureService.setStream(this@McpServerService, 0.0, ScreenCaptureState.streamQuality)
                toolResult(id, ScreenCaptureState.statusJson().put("streaming", false).toString())
            }

            // ---- streamed actions ----
            "omnicontrol_actions_stream" -> actionsStream(id, args)
            "omnicontrol_actions_cancel" -> actionsCancel(id, args)

            // ---- tasks ----
            "omnicontrol_task_start" -> taskStart(id, args)
            "omnicontrol_task_status" -> toolResult(id, tasks.status(args.optString("taskId").ifBlank { null }).toString())
            "omnicontrol_task_wait" -> {
                val taskId = args.optString("taskId")
                if (taskId.isBlank()) toolError(id, "taskId is required")
                else {
                    // Keep the wait under the relay's 30 s request timeout.
                    val timeout = args.optLong("timeoutMs", 15000L).coerceIn(500L, 20000L)
                    toolResult(id, tasks.waitFor(taskId, timeout).toString())
                }
            }
            "omnicontrol_task_cancel" -> {
                val taskId = args.optString("taskId")
                if (tasks.cancel(taskId)) toolResult(id, "Task $taskId cancelled")
                else toolError(id, "No running task with id '$taskId'")
            }
            "omnicontrol_task_resume" -> {
                val result = tasks.resume(args.optString("taskId"))
                if (result.optBoolean("ok")) toolResult(id, result.toString()) else toolError(id, result.optString("error"))
            }
            "omnicontrol_task_list" -> {
                val list = JSONArray()
                tasks.list().forEach { list.put(it.summaryJson()) }
                toolResult(id, JSONObject()
                    .put("tasks", list)
                    .put("counts", tasks.counts())
                    .toString())
            }
            "omnicontrol_activity_log" -> {
                val limit = args.optInt("limit", 100).coerceIn(1, 200)
                val entries = JSONArray()
                Diagnostics.activityLog(this@McpServerService).list(limit).forEach { entries.put(it.toJson()) }
                toolResult(id, JSONObject()
                    .put("entries", entries)
                    .put("count", entries.length())
                    .put("retention", "Last 500 entries. Typed text, passwords and message contents are never stored.")
                    .toString())
            }
            "omnicontrol_performance_report" -> performanceReport(id)
            "omnicontrol_read_drawing" -> {
                val snapshot = AccessibilityController.snapshot()
                val interpretation = com.omnicontrol.drawing.DrawingInterpreter.interpret(
                    com.omnicontrol.drawing.DrawingRepository.snapshot(), snapshot
                )
                toolResult(id, interpretation.toJson()
                    .put("strokes", com.omnicontrol.drawing.DrawingRepository.toJson())
                    .put("drawingActive", com.omnicontrol.drawing.DrawingOverlayService.isRunning)
                    .toString())
            }
            "omnicontrol_draw_marks" -> drawMarks(id, args)
            "omnicontrol_emergency_stop" -> {
                val stopped = tasks.cancelAll()
                ControlSafetyState.setEnabled(this@McpServerService, false)
                OverlayCommandBus.publishStatus(this@McpServerService, "ERROR", "Emergency stop: all tasks cancelled")
                runCatching {
                    Diagnostics.log(this@McpServerService).record(
                        action = "emergency_stop",
                        durationMs = 0,
                        target = "all tasks",
                        outcome = ActivityOutcome.CANCELLED,
                        detail = "Cancelled $stopped running task(s)"
                    )
                }
                toolResult(id, "Emergency stop active. Cancelled $stopped running task(s). Remote control is off until the phone owner re-enables it.")
            }
            else -> errorJson(id, -32602, "Unknown tool")
        }

        // ------------------------------------------------------------- helpers

        /** Real local measurements only; relay latency is explicitly unknown. */
        private fun performanceReport(id: Any?): JSONObject {
            val stats = Diagnostics.performance.stats()
            val statsArray = JSONArray()
            stats.forEach { stat ->
                statsArray.put(JSONObject()
                    .put("operation", stat.operation)
                    .put("count", stat.count)
                    .put("successes", stat.successes)
                    .put("failures", stat.failures)
                    .put("averageMs", stat.averageMs)
                    .put("p50Ms", stat.p50Ms)
                    .put("p95Ms", stat.p95Ms)
                    .put("maxMs", stat.maxMs)
                    .put("successRate", stat.successRate))
            }
            val slow = JSONArray()
            Diagnostics.performance.slowOperations().forEach { slow.put(it.operation) }
            val failing = JSONArray()
            Diagnostics.performance.recurringFailures().forEach { failing.put(it.operation) }
            val recommendations = JSONArray()
            Diagnostics.performance.recommendations().forEach { item ->
                recommendations.put(JSONObject()
                    .put("severity", item.severity)
                    .put("title", item.title)
                    .put("detail", item.detail))
            }
            return toolResult(id, JSONObject()
                .put("samples", Diagnostics.performance.size())
                .put("operations", statsArray)
                .put("slowOperations", slow)
                .put("recurringFailures", failing)
                .put("recommendations", recommendations)
                .put("relayLatency", "not measured on the phone")
                .put("note", "Durations cover local request handling from the loopback endpoint to the reply. Relay and network time are not included.")
                .toString())
        }

        private fun deviceStatus(): JSONObject = JSONObject()
            .put("deviceId", DeviceIdentity(this@McpServerService).deviceId)
            .put("accessibilityEnabled", PermissionStatus.accessibilityEnabled(this@McpServerService))
            .put("accessibilityConnected", AccessibilityController.isConnected())
            .put("overlayGranted", PermissionStatus.overlayGranted(this@McpServerService))
            .put("overlayRunning", FloatingControlService.isRunning)
            .put("remoteControlEnabled", ControlSafetyState.isEnabled(this@McpServerService))
            .put("screenCaptureRunning", ScreenCaptureState.running)
            .put("screenCaptureSize", "${ScreenCaptureState.width}x${ScreenCaptureState.height}")
            .put("streaming", ScreenCaptureState.streamFps > 0.0)
            .put("activeTasks", tasks.activeCount())
            .put("taskCounts", tasks.counts())
            .put("serverVersion", McpProtocol.SERVER_VERSION)
            .put("mcpTransport", "local-loopback")

        private fun listApps(): JSONArray {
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
            return result
        }

        private fun tapTool(id: Any?, args: JSONObject): JSONObject {
            val x = args.optDouble("x", 0.5).coerceIn(0.0, 1.0)
            val y = args.optDouble("y", 0.5).coerceIn(0.0, 1.0)
            val metrics = resources.displayMetrics
            val connected = AccessibilityController.isConnected()
            val sensitiveTarget = connected && AccessibilityController.isSensitiveTarget(
                x, y, metrics.widthPixels, metrics.heightPixels
            )
            val rules = com.omnicontrol.security.ApprovalSettings(this@McpServerService).rules
            val sensitive = args.optBoolean("sensitive", false) || sensitiveTarget
            val decision = if (sensitive) {
                com.omnicontrol.security.ApprovalDecision.ask(
                    com.omnicontrol.security.ApprovalReason.SENSITIVE_PROTECTED
                )
            } else {
                rules.decision(
                    com.omnicontrol.security.ActionRisk.ROUTINE,
                    trustedMode = TrustedExecutionMode(this@McpServerService).enabled,
                    confirmConsequential = SafetySettings(this@McpServerService).confirmConsequential
                )
            }
            val prompt = strings().action("tap", sensitive = sensitive)
            val approved = if (!decision.required) true else {
                val result = ActionApprovalManager.request(this@McpServerService, prompt)
                audit(prompt, if (sensitive) com.omnicontrol.security.ActionRisk.SENSITIVE else com.omnicontrol.security.ActionRisk.ROUTINE, rules.mode, decision.reason, result, "tool")
                result
            }
            if (!approved) return toolError(id, "Sensitive tap was denied, timed out, or no approval overlay is active")
            if (!connected) return toolError(id, "Enable OmniControl Accessibility in Android settings first")
            if (FloatingControlService.isRunning) {
                OverlayCommandBus.publishPointer(this@McpServerService, x, y, true, true)
            }
            val token = AccessibilityController.changeToken()
            val success = AccessibilityController.tap(x, y, metrics.widthPixels, metrics.heightPixels)
            if (FloatingControlService.isRunning) {
                OverlayCommandBus.publishPointer(this@McpServerService, x, y, false, true)
            }
            return gestureResult(id, "tap", token, success, timeoutMs = 500L)
        }

        /**
         * A gesture is successful only when Android reports completion. A
         * visible effect is reported separately; dispatch alone proves nothing.
         */
        private fun gestureResult(
            id: Any?,
            name: String,
            tokenBefore: Long,
            completed: Boolean,
            timeoutMs: Long = 600L
        ): JSONObject {
            if (!completed) return toolError(id, "Android did not complete the $name gesture")
            val changed = AccessibilityController.awaitScreenChange(tokenBefore, timeoutMs)
            return toolResult(id, JSONObject()
                .put("tool", name)
                .put("completed", true)
                .put("screenChanged", changed)
                .put(
                    "note",
                    if (changed) "The screen changed after the gesture."
                    else "Gesture completed, but no accessibility change was seen. It may have hit empty space, or the app may repaint without accessibility events."
                )
                .toString())
        }

        private fun tapElement(id: Any?, args: JSONObject): JSONObject {
            if (!AccessibilityController.isConnected()) {
                return toolError(id, "Enable OmniControl Accessibility in Android settings first")
            }
            val elementId = args.optString("elementId")
            val text = args.optString("text")
            val snapshot = AccessibilityController.snapshot()
                ?: return toolError(id, "Could not read the screen")
            val element = elementId.takeIf { it.isNotBlank() }?.let { snapshot.findById(it) }
                ?: text.takeIf { it.isNotBlank() }?.let { snapshot.findElement(it, args.optBoolean("exact", false)) }
            if (element == null) {
                return toolError(id, "Element '${elementId.ifBlank { text }}' was not found on screen")
            }
            val sensitive = args.optBoolean("sensitive", false) || AccessibilityController.isSensitiveTarget(
                element.centerX.toDouble() / snapshot.width.coerceAtLeast(1),
                element.centerY.toDouble() / snapshot.height.coerceAtLeast(1),
                snapshot.width,
                snapshot.height
            )
            if (sensitive) {
                val rules = com.omnicontrol.security.ApprovalSettings(this@McpServerService).rules
                val prompt = strings().action("tap", sensitive = true)
                val approved = sensitiveApproved(true, prompt)
                audit(
                    prompt,
                    com.omnicontrol.security.ActionRisk.SENSITIVE,
                    rules.mode,
                    com.omnicontrol.security.ApprovalReason.SENSITIVE_PROTECTED,
                    approved,
                    "tool"
                )
                if (!approved) return toolError(id, "Sensitive tap was denied on the phone")
            }
            val token = AccessibilityController.changeToken()
            val tapped = AccessibilityController.tapElementById(element.id) ||
                AccessibilityController.tap(
                    element.centerX.toDouble() / snapshot.width.coerceAtLeast(1),
                    element.centerY.toDouble() / snapshot.height.coerceAtLeast(1),
                    snapshot.width, snapshot.height
                )
            if (!tapped) return toolError(id, "Android did not complete the tap gesture")
            AccessibilityController.awaitScreenChange(token, 700L)
            val after = AccessibilityController.snapshot()
            val change = ScreenDiff.compare(snapshot, after)
            return toolResult(id, JSONObject()
                .put("tapped", element.id)
                .put("label", element.label)
                .put("screenChanged", change.changed)
                .put("appeared", JSONArray(change.appeared))
                .put("disappeared", JSONArray(change.disappeared))
                .toString())
        }

        private fun typeText(id: Any?, args: JSONObject): JSONObject {
            val text = args.optString("text").take(TextEngine.MAX_LENGTH)
            val risk = ExecutionApprovalPolicy.riskForTool("omnicontrol_type_text", args)
            val rules = com.omnicontrol.security.ApprovalSettings(this@McpServerService).rules
            val decision = rules.decision(
                risk,
                trustedMode = TrustedExecutionMode(this@McpServerService).enabled,
                confirmConsequential = SafetySettings(this@McpServerService).confirmConsequential
            )
            if (decision.required) {
                val submit = args.optBoolean("submit", false)
                val sensitive = risk == com.omnicontrol.security.ActionRisk.SENSITIVE
                val prompt = strings().action("type_text", submit = submit, sensitive = sensitive)
                val approved = ActionApprovalManager.request(this@McpServerService, prompt)
                audit(prompt, risk, rules.mode, decision.reason, approved, "tool")
                if (!approved) {
                    return toolError(id, "Text entry was denied, timed out, or no approval overlay is active")
                }
            }
            if (!AccessibilityController.isConnected()) {
                return toolError(id, "Enable OmniControl Accessibility in Android settings first")
            }
            val snapshot = AccessibilityController.snapshot()
                ?: return toolError(id, "Could not read the screen")
            val field = snapshot.editableField()
            if (field == null) return toolError(id, "No editable field is on screen")
            if (field.password) return toolError(id, "OmniControl does not type into password fields")
            val clear = args.optBoolean("clear", false)
            val ok = AccessibilityController.typeIntoField(field.id, text, clear)
            if (!ok) return toolError(id, "The focused field refused the text")
            if (args.optBoolean("submit", false)) AccessibilityController.pressKey("ENTER")
            return toolResult(id, JSONObject()
                .put("typed", TextEngine.displayLength(text))
                .put("fieldId", field.id)
                .put("submitted", args.optBoolean("submit", false))
                .toString())
        }

        private fun waitTool(id: Any?, args: JSONObject): JSONObject {
            if (!AccessibilityController.isConnected()) {
                return toolError(id, "Enable OmniControl Accessibility in Android settings first")
            }
            val before = AccessibilityController.snapshot()
                ?: return toolError(id, "Could not read the screen")
            val timeout = args.optLong("timeoutMs", 5000L)
            val waiter = ScreenWaiter()
            val mode = args.optString("mode", "change").lowercase()
            val query = args.optString("text")
            val tokenBefore = AccessibilityController.changeToken()
            val result = when (mode) {
                "element" -> waiter.awaitElement(query, args.optBoolean("exact", false), timeoutMs = timeout) {
                    AccessibilityController.snapshot()
                }
                "gone" -> waiter.awaitGone(query, args.optBoolean("exact", false), timeoutMs = timeout) {
                    AccessibilityController.snapshot()
                }
                else -> waiter.awaitChange(
                    before = before,
                    timeoutMs = timeout,
                    changedSignal = { AccessibilityController.changeToken() != tokenBefore }
                ) { AccessibilityController.snapshot() }
            }
            val change = ScreenDiff.compare(before, result.snapshot)
            val payload = JSONObject()
                .put("satisfied", result.satisfied)
                .put("elapsedMs", result.elapsedMs)
                .put("reason", result.reason)
                .put("changedByAccessibilityEvent", result.changedBySignal)
                .put("change", change.toJson())
            // A timeout is a normal answer, not a protocol error. Clients need
            // the structured result to decide the next step.
            return toolResult(id, payload.toString())
        }

        private fun ocrNow(quality: Int): JSONObject {
            val bytes = ScreenCaptureService.decodeScreenshot(this@McpServerService, quality.coerceIn(30, 100), 1f)
                ?: return JSONObject()
                    .put("ok", false)
                    .put("error", "Screen capture is not running. Ask the phone owner to grant screen capture.")
            return OcrProcessor.recognise(this@McpServerService, bytes)
        }

        /**
         * Captures one frame that is guaranteed to fit the relay message and
         * reports the real JPEG dimensions, not a guessed display size.
         */
        private fun screenshotTool(id: Any?, args: JSONObject): JSONObject {
            val quality = args.optInt("quality", 85).coerceIn(30, 100)
            val scale = args.optDouble("scale", 1.0).toFloat().coerceIn(0.1f, 1f)
            var maxBytes = args.optInt(
                "maxBytes",
                com.omnicontrol.capture.ScreenImage.RELAY_SAFE_RAW_BYTES
            ).coerceIn(
                com.omnicontrol.capture.ScreenImage.MIN_RAW_BYTES,
                com.omnicontrol.capture.ScreenImage.RELAY_SAFE_RAW_BYTES
            )
            val request = ScreenCaptureState.captureRequest
                ?: return toolError(id, "Screen capture is not running. Ask the phone owner to grant screen capture in OmniControl.")
            var frame: com.omnicontrol.capture.CapturedFrame? = null
            var reply: JSONObject? = null
            // A reply above the relay's message ceiling is dropped by the
            // WebSocket. Shrink the raw budget and try again instead of
            // sending a reply that cannot arrive.
            for (attempt in 0..2) {
                val fresh = request(quality, scale, FAST_CAPTURE_TIMEOUT_MS, maxBytes) ?: break
                val base64 = Base64.encodeToString(fresh.jpeg, Base64.NO_WRAP)
                val candidate = McpProtocol.toolResultWithImage(
                    id, imageSummary(fresh).toString(), "image/jpeg", base64
                )
                val size = candidate.toString().toByteArray(Charsets.UTF_8).size
                Log.i(TAG, "screenshot attempt=$attempt image=${fresh.width}x${fresh.height} " +
                    "raw=${fresh.jpeg.size} base64=${base64.length} reply=$size")
                if (size <= MAX_MCP_REPLY_BYTES) {
                    frame = fresh
                    reply = candidate
                    break
                }
                maxBytes = (maxBytes * 2 / 3).coerceAtLeast(
                    com.omnicontrol.capture.ScreenImage.MIN_RAW_BYTES
                )
            }
            val captured = frame ?: return toolError(
                id,
                "No image was delivered. Screen capture is off, MediaProjection sent no frame, or every resized frame was still too large for the relay. Check omnicontrol_capture_status."
            )
            val sent = reply ?: return toolError(
                id,
                "No image was delivered: the encoded reply stays above the relay message limit. Ask for a smaller scale or maxBytes."
            )
            val meta = ScreenshotStoreHolder.store(this@McpServerService).save(
                captured.jpeg,
                captured.width,
                captured.height,
                taskId = ScreenCaptureState.taskId,
                stepId = ScreenCaptureState.stepId
            )
            // The summary was built before the size check; add the storage and
            // sequence fields to the text block the client already receives.
            val contents = sent.getJSONObject("result").getJSONArray("content")
            val text = contents.getJSONObject(0)
            val enriched = JSONObject(text.getString("text"))
                .put("sha256", ScreenshotStore.sha256(captured.jpeg))
                .put("savedFile", meta?.optString("file") ?: "")
                .put("streamSeq", ScreenCaptureState.seq)
                .put("taskId", ScreenCaptureState.taskId)
                .put("stepId", ScreenCaptureState.stepId)
                .put("imageContentIndex", 1)
            text.put("text", enriched.toString())
            Log.i(TAG, "screenshot delivered image=${captured.width}x${captured.height} " +
                "fresh=${captured.fresh} mime=image/jpeg")
            return sent
        }

        /** Metadata shared by every tool that returns a real image. */
        private fun imageSummary(frame: com.omnicontrol.capture.CapturedFrame): JSONObject {
            val metrics = resources.displayMetrics
            val display = com.omnicontrol.capture.ScreenImage.Size(
                metrics.widthPixels, metrics.heightPixels
            )
            val image = com.omnicontrol.capture.ScreenImage.Size(frame.width, frame.height)
            val report = com.omnicontrol.capture.ScreenImage.coordinateReport(display, image)
            com.omnicontrol.diagnostics.Diagnostics.performance.record(
                "screenshot_capture", frame.captureMs.coerceAtLeast(1), true
            )
            com.omnicontrol.diagnostics.Diagnostics.performance.record(
                "screenshot_encode", frame.encodeMs.coerceAtLeast(1), true
            )
            return JSONObject()
                .put("mimeType", "image/jpeg")
                .put("bytes", frame.jpeg.size)
                .put("base64Bytes", frame.base64Bytes)
                .put("width", frame.width)
                .put("height", frame.height)
                .put("imageWidth", frame.width)
                .put("imageHeight", frame.height)
                .put("displayWidth", display.width)
                .put("displayHeight", display.height)
                .put("coordinates", JSONObject(report))
                .put("quality", frame.quality)
                .put("scale", frame.scale)
                .put("fresh", frame.fresh)
                .put("ageMs", (System.currentTimeMillis() - frame.capturedAt).coerceAtLeast(0))
                .put("capturedAt", frame.capturedAt)
                .put("captureMs", frame.captureMs)
                .put("encodeMs", frame.encodeMs)
        }

        /**
         * Text-only reply plus the real screen image in the same result.
         * The first content block stays exactly the caller's text, so older
         * clients keep working. When capture is off, the reply is text only.
         */
        private fun screenTextWithImage(
            id: Any?,
            text: String,
            args: JSONObject,
            capture: FutureTask<com.omnicontrol.capture.CapturedFrame?>?,
            textMs: Long
        ): JSONObject {
            capture ?: return toolResult(id, text)
            val waitStartedAt = SystemClock.elapsedRealtime()
            val frame = runCatching {
                capture.get(READ_SCREEN_CAPTURE_TIMEOUT_MS + 400L, TimeUnit.MILLISECONDS)
            }.getOrNull() ?: return toolResult(id, text)
            val imageMs = SystemClock.elapsedRealtime() - waitStartedAt
            Diagnostics.performance.record("read_screen_image", imageMs.coerceAtLeast(1), true)
            val candidate = McpProtocol.toolResultWithImage(
                id, text, "image/jpeg", Base64.encodeToString(frame.jpeg, Base64.NO_WRAP)
            )
            if (candidate.toString().toByteArray(Charsets.UTF_8).size > MAX_MCP_REPLY_BYTES) {
                Log.i(TAG, "read_screen image skipped: reply above the relay limit")
                return toolResult(id, text)
            }
            Log.i(TAG, "read_screen with image ${frame.width}x${frame.height} " +
                "fresh=${frame.fresh} ageMs=${System.currentTimeMillis() - frame.capturedAt} " +
                "textMs=$textMs imageMs=$imageMs")
            return candidate
        }

        /**
         * Starts the frame request on its own thread so the screen read and the
         * frame wait run at the same time. Returns null for text-only calls.
         */
        private fun startReadScreenCapture(
            args: JSONObject
        ): FutureTask<com.omnicontrol.capture.CapturedFrame?>? {
            if (!args.optBoolean("includeImage", true)) return null
            val request = ScreenCaptureState.captureRequest ?: return null
            val quality = args.optInt("quality", 80).coerceIn(30, 100)
            val scale = args.optDouble("scale", 1.0).toFloat().coerceIn(0.1f, 1f)
            val budget = com.omnicontrol.capture.ScreenImage.rawBudgetForText(READ_SCREEN_TEXT_CHARS)
            val future = FutureTask {
                request(quality, scale, READ_SCREEN_CAPTURE_TIMEOUT_MS, budget)
            }
            return runCatching {
                Thread(future, "omni-read-screen-capture").apply { isDaemon = true }.start()
                future
            }.getOrNull()
        }

        /**
         * Adds a real MCP image to a structured screen result when the client
         * asks for it. If capture fails, the JSON says so; it never claims that
         * the AI received a screen image.
         */
        private fun screenWithOptionalImage(
            id: Any?,
            payload: JSONObject,
            args: JSONObject
        ): JSONObject {
            if (!args.optBoolean("includeImage", false)) {
                return toolResult(id, payload.toString())
            }
            val request = ScreenCaptureState.captureRequest
            if (request == null) {
                payload.put("imageError", "Screen capture is not running. The structured tree is complete, but no image was sent.")
                return toolResult(id, payload.toString())
            }
            val frame = request(
                args.optInt("quality", 80).coerceIn(30, 100),
                args.optDouble("scale", 1.0).toFloat().coerceIn(0.1f, 1f),
                FAST_CAPTURE_TIMEOUT_MS,
                com.omnicontrol.capture.ScreenImage.rawBudgetForText(
                    payload.toString().length,
                    args.optInt("maxBytes", com.omnicontrol.capture.ScreenImage.RELAY_SAFE_RAW_BYTES)
                )
            )
            if (frame == null) {
                payload.put("imageError", "MediaProjection sent no frame, or the frame was too large for the relay. No image was sent.")
                return toolResult(id, payload.toString())
            }
            payload.put("image", imageSummary(frame))
            return McpProtocol.toolResultWithImage(
                id, payload.toString(), "image/jpeg", Base64.encodeToString(frame.jpeg, Base64.NO_WRAP)
            )
        }

        private fun streamFrame(id: Any?, args: JSONObject): JSONObject {
            if (!ScreenCaptureState.running) {
                return toolError(id, "Screen capture is not running. Ask the phone owner to grant screen capture in OmniControl.")
            }
            val since = args.optInt("sinceSeq", 0)
            val latest = ScreenCaptureState.latest
            val seq = ScreenCaptureState.seq
            if (latest == null) return toolResult(id, JSONObject().put("state", "no_frame_yet").toString())
            if (since > 0 && since == seq) {
                return toolResult(id, JSONObject()
                    .put("state", "unchanged")
                    .put("seq", seq)
                    .put("frameAt", ScreenCaptureState.latestAt)
                    .toString())
            }
            val summary = JSONObject()
                .put("state", "frame")
                .put("seq", seq)
                .put("frameAt", ScreenCaptureState.latestAt)
                .put("bytes", latest.size)
                .put("streaming", ScreenCaptureState.streamFps > 0.0)
                .put("note", "Change-driven frame polling, not continuous video")
            return McpProtocol.toolResultWithImage(
                id, summary.toString(), "image/jpeg", Base64.encodeToString(latest, Base64.NO_WRAP)
            )
        }

        private fun taskStart(id: Any?, args: JSONObject): JSONObject {
            val steps = args.optJSONArray("steps") ?: return toolError(id, "'steps' must be an array")
            val commandId = args.optString("commandId").take(80)
            // Retried requests after a reconnect must not run the plan twice.
            tasks.taskIdForCommand(commandId)?.let { existing ->
                return toolResult(
                    id,
                    tasks.status(existing)
                        .put("duplicate", true)
                        .put("commandId", commandId)
                        .put("message", "This command was already accepted. No second run started.")
                        .toString()
                )
            }
            val taskId = "task-" + UUID.randomUUID().toString().take(8)
            val definition = try {
                TaskParser.parse(args.optString("title"), steps, taskId)
            } catch (error: IllegalArgumentException) {
                return toolError(id, error.message ?: "Invalid task")
            }
            val preview = ActionPreviewBuilder.build(definition)
            val requiresApproval = tasks.requiresPlanApproval(definition)
            var approvedPlanHash = ""
            if (requiresApproval) {
                val sensitiveCount = preview.steps.count { it.sensitive }
                val ask = strings().planPrompt(definition.steps.size, preview.title, sensitiveCount)
                val approved = ActionApprovalManager.request(this@McpServerService, ask)
                val rules = com.omnicontrol.security.ApprovalSettings(this@McpServerService).rules
                audit(
                    strings().action("step", sensitive = true),
                    com.omnicontrol.security.ActionRisk.SENSITIVE,
                    rules.mode,
                    com.omnicontrol.security.ApprovalReason.SENSITIVE_PROTECTED,
                    approved,
                    "plan"
                )
                if (!approved) {
                    return toolError(
                        id,
                        "The task plan was denied, timed out, or no approval overlay is active. Nothing started."
                    )
                }
                approvedPlanHash = PreviewApprovalRegistry.grant(preview)
            }
            val run = try {
                tasks.start(definition, approvedPlanHash.takeIf { it.isNotBlank() }, commandId)
            } catch (error: TaskApprovalRequiredException) {
                return toolError(id, error.message ?: "The task plan needs on-phone approval")
            }
            return toolResult(id, JSONObject()
                .put("ok", true)
                .put("taskId", taskId)
                .put("title", definition.title)
                .put("totalSteps", definition.steps.size)
                .put("status", run.status.name)
                .put("preview", preview.toJson())
                .put("planApproved", requiresApproval)
                .put("message", "Task accepted. Poll omnicontrol_task_status with this taskId.")
                .toString())
        }

        private fun addDrawingIfAny(json: JSONObject, snapshot: com.omnicontrol.engine.ScreenSnapshot) {
            val strokes = com.omnicontrol.drawing.DrawingRepository.snapshot()
            if (strokes.isEmpty()) return
            json.put(
                "drawing",
                com.omnicontrol.drawing.DrawingInterpreter.interpret(strokes, snapshot).toJson()
            )
        }

        /** Validates AI marks, shows them, and stores them for the user. Visual only. */
        private fun drawMarks(id: Any?, args: JSONObject): JSONObject {
            if (!PermissionStatus.overlayGranted(this@McpServerService)) {
                return toolError(id, "Grant display-over-other-apps permission before drawing marks")
            }
            val array = args.optJSONArray("marks") ?: return toolError(id, "'marks' must be an array")
            if (array.length() == 0) return toolError(id, "At least one mark is required")
            if (array.length() > 20) return toolError(id, "At most 20 marks are allowed")
            val strokes = com.omnicontrol.drawing.DrawingRepository.fromJson(array)
            if (strokes.isEmpty()) return toolError(id, "No valid mark was supplied")
            com.omnicontrol.drawing.DrawingRepository.publish(strokes)
            val snapshot = AccessibilityController.snapshot()
            val interpretation = com.omnicontrol.drawing.DrawingInterpreter.interpret(strokes, snapshot)
            runCatching {
                com.omnicontrol.drawing.DrawingOverlayService.start(
                    this@McpServerService,
                    com.omnicontrol.drawing.DrawingRepository.toJson().toString()
                )
            }.onFailure { error ->
                return toolError(id, "Android blocked the drawing overlay: ${error.message ?: "unknown error"}")
            }
            return toolResult(id, interpretation.toJson()
                .put("note", "Marks are shown on screen. They are visual annotations only; no touch was sent.")
                .toString())
        }

        /**
         * One chunk of streamed commands. Only complete JSON objects run, and a
         * group of consecutive plain taps runs as one local batch.
         */
        private fun actionsStream(id: Any?, args: JSONObject): JSONObject {
            val callStartedAt = System.currentTimeMillis()
            val chunk = args.optString("commands")
            val session = streams.openOrGet(
                sessionId = args.optString("sessionId"),
                title = args.optString("title"),
                maxTapsTogether = args.optInt(
                    "maxTapsTogether",
                    com.omnicontrol.engine.ActionStreamPlanner.MAX_TAPS_TOGETHER
                ),
                now = callStartedAt
            )
            val parseStartedAt = System.currentTimeMillis()
            val parsed = session.parser.feed(chunk)
            val parseMs = System.currentTimeMillis() - parseStartedAt
            com.omnicontrol.diagnostics.Diagnostics.performance.record(
                "stream_parse", parseMs.coerceAtLeast(1), true
            )
            if (parsed.commands.isNotEmpty() && session.firstCommandAt == 0L) {
                session.firstCommandAt = callStartedAt
            }
            val plan = com.omnicontrol.engine.ActionStreamPlanner.plan(
                title = args.optString("title"),
                commands = parsed.commands,
                taskIdPrefix = session.id,
                maxTapsTogether = session.maxTapsTogether
            )
            val accepted = JSONArray()
            val failures = ArrayList<String>(plan.errors)
            failures.addAll(parsed.errors)
            var lastTaskId = ""
            plan.batches.forEach { batch ->
                val started = startPlanned(batch.definition)
                if (started.optBoolean("ok")) {
                    val taskId = started.optString("taskId")
                    lastTaskId = taskId
                    session.taskIds.add(taskId)
                    session.batchesStarted += 1
                    session.acceptedCommands += batch.commandIds.size
                    if (session.firstActionStartedAt == 0L) {
                        session.firstActionStartedAt = System.currentTimeMillis()
                    }
                    batch.commandIds.forEachIndexed { index, commandId ->
                        accepted.put(
                            JSONObject()
                                .put("commandId", commandId)
                                .put("taskId", taskId)
                                .put("kind", batch.definition.steps.getOrNull(index)?.kind ?: "")
                        )
                    }
                    com.omnicontrol.diagnostics.Diagnostics.performance.record(
                        "stream_action_start",
                        (System.currentTimeMillis() - callStartedAt).coerceAtLeast(1),
                        true
                    )
                } else {
                    failures.add(started.optString("error", "The batch was not started"))
                }
            }
            session.touch()
            val waitMs = args.optLong("waitMs", 0L).coerceIn(0L, 8000L)
            val result = JSONObject()
                .put("ok", failures.isEmpty())
                .put("sessionId", session.id)
                .put("accepted", accepted)
                .put("acceptedCount", accepted.length())
                .put("batches", plan.batches.size)
                .put("duplicates", JSONArray(parsed.duplicates))
                .put("errors", JSONArray(failures))
                .put("pendingBytes", session.parser.pendingBytes())
                .put("parseMs", parseMs)
                .put("elapsedMs", System.currentTimeMillis() - callStartedAt)
                .put("timeToFirstActionMs", session.statusJson().optLong("timeToFirstActionMs"))
                .put("note", "Send the next chunk to the same sessionId. The phone runs each accepted command at once.")
            if (waitMs > 0 && lastTaskId.isNotBlank()) {
                result.put("lastTask", tasks.waitFor(lastTaskId, waitMs))
            }
            return toolResult(id, result.toString())
        }

        /** Stops every run started by one stream session. */
        private fun actionsCancel(id: Any?, args: JSONObject): JSONObject {
            val sessionId = args.optString("sessionId")
            val session = streams.get(sessionId)
                ?: return toolError(id, "Unknown sessionId '$sessionId'")
            var cancelled = 0
            session.taskIds.forEach { taskId -> if (tasks.cancel(taskId)) cancelled++ }
            session.parser.reset()
            return toolResult(id, JSONObject()
                .put("ok", true)
                .put("sessionId", session.id)
                .put("cancelled", cancelled)
                .put("taskIds", JSONArray(session.taskIds.toList()))
                .put("message", "The stream was stopped and its pending text was dropped.")
                .toString())
        }

        /**
         * Starts one parsed plan after the same approval gate task_start uses.
         * A sensitive plan still needs the phone owner's approval first.
         */
        private fun startPlanned(definition: com.omnicontrol.engine.TaskDefinition): JSONObject {
            val preview = ActionPreviewBuilder.build(definition)
            val requiresApproval = tasks.requiresPlanApproval(definition)
            var approvedPlanHash = ""
            if (requiresApproval) {
                val sensitiveCount = preview.steps.count { it.sensitive }
                val ask = strings().planPrompt(definition.steps.size, preview.title, sensitiveCount)
                val approved = ActionApprovalManager.request(this@McpServerService, ask)
                val rules = com.omnicontrol.security.ApprovalSettings(this@McpServerService).rules
                audit(
                    strings().action("step", sensitive = true),
                    com.omnicontrol.security.ActionRisk.SENSITIVE,
                    rules.mode,
                    com.omnicontrol.security.ApprovalReason.SENSITIVE_PROTECTED,
                    approved,
                    "plan"
                )
                if (!approved) {
                    return JSONObject().put("ok", false)
                        .put("error", "The streamed plan was denied, timed out, or no approval overlay is active. Nothing started.")
                }
                approvedPlanHash = PreviewApprovalRegistry.grant(preview)
            }
            return try {
                val run = tasks.start(definition, approvedPlanHash.takeIf { it.isNotBlank() }, "")
                JSONObject()
                    .put("ok", true)
                    .put("taskId", definition.taskId)
                    .put("status", run.status.name)
                    .put("planApproved", requiresApproval)
            } catch (error: TaskApprovalRequiredException) {
                JSONObject().put("ok", false)
                    .put("error", error.message ?: "The streamed plan needs on-phone approval")
            } catch (error: Exception) {
                JSONObject().put("ok", false)
                    .put("error", "The batch could not start: ${error.message ?: error.javaClass.simpleName}")
            }
        }

        private fun sensitiveApproved(needed: Boolean, description: String): Boolean {
            if (!needed) return true
            return ActionApprovalManager.request(this@McpServerService, description)
        }

        private fun toolResult(id: Any?, text: String): JSONObject =
            McpProtocol.toolResult(id, text, isError = false)

        private fun toolError(id: Any?, message: String): JSONObject =
            McpProtocol.toolResult(id, message, isError = true)

        private fun errorJson(id: Any?, code: Int, message: String): JSONObject =
            JSONObject().put("jsonrpc", "2.0").put("id", id)
                .put("error", JSONObject().put("code", code).put("message", message))

        private fun json(status: Response.IStatus, value: JSONObject): Response =
            newFixedLengthResponse(status, "application/json; charset=utf-8", value.toString())
    }
}

/** One gated tool call: the prompt, the risk and the reason it asks. */
private data class ModeGate(
    val prompt: String,
    val action: String,
    val risk: com.omnicontrol.security.ActionRisk,
    val mode: com.omnicontrol.security.ApprovalMode,
    val reason: com.omnicontrol.security.ApprovalReason
)
