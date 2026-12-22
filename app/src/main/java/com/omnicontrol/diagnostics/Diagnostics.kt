package com.omnicontrol.diagnostics

import android.content.Context
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-wide diagnostics. The MCP service records into it and the Compose
 * screens read from it, so both always show the same measurements.
 */
object Diagnostics {
    private val initialised = AtomicBoolean(false)
    private val historyLoaded = AtomicBoolean(false)

    val performance = PerformanceMonitor()

    @Volatile private var activity: FileActivityLog? = null
    @Volatile private var history: FilePerformanceHistory? = null

    private fun init(context: Context) {
        val app = context.applicationContext
        if (initialised.compareAndSet(false, true)) {
            activity = FileActivityLog(File(app.filesDir, "activity/log.json"))
            history = FilePerformanceHistory(File(app.filesDir, "diagnostics/performance.json"))
        }
        if (historyLoaded.compareAndSet(false, true)) {
            runCatching {
                val saved = history?.load().orEmpty()
                if (saved.isNotEmpty() && performance.size() == 0) {
                    val array = org.json.JSONArray()
                    saved.forEach { sample ->
                        array.put(
                            org.json.JSONObject()
                                .put("operation", sample.operation)
                                .put("durationMs", sample.durationMs)
                                .put("success", sample.success)
                                .put("at", sample.at)
                        )
                    }
                    performance.importJson(org.json.JSONObject().put("samples", array))
                }
            }
        }
    }

    fun activityLog(context: Context): FileActivityLog {
        init(context)
        return activity ?: FileActivityLog(File(context.filesDir, "activity/log.json"))
    }

    /** Short alias used by the UI and services. */
    fun log(context: Context): FileActivityLog = activityLog(context)

    fun record(
        context: Context,
        operation: String,
        durationMs: Long,
        success: Boolean,
        target: String = "",
        outcome: ActivityOutcome = if (success) ActivityOutcome.SUCCESS else ActivityOutcome.FAILURE,
        detail: String = "",
        taskId: String = ""
    ) {
        init(context)
        performance.record(operation, durationMs, success)
        activityLog(context).record(
            action = operation,
            durationMs = durationMs,
            target = target,
            outcome = outcome,
            detail = detail,
            taskId = taskId
        )
    }

    fun persistPerformance() = runCatching {
        history?.save(performance.snapshot())
        Unit
    }.getOrDefault(Unit)

    fun clearPerformance(context: Context) {
        performance.clear()
        history?.clear()
        runCatching { File(context.filesDir, "diagnostics/performance.json").delete() }
    }
}
