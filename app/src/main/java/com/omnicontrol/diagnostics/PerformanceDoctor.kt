package com.omnicontrol.diagnostics

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.ceil

/** One measured operation. Only real measurements are stored. */
data class PerformanceSample(
    val operation: String,
    val durationMs: Long,
    val success: Boolean,
    val at: Long
)

data class OperationStats(
    val operation: String,
    val count: Int,
    val successes: Int,
    val failures: Int,
    val averageMs: Long,
    val p50Ms: Long,
    val p95Ms: Long,
    val maxMs: Long
) {
    val successRate: Double get() = if (count == 0) 0.0 else successes.toDouble() / count
}

data class DiagnosticRecommendation(
    val severity: String,
    val title: String,
    val detail: String
)

/**
 * In-memory measurements of the local MCP layer.
 *
 * It records the time from request arrival to reply for every tool call. It
 * cannot see the relay or the network, so the dashboard says those layers are
 * not measured instead of inventing a number.
 */
class PerformanceMonitor(
    private val capacity: Int = 400,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val lock = Any()
    private val samples = ArrayDeque<PerformanceSample>()

    fun record(operation: String, durationMs: Long, success: Boolean) = synchronized(lock) {
        if (samples.size >= capacity) samples.removeFirst()
        samples.addLast(
            PerformanceSample(
                operation = operation.take(60).ifBlank { "unknown" },
                durationMs = durationMs.coerceAtLeast(0),
                success = success,
                at = clock()
            )
        )
        Unit
    }

    fun size(): Int = synchronized(lock) { samples.size }

    fun snapshot(): List<PerformanceSample> = synchronized(lock) { samples.toList() }

    fun clear() = synchronized(lock) { samples.clear() }

    fun stats(): List<OperationStats> = synchronized(lock) {
        samples.groupBy { it.operation }
            .map { (operation, values) ->
                val durations = values.map { it.durationMs }.sorted()
                val successes = values.count { it.success }
                OperationStats(
                    operation = operation,
                    count = values.size,
                    successes = successes,
                    failures = values.size - successes,
                    averageMs = durations.average().toLong(),
                    p50Ms = percentile(durations, 50),
                    p95Ms = percentile(durations, 95),
                    maxMs = durations.lastOrNull() ?: 0L
                )
            }
            .sortedByDescending { it.count }
    }

    fun slowOperations(thresholdMs: Long = 1000L, minCount: Int = 1): List<OperationStats> =
        stats().filter { it.count >= minCount && it.p95Ms >= thresholdMs }
            .sortedByDescending { it.p95Ms }

    fun recurringFailures(minFailures: Int = 3): List<OperationStats> =
        stats().filter { it.failures >= minFailures }.sortedByDescending { it.failures }

    fun recommendations(): List<DiagnosticRecommendation> {
        val stats = stats()
        if (stats.isEmpty()) {
            return listOf(
                DiagnosticRecommendation(
                    "info", "No measurements yet",
                    "Run a few tools from the AI client. Measurements appear after the first call."
                )
            )
        }
        val result = mutableListOf<DiagnosticRecommendation>()
        slowOperations(thresholdMs = 1000L, minCount = 2).take(3).forEach { stat ->
            result.add(
                DiagnosticRecommendation(
                    "warning",
                    "${stat.operation} is slow",
                    "95th percentile is ${stat.p95Ms} ms over ${stat.count} calls. Check Accessibility and screen size; reduce snapshots per task."
                )
            )
        }
        recurringFailures(minFailures = 3).take(3).forEach { stat ->
            result.add(
                DiagnosticRecommendation(
                    "critical",
                    "${stat.operation} keeps failing",
                    "${stat.failures} failures out of ${stat.count}. Check the permission or the target screen before retrying."
                )
            )
        }
        stats.filter { it.count >= 5 && it.successRate < 0.8 }.take(2).forEach { stat ->
            result.add(
                DiagnosticRecommendation(
                    "warning",
                    "${stat.operation} has a low success rate",
                    "${(stat.successRate * 100).toInt()}% success over ${stat.count} calls. Open the Activity log for failure messages."
                )
            )
        }
        if (result.isEmpty()) {
            result.add(
                DiagnosticRecommendation(
                    "info", "No bottleneck detected",
                    "The current sample window has no slow or repeatedly failing operation."
                )
            )
        }
        return result
    }

    fun exportJson(): JSONObject {
        val array = JSONArray()
        snapshot().forEach { sample ->
            array.put(
                JSONObject()
                    .put("operation", sample.operation)
                    .put("durationMs", sample.durationMs)
                    .put("success", sample.success)
                    .put("at", sample.at)
            )
        }
        return JSONObject().put("samples", array)
    }

    fun importJson(json: JSONObject) = synchronized(lock) {
        samples.clear()
        val array = json.optJSONArray("samples") ?: JSONArray()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            if (samples.size >= capacity) break
            samples.addLast(
                PerformanceSample(
                    operation = item.optString("operation"),
                    durationMs = item.optLong("durationMs"),
                    success = item.optBoolean("success", true),
                    at = item.optLong("at")
                )
            )
        }
        Unit
    }

    private fun percentile(sorted: List<Long>, percent: Int): Long {
        if (sorted.isEmpty()) return 0L
        val rank = ceil(percent / 100.0 * sorted.size).toInt().coerceIn(1, sorted.size)
        return sorted[rank - 1]
    }
}

/** Keeps the last measurements across app restarts. */
class FilePerformanceHistory(
    private val file: File,
    private val maxSamples: Int = 200
) {
    fun save(samples: List<PerformanceSample>) = runCatching {
        file.parentFile?.mkdirs()
        val array = JSONArray()
        samples.takeLast(maxSamples).forEach { sample ->
            array.put(
                JSONObject()
                    .put("operation", sample.operation)
                    .put("durationMs", sample.durationMs)
                    .put("success", sample.success)
                    .put("at", sample.at)
            )
        }
        file.writeText(JSONObject().put("samples", array).toString())
        Unit
    }.getOrDefault(Unit)

    fun load(): List<PerformanceSample> = runCatching {
        if (!file.exists()) return emptyList()
        val array = JSONObject(file.readText()).optJSONArray("samples") ?: JSONArray()
        (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.let { item ->
                PerformanceSample(
                    operation = item.optString("operation"),
                    durationMs = item.optLong("durationMs"),
                    success = item.optBoolean("success", true),
                    at = item.optLong("at")
                )
            }
        }
    }.getOrDefault(emptyList())

    fun clear() = runCatching {
        if (file.exists()) file.delete()
        Unit
    }.getOrDefault(Unit)
}
