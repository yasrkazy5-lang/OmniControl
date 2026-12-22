package com.omnicontrol.security

import com.omnicontrol.engine.TaskStep
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The fourth mode, "No approval", tested on its own and against the other
 * three modes. The rules are pure Kotlin, so these tests run on the JVM.
 */
class NoApprovalModeTest {
    private val automatic = ApprovalRules(mode = ApprovalMode.AUTOMATIC)
    private val every = ApprovalRules(mode = ApprovalMode.EVERY_ACTION)
    private val custom = ApprovalRules(
        mode = ApprovalMode.CUSTOM,
        autoAllowRoutine = false,
        autoAllowConsequential = false
    )
    private val noApproval = ApprovalRules(mode = ApprovalMode.NO_APPROVAL)

    @After
    fun resetStopSwitch() {
        AutoExecutionState.rearm()
    }

    // ------------------------------------------------------- the four modes

    @Test
    fun `automatic mode is unchanged`() {
        assertFalse(automatic.requiresApproval(ActionRisk.ROUTINE, false, true))
        assertTrue(automatic.requiresApproval(ActionRisk.CONSEQUENTIAL, false, true))
        assertFalse(automatic.requiresApproval(ActionRisk.CONSEQUENTIAL, true, true))
        assertTrue(automatic.requiresApproval(ActionRisk.SENSITIVE, true, false))
    }

    @Test
    fun `approve every action mode is unchanged`() {
        assertTrue(every.requiresApproval(ActionRisk.ROUTINE, false, false))
        assertTrue(every.requiresApproval(ActionRisk.CONSEQUENTIAL, false, false))
        assertFalse(every.requiresApproval(ActionRisk.READ_ONLY, false, false))
        assertTrue(every.requiresApproval(ActionRisk.SENSITIVE, false, false))
    }

    @Test
    fun `custom rules mode is unchanged`() {
        assertTrue(custom.requiresApproval(ActionRisk.ROUTINE, false, false))
        assertTrue(custom.requiresApproval(ActionRisk.CONSEQUENTIAL, false, false))
        val open = custom.copy(autoAllowRoutine = true, autoAllowConsequential = true)
        assertFalse(open.requiresApproval(ActionRisk.ROUTINE, false, true))
        assertFalse(open.requiresApproval(ActionRisk.CONSEQUENTIAL, false, true))
        assertTrue(open.requiresApproval(ActionRisk.SENSITIVE, false, false))
    }

    @Test
    fun `no approval mode runs routine and consequential actions with no prompt`() {
        val routine = noApproval.decision(ActionRisk.ROUTINE, trustedMode = false, confirmConsequential = true)
        assertFalse(routine.required)
        assertEquals(ApprovalReason.MODE_NO_APPROVAL, routine.reason)
        val consequential = noApproval.decision(ActionRisk.CONSEQUENTIAL, trustedMode = false, confirmConsequential = true)
        assertFalse(consequential.required)
        assertEquals(ApprovalReason.MODE_NO_APPROVAL, consequential.reason)
        assertFalse(noApproval.requiresApproval(ActionRisk.READ_ONLY, false, true))
        assertFalse(noApproval.requiresApproval(ActionRisk.EMERGENCY, false, true))
    }

    @Test
    fun `no approval mode ignores trusted mode and the consequential switch`() {
        // It is independent: the switches of the other modes change nothing.
        listOf(false, true).forEach { trusted ->
            listOf(false, true).forEach { confirm ->
                assertFalse(noApproval.requiresApproval(ActionRisk.ROUTINE, trusted, confirm))
                assertFalse(noApproval.requiresApproval(ActionRisk.CONSEQUENTIAL, trusted, confirm))
            }
        }
    }

    @Test
    fun `no approval mode never runs a sensitive action without approval`() {
        listOf(false, true).forEach { trusted ->
            listOf(false, true).forEach { confirm ->
                val decision = noApproval.decision(ActionRisk.SENSITIVE, trusted, confirm)
                assertTrue(decision.required)
                assertEquals(ApprovalReason.SENSITIVE_PROTECTED, decision.reason)
            }
        }
    }

    @Test
    fun `sensitive actions still ask in all four modes`() {
        listOf(automatic, every, custom, noApproval).forEach { rules ->
            assertTrue(rules.requiresApproval(ActionRisk.SENSITIVE, false, false))
            assertTrue(rules.requiresApproval(ActionRisk.SENSITIVE, true, true))
        }
    }

    // -------------------------------------------------------- the stop switch

    @Test
    fun `the stop switch blocks the following steps at once`() {
        AutoExecutionState.stop()
        assertTrue(AutoExecutionState.stopped)
        assertFalse(AutoExecutionState.isRunning(ApprovalMode.NO_APPROVAL))
        val routine = noApproval.decision(ActionRisk.ROUTINE, false, false, stopped = true)
        assertTrue(routine.required)
        assertEquals(ApprovalReason.NO_APPROVAL_STOPPED, routine.reason)
        val consequential = noApproval.decision(ActionRisk.CONSEQUENTIAL, false, false, stopped = true)
        assertTrue(consequential.required)
        assertEquals(ApprovalReason.NO_APPROVAL_STOPPED, consequential.reason)
    }

    @Test
    fun `the stop switch does not weaken sensitive protection`() {
        val decision = noApproval.decision(ActionRisk.SENSITIVE, false, false, stopped = true)
        assertTrue(decision.required)
        assertEquals(ApprovalReason.SENSITIVE_PROTECTED, decision.reason)
    }

    @Test
    fun `the stop switch does not change the other three modes`() {
        AutoExecutionState.stop()
        assertFalse(automatic.requiresApproval(ActionRisk.ROUTINE, false, false, stopped = true))
        assertTrue(every.requiresApproval(ActionRisk.ROUTINE, false, false, stopped = true))
        assertEquals(
            ApprovalReason.MODE_EVERY_ACTION,
            every.decision(ActionRisk.ROUTINE, false, false, stopped = true).reason
        )
        assertTrue(custom.requiresApproval(ActionRisk.ROUTINE, false, false, stopped = true))
        assertEquals(
            ApprovalReason.CUSTOM_ROUTINE_ASKS,
            custom.decision(ActionRisk.ROUTINE, false, false, stopped = true).reason
        )
    }

    @Test
    fun `selecting the mode again re-arms automatic execution`() {
        AutoExecutionState.stop()
        assertFalse(AutoExecutionState.isRunning(ApprovalMode.NO_APPROVAL))
        AutoExecutionState.rearm()
        assertTrue(AutoExecutionState.isRunning(ApprovalMode.NO_APPROVAL))
        assertFalse(AutoExecutionState.isRunning(ApprovalMode.AUTOMATIC))
        assertFalse(noApproval.requiresApproval(ActionRisk.ROUTINE, false, true, stopped = AutoExecutionState.stopped))
    }

    // ---------------------------------------------------------- task steps

    @Test
    fun `no approval mode runs normal task steps and still asks before sending`() {
        val tap = TaskStep(id = "s1", kind = "tap", params = mapOf("x" to "0.5", "y" to "0.5"))
        val typing = TaskStep(id = "s2", kind = "type_text", params = mapOf("text" to "hello"))
        val send = TaskStep(id = "s3", kind = "type_text", params = mapOf("text" to "hello", "submit" to "true"))
        val sensitiveTap = TaskStep(id = "s4", kind = "tap", params = mapOf("sensitive" to "true"))
        assertFalse(StepApprovalPolicy.requiresApproval(tap, noApproval, false, true))
        assertFalse(StepApprovalPolicy.requiresApproval(typing, noApproval, false, true))
        assertTrue(StepApprovalPolicy.requiresApproval(send, noApproval, false, false))
        assertTrue(StepApprovalPolicy.requiresApproval(sensitiveTap, noApproval, false, false))
        assertEquals(
            ApprovalReason.MODE_NO_APPROVAL,
            StepApprovalPolicy.decision(tap, noApproval, false, true).reason
        )
    }

    @Test
    fun `a stopped no approval run refuses the next normal step`() {
        val tap = TaskStep(id = "s1", kind = "tap", params = mapOf("x" to "0.5", "y" to "0.5"))
        val decision = StepApprovalPolicy.decision(tap, noApproval, false, true, stopped = true)
        assertTrue(decision.required)
        assertEquals(ApprovalReason.NO_APPROVAL_STOPPED, decision.reason)
    }

    // ------------------------------------------------------- log and storage

    @Test
    fun `an automatic run is recorded with its mode and reason`() {
        val entry = ApprovalAuditEntry(
            at = 1_700_000_000_000L,
            action = "Tap",
            risk = ActionRisk.ROUTINE,
            mode = ApprovalMode.NO_APPROVAL,
            reason = ApprovalReason.MODE_NO_APPROVAL,
            decision = "auto",
            source = "step"
        )
        val restored = ApprovalAuditEntry.fromJson(JSONObject(entry.toJson().toString()))
        assertEquals(entry, restored)
        assertEquals(ApprovalMode.NO_APPROVAL, restored.mode)
        assertEquals("auto", restored.decision)
    }

    @Test
    fun `a plan approval never covers a sensitive step in no approval mode`() {
        val send = TaskStep(id = "s1", kind = "type_text", params = mapOf("text" to "hi", "submit" to "true"))
        val tap = TaskStep(id = "s2", kind = "tap", params = mapOf("x" to "0.5", "y" to "0.5"))
        // Sensitive step: still asks, even inside an approved plan.
        assertTrue(StepApprovalPolicy.requiresApproval(send, noApproval, false, false, planApproved = true))
        // Normal step: the approved plan covers it.
        assertFalse(StepApprovalPolicy.requiresApproval(tap, noApproval, false, true, planApproved = true))
    }

    @Test
    fun `an approved plan covers sensitive steps in the other modes`() {
        val send = TaskStep(id = "s1", kind = "type_text", params = mapOf("text" to "hi", "submit" to "true"))
        assertFalse(StepApprovalPolicy.requiresApproval(send, automatic, false, false, planApproved = true))
        assertFalse(StepApprovalPolicy.requiresApproval(send, every, false, false, planApproved = true))
        assertFalse(StepApprovalPolicy.requiresApproval(send, custom, false, false, planApproved = true))
    }

    @Test
    fun `the mode name is saved and parsed safely`() {
        assertEquals(ApprovalMode.NO_APPROVAL, ApprovalMode.fromName("NO_APPROVAL"))
        assertEquals(ApprovalMode.NO_APPROVAL, ApprovalMode.fromName("no_approval"))
        assertEquals("No approval", ApprovalMode.NO_APPROVAL.label)
        assertEquals(4, ApprovalMode.entries.size)
    }
}
