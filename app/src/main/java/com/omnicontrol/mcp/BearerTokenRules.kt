package com.omnicontrol.mcp

/**
 * Pure rules for the optional copy-paste bearer token. They contain no Android
 * dependency, so the JVM tests check the exact header format, the accepted
 * alphabet and the expiry maths.
 */
object BearerTokenRules {
    /** The relay issues 256-bit base64url tokens; 32 is a safe lower bound. */
    const val MIN_TOKEN_LENGTH = 32

    /** The exact header value a client must send. No quotes and no extra spaces. */
    fun headerValue(token: String): String = "Bearer " + token.trim()

    /** A token is acceptable when it is long enough and has no separators. */
    fun isWellFormed(token: String): Boolean {
        if (token.length < MIN_TOKEN_LENGTH) return false
        return token.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' || it == '~' }
    }

    /** Zero means "no known expiry"; only a past time counts as expired. */
    fun isExpired(expiresAt: Long, now: Long): Boolean = expiresAt in 1..now

    /** Non-secret hint for the UI: only the last four characters are shown. */
    fun preview(token: String): String =
        if (token.length <= 4) "••••" else "••••" + token.takeLast(4)
}
