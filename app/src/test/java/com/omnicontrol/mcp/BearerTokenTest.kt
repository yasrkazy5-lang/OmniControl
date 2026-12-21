package com.omnicontrol.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BearerTokenTest {
    private val token = "aB3dE6gH9jK2mN5pQ8sT1vW4yZ7cF0hJ3lO6rU9x"

    @Test
    fun `authorization header keeps only the bearer prefix and the token`() {
        assertEquals("Bearer $token", BearerTokenRules.headerValue(token))
        assertEquals("Bearer $token", BearerTokenRules.headerValue("  $token  "))
    }

    @Test
    fun `a real base64url token is well formed`() {
        assertTrue(BearerTokenRules.isWellFormed(token))
        assertTrue(BearerTokenRules.isWellFormed("A".repeat(43)))
    }

    @Test
    fun `short or space bearing tokens are rejected`() {
        assertFalse(BearerTokenRules.isWellFormed("short"))
        assertFalse(BearerTokenRules.isWellFormed("abc def ghi jkl mno pqr stu vwx yz0 abc"))
        assertFalse(BearerTokenRules.isWellFormed("\"" + "A".repeat(42) + "\""))
        assertFalse(BearerTokenRules.isWellFormed("A".repeat(31)))
    }

    @Test
    fun `expiry treats zero as unknown and a past time as expired`() {
        assertFalse(BearerTokenRules.isExpired(0L, 1_000L))
        assertFalse(BearerTokenRules.isExpired(2_000L, 1_000L))
        assertTrue(BearerTokenRules.isExpired(1_000L, 1_000L))
        assertTrue(BearerTokenRules.isExpired(999L, 1_000L))
    }

    @Test
    fun `preview never reveals the whole token`() {
        val shown = BearerTokenRules.preview(token)
        assertEquals("••••" + token.takeLast(4), shown)
        assertFalse(shown.contains(token))
        assertEquals("••••", BearerTokenRules.preview("abc"))
    }
}
