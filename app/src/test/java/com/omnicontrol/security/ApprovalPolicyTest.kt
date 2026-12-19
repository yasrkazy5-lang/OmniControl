package com.omnicontrol.security

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalPolicyTest {
    @Test
    fun `sensitive actions always need approval`() {
        assertTrue(ExecutionApprovalPolicy.requiresApproval(ActionRisk.SENSITIVE, trustedMode = false, confirmConsequential = false))
        assertTrue(ExecutionApprovalPolicy.requiresApproval(ActionRisk.SENSITIVE, trustedMode = true, confirmConsequential = false))
        assertTrue(ExecutionApprovalPolicy.requiresApproval(ActionRisk.SENSITIVE, trustedMode = true, confirmConsequential = true))
    }

    @Test
    fun `trusted mode never disables the consequential confirmation by itself`() {
        assertFalse(ExecutionApprovalPolicy.requiresApproval(ActionRisk.CONSEQUENTIAL, trustedMode = true, confirmConsequential = false))
        assertFalse(ExecutionApprovalPolicy.requiresApproval(ActionRisk.CONSEQUENTIAL, trustedMode = false, confirmConsequential = false))
        assertTrue(ExecutionApprovalPolicy.requiresApproval(ActionRisk.CONSEQUENTIAL, trustedMode = false, confirmConsequential = true))
        assertFalse(ExecutionApprovalPolicy.requiresApproval(ActionRisk.CONSEQUENTIAL, trustedMode = true, confirmConsequential = true))
    }

    @Test
    fun `routine and read only actions never prompt`() {
        listOf(false, true).forEach { trusted ->
            assertFalse(ExecutionApprovalPolicy.requiresApproval(ActionRisk.ROUTINE, trusted, true))
            assertFalse(ExecutionApprovalPolicy.requiresApproval(ActionRisk.READ_ONLY, trusted, true))
            assertFalse(ExecutionApprovalPolicy.requiresApproval(ActionRisk.EMERGENCY, trusted, true))
        }
    }

    @Test
    fun `classifies send and sensitive taps`() {
        assertEquals(
            ActionRisk.CONSEQUENTIAL,
            ExecutionApprovalPolicy.riskForTool(
                "omnicontrol_type_text",
                JSONObject().put("text", "hello").put("submit", true)
            )
        )
        assertEquals(
            ActionRisk.SENSITIVE,
            ExecutionApprovalPolicy.riskForTool(
                "omnicontrol_tap",
                JSONObject().put("x", 0.5).put("y", 0.5).put("sensitive", true)
            )
        )
        assertEquals(
            ActionRisk.READ_ONLY,
            ExecutionApprovalPolicy.riskForTool("omnicontrol_device_status", JSONObject())
        )
    }

    @Test
    fun `task with a sensitive step is sensitive`() {
        val steps = JSONArray()
            .put(JSONObject().put("kind", "back"))
            .put(JSONObject().put("kind", "tap").put("sensitive", true))
        val risk = ExecutionApprovalPolicy.riskForTool(
            "omnicontrol_task_start",
            JSONObject().put("steps", steps)
        )
        assertEquals(ActionRisk.SENSITIVE, risk)
    }

    @Test
    fun `plain task is routine`() {
        val steps = JSONArray().put(JSONObject().put("kind", "back"))
        assertEquals(
            ActionRisk.ROUTINE,
            ExecutionApprovalPolicy.riskForTool(
                "omnicontrol_task_start",
                JSONObject().put("steps", steps)
            )
        )
    }
}
