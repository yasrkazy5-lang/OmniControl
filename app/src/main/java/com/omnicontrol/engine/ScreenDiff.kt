package com.omnicontrol.engine

import org.json.JSONArray
import org.json.JSONObject

/**
 * Compares two snapshots so a caller can decide whether an action changed the
 * screen without a fixed sleep. Labels are reported so an AI can re-plan.
 */
data class ScreenChange(
    val changed: Boolean,
    val packageChanged: Boolean,
    val fingerprintBefore: String,
    val fingerprintAfter: String,
    val appeared: List<String>,
    val disappeared: List<String>,
    val elementDelta: Int
) {
    fun toJson(): JSONObject = JSONObject()
        .put("changed", changed)
        .put("packageChanged", packageChanged)
        .put("fingerprintBefore", fingerprintBefore)
        .put("fingerprintAfter", fingerprintAfter)
        .put("appeared", JSONArray(appeared))
        .put("disappeared", JSONArray(disappeared))
        .put("elementDelta", elementDelta)

    fun summary(): String = when {
        changed && appeared.isNotEmpty() -> "Screen changed; new: " + appeared.take(6).joinToString(", ")
        changed -> "Screen changed"
        else -> "Screen unchanged"
    }
}

object ScreenDiff {
    private const val MAX_LABELS = 25

    fun compare(before: ScreenSnapshot?, after: ScreenSnapshot?): ScreenChange {
        if (before == null || after == null) {
            return ScreenChange(
                changed = true,
                packageChanged = before?.packageName != after?.packageName,
                fingerprintBefore = before?.fingerprint() ?: "",
                fingerprintAfter = after?.fingerprint() ?: "",
                appeared = emptyList(),
                disappeared = emptyList(),
                elementDelta = (after?.elements?.size ?: 0) - (before?.elements?.size ?: 0)
            )
        }
        val beforeKeys = before.elements.map { it.signature() }.toSet()
        val afterKeys = after.elements.map { it.signature() }.toSet()
        val appeared = after.elements
            .filter { it.signature() !in beforeKeys }
            .map { it.label }
            .filter { it.isNotBlank() && it != "element" }
            .distinct()
            .take(MAX_LABELS)
        val disappeared = before.elements
            .filter { it.signature() !in afterKeys }
            .map { it.label }
            .filter { it.isNotBlank() && it != "element" }
            .distinct()
            .take(MAX_LABELS)
        val fingerprintBefore = before.fingerprint()
        val fingerprintAfter = after.fingerprint()
        return ScreenChange(
            changed = fingerprintBefore != fingerprintAfter || before.packageName != after.packageName,
            packageChanged = before.packageName != after.packageName,
            fingerprintBefore = fingerprintBefore,
            fingerprintAfter = fingerprintAfter,
            appeared = appeared,
            disappeared = disappeared,
            elementDelta = after.elements.size - before.elements.size
        )
    }

    /** True when [query] is visible in [after] but was not visible in [before]. */
    fun newlyVisible(before: ScreenSnapshot?, after: ScreenSnapshot, query: String, exact: Boolean = false): Boolean {
        val now = after.findElement(query, exact) != null
        val was = before?.findElement(query, exact) != null
        return now && !was
    }

    /** True when [query] disappeared between the two snapshots. */
    fun disappeared(before: ScreenSnapshot, after: ScreenSnapshot?, query: String, exact: Boolean = false): Boolean =
        before.findElement(query, exact) != null && after?.findElement(query, exact) == null
}
