package com.omnicontrol.security

import android.content.Context

/**
 * The four owner-selectable approval modes.
 *
 * The rules are Android-free and tested with a truth table. A sensitive action
 * is never executed without an explicit on-phone approval in any mode, not even
 * in no-approval mode.
 */
enum class ApprovalMode {
    /** Routine actions run at once; consequential actions follow the safety switch. */
    AUTOMATIC,

    /** Every action that changes the phone stops for an approval in the bubble. */
    EVERY_ACTION,

    /** The owner picks which classes of action may run without an approval. */
    CUSTOM,

    /**
     * Independent mode: every non-sensitive action runs at once with no bubble
     * prompt. It ignores the trusted-mode switch and the consequential
     * confirmation switch. Sensitive actions still ask, and the owner can stop
     * automatic execution at once from the bubble.
     */
    NO_APPROVAL;

    val label: String
        get() = when (this) {
            AUTOMATIC -> "Automatic"
            EVERY_ACTION -> "Approve every action"
            CUSTOM -> "Custom rules"
            NO_APPROVAL -> "No approval"
        }

    companion object {
        fun fromName(value: String?): ApprovalMode =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: AUTOMATIC
    }
}

/** Why a decision was reached. The audit log stores this code. */
enum class ApprovalReason {
    NONE,
    SENSITIVE_PROTECTED,
    MODE_EVERY_ACTION,
    CONFIRM_CONSEQUENTIAL,
    CUSTOM_ROUTINE_ASKS,
    CUSTOM_CONSEQUENTIAL_ASKS,
    MODE_AUTOMATIC,
    READ_ONLY,
    EMERGENCY,

    /** No-approval mode ran the action with no prompt. */
    MODE_NO_APPROVAL,

    /** The owner stopped automatic execution, so the action did not run. */
    NO_APPROVAL_STOPPED,

    /** The owner already approved the whole plan that contains this step. */
    PLAN_APPROVED
}

/** One approval outcome: whether the gate asks, and the reason it does. */
data class ApprovalDecision(val required: Boolean, val reason: ApprovalReason) {
    companion object {
        fun allow(reason: ApprovalReason) = ApprovalDecision(false, reason)
        fun ask(reason: ApprovalReason) = ApprovalDecision(true, reason)
    }
}

/** Custom-rule switches. They never cover sensitive actions. */
data class ApprovalRules(
    val mode: ApprovalMode = ApprovalMode.AUTOMATIC,
    val autoAllowRoutine: Boolean = true,
    val autoAllowConsequential: Boolean = false
) {
    /**
     * The single decision used by every execution path.
     *
     * The owner's mode always wins: trusted mode only relaxes the optional
     * "confirm consequential actions" switch in automatic mode. It never turns
     * "approve every action" into automatic, and it never approves a sensitive
     * action.
     */
    fun decision(
        risk: ActionRisk,
        trustedMode: Boolean,
        confirmConsequential: Boolean,
        /** True when the owner pressed the stop switch of no-approval mode. */
        stopped: Boolean = false
    ): ApprovalDecision = when {
        // A sensitive action always asks, in every mode and after a stop too.
        risk == ActionRisk.SENSITIVE ->
            ApprovalDecision.ask(ApprovalReason.SENSITIVE_PROTECTED)
        risk == ActionRisk.READ_ONLY ->
            ApprovalDecision.allow(ApprovalReason.READ_ONLY)
        risk == ActionRisk.EMERGENCY ->
            ApprovalDecision.allow(ApprovalReason.EMERGENCY)
        mode == ApprovalMode.NO_APPROVAL ->
            if (stopped) ApprovalDecision.ask(ApprovalReason.NO_APPROVAL_STOPPED)
            else ApprovalDecision.allow(ApprovalReason.MODE_NO_APPROVAL)
        mode == ApprovalMode.EVERY_ACTION ->
            ApprovalDecision.ask(ApprovalReason.MODE_EVERY_ACTION)
        mode == ApprovalMode.AUTOMATIC ->
            if (risk == ActionRisk.CONSEQUENTIAL && confirmConsequential && !trustedMode) {
                ApprovalDecision.ask(ApprovalReason.CONFIRM_CONSEQUENTIAL)
            } else {
                ApprovalDecision.allow(ApprovalReason.MODE_AUTOMATIC)
            }
        else -> when (risk) {
            ActionRisk.ROUTINE ->
                if (autoAllowRoutine) ApprovalDecision.allow(ApprovalReason.MODE_AUTOMATIC)
                else ApprovalDecision.ask(ApprovalReason.CUSTOM_ROUTINE_ASKS)
            ActionRisk.CONSEQUENTIAL ->
                if (autoAllowConsequential) ApprovalDecision.allow(ApprovalReason.MODE_AUTOMATIC)
                else ApprovalDecision.ask(ApprovalReason.CUSTOM_CONSEQUENTIAL_ASKS)
            else -> ApprovalDecision.allow(ApprovalReason.MODE_AUTOMATIC)
        }
    }

    fun requiresApproval(
        risk: ActionRisk,
        trustedMode: Boolean,
        confirmConsequential: Boolean,
        stopped: Boolean = false
    ): Boolean = decision(risk, trustedMode, confirmConsequential, stopped).required

    fun describe(): String = when (mode) {
        ApprovalMode.AUTOMATIC ->
            "Routine actions run at once. Sensitive actions always ask."
        ApprovalMode.EVERY_ACTION ->
            "Every action that changes the phone stops for approval in the bubble."
        ApprovalMode.CUSTOM ->
            "Routine " + (if (autoAllowRoutine) "run automatically" else "ask first") +
                ", consequential " + (if (autoAllowConsequential) "run automatically" else "ask first") +
                ". Sensitive actions always ask."
        ApprovalMode.NO_APPROVAL ->
            "Every non-sensitive action runs at once with no prompt. Sensitive actions always ask."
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

    fun decision(
        step: com.omnicontrol.engine.TaskStep,
        rules: ApprovalRules,
        trustedMode: Boolean,
        confirmConsequential: Boolean,
        stopped: Boolean = false
    ): ApprovalDecision = rules.decision(riskOf(step), trustedMode, confirmConsequential, stopped)

    /**
     * A plan the owner approved covers its steps, so one task asks once.
     * No-approval mode is the exception: a sensitive step always asks at the
     * moment it runs, even inside an approved plan.
     */
    fun requiresApproval(
        step: com.omnicontrol.engine.TaskStep,
        rules: ApprovalRules,
        trustedMode: Boolean,
        confirmConsequential: Boolean,
        stopped: Boolean = false,
        planApproved: Boolean = false
    ): Boolean {
        if (planApproved) {
            val sensitive = riskOf(step) == ActionRisk.SENSITIVE
            if (!(sensitive && rules.mode == ApprovalMode.NO_APPROVAL)) return false
        }
        return decision(step, rules, trustedMode, confirmConsequential, stopped).required
    }
}

/**
 * The runtime stop switch of no-approval mode.
 *
 * It is not persisted on purpose: the saved mode survives a restart, and a new
 * process starts with automatic execution armed again. The owner stops it from
 * the bubble or from the settings screen.
 */
object AutoExecutionState {
    @Volatile
    var stopped: Boolean = false
        private set

    fun stop() {
        stopped = true
    }

    fun rearm() {
        stopped = false
    }

    /** True only while no-approval mode is selected and the owner did not stop it. */
    fun isRunning(mode: ApprovalMode): Boolean = mode == ApprovalMode.NO_APPROVAL && !stopped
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
