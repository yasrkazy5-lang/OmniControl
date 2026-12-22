package com.omnicontrol.security

import com.omnicontrol.engine.TaskStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StepApprovalPolicyTest {
    private fun step(kind: String, params: Map<String, String> = emptyMap()) =
        TaskStep(id = "s1", kind = kind, params = params)

    private val automatic = ApprovalRules(ApprovalMode.AUTOMATIC)
    private val every = ApprovalRules(ApprovalMode.EVERY_ACTION)

    @Test
    fun `sending text is always sensitive`() {
        val send = step("type_text", mapOf("text" to "hello", "submit" to "true"))
        assertEquals(ActionRisk.SENSITIVE, StepApprovalPolicy.riskOf(send))
        assertTrue(StepApprovalPolicy.requiresApproval(send, automatic, false, false))
        assertTrue(StepApprovalPolicy.requiresApproval(send, automatic, true, false))
    }

    @Test
    fun `plain typing follows the mode`() {
        val typing = step("type_text", mapOf("text" to "hello"))
        assertEquals(ActionRisk.ROUTINE, StepApprovalPolicy.riskOf(typing))
        assertFalse(StepApprovalPolicy.requiresApproval(typing, automatic, false, false))
        assertTrue(StepApprovalPolicy.requiresApproval(typing, every, false, false))
    }

    @Test
    fun `read only steps never need approval`() {
        val snapshot = step("snapshot")
        assertEquals(ActionRisk.READ_ONLY, StepApprovalPolicy.riskOf(snapshot))
        assertFalse(StepApprovalPolicy.requiresApproval(snapshot, every, false, true))
    }

    @Test
    fun `a sensitive flag on any step wins`() {
        val tap = step("tap", mapOf("x" to "0.5", "y" to "0.5", "sensitive" to "true"))
        assertEquals(ActionRisk.SENSITIVE, StepApprovalPolicy.riskOf(tap))
        assertTrue(StepApprovalPolicy.requiresApproval(tap, every, true, false))
    }
}
