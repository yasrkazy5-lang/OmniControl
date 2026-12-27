package com.omnicontrol.mcp

import org.json.JSONArray
import org.json.JSONObject

/**
 * The complete MCP tool catalog.
 *
 * The original eight tools keep their names and schemas so existing ChatGPT
 * connectors keep working. New tools add structured screen reading, gestures,
 * keyboard control, screenshots, frame streaming and long tasks.
 *
 * This file is Android-free; `McpToolCatalogTest` asserts that every required
 * tool exists with a valid JSON schema.
 */
object McpToolCatalog {
    fun build(): JSONArray {
        val tools = JSONArray()

        // ---- existing tools (unchanged names/schemas) ----
        tools.put(tool(
            "omnicontrol_read_screen",
            "Reads visible accessibility text, editable fields, clickable labels, and screen bounds, and also returns the real screen image as an MCP image content block (type=image, mimeType=image/jpeg) after the text block, so the model can LOOK at the screen. Requires Accessibility permission; may expose private on-screen content to the connected AI. The text and the image are read at the same time, so the call takes about as long as the slower one. Set includeImage=false for the fastest text-only reply; use omnicontrol_get_screenshot when you need a fresh image and no text.",
            obj(
                "includeImage" to prop("boolean"),
                "quality" to prop("integer").put("minimum", 30).put("maximum", 100),
                "scale" to prop("number").put("minimum", 0.1).put("maximum", 1.0)
            )
        ))
        tools.put(tool(
            "omnicontrol_device_status",
            "Returns this Android device identity and permission status. Read-only.",
            obj()
        ))
        tools.put(tool(
            "omnicontrol_set_task_status",
            "Shows a short task-progress message in the OmniControl floating bubble. It does not perform phone actions.",
            obj(
                "state" to prop("string").put("enum", JSONArray().put("THINKING").put("WORKING").put("WAITING").put("DONE").put("ERROR")),
                "message" to prop("string").put("maxLength", 240)
            ),
            required = listOf("message")
        ))
        tools.put(tool(
            "omnicontrol_move_pointer",
            "Moves the visible green pointer overlay. The pressed flag only animates the pointer; it does not tap the screen.",
            obj(
                "x" to unit(),
                "y" to unit(),
                "pressed" to prop("boolean"),
                "visible" to prop("boolean")
            ),
            required = listOf("x", "y")
        ))
        tools.put(tool(
            "omnicontrol_list_apps",
            "Lists launchable apps installed on this Android device with their package names.",
            obj()
        ))
        tools.put(tool(
            "omnicontrol_launch_app",
            "Launches an installed Android app by package name.",
            obj("packageName" to prop("string")),
            required = listOf("packageName")
        ))
        tools.put(tool(
            "omnicontrol_tap",
            "Performs one screen tap through the user-enabled Accessibility Service. Set sensitive=true for actions that send, delete, purchase, or publish; OmniControl will request approval on the phone.",
            obj("x" to unit(), "y" to unit(), "sensitive" to prop("boolean")),
            required = listOf("x", "y")
        ))
        tools.put(tool(
            "omnicontrol_type_text",
            "Types into the currently focused non-password field. Sensitive text actions require approval on the phone. Optional: submit presses Enter, clear replaces the field content.",
            obj(
                "text" to prop("string").put("maxLength", 4000),
                "sensitive" to prop("boolean"),
                "submit" to prop("boolean"),
                "clear" to prop("boolean")
            ),
            required = listOf("text")
        ))
        tools.put(tool(
            "omnicontrol_go_back",
            "Performs Android's Back action using the user-enabled Accessibility Service.",
            obj()
        ))

        // ---- structured screen reading ----
        tools.put(tool(
            "omnicontrol_screen_snapshot",
            "Returns structured screen data: size, package, windows/dialogs, and every visible element with its id, text, content description, class, exact pixel bounds, center point, and clickable/editable/password/focused/scrollable flags. Set includeImage=true to get the real JPEG screen image in the same MCP result (true image content, not base64 text). Use element ids with omnicontrol_tap_element.",
            obj(
                "includeElements" to prop("boolean"),
                "includeOcr" to prop("boolean"),
                "includeImage" to prop("boolean"),
                "quality" to prop("integer").put("minimum", 30).put("maximum", 100),
                "scale" to prop("number").put("minimum", 0.1).put("maximum", 1.0),
                "maxBytes" to prop("integer").put("minimum", 90000).put("maximum", 700000)
            )
        ))
        tools.put(tool(
            "omnicontrol_find_element",
            "Finds visible elements whose text or content description contains the query and returns their bounds and centers. Set exact=true for a full-label match.",
            obj(
                "text" to prop("string"),
                "exact" to prop("boolean"),
                "clickableOnly" to prop("boolean")
            ),
            required = listOf("text")
        ))
        tools.put(tool(
            "omnicontrol_understand_screen",
            "Returns a semantic reading of the current screen: app, screen title, screen kind (form, list, dialog, permission, keyboard, empty), visible dialogs, primary/navigation/destructive actions with their element ids, input fields, privacy risks and concrete suggested next steps. Use it before you plan a task instead of raw element parsing. Set includeImage=true to receive the real JPEG image beside the structured data in one call.",
            obj(
                "includeImage" to prop("boolean"),
                "quality" to prop("integer").put("minimum", 30).put("maximum", 100),
                "scale" to prop("number").put("minimum", 0.1).put("maximum", 1.0),
                "maxBytes" to prop("integer").put("minimum", 90000).put("maximum", 700000)
            )
        ))
        tools.put(tool(
            "omnicontrol_wait_for_change",
            "Waits until the screen changes or an expected element appears/disappears, then returns immediately. Use this instead of sleeping. Mode: change, element, gone.",
            obj(
                "mode" to prop("string").put("enum", JSONArray().put("change").put("element").put("gone")),
                "text" to prop("string"),
                "exact" to prop("boolean"),
                "timeoutMs" to prop("integer").put("minimum", 200).put("maximum", 30000)
            )
        ))
        tools.put(tool(
            "omnicontrol_screen_ocr",
            "Runs on-device OCR on a fresh screenshot and returns recognised text lines with pixel bounds. Use it for games and custom-drawn screens where accessibility nodes are missing. Latin script only; Arabic OCR is not available in this build.",
            obj("quality" to prop("integer").put("minimum", 30).put("maximum", 100))
        ))

        // ---- touch and gestures ----
        tools.put(tool(
            "omnicontrol_tap_element",
            "Taps an element returned by omnicontrol_screen_snapshot. Give elementId, or text to match by label. Uses the element's exact center bounds. Sensitive actions need phone approval.",
            obj(
                "elementId" to prop("string"),
                "text" to prop("string"),
                "exact" to prop("boolean"),
                "sensitive" to prop("boolean")
            )
        ))
        tools.put(tool(
            "omnicontrol_long_press",
            "Long-presses at normalised coordinates (0..1). Duration is clamped to 40..3000 ms.",
            obj("x" to unit(), "y" to unit(), "durationMs" to prop("integer"), "sensitive" to prop("boolean")),
            required = listOf("x", "y")
        ))
        tools.put(tool(
            "omnicontrol_double_tap",
            "Double-taps at normalised coordinates (0..1).",
            obj("x" to unit(), "y" to unit()),
            required = listOf("x", "y")
        ))
        tools.put(tool(
            "omnicontrol_swipe",
            "Swipes between two normalised points with an optional duration. Short moves become taps.",
            obj(
                "startX" to unit(), "startY" to unit(),
                "endX" to unit(), "endY" to unit(),
                "durationMs" to prop("integer")
            ),
            required = listOf("startX", "startY", "endX", "endY")
        ))
        tools.put(tool(
            "omnicontrol_scroll",
            "Scrolls the screen content in one direction (UP, DOWN, LEFT, RIGHT). Amount is 0.1..1.0 of the gesture span.",
            obj(
                "direction" to prop("string").put("enum", JSONArray().put("UP").put("DOWN").put("LEFT").put("RIGHT")),
                "amount" to prop("number").put("minimum", 0.1).put("maximum", 1.0)
            ),
            required = listOf("direction")
        ))
        tools.put(tool(
            "omnicontrol_press_key",
            "Sends a keyboard/navigation key to the focused field or the system: ENTER, BACKSPACE, DELETE, TAB, ESCAPE, SPACE, BACK, HOME, RECENTS, NOTIFICATIONS.",
            obj("key" to prop("string")),
            required = listOf("key")
        ))

        // ---- screenshots and streaming ----
        tools.put(tool(
            "omnicontrol_capture_status",
            "Reports whether the user granted screen-capture (MediaProjection) consent and whether a frame is available. Read-only.",
            obj()
        ))
        tools.put(tool(
            "omnicontrol_get_screenshot",
            "Returns only the real current screen as an MCP image so the model can LOOK at it. The tool result contains an image content block (type=image, mimeType=image/jpeg, base64 data) from the phone's active screen-capture session, plus text metadata: real image width/height, display width/height, scaleX/scaleY, freshness, age and capture time. Use it before and after visual tasks, together with omnicontrol_read_screen for text and element bounds. It never returns base64 inside a text field. If capture is off, it returns an error and no image.",
            obj(
                "quality" to prop("integer").put("minimum", 30).put("maximum", 100),
                "scale" to prop("number").put("minimum", 0.1).put("maximum", 1.0),
                "maxBytes" to prop("integer").put("minimum", 90000).put("maximum", 700000)
            )
        ))
        tools.put(tool(
            "omnicontrol_screenshot",
            "Same real MCP image result as omnicontrol_get_screenshot, kept for existing clients: it returns an image content block (type=image, mimeType=image/jpeg) plus metadata, never base64 text. The frame is resized and re-encoded automatically so base64 stays under the relay's message limit.",
            obj(
                "quality" to prop("integer").put("minimum", 30).put("maximum", 100),
                "scale" to prop("number").put("minimum", 0.1).put("maximum", 1.0),
                "maxBytes" to prop("integer").put("minimum", 90000).put("maximum", 700000)
            )
        ))
        tools.put(tool(
            "omnicontrol_stream_start",
            "Starts change-driven frame streaming: OmniControl keeps a fresh frame and only replaces it when the screen changes. This is not a continuous video feed; clients poll omnicontrol_stream_frame.",
            obj(
                "fps" to prop("number").put("minimum", 0.2).put("maximum", 2.0),
                "quality" to prop("integer").put("minimum", 30).put("maximum", 100)
            )
        ))
        tools.put(tool(
            "omnicontrol_stream_frame",
            "Returns the newest streamed frame as a JPEG image, or a small JSON answer when the frame did not change since the given sequence number. Send sinceSeq=0 for the current frame.",
            obj("sinceSeq" to prop("integer").put("minimum", 0))
        ))
        tools.put(tool(
            "omnicontrol_stream_stop",
            "Stops frame streaming and releases the screen-capture session.",
            obj()
        ))

        // ---- streamed actions ----
        tools.put(tool(
            "omnicontrol_actions_stream",
            "Fast path for streamed commands. Send the AI's actions as one JSON object per command in a plain text chunk; send the next chunk to the same sessionId while the AI is still writing. The phone parses the chunk at once, keeps the unfinished tail, and runs each complete command the moment it closes, so it never waits for the whole reply. Every command has commandId (unique, so a replayed chunk never runs twice), kind (tap, tap_element, long_press, double_tap, swipe, scroll, type_text, press_key, back, home, recents, notifications, launch_app, wait, wait_change, wait_element, verify_element, verify_text, screenshot, snapshot, ocr, understand_screen) and optional params, expectElement, expectText, expectChange, timeoutMs and retries. Consecutive plain taps run as one local batch of up to maxTapsTogether, and any command that verifies a result or is sensitive starts its own run after the normal approval gate. Returns accepted commands with their taskId at once; set waitMs to wait for the last one in the same call.",
            obj(
                "sessionId" to prop("string"),
                "title" to prop("string"),
                "commands" to prop("string"),
                "maxTapsTogether" to prop("integer").put("minimum", 1).put("maximum", 5),
                "waitMs" to prop("integer").put("minimum", 0).put("maximum", 8000)
            ),
            required = listOf("commands")
        ))
        tools.put(tool(
            "omnicontrol_actions_cancel",
            "Stops every run started by one streamed-command session and drops its unfinished text. Use it for an immediate stop of the streamed task.",
            obj("sessionId" to prop("string")),
            required = listOf("sessionId")
        ))

        // ---- long task engine ----
        tools.put(tool(
            "omnicontrol_task_start",
            "Starts a long task of ordered steps and returns a taskId immediately. Step kinds: launch_app, tap, tap_element, long_press, double_tap, swipe, scroll, type_text, press_key, back, home, recents, wait, wait_change, wait_element, screenshot, snapshot, ocr, understand_screen, verify_element. Each step can set expectElement, expectText or expectChange to verify the result, plus timeoutMs and retries. Consecutive plain gestures run back-to-back without extra AI round trips. Send a commandId to make retries safe: the same commandId never starts a second run. A plan with a sensitive step starts only after the phone owner approves its exact preview; a changed plan needs a new approval.",
            obj(
                "title" to prop("string").put("maxLength", 200),
                "commandId" to prop("string").put("maxLength", 80),
                "steps" to prop("array").put("items", prop("object").put("additionalProperties", true)).put("minItems", 1).put("maxItems", 60)
            ),
            required = listOf("title", "steps")
        ))
        tools.put(tool(
            "omnicontrol_task_status",
            "Returns progress percent, the current step, attempts, saved state and the last failure reason. Give taskId, or omit it for every known task.",
            obj("taskId" to prop("string"))
        ))
        tools.put(tool(
            "omnicontrol_task_wait",
            "Waits on the phone until the task ends, then returns its final status, completed steps and last failure. This replaces repeated task_status polling and removes idle round trips. It returns timedOut=true if the timeout expires while the task still runs.",
            obj(
                "taskId" to prop("string"),
                "timeoutMs" to prop("integer").put("minimum", 500).put("maximum", 20000)
            ),
            required = listOf("taskId")
        ))
        tools.put(tool(
            "omnicontrol_task_cancel",
            "Cancels a running task immediately and stops its remaining steps.",
            obj("taskId" to prop("string")),
            required = listOf("taskId")
        ))
        tools.put(tool(
            "omnicontrol_task_resume",
            "Resumes a saved task from its next unfinished step, for example after a connection loss.",
            obj("taskId" to prop("string")),
            required = listOf("taskId")
        ))
        tools.put(tool(
            "omnicontrol_task_list",
            "Lists tasks kept in durable storage with their status and progress.",
            obj()
        ))
        // ---- screen drawing ----
        tools.put(tool(
            "omnicontrol_read_drawing",
            "Returns the user's latest drawing annotations with their meaning: a circle or box around a button selects that element, an arrow reports its direction and the element near its head, and a select point names the element under it. Read-only. Never sends a touch.",
            obj()
        ))
        tools.put(tool(
            "omnicontrol_draw_marks",
            "Shows explanatory marks on the screen above other apps. Each mark has tool (PEN, CIRCLE, RECT, ARROW, SELECT), optional color and width, and points with normalized x and y in 0..1. Visual only: it never taps or changes the app.",
            obj(
                "marks" to prop("array")
                    .put("items", prop("object").put("additionalProperties", true))
                    .put("minItems", 1)
                    .put("maxItems", 20)
            ),
            required = listOf("marks")
        ))

        // ---- diagnostics ----
        tools.put(tool(
            "omnicontrol_activity_log",
            "Returns the newest local activity entries with action, timestamp, duration, target, outcome and failure reason. Typed text, passwords and message contents are never stored. Read-only.",
            obj("limit" to prop("integer").put("minimum", 1).put("maximum", 200))
        ))
        tools.put(tool(
            "omnicontrol_performance_report",
            "Returns locally measured per-tool latency statistics, slow operations, recurring failures and safe recommendations. Relay and network latency are not measured on the phone. Read-only.",
            obj()
        ))
        tools.put(tool(
            "omnicontrol_emergency_stop",
            "Stops all running tasks and turns remote control off. The phone owner must re-enable control in the app.",
            obj()
        ))

        return tools
    }

    private fun tool(
        name: String,
        description: String,
        schema: JSONObject,
        required: List<String> = emptyList()
    ): JSONObject {
        if (required.isNotEmpty()) schema.put("required", JSONArray(required))
        return JSONObject().put("name", name).put("description", description).put("inputSchema", schema)
    }

    private fun prop(type: String) = JSONObject().put("type", type)
    private fun unit() = prop("number").put("minimum", 0).put("maximum", 1)

    private fun obj(vararg properties: Pair<String, JSONObject>, required: List<String> = emptyList()): JSONObject {
        val props = JSONObject()
        properties.forEach { (name, schema) -> props.put(name, schema) }
        return JSONObject()
            .put("type", "object")
            .put("properties", props)
            .put("required", JSONArray(required))
            .put("additionalProperties", false)
    }
}
