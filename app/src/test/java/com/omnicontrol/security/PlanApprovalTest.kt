package com.omnicontrol.security

import com.omnicontrol.engine.ActionPreviewBuilder
import com.omnicontrol.engine.TaskDefinition
import com.omnicontrol.engine.TaskStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlanApprovalTest {
    private fun step(kind: String, params: Map<String, String> = emptyMap()) =
        TaskStep(id = "s1", kind = kind, params = params)

    private fun task(vararg steps: TaskStep) = TaskDefinition("t1", "Plan", steps.toList())

    @Before
    fun clearRegistry() = PreviewApprovalRegistry.clear()

    @Test
    fun `sensitive steps make the whole plan sensitive`() {
        val plan = task(
            step("back"),
            step("tap", mapOf("x" to "0.5", "y" to "0.5", "sensitive" to "true"))
        )
        assertEquals(ActionRisk.SENSITIVE, ExecutionApprovalPolicy.riskForDefinition(plan))
    }

    @Test
    fun `submitting text is consequential and plain typing is routine`() {
        val submit = task(step("type_text", mapOf("text" to "hi", "submit" to "true")))
        val typing = task(step("type_text", mapOf("text" to "hi")))
        assertEquals(ActionRisk.CONSEQUENTIAL, ExecutionApprovalPolicy.riskForDefinition(submit))
        assertEquals(ActionRisk.ROUTINE, ExecutionApprovalPolicy.riskForDefinition(typing))
    }

    @Test
    fun `a sensitive plan always needs approval even in trusted mode`() {
        assertTrue(
            ExecutionApprovalPolicy.requiresApproval(
                ActionRisk.SENSITIVE, trustedMode = true, confirmConsequential = false
            )
        )
    }

    @Test
    fun `consequential plans follow the owner setting and trusted mode`() {
        val plan = task(step("type_text", mapOf("text" to "hi", "submit" to "true")))
        val risk = ExecutionApprovalPolicy.riskForDefinition(plan)
        assertEquals(ActionRisk.CONSEQUENTIAL, risk)
        assertFalse(ExecutionApprovalPolicy.requiresApproval(risk, trustedMode = false, confirmConsequential = false))
        assertTrue(ExecutionApprovalPolicy.requiresApproval(risk, trustedMode = false, confirmConsequential = true))
        assertFalse(ExecutionApprovalPolicy.requiresApproval(risk, trustedMode = true, confirmConsequential = true))
    }

    @Test
    fun `ordinary plans never need a preview approval`() {
        val plan = task(step("launch_app", mapOf("packageName" to "com.example.app")), step("back"))
        val risk = ExecutionApprovalPolicy.riskForDefinition(plan)
        assertEquals(ActionRisk.ROUTINE, risk)
        assertFalse(ExecutionApprovalPolicy.requiresApproval(risk, trustedMode = false, confirmConsequential = true))
    }

    @Test
    fun `an approval is bound to the exact plan fingerprint`() {
        val plan = task(step("tap", mapOf("x" to "0.5", "sensitive" to "true")))
        val preview = ActionPreviewBuilder.build(plan)
        val hash = PreviewApprovalRegistry.grant(preview, now = 1_000L, ttlMs = 10_000L)
        assertTrue(PreviewApprovalRegistry.isValid(hash, now = 5_000L))

        val changed = ActionPreviewBuilder.build(task(step("back")))
        assertNotEquals(hash, changed.fingerprint())
        assertFalse(PreviewApprovalRegistry.isValid(changed.fingerprint(), now = 5_000L))
    }

    @Test
    fun `an expired or blank approval is rejected`() {
        val preview = ActionPreviewBuilder.build(task(step("home")))
        val hash = PreviewApprovalRegistry.grant(preview, now = 1_000L, ttlMs = 1_000L)
        assertFalse(PreviewApprovalRegistry.isValid(hash, now = 2_000L))
        assertFalse(PreviewApprovalRegistry.isValid("", now = 1_000L))
        assertFalse(PreviewApprovalRegistry.isValid("unknown", now = 1_000L))
    }

    @Test
    fun `revoke removes one approval only`() {
        val first = PreviewApprovalRegistry.grant(ActionPreviewBuilder.build(task(step("home"))))
        val second = PreviewApprovalRegistry.grant(ActionPreviewBuilder.build(task(step("back"))))
        PreviewApprovalRegistry.revoke(first)
        assertFalse(PreviewApprovalRegistry.isValid(first))
        assertTrue(PreviewApprovalRegistry.isValid(second))
    }
}
