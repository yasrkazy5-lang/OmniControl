package com.omnicontrol.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoRecoveryTest {
    private fun step(kind: String, params: Map<String, String> = emptyMap()) =
        TaskStep(id = kind, kind = kind, params = params)

    private fun interrupted(vararg steps: TaskStep, completed: Int = 0, resumes: Int = 0) = TaskRun(
        definition = TaskDefinition("task-1", "Interrupted task", steps.toList()),
        status = TaskStatus.PENDING,
        completedSteps = completed,
        lastMessage = "${AutoRecoveryPolicy.INTERRUPTED_PREFIX} resume continues",
        resumeCount = resumes
    )

    @Test
    fun `interrupted safe task is eligible`() {
        val decision = AutoRecoveryPolicy.canAutoRecover(interrupted(step("back"), step("home")))
        assertTrue(decision.eligible)
        assertTrue(decision.reason.contains("safe to resume"))
    }

    @Test
    fun `sensitive remaining step is never auto recovered`() {
        val decision = AutoRecoveryPolicy.canAutoRecover(
            interrupted(step("back"), step("tap", mapOf("sensitive" to "true")))
        )
        assertFalse(decision.eligible)
        assertTrue(decision.reason.contains("sensitive"))
    }

    @Test
    fun `message sending is treated as sensitive`() {
        val decision = AutoRecoveryPolicy.canAutoRecover(
            interrupted(step("type_text", mapOf("text" to "hi", "submit" to "true")))
        )
        assertFalse(decision.eligible)
    }

    @Test
    fun `completed sensitive step does not block recovery`() {
        val run = interrupted(
            step("type_text", mapOf("submit" to "true")),
            step("back"),
            completed = 1
        )
        assertTrue(AutoRecoveryPolicy.canAutoRecover(run).eligible)
    }

    @Test
    fun `resume limit stops repeated recovery`() {
        val run = interrupted(step("back"), resumes = AutoRecoveryPolicy.MAX_RESUMES)
        assertFalse(AutoRecoveryPolicy.canAutoRecover(run).eligible)
        assertEquals("resume limit reached", AutoRecoveryPolicy.canAutoRecover(run).reason)
    }

    @Test
    fun `running completed or non interrupted tasks are rejected`() {
        assertFalse(
            AutoRecoveryPolicy.canAutoRecover(interrupted(step("back")).apply { status = TaskStatus.RUNNING }).eligible
        )
        assertFalse(
            AutoRecoveryPolicy.canAutoRecover(interrupted(step("back")).apply { status = TaskStatus.COMPLETED }).eligible
        )
        assertFalse(
            AutoRecoveryPolicy.canAutoRecover(interrupted(step("back")).apply { lastMessage = "cancelled" }).eligible
        )
    }

    @Test
    fun `finished tasks are rejected`() {
        val run = interrupted(step("back"), completed = 1)
        assertFalse(AutoRecoveryPolicy.canAutoRecover(run).eligible)
    }
}
