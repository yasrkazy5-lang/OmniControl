package com.omnicontrol.security

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalAuditTest {
    @Test
    fun `a record keeps action risk mode reason and decision`() {
        val entry = ApprovalAuditEntry(
            at = 1_700_000_000_000L,
            action = "Send a message",
            risk = ActionRisk.SENSITIVE,
            mode = ApprovalMode.AUTOMATIC,
            reason = ApprovalReason.SENSITIVE_PROTECTED,
            decision = "denied",
            source = "step"
        )
        val restored = ApprovalAuditEntry.fromJson(JSONObject(entry.toJson().toString()))
        assertEquals(entry, restored)
    }

    @Test
    fun `unknown values fall back safely without crashing`() {
        val json = JSONObject()
            .put("risk", "NOT_A_RISK")
            .put("mode", "NOT_A_MODE")
            .put("reason", "NOT_A_REASON")
        val entry = ApprovalAuditEntry.fromJson(json)
        assertEquals(ActionRisk.ROUTINE, entry.risk)
        assertEquals(ApprovalMode.AUTOMATIC, entry.mode)
        assertEquals(ApprovalReason.NONE, entry.reason)
    }

    @Test
    fun `automatic mode never asks for routine work in a multi step task`() {
        val rules = ApprovalRules(mode = ApprovalMode.AUTOMATIC)
        repeat(10) {
            val decision = rules.decision(ActionRisk.ROUTINE, trustedMode = false, confirmConsequential = true)
            assertFalse(decision.required)
        }
        val sensitive = rules.decision(ActionRisk.SENSITIVE, trustedMode = false, confirmConsequential = false)
        assertTrue(sensitive.required)
        assertEquals(ApprovalReason.SENSITIVE_PROTECTED, sensitive.reason)
    }
}
