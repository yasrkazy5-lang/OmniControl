package com.omnicontrol.engine

import org.json.JSONObject

/**
 * Decides whether a step's verification passed.
 *
 * Verification runs right after the action on a fresh snapshot, so a task
 * stops on a real failure instead of blindly firing the next step.
 */
object StepVerifier {
    fun verify(step: TaskStep, before: ScreenSnapshot?, after: ScreenSnapshot?): StepOutcome? {
        if (before == null || after == null) {
            return StepOutcome.failure(FailureKind.NO_SCREEN_DATA, "cannot verify: no screen snapshot")
        }
        step.expectText?.takeIf { it.isNotBlank() }?.let { expected ->
            if (after.findElement(expected, exact = false) == null) {
                return StepOutcome.failure(FailureKind.ELEMENT_NOT_FOUND, "expected text '$expected' is not on screen")
            }
        }
        step.expectElement?.takeIf { it.isNotBlank() }?.let { expected ->
            if (after.findElement(expected, exact = false) == null) {
                return StepOutcome.failure(FailureKind.ELEMENT_NOT_FOUND, "expected element '$expected' is not on screen")
            }
        }
        val change = ScreenDiff.compare(before, after)
        if (step.expectChange && !change.changed) {
            return StepOutcome.failure(FailureKind.SCREEN_UNCHANGED, "the screen did not change after step ${step.id}")
        }
        if (step.expectElement.isNullOrBlank() && step.expectText.isNullOrBlank() && !step.expectChange) return null
        return StepOutcome.success(
            "step ${step.id} verified",
            screenChanged = change.changed,
            data = JSONObject().put("change", change.toJson())
        )
    }
}
