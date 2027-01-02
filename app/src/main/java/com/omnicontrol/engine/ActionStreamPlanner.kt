package com.omnicontrol.engine

import org.json.JSONObject

/** One plan the phone can run without going back to the AI. */
data class PlannedBatch(
    val definition: TaskDefinition,
    val commandIds: List<String>
)

data class StreamPlan(
    val batches: List<PlannedBatch> = emptyList(),
    val errors: List<String> = emptyList(),
    val rejectedCommandIds: List<String> = emptyList()
)

/**
 * Turns streamed commands into runs of the existing task engine.
 *
 * Consecutive plain taps are grouped into one run so the phone does the whole
 * group locally with no extra AI round trip. Grouping keeps every safety rule:
 *  - a step that verifies a result (`expectElement`, `expectText`,
 *    `expectChange`), a sensitive step, or any non-tap step ends the group, so
 *    a tap that depends on a screen transition never rides in a batch;
 *  - the group size is capped by `maxTapsTogether`;
 *  - each run still passes the normal approval gate before it starts.
 *
 * Android-free, so `ActionStreamPlannerTest` covers the grouping rules.
 */
object ActionStreamPlanner {
    const val MAX_TAPS_TOGETHER = 5
    private val tapKinds = setOf("tap", "tap_element")

    fun plan(
        title: String,
        commands: List<JSONObject>,
        taskIdPrefix: String,
        maxTapsTogether: Int = MAX_TAPS_TOGETHER
    ): StreamPlan {
        if (commands.isEmpty()) return StreamPlan()
        val limit = maxTapsTogether.coerceIn(1, MAX_TAPS_TOGETHER)
        val errors = ArrayList<String>()
        val rejected = ArrayList<String>()
        val batches = ArrayList<PlannedBatch>()

        var currentSteps = ArrayList<TaskStep>()
        var currentIds = ArrayList<String>()
        var batchNumber = 0

        fun flush(sourceTitle: String) {
            if (currentSteps.isEmpty()) return
            val definition = TaskDefinition(
                taskId = "$taskIdPrefix-b${batchNumber++}",
                title = sourceTitle,
                steps = currentSteps.toList()
            )
            batches.add(PlannedBatch(definition, currentIds.toList()))
            currentSteps = ArrayList()
            currentIds = ArrayList()
        }

        commands.forEachIndexed { index, json ->
            val id = StreamingActionParser.commandIdOf(json)
            val step = try {
                TaskParser.parseStep(json, index)
            } catch (error: IllegalArgumentException) {
                errors.add(error.message ?: "Invalid command at position $index")
                if (id.isNotBlank()) rejected.add(id)
                return@forEachIndexed
            }
            val batchableTap = step.kind in tapKinds && ActionBatcher.isBatchable(step)
            if (!batchableTap) {
                // A step that verifies, types, waits or is sensitive runs alone:
                // no other tap may share its run or ride on its result.
                flush(title)
                currentSteps.add(step)
                currentIds.add(id)
                flush(title)
                return@forEachIndexed
            }
            currentSteps.add(step)
            currentIds.add(id)
            if (currentSteps.size >= limit) flush(title)
        }
        flush(title)

        val clean = title.trim().take(200)
        return StreamPlan(
            batches = batches.map { batch ->
                if (clean.isBlank()) batch else batch.copy(
                    definition = batch.definition.copy(title = clean)
                )
            },
            errors = errors,
            rejectedCommandIds = rejected
        )
    }
}
