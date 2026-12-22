package com.omnicontrol.engine

import org.json.JSONArray
import org.json.JSONObject

/**
 * Error classification and the fallback chosen for a failed step.
 *
 * The engine never repeats an action without a bound: each step has a retry
 * count and the planner returns giveUp=true when the budget is spent or when
 * retrying cannot help (permission denied, cancellation).
 */
enum class FailureKind {
    NONE,
    ELEMENT_NOT_FOUND,
    TAP_FAILED,
    TIMEOUT,
    SCREEN_UNCHANGED,
    APP_LEFT_FOREGROUND,
    PERMISSION_DENIED,
    NO_SCREEN_DATA,
    CANCELLED,
    UNKNOWN
}

data class RecoveryPlan(
    val rereadScreen: Boolean,
    val alternative: String?,
    val delayMs: Long,
    val giveUp: Boolean
)

object RecoveryPlanner {
    fun plan(failure: FailureKind, attempt: Int, maxRetries: Int): RecoveryPlan {
        val used = attempt > maxRetries || maxRetries <= 0
        val backoff = (120L * attempt.coerceAtLeast(1)).coerceAtMost(800L)
        return when (failure) {
            FailureKind.PERMISSION_DENIED ->
                RecoveryPlan(rereadScreen = false, alternative = null, delayMs = 0, giveUp = true)
            FailureKind.CANCELLED ->
                RecoveryPlan(rereadScreen = false, alternative = null, delayMs = 0, giveUp = true)
            FailureKind.ELEMENT_NOT_FOUND ->
                RecoveryPlan(true, "reread_then_tap_again", backoff, used)
            FailureKind.TAP_FAILED ->
                RecoveryPlan(true, "tap_element_center_by_id", backoff, used)
            FailureKind.SCREEN_UNCHANGED ->
                RecoveryPlan(true, "wait_longer_for_change", backoff, used)
            FailureKind.TIMEOUT ->
                RecoveryPlan(true, "retry_with_longer_timeout", backoff, used)
            FailureKind.APP_LEFT_FOREGROUND ->
                RecoveryPlan(true, "relaunch_app_then_retry", backoff, used)
            FailureKind.NO_SCREEN_DATA ->
                RecoveryPlan(true, "fallback_to_screenshot_ocr", backoff, used)
            FailureKind.NONE, FailureKind.UNKNOWN ->
                RecoveryPlan(true, "retry_same_step", backoff, used)
        }
    }

    fun isRetryable(failure: FailureKind): Boolean = failure != FailureKind.PERMISSION_DENIED &&
        failure != FailureKind.CANCELLED
}

/** Human-readable diagnosis shown in the task status. */
object FailureText {
    fun describe(kind: FailureKind): String = when (kind) {
        FailureKind.NONE -> "ok"
        FailureKind.ELEMENT_NOT_FOUND -> "expected element was not on screen"
        FailureKind.TAP_FAILED -> "Android did not complete the tap gesture"
        FailureKind.TIMEOUT -> "the step timed out"
        FailureKind.SCREEN_UNCHANGED -> "the screen did not change after the action"
        FailureKind.APP_LEFT_FOREGROUND -> "the target app left the foreground"
        FailureKind.PERMISSION_DENIED -> "a required permission is missing or the action was denied"
        FailureKind.NO_SCREEN_DATA -> "no accessibility screen data was available"
        FailureKind.CANCELLED -> "the task was cancelled"
        FailureKind.UNKNOWN -> "unknown failure"
    }
}
