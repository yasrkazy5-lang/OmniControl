package com.omnicontrol.engine

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** One line of a plan shown before execution. */
data class PreviewStep(
    val index: Int,
    val kind: String,
    val description: String,
    val sensitive: Boolean
)

/**
 * A readable plan for a task or routine.
 *
 * The preview never exposes typed text, passwords or message contents; it
 * describes the action and the target app only.
 */
data class ActionPreview(
    val title: String,
    val steps: List<PreviewStep>,
    val targetPackages: List<String>,
    val totalSteps: Int
) {
    val hasSensitiveSteps: Boolean get() = steps.any { it.sensitive }

    fun fingerprint(): String = sha256(
        buildString {
            append(title).append('\n')
            steps.forEach { step ->
                append(step.index).append('|')
                append(step.kind).append('|')
                append(step.description).append('|')
                append(step.sensitive).append('\n')
            }
        }
    )

    fun toJson(): JSONObject {
        val array = JSONArray()
        steps.forEach { step ->
            array.put(
                JSONObject()
                    .put("index", step.index)
                    .put("kind", step.kind)
                    .put("description", step.description)
                    .put("sensitive", step.sensitive)
            )
        }
        return JSONObject()
            .put("title", title)
            .put("steps", array)
            .put("targetPackages", JSONArray(targetPackages))
            .put("sensitive", hasSensitiveSteps)
            .put("planHash", fingerprint())
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }
}

object ActionPreviewBuilder {
    fun build(definition: TaskDefinition): ActionPreview {
        val steps = definition.steps.mapIndexed { index, step ->
            PreviewStep(
                index = index + 1,
                kind = step.kind,
                description = describe(step),
                sensitive = isSensitive(step)
            )
        }
        return ActionPreview(
            title = definition.title.ifBlank { "Untitled task" },
            steps = steps,
            targetPackages = definition.steps
                .mapNotNull { it.param("packageName").takeIf { name -> name.isNotBlank() } }
                .distinct(),
            totalSteps = definition.steps.size
        )
    }

    fun isSensitive(step: TaskStep): Boolean {
        if (step.paramBool("sensitive", false)) return true
        if (step.kind == "type_text" && step.paramBool("submit", false)) return true
        return false
    }

    private fun describe(step: TaskStep): String = when (step.kind) {
        "launch_app" -> "Open ${step.param("packageName")}"
        "tap" -> "Tap at ${percent(step.paramDouble("x", 0.5))}, ${percent(step.paramDouble("y", 0.5))}"
        "tap_element" -> "Tap element ${step.param("elementId").ifBlank { step.param("text") }}"
        "long_press" -> "Long-press at ${percent(step.paramDouble("x", 0.5))}, ${percent(step.paramDouble("y", 0.5))}"
        "double_tap" -> "Double-tap at ${percent(step.paramDouble("x", 0.5))}, ${percent(step.paramDouble("y", 0.5))}"
        "swipe" -> "Swipe from ${percent(step.paramDouble("startX", 0.5))}, ${percent(step.paramDouble("startY", 0.8))} " +
            "to ${percent(step.paramDouble("endX", 0.5))}, ${percent(step.paramDouble("endY", 0.2))}"
        "scroll" -> "Scroll ${step.param("direction", "DOWN").uppercase()}"
        "type_text" -> if (step.paramBool("submit", false)) {
            "Type ${step.param("text").length} characters and submit"
        } else {
            "Type ${step.param("text").length} characters"
        }
        "press_key" -> "Press ${step.param("key").uppercase()}"
        "back" -> "Go back"
        "home" -> "Go to the home screen"
        "recents" -> "Open recent apps"
        "notifications" -> "Open notifications"
        "wait" -> "Wait ${step.paramInt("ms", 500)} ms"
        "wait_change" -> "Wait for the screen to change"
        "wait_element", "verify_element", "verify_text" -> "Wait for '${step.param("text")}'"
        "screenshot" -> "Take a screenshot"
        "snapshot" -> "Read the screen"
        "ocr" -> "Read text with OCR"
        "understand_screen" -> "Understand the screen"
        else -> step.description.ifBlank { step.kind.ifBlank { "Unknown step" } }
    }

    private fun percent(value: Double): String = "${(value.coerceIn(0.0, 1.0) * 100).toInt()}%"
}

/**
 * Approval that is tied to one exact plan. If the plan changes after approval,
 * [isValidFor] returns false and the new plan needs a new approval.
 */
class PreviewApproval private constructor(
    val planHash: String,
    val approvedAt: Long,
    private val ttlMs: Long
) {
    fun isValidFor(preview: ActionPreview, now: Long = System.currentTimeMillis()): Boolean =
        planHash == preview.fingerprint() && now - approvedAt in 0..ttlMs

    companion object {
        const val DEFAULT_TTL_MS = 120_000L

        fun grant(
            preview: ActionPreview,
            now: Long = System.currentTimeMillis(),
            ttlMs: Long = DEFAULT_TTL_MS
        ): PreviewApproval = PreviewApproval(preview.fingerprint(), now, ttlMs)
    }
}
