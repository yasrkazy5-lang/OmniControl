package com.omnicontrol.engine

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionBatcherTest {
    private fun gesture(id: String, kind: String = "tap") = TaskStep(
        id = id, kind = kind, params = mapOf("x" to "0.5", "y" to "0.5")
    )

    @Test
    fun `twenty plain gestures become four batches of five`() {
        val steps = (1..20).map { gesture("s$it") }
        val batches = ActionBatcher.batches(steps)
        assertEquals(4, batches.size)
        assertTrue(batches.all { it.size == 5 })
        assertEquals(steps.map { it.id }, batches.flatten().map { it.id })
    }

    @Test
    fun `verification breaks a batch and starts a new one`() {
        val steps = listOf(
            gesture("a"),
            gesture("b"),
            gesture("c").copy(expectElement = "Done"),
            gesture("d")
        )
        val batches = ActionBatcher.batches(steps)
        assertEquals(listOf(listOf("a", "b"), listOf("c"), listOf("d")), batches.map { b -> b.map { it.id } })
    }

    @Test
    fun `sensitive, wait, typing and screen reads are never batched`() {
        val steps = listOf(
            gesture("tap"),
            gesture("sensitive").copy(params = mapOf("x" to "0.5", "y" to "0.5", "sensitive" to "true")),
            gesture("wait", "wait"),
            gesture("type", "type_text"),
            gesture("shot", "screenshot"),
            gesture("understand", "understand_screen")
        )
        val batches = ActionBatcher.batches(steps)
        assertEquals(6, batches.size)
        batches.drop(1).forEach { assertEquals(1, it.size) }
        assertFalse(ActionBatcher.isBatchable(steps[1]))
    }

    @Test
    fun `engine sends one update per batch instead of one per tap`() {
        var updates = 0
        val store = object : TaskStateStore {
            private val runs = LinkedHashMap<String, TaskRun>()
            override fun save(run: TaskRun) { runs[run.definition.taskId] = run }
            override fun load(taskId: String): TaskRun? = runs[taskId]
            override fun remove(taskId: String) { runs.remove(taskId) }
            override fun list(): List<TaskRun> = runs.values.toList()
        }
        val engine = TaskEngine(store, sleeper = {}, clock = { 0L })
        val steps = (1..20).map { gesture("s$it") }
        val run = engine.run(
            definition = TaskDefinition("task-batch", "Batch", steps),
            executor = object : StepExecutor {
                override fun execute(step: TaskStep) = StepOutcome.success("ok")
            },
            onUpdate = { updates++ }
        )
        assertEquals(TaskStatus.COMPLETED, run.status)
        assertEquals(20, run.completedSteps)
        // Four batches plus the start and the final completion update.
        assertTrue("updates=$updates", updates <= 10)
        assertTrue("updates=$updates", updates >= 4)
        // The store still has every step, so resume stays step-accurate.
        assertEquals(20, store.load("task-batch")!!.completedSteps)
    }

    @Test
    fun `a failure inside a batch stops the remaining gestures`() {
        val ran = mutableListOf<String>()
        val store = object : TaskStateStore {
            private var run: TaskRun? = null
            override fun save(run: TaskRun) { this.run = TaskRun.fromJson(JSONObject(run.toJson().toString())) }
            override fun load(taskId: String): TaskRun? = run
            override fun remove(taskId: String) {}
            override fun list(): List<TaskRun> = listOfNotNull(run)
        }
        val engine = TaskEngine(store, sleeper = {}, clock = { 0L })
        val steps = (1..5).map { gesture("s$it") }
        val run = engine.run(
            definition = TaskDefinition("task-fail", "Fail", steps),
            executor = object : StepExecutor {
                override fun execute(step: TaskStep): StepOutcome {
                    ran.add(step.id)
                    return if (step.id == "s2") StepOutcome.failure(FailureKind.TAP_FAILED)
                    else StepOutcome.success("ok")
                }
            }
        )
        assertEquals(TaskStatus.FAILED, run.status)
        assertEquals(listOf("s1", "s2", "s2"), ran)
        assertEquals(1, run.completedSteps)
    }
}
