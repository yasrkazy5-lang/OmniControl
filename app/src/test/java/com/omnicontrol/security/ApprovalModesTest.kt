package com.omnicontrol.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalModesTest {
    private val automatic = ApprovalRules(mode = ApprovalMode.AUTOMATIC)
    private val every = ApprovalRules(mode = ApprovalMode.EVERY_ACTION)
    private val custom = ApprovalRules(
        mode = ApprovalMode.CUSTOM,
        autoAllowRoutine = false,
        autoAllowConsequential = true
    )

    @Test
    fun `automatic runs routine work and follows the safety switch for consequential work`() {
        assertFalse(automatic.requiresApproval(ActionRisk.ROUTINE, false, true))
        assertFalse(automatic.requiresApproval(ActionRisk.READ_ONLY, false, true))
        assertFalse(automatic.requiresApproval(ActionRisk.CONSEQUENTIAL, false, false))
        assertTrue(automatic.requiresApproval(ActionRisk.CONSEQUENTIAL, false, true))
    }

    @Test
    fun `every action mode asks for every change but never for a read`() {
        assertTrue(every.requiresApproval(ActionRisk.ROUTINE, false, false))
        assertTrue(every.requiresApproval(ActionRisk.CONSEQUENTIAL, false, false))
        assertFalse(every.requiresApproval(ActionRisk.READ_ONLY, false, false))
        assertFalse(every.requiresApproval(ActionRisk.EMERGENCY, false, false))
    }

    @Test
    fun `custom rules follow the two owner switches`() {
        assertTrue(custom.requiresApproval(ActionRisk.ROUTINE, false, false))
        assertFalse(custom.requiresApproval(ActionRisk.CONSEQUENTIAL, false, true))
        val open = custom.copy(autoAllowRoutine = true, autoAllowConsequential = false)
        assertFalse(open.requiresApproval(ActionRisk.ROUTINE, false, true))
        assertTrue(open.requiresApproval(ActionRisk.CONSEQUENTIAL, false, false))
    }

    @Test
    fun `a sensitive action always needs approval in every mode`() {
        listOf(automatic, every, custom).forEach { rules ->
            assertTrue(rules.requiresApproval(ActionRisk.SENSITIVE, trustedMode = false, confirmConsequential = false))
            assertTrue(rules.requiresApproval(ActionRisk.SENSITIVE, trustedMode = true, confirmConsequential = false))
        }
    }

    @Test
    fun `trusted mode removes only non sensitive approvals`() {
        assertFalse(every.requiresApproval(ActionRisk.ROUTINE, trustedMode = true, confirmConsequential = true))
        assertFalse(automatic.requiresApproval(ActionRisk.CONSEQUENTIAL, trustedMode = true, confirmConsequential = true))
        assertTrue(every.requiresApproval(ActionRisk.SENSITIVE, trustedMode = true, confirmConsequential = false))
    }

    @Test
    fun `mode names parse safely`() {
        assertTrue(ApprovalMode.fromName("EVERY_ACTION") == ApprovalMode.EVERY_ACTION)
        assertTrue(ApprovalMode.fromName("custom") == ApprovalMode.CUSTOM)
        assertTrue(ApprovalMode.fromName("garbage") == ApprovalMode.AUTOMATIC)
        assertTrue(ApprovalMode.fromName(null) == ApprovalMode.AUTOMATIC)
    }
}
