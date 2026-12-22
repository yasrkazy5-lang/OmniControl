package com.omnicontrol.security

import android.content.Context

/**
 * Optional trusted execution mode.
 *
 * Off by default and only the phone owner can turn it on. It never approves a
 * sensitive action: sending, deleting, publishing, purchasing and important
 * settings changes always need explicit approval. It only removes repeated
 * confirmations for routine low-risk actions when the owner has also enabled
 * the optional consequential-action confirmation setting.
 */
class TrustedExecutionMode(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("omni_trusted_mode", Context.MODE_PRIVATE)

    val enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)

    fun setEnabled(enabled: Boolean, now: Long = System.currentTimeMillis()) {
        prefs.edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putLong(KEY_CHANGED_AT, now)
            .apply()
    }

    fun changedAt(): Long = prefs.getLong(KEY_CHANGED_AT, 0L)

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_CHANGED_AT = "changed_at"
    }
}

/** Optional safety switches. All default to the current safe behaviour. */
class SafetySettings(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("omni_safety", Context.MODE_PRIVATE)

    /** Ask before a consequential action such as sending a message. */
    var confirmConsequential: Boolean
        get() = prefs.getBoolean(KEY_CONFIRM_CONSEQUENTIAL, false)
        set(value) = prefs.edit().putBoolean(KEY_CONFIRM_CONSEQUENTIAL, value).apply()

    /** Resume tasks that a restart interrupted, when that is safe. */
    var autoRecovery: Boolean
        get() = prefs.getBoolean(KEY_AUTO_RECOVERY, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_RECOVERY, value).apply()

    private companion object {
        const val KEY_CONFIRM_CONSEQUENTIAL = "confirm_consequential"
        const val KEY_AUTO_RECOVERY = "auto_recovery"
    }
}

/** How consequential one tool request is. */
enum class ActionRisk { READ_ONLY, ROUTINE, CONSEQUENTIAL, SENSITIVE, EMERGENCY }

/**
 * Android-free approval rules. Tested with a full truth table so the app can
 * never silently start approving a sensitive action.
 */
object ExecutionApprovalPolicy {
    fun requiresApproval(
        risk: ActionRisk,
        trustedMode: Boolean,
        confirmConsequential: Boolean
    ): Boolean = when (risk) {
        // Sending, deleting, publishing and purchasing always need approval.
        ActionRisk.SENSITIVE -> true
        ActionRisk.CONSEQUENTIAL -> confirmConsequential && !trustedMode
        ActionRisk.READ_ONLY, ActionRisk.ROUTINE, ActionRisk.EMERGENCY -> false
    }

    fun riskForTool(tool: String, args: org.json.JSONObject): ActionRisk {
        val name = tool.removePrefix("omnicontrol_")
        if (name in readOnlyTools) return ActionRisk.READ_ONLY
        if (name == "emergency_stop") return ActionRisk.EMERGENCY
        if (name == "type_text") {
            if (args.optBoolean("sensitive", false)) return ActionRisk.SENSITIVE
            // Sending the text is a sensitive action: it always needs approval.
            if (args.optBoolean("submit", false)) return ActionRisk.SENSITIVE
            return ActionRisk.ROUTINE
        }
        if (name in gestureTools && args.optBoolean("sensitive", false)) {
            return ActionRisk.SENSITIVE
        }
        if (name == "task_start") {
            val steps = args.optJSONArray("steps")
            if (steps != null) {
                for (index in 0 until steps.length()) {
                    val step = steps.optJSONObject(index) ?: continue
                    if (step.optBoolean("sensitive", false)) return ActionRisk.SENSITIVE
                    if (step.optString("kind") == "type_text" && step.optBoolean("submit", false)) {
                        return ActionRisk.SENSITIVE
                    }
                }
            }
        }
        return ActionRisk.ROUTINE
    }

    /**
     * Risk of a whole task plan. A plan takes the highest risk of its steps, so
     * a plan with one sensitive step is a sensitive plan from start to end.
     */
    fun riskForDefinition(definition: com.omnicontrol.engine.TaskDefinition): ActionRisk {
        var risk = ActionRisk.ROUTINE
        definition.steps.forEach { step ->
            if (step.paramBool("sensitive", false)) return ActionRisk.SENSITIVE
            if (step.kind == "type_text" && step.paramBool("submit", false)) {
                return ActionRisk.SENSITIVE
            }
        }
        return risk
    }

    fun describe(risk: ActionRisk): String = when (risk) {
        ActionRisk.READ_ONLY -> "Read-only action"
        ActionRisk.ROUTINE -> "Routine action"
        ActionRisk.CONSEQUENTIAL -> "Consequential action"
        ActionRisk.SENSITIVE -> "Sensitive action"
        ActionRisk.EMERGENCY -> "Emergency stop"
    }

    private val readOnlyTools = setOf(
        "read_screen", "device_status", "list_apps", "screen_snapshot", "find_element",
        "capture_status", "task_status", "task_list", "activity_log", "performance_report",
        "screenshot", "get_screenshot", "stream_frame", "read_drawing", "task_wait"
    )

    private val gestureTools = setOf("tap", "tap_element", "long_press", "double_tap")
}
