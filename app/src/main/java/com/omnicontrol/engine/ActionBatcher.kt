package com.omnicontrol.engine

/**
 * Groups consecutive plain gestures into one execution window.
 *
 * Batching never skips safety: every step still goes through the same approval
 * gate inside the executor. It only removes the per-step UI/store round trip
 * between gestures that do not need a screen read.
 *
 * A step is batchable only when:
 *  - it is a touch/key gesture with no verification condition;
 *  - it is not marked sensitive;
 *  - it does not wait, read the tree, take a screenshot or type text.
 */
object ActionBatcher {
    const val MAX_BATCH_STEPS = 5

    private val batchableKinds = setOf(
        "tap", "tap_element", "long_press", "double_tap", "swipe", "scroll",
        "press_key", "back", "home", "recents"
    )

    fun isBatchable(step: TaskStep): Boolean {
        if (step.kind !in batchableKinds) return false
        if (step.expectElement != null || step.expectText != null || step.expectChange) return false
        if (step.paramBool("sensitive", false)) return false
        if (step.params["sensitive"]?.toBooleanStrictOrNull() == true) return false
        return true
    }

    /** Stable order: every batch keeps the original step order. */
    fun batches(steps: List<TaskStep>, maxBatch: Int = MAX_BATCH_STEPS): List<List<TaskStep>> {
        if (steps.isEmpty()) return emptyList()
        val limit = maxBatch.coerceIn(1, MAX_BATCH_STEPS)
        val out = mutableListOf<List<TaskStep>>()
        val current = mutableListOf<TaskStep>()
        fun flush() {
            if (current.isNotEmpty()) {
                out.add(current.toList())
                current.clear()
            }
        }
        steps.forEach { step ->
            if (!isBatchable(step)) {
                flush()
                out.add(listOf(step))
            } else {
                current.add(step)
                if (current.size >= limit) flush()
            }
        }
        flush()
        return out
    }
}
