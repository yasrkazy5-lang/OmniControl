package com.omnicontrol.engine

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskEngineTest {
    private class MemoryStore : TaskStateStore {
        val runs = LinkedHashMap<String, TaskRun>()
        var saves = 0

        override fun save(run: TaskRun) {
            saves++
            // Round trip through JSON, exactly like the on-device file store.
            runs[run.definition.taskId] = TaskRun.fromJson(JSONObject(run.toJson().toString()))
        }

        override fun load(taskId: String): TaskRun? = runs[taskId]
        override fun remove(taskId: String) {
            runs.remove(taskId)
        }

        override fun list(): List<TaskRun> = runs.values.toList()
    }

    private fun step(id: String, kind: String = "tap") = TaskStep(
        id = id,
        kind = kind,
        params = mapOf("x" to "0.5", "y" to "0.5"),
        retries = 1
    )

    private fun definition(vararg steps: TaskStep) = TaskDefinition("task-1", "Test task", steps.toList())

    @Test
    fun `runs twenty steps in order without fixed sleeps`() {
        val store = MemoryStore()
        val slept = mutableListOf<Long>()
        val engine = TaskEngine(store, sleeper = { slept.add(it) }, clock = { 0L })
        val ran = mutableListOf<String>()
        val executor = object : StepExecutor {
            override fun execute(step: TaskStep): StepOutcome {
                ran.add(step.id)
                return StepOutcome.success("ok")
            }
        }
        val steps = (1..20).map { step("s$it") }
        val run = engine.run(definition(*steps.toTypedArray()), executor)
        assertEquals(TaskStatus.COMPLETED, run.status)
        assertEquals(100, run.progressPercent)
        assertEquals(20, run.completedSteps)
        assertEquals((1..20).map { "s$it" }, ran)
        assertTrue("no backoff delay on success", slept.isEmpty())
        assertNotNull(store.load("task-1"))
        assertEquals(20, store.load("task-1")!!.completedSteps)
    }

    @Test
    fun `failing step retries only its own budget then fails the task`() {
        val store = MemoryStore()
        val engine = TaskEngine(store, sleeper = {}, clock = { 0L })
        var calls = 0
        val executor = object : StepExecutor {
            override fun execute(step: TaskStep): StepOutcome {
                calls++
                return StepOutcome.failure(FailureKind.SCREEN_UNCHANGED, "no change")
            }
        }
        val run = engine.run(definition(step("s1").copy(retries = 2)), executor)
        assertEquals(TaskStatus.FAILED, run.status)
        assertEquals(3, calls)
        assertEquals(FailureKind.SCREEN_UNCHANGED, run.lastFailure)
        assertEquals(0, run.completedSteps)
        assertTrue(run.lastMessage.contains("s1"))
    }

    @Test
    fun `permission failure is not retried`() {
        val store = MemoryStore()
        val engine = TaskEngine(store, sleeper = {}, clock = { 0L })
        var calls = 0
        val executor = object : StepExecutor {
            override fun execute(step: TaskStep): StepOutcome {
                calls++
                return StepOutcome.failure(FailureKind.PERMISSION_DENIED)
            }
        }
        val run = engine.run(definition(step("s1").copy(retries = 3)), executor)
        assertEquals(TaskStatus.FAILED, run.status)
        assertEquals(1, calls)
        assertEquals(1, run.attempts)
    }

    @Test
    fun `cancellation stops before the next step`() {
        val store = MemoryStore()
        val engine = TaskEngine(store, sleeper = {}, clock = { 0L })
        val ran = mutableListOf<String>()
        var cancel = false
        val executor = object : StepExecutor {
            override fun execute(step: TaskStep): StepOutcome {
                ran.add(step.id)
                if (step.id == "s2") cancel = true
                return StepOutcome.success("ok")
            }
        }
        val run = engine.run(definition(step("s1"), step("s2"), step("s3")), executor, cancelled = { cancel })
        assertEquals(TaskStatus.CANCELLED, run.status)
        assertEquals(listOf("s1", "s2"), ran)
        assertEquals(2, run.completedSteps)
    }

    @Test
    fun `a cancel that arrives during the last step still ends cancelled`() {
        val store = MemoryStore()
        val engine = TaskEngine(store, sleeper = {}, clock = { 0L })
        var cancel = false
        val executor = object : StepExecutor {
            override fun execute(step: TaskStep): StepOutcome {
                // The owner stops the run while the final step is running.
                cancel = true
                return StepOutcome.success("ok")
            }
        }
        val run = engine.run(definition(step("s1")), executor, cancelled = { cancel })
        assertEquals(TaskStatus.CANCELLED, run.status)
        assertEquals(TaskStatus.CANCELLED, store.load("task-1")!!.status)
    }

    @Test
    fun `a wait step that reports cancelled is not retried and cancels the run`() {
        val store = MemoryStore()
        val engine = TaskEngine(store, sleeper = {}, clock = { 0L })
        var calls = 0
        val executor = object : StepExecutor {
            override fun execute(step: TaskStep): StepOutcome {
                calls += 1
                return StepOutcome.failure(FailureKind.CANCELLED, "cancelled during wait")
            }
        }
        val run = engine.run(definition(step("w1", kind = "wait"), step("s2")), executor)
        assertEquals(TaskStatus.CANCELLED, run.status)
        assertEquals("a cancelled step is not retried", 1, calls)
    }

    @Test
    fun `resume starts at the saved step`() {
        val store = MemoryStore()
        val engine = TaskEngine(store, sleeper = {}, clock = { 0L })
        val ran = mutableListOf<String>()
        val executor = object : StepExecutor {
            override fun execute(step: TaskStep): StepOutcome {
                ran.add(step.id)
                return StepOutcome.success("ok")
            }
        }
        val run = engine.run(definition(step("s1"), step("s2"), step("s3")), executor, startAt = 2)
        assertEquals(TaskStatus.COMPLETED, run.status)
        assertEquals(listOf("s3"), ran)
        assertEquals(3, run.completedSteps)
    }

    @Test
    fun `executor exception becomes a step failure not a crash`() {
        val store = MemoryStore()
        val engine = TaskEngine(store, sleeper = {}, clock = { 0L })
        val executor = object : StepExecutor {
            override fun execute(step: TaskStep): StepOutcome = throw IllegalStateException("boom")
        }
        val run = engine.run(definition(step("s1").copy(retries = 0)), executor)
        assertEquals(TaskStatus.FAILED, run.status)
        assertEquals(FailureKind.UNKNOWN, run.lastFailure)
        assertTrue(run.lastMessage.contains("boom"))
    }

    @Test
    fun `a resume keeps the approved plan hash of the saved run`() {
        val engine = TaskEngine(MemoryStore(), sleeper = {}, clock = { 0L })
        val saved = TaskRun(
            definition = definition(step("s1"), step("s2")),
            status = TaskStatus.PENDING,
            completedSteps = 1,
            approvedPlanHash = "hash-1"
        )
        val run = engine.run(saved.definition, object : StepExecutor {
            override fun execute(step: TaskStep): StepOutcome = StepOutcome.success("ok")
        }, resumeFrom = saved)
        assertEquals("hash-1", run.approvedPlanHash)
    }

    @Test
    fun `a fresh run stores the given plan hash`() {
        val engine = TaskEngine(MemoryStore(), sleeper = {}, clock = { 0L })
        val run = engine.run(definition(step("s1")), object : StepExecutor {
            override fun execute(step: TaskStep): StepOutcome = StepOutcome.success("ok")
        }, approvedPlanHash = "hash-2")
        assertEquals("hash-2", run.approvedPlanHash)
    }

    @Test
    fun `verification failure fails the step`() {
        val before = ScreenSnapshot(1080, 2400, "app", elements = listOf(UiElement(id = "1", text = "Home")))
        val after = ScreenSnapshot(1080, 2400, "app", elements = listOf(UiElement(id = "1", text = "Home")))
        val verification = StepVerifier.verify(
            step("s1").copy(expectElement = "Settings", retries = 0),
            before, after
        )
        assertNotNull(verification)
        assertFalse(verification!!.ok)
        assertEquals(FailureKind.ELEMENT_NOT_FOUND, verification.failure)
    }

    @Test
    fun `resume from a saved run keeps attempt history and skips completed steps`() {
        val store = MemoryStore()
        val engine = TaskEngine(store, sleeper = {}, clock = { 100L })
        val saved = TaskRun(
            definition = definition(step("s1"), step("s2"), step("s3"), step("s4")),
            status = TaskStatus.CANCELLED,
            currentIndex = 2,
            completedSteps = 2,
            attempts = 5,
            startedAt = 10L
        )
        val ran = mutableListOf<String>()
        val executor = object : StepExecutor {
            override fun execute(step: TaskStep): StepOutcome {
                ran.add(step.id)
                return StepOutcome.success("ok")
            }
        }
        val run = engine.run(saved.definition, executor, resumeFrom = saved)
        assertEquals(listOf("s3", "s4"), ran)
        assertEquals(TaskStatus.COMPLETED, run.status)
        assertEquals(4, run.completedSteps)
        assertEquals(100, run.progressPercent)
        assertEquals(7, run.attempts)
        assertEquals(10L, run.startedAt)
    }

    @Test
    fun `resume after a failed step retries that step, not the finished ones`() {
        val engine = TaskEngine(MemoryStore(), sleeper = {}, clock = { 0L })
        val saved = TaskRun(
            definition = definition(step("s1"), step("s2"), step("s3")),
            status = TaskStatus.FAILED,
            currentIndex = 1,
            completedSteps = 1,
            startedAt = 5L
        )
        val ran = mutableListOf<String>()
        val executor = object : StepExecutor {
            override fun execute(step: TaskStep): StepOutcome {
                ran.add(step.id)
                return StepOutcome.success("ok")
            }
        }
        val run = engine.run(saved.definition, executor, resumeFrom = saved)
        assertEquals(listOf("s2", "s3"), ran)
        assertEquals(3, run.completedSteps)
        assertEquals(100, run.progressPercent)
    }

    @Test
    fun `a cancelled run reports progress for completed steps only`() {
        val engine = TaskEngine(MemoryStore(), sleeper = {}, clock = { 0L })
        var cancel = false
        val executor = object : StepExecutor {
            override fun execute(step: TaskStep): StepOutcome {
                if (step.id == "s1") cancel = true
                return StepOutcome.success("ok")
            }
        }
        val run = engine.run(definition(step("s1"), step("s2"), step("s3")), executor, cancelled = { cancel })
        assertEquals(TaskStatus.CANCELLED, run.status)
        assertEquals(1, run.completedSteps)
        assertEquals(33, run.progressPercent)
    }

    @Test
    fun `an empty task completes without running a step`() {
        val engine = TaskEngine(MemoryStore(), sleeper = {}, clock = { 0L })
        val run = engine.run(TaskDefinition("empty", "Empty", emptyList()), object : StepExecutor {
            override fun execute(step: TaskStep): StepOutcome = error("must not run")
        })
        assertEquals(TaskStatus.COMPLETED, run.status)
        assertEquals(100, run.progressPercent)
    }

    @Test
    fun `active tasks exclude completed cancelled and failed runs`() {
        fun run(id: String, status: TaskStatus) = TaskRun(TaskDefinition(id, id, emptyList()), status = status)
        val runs = listOf(
            run("a", TaskStatus.RUNNING),
            run("b", TaskStatus.PENDING),
            run("c", TaskStatus.COMPLETED),
            run("d", TaskStatus.CANCELLED),
            run("e", TaskStatus.FAILED)
        )
        assertEquals(2, TaskLifecycle.activeCount(runs))
        assertFalse(TaskLifecycle.isActive(TaskStatus.COMPLETED))
        assertFalse(TaskLifecycle.isActive(TaskStatus.CANCELLED))
        assertFalse(TaskLifecycle.isActive(TaskStatus.FAILED))
    }

    @Test
    fun `a stale running task becomes resumable while history is untouched`() {
        val stale = TaskRun(
            definition = definition(step("s1"), step("s2")),
            status = TaskStatus.RUNNING,
            currentIndex = 1,
            completedSteps = 1
        )
        assertTrue(TaskLifecycle.markInterrupted(stale, now = 99L))
        assertEquals(TaskStatus.PENDING, stale.status)
        assertEquals(99L, stale.updatedAt)
        assertEquals(1, stale.completedSteps)
        val done = TaskRun(definition(step("s1")), status = TaskStatus.COMPLETED)
        assertFalse(TaskLifecycle.markInterrupted(done, now = 99L))
        assertEquals(TaskStatus.COMPLETED, done.status)
    }

    @Test
    fun `recovery planner gives up at the retry limit`() {
        val plan = RecoveryPlanner.plan(FailureKind.ELEMENT_NOT_FOUND, attempt = 2, maxRetries = 1)
        assertTrue(plan.giveUp)
        assertTrue(plan.rereadScreen)
        val mid = RecoveryPlanner.plan(FailureKind.SCREEN_UNCHANGED, attempt = 1, maxRetries = 2)
        assertFalse(mid.giveUp)
        assertEquals("wait_longer_for_change", mid.alternative)
        assertTrue(mid.delayMs > 0)
        val permission = RecoveryPlanner.plan(FailureKind.PERMISSION_DENIED, attempt = 1, maxRetries = 5)
        assertTrue(permission.giveUp)
        assertEquals(0L, permission.delayMs)
    }
}
