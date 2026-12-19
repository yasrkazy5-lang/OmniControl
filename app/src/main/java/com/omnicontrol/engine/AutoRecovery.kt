package com.omnicontrol.engine

/** Result of the restart-recovery safety check. */
data class RecoveryEligibility(val eligible: Boolean, val reason: String)

/**
 * Decides whether a saved task may resume automatically.
 *
 * Only tasks that an app restart interrupted qualify, only when they have not
 * used their resume budget, and never when a step is sensitive: a deletion, a
 * purchase or a message must never be repeated by a background retry.
 */
object AutoRecoveryPolicy {
    const val MAX_RESUMES = 3

    fun isSensitiveStep(step: TaskStep): Boolean {
        if (step.paramBool("sensitive", false)) return true
        if (step.kind == "type_text" && step.paramBool("submit", false)) return true
        return false
    }

    fun canAutoRecover(run: TaskRun, maxResumes: Int = MAX_RESUMES): RecoveryEligibility {
        if (run.status != TaskStatus.PENDING) {
            return RecoveryEligibility(false, "task is not waiting to resume")
        }
        if (run.definition.steps.isEmpty()) {
            return RecoveryEligibility(false, "task has no steps")
        }
        if (run.completedSteps >= run.definition.steps.size) {
            return RecoveryEligibility(false, "every step is already complete")
        }
        if (run.resumeCount >= maxResumes) {
            return RecoveryEligibility(false, "resume limit reached")
        }
        if (!run.lastMessage.startsWith(INTERRUPTED_PREFIX)) {
            return RecoveryEligibility(false, "task was not interrupted by a restart")
        }
        val sensitive = run.definition.steps.drop(run.completedSteps).firstOrNull { isSensitiveStep(it) }
        if (sensitive != null) {
            return RecoveryEligibility(false, "remaining step '${sensitive.id}' is sensitive")
        }
        return RecoveryEligibility(true, "safe to resume from step ${run.completedSteps + 1}")
    }

    const val INTERRUPTED_PREFIX = "interrupted;"
}
