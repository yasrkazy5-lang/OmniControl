package com.omnicontrol.security

import android.content.Context

/**
 * The three owner-selectable approval modes.
 *
 * The rules are Android-free and tested with a truth table. A sensitive action
 * is never executed without an explicit on-phone approval in any mode.
 */
enum class ApprovalMode {
    /** Routine actions run at once; consequential actions follow the safety switch. */
    AUTOMATIC,

    /** Every action that changes the phone stops for an approval in the bubble. */
    EVERY_ACTION,

    /** The owner picks which classes of action may run without an approval. */
    CUSTOM;

    val label: String
        get() = when (this) {
            AUTOMATIC -> "Automatic"
            EVERY_ACTION -> "Approve every action"
            CUSTOM -> "Custom rules"
        }

    companion object {
        fun fromName(value: String?): ApprovalMode =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: AUTOMATIC
    }
}

/** Custom-rule switches. They never cover sensitive actions. */
data class ApprovalRules(
    val mode: ApprovalMode = ApprovalMode.AUTOMATIC,
    val autoAllowRoutine: Boolean = true,
    val autoAllowConsequential: Boolean = false
) {
    /**
     * Sensitive actions always need approval. Read-only actions never do.
     * Trusted mode removes repeated approvals for non-sensitive actions only.
     */
    fun requiresApproval(
        risk: ActionRisk,
        trustedMode: Boolean,
        confirmConsequential: Boolean
    ): Boolean {
        if (risk == ActionRisk.SENSITIVE) return true
        if (risk == ActionRisk.READ_ONLY || risk == ActionRisk.EMERGENCY) return false
        if (trustedMode) return false
        return when (mode) {
            ApprovalMode.AUTOMATIC -> risk == ActionRisk.CONSEQUENTIAL && confirmConsequential
            ApprovalMode.EVERY_ACTION -> true
            ApprovalMode.CUSTOM -> when (risk) {
                ActionRisk.ROUTINE -> !autoAllowRoutine
                ActionRisk.CONSEQUENTIAL -> !autoAllowConsequential
                else -> false
            }
        }
    }

    fun describe(): String = when (mode) {
        ApprovalMode.AUTOMATIC ->
            "Routine actions run at once. Sensitive actions always ask."
        ApprovalMode.EVERY_ACTION ->
            "Every action that changes the phone stops for approval in the bubble."
        ApprovalMode.CUSTOM ->
            "Routine " + (if (autoAllowRoutine) "run automatically" else "ask first") +
                ", consequential " + (if (autoAllowConsequential) "run automatically" else "ask first") +
                ". Sensitive actions always ask."
    }
}

/**
 * Risk of one task step and whether it must stop for approval. Sending text
 * with submit is treated as sensitive, so a message is never sent silently.
 */
object StepApprovalPolicy {
    fun riskOf(step: com.omnicontrol.engine.TaskStep): ActionRisk {
        if (step.paramBool("sensitive", false)) return ActionRisk.SENSITIVE
        if (step.kind == "type_text" && step.paramBool("submit", false)) return ActionRisk.SENSITIVE
        return when (step.kind) {
            "snapshot", "understand_screen", "screenshot", "ocr",
            "wait", "wait_change", "wait_element", "verify_element", "verify_text" -> ActionRisk.READ_ONLY
            "back", "home", "recents", "notifications", "click", "launch_app" -> ActionRisk.ROUTINE
            "tap", "tap_element", "long_press", "double_tap", "swipe", "scroll",
            "type_text", "press_key" -> ActionRisk.ROUTINE
            else -> ActionRisk.ROUTINE
        }
    }

    fun requiresApproval(
        step: com.omnicontrol.engine.TaskStep,
        rules: ApprovalRules,
        trustedMode: Boolean,
        confirmConsequential: Boolean
    ): Boolean = rules.requiresApproval(riskOf(step), trustedMode, confirmConsequential)
}

/** Persists the approval mode and the custom rules. */
class ApprovalSettings(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("omni_approval", Context.MODE_PRIVATE)

    var rules: ApprovalRules
        get() = ApprovalRules(
            mode = ApprovalMode.fromName(prefs.getString(KEY_MODE, null)),
            autoAllowRoutine = prefs.getBoolean(KEY_ROUTINE, true),
            autoAllowConsequential = prefs.getBoolean(KEY_CONSEQUENTIAL, false)
        )
        set(value) = prefs.edit()
            .putString(KEY_MODE, value.mode.name)
            .putBoolean(KEY_ROUTINE, value.autoAllowRoutine)
            .putBoolean(KEY_CONSEQUENTIAL, value.autoAllowConsequential)
            .apply()

    fun setMode(mode: ApprovalMode) {
        rules = rules.copy(mode = mode)
    }

    fun setAutoAllowRoutine(value: Boolean) {
        rules = rules.copy(autoAllowRoutine = value)
    }

    fun setAutoAllowConsequential(value: Boolean) {
        rules = rules.copy(autoAllowConsequential = value)
    }

    private companion object {
        const val KEY_MODE = "mode"
        const val KEY_ROUTINE = "auto_allow_routine"
        const val KEY_CONSEQUENTIAL = "auto_allow_consequential"
    }
}
