package com.omnicontrol.engine

import org.json.JSONArray
import org.json.JSONObject

/**
 * Turns the MCP `omnicontrol_task_start` arguments into a validated task.
 *
 * Invalid steps fail fast with a clear message instead of running a half task.
 */
object TaskParser {
    val supportedKinds = listOf(
        "launch_app", "tap", "tap_element", "long_press", "double_tap", "swipe", "scroll",
        "type_text", "press_key", "back", "home", "recents", "notifications",
        "wait", "wait_change", "wait_element", "screenshot", "snapshot", "ocr",
        "understand_screen", "verify_element", "verify_text"
    )

    const val MAX_STEPS = 60

    fun parse(title: String, steps: JSONArray, taskId: String): TaskDefinition {
        if (steps.length() == 0) throw IllegalArgumentException("A task needs at least one step")
        if (steps.length() > MAX_STEPS) throw IllegalArgumentException("A task can have at most $MAX_STEPS steps")
        val parsed = ArrayList<TaskStep>(steps.length())
        for (index in 0 until steps.length()) {
            val json = steps.optJSONObject(index)
                ?: throw IllegalArgumentException("Step $index is not an object")
            parsed.add(parseStep(json, index))
        }
        val cleanTitle = title.trim().take(200).ifBlank { "OmniControl task" }
        return TaskDefinition(taskId = taskId, title = cleanTitle, steps = parsed)
    }

    fun parseStep(json: JSONObject, index: Int): TaskStep {
        val kind = json.optString("kind").trim().lowercase()
        if (kind !in supportedKinds) {
            throw IllegalArgumentException(
                "Step $index has unknown kind '${kind.ifBlank { "missing" }}'. Supported: ${supportedKinds.joinToString(", ")}"
            )
        }
        val params = LinkedHashMap<String, String>()
        json.optJSONObject("params")?.let { objectParams ->
            objectParams.keys().forEach { key ->
                params[key] = objectParams.opt(key)?.toString() ?: ""
            }
        }
        // Accept action arguments at the top level too, which is easier for models.
        listOf("packageName", "x", "y", "text", "elementId", "direction", "amount", "durationMs",
            "key", "clear", "sensitive", "quality", "ms", "timeoutMs")
            .forEach { key ->
                if (!params.containsKey(key) && json.has(key) && !json.isNull(key)) {
                    params[key] = json.opt(key)?.toString() ?: ""
                }
            }
        requireParam(kind, index, params)
        val retries = json.optInt("retries", 1).coerceIn(0, 4)
        val timeout = json.optLong("timeoutMs", defaultTimeout(kind)).coerceIn(300L, 30_000L)
        return TaskStep(
            id = json.optString("id").ifBlank { "s${index + 1}" },
            kind = kind,
            params = params,
            expectElement = json.optString("expectElement").takeIf { it.isNotBlank() && !json.isNull("expectElement") },
            expectText = json.optString("expectText").takeIf { it.isNotBlank() && !json.isNull("expectText") },
            expectChange = json.optBoolean("expectChange"),
            timeoutMs = timeout,
            retries = retries,
            description = json.optString("description").ifBlank { describe(kind, params) }
        )
    }

    private fun requireParam(kind: String, index: Int, params: Map<String, String>) {
        fun need(key: String) {
            if (params[key].isNullOrBlank()) {
                throw IllegalArgumentException("Step $index ($kind) needs '$key'")
            }
        }
        when (kind) {
            "launch_app" -> need("packageName")
            "tap", "long_press", "double_tap" -> { need("x"); need("y") }
            "tap_element" -> if (params["elementId"].isNullOrBlank() && params["text"].isNullOrBlank()) {
                throw IllegalArgumentException("Step $index (tap_element) needs 'elementId' or 'text'")
            }
            "swipe" -> { need("startX"); need("startY"); need("endX"); need("endY") }
            "scroll" -> need("direction")
            "type_text" -> need("text")
            "press_key" -> need("key")
            "wait" -> need("ms")
            "wait_element", "verify_element" -> need("text")
            "verify_text" -> need("text")
            else -> Unit
        }
    }

    private fun defaultTimeout(kind: String): Long = when (kind) {
        "launch_app" -> 6000L
        "wait" -> 10_000L
        "wait_change", "wait_element" -> 6000L
        "screenshot", "ocr", "understand_screen" -> 7000L
        "scroll" -> 3000L
        else -> 4000L
    }

    private fun describe(kind: String, params: Map<String, String>): String = when (kind) {
        "launch_app" -> "launch ${params["packageName"] ?: "app"}"
        "tap" -> "tap at ${params["x"]}, ${params["y"]}"
        "tap_element" -> "tap '${params["elementId"] ?: params["text"] ?: ""}'"
        "long_press" -> "long press at ${params["x"]}, ${params["y"]}"
        "double_tap" -> "double tap at ${params["x"]}, ${params["y"]}"
        "swipe" -> "swipe ${params["startX"]},${params["startY"]} -> ${params["endX"]},${params["endY"]}"
        "scroll" -> "scroll ${params["direction"] ?: ""}"
        "type_text" -> "type ${TextEngine.displayLength(params["text"] ?: "")} characters"
        "press_key" -> "press ${params["key"] ?: "key"}"
        "wait" -> "wait ${params["ms"] ?: ""} ms"
        "wait_change" -> "wait for screen change"
        "wait_element" -> "wait for '${params["text"] ?: ""}'"
        "screenshot" -> "capture screenshot"
        "snapshot" -> "read screen"
        "ocr" -> "read screen with OCR"
        "understand_screen" -> "understand the screen"
        "verify_element", "verify_text" -> "verify '${params["text"] ?: ""}'"
        else -> kind.replace('_', ' ')
    }
}
