package com.omnicontrol.diagnostics

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/** Final state of one recorded operation. */
enum class ActivityOutcome { SUCCESS, FAILURE, CANCELLED, INCOMPLETE }

/**
 * One durable activity-log record.
 *
 * The log never stores free text that the AI typed, passwords or message
 * contents. [target] is built only from non-sensitive arguments (coordinates,
 * package names, element ids) and [detail] is a short single-line summary.
 */
data class ActivityEntry(
    val id: Long,
    val action: String,
    val timestamp: Long,
    val durationMs: Long,
    val target: String = "",
    val outcome: ActivityOutcome = ActivityOutcome.SUCCESS,
    val detail: String = "",
    val taskId: String = ""
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("action", action)
        .put("timestamp", timestamp)
        .put("durationMs", durationMs)
        .put("target", target)
        .put("outcome", outcome.name.lowercase())
        .put("detail", detail)
        .put("taskId", taskId)

    companion object {
        fun fromJson(json: JSONObject): ActivityEntry = ActivityEntry(
            id = json.optLong("id"),
            action = json.optString("action"),
            timestamp = json.optLong("timestamp"),
            durationMs = json.optLong("durationMs"),
            target = json.optString("target"),
            outcome = runCatching {
                ActivityOutcome.valueOf(json.optString("outcome", "success").uppercase())
            }.getOrDefault(ActivityOutcome.SUCCESS),
            detail = json.optString("detail"),
            taskId = json.optString("taskId")
        )
    }
}

/**
 * Builds safe log fields from tool arguments.
 *
 * Anything that can contain private text (typed text, chat messages, screen
 * labels, OCR output) is reduced to a length or omitted. This is the only
 * place that converts request arguments into log data, so a new tool cannot
 * leak private text unless this object is extended deliberately.
 */
object ActivityRedaction {
    fun safeTarget(tool: String, args: JSONObject): String = when (tool.removePrefix("omnicontrol_")) {
        "type_text" -> "text field (${args.optString("text").length} chars)"
        "tap", "double_tap", "long_press" ->
            "x=%.2f y=%.2f".format(args.optDouble("x", 0.5), args.optDouble("y", 0.5))
        "swipe" -> "x%.2f,y%.2f -> x%.2f,y%.2f".format(
            args.optDouble("startX", 0.5), args.optDouble("startY", 0.8),
            args.optDouble("endX", 0.5), args.optDouble("endY", 0.2)
        )
        "scroll" -> args.optString("direction", "DOWN").uppercase()
        "tap_element" ->
            if (args.optString("elementId").isNotBlank()) "element ${args.optString("elementId").take(40)}"
            else "element by label (${args.optString("text").length} chars)"
        "find_element" -> "label lookup (${args.optString("text").length} chars)"
        "launch_app" -> args.optString("packageName").take(80)
        "press_key" -> args.optString("key").uppercase().take(20)
        "set_task_status" -> "bubble status"
        "task_start" -> "task of ${args.optJSONArray("steps")?.length() ?: 0} steps"
        "task_cancel", "task_resume", "task_status" -> args.optString("taskId").take(40)
        "stream_start", "stream_stop" -> "stream session"
        else -> ""
    }

    /** One line, no control characters, short enough for the UI and storage. */
    fun safeDetail(text: String): String = text
        .replace(Regex("[\\r\\n\\t]+"), " ")
        .replace(Regex("\\s{2,}"), " ")
        .trim()
        .take(240)

    /**
     * Failure messages can quote an on-screen label. Strip quoted content so a
     * private label never reaches the log.
     */
    fun safeFailure(text: String): String = safeDetail(
        text
            .replace(Regex("'[^']{1,120}'"), "'…'")
            .replace(Regex("\"[^\"]{1,120}\""), "\"…\"")
    )
}

/**
 * Bounded, durable activity history. Every file operation is guarded so a
 * logging failure can never break a tool call.
 */
class FileActivityLog(
    private val file: File,
    private val maxEntries: Int = 500,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val lock = Any()
    private val sequence = AtomicLong()

    fun record(
        action: String,
        durationMs: Long,
        target: String = "",
        outcome: ActivityOutcome = ActivityOutcome.SUCCESS,
        detail: String = "",
        taskId: String = ""
    ): ActivityEntry {
        val entry = ActivityEntry(
            id = clock() * 1000 + (sequence.incrementAndGet() % 1000),
            action = action.take(80),
            timestamp = clock(),
            durationMs = durationMs.coerceAtLeast(0),
            target = target.take(120),
            outcome = outcome,
            detail = ActivityRedaction.safeDetail(detail),
            taskId = taskId.take(80)
        )
        synchronized(lock) {
            // A corrupt file must not stop new records: read what we can, then
            // replace the file with a clean, bounded list.
            val entries = runCatching { read() }.getOrDefault(emptyList()).toMutableList()
            entries.add(0, entry)
            runCatching { write(entries.take(maxEntries)) }
        }
        return entry
    }

    fun list(limit: Int = 200): List<ActivityEntry> = synchronized(lock) {
        runCatching { read().take(limit.coerceAtLeast(0)) }.getOrDefault(emptyList())
    }

    fun counts(): Map<ActivityOutcome, Int> = synchronized(lock) {
        val entries = runCatching { read() }.getOrDefault(emptyList())
        ActivityOutcome.values().associateWith { outcome -> entries.count { it.outcome == outcome } }
    }

    fun clear() = synchronized(lock) {
        runCatching {
            if (file.exists()) file.delete()
            Unit
        }
        Unit
    }

    private fun read(): List<ActivityEntry> {
        if (!file.exists()) return emptyList()
        val root = JSONObject(file.readText())
        val array = root.optJSONArray("entries") ?: JSONArray()
        return (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.let { ActivityEntry.fromJson(it) }
        }
    }

    private fun write(entries: List<ActivityEntry>) {
        file.parentFile?.mkdirs()
        val array = JSONArray()
        entries.forEach { array.put(it.toJson()) }
        file.writeText(JSONObject().put("entries", array).toString())
    }
}
