package com.omnicontrol.security

import com.omnicontrol.engine.ActionPreview
import java.util.concurrent.ConcurrentHashMap

/**
 * Plan-bound approvals granted on the phone.
 *
 * A task may start only when its exact plan fingerprint was approved by the
 * phone owner. The fingerprint covers the plan content, so a changed plan is a
 * different plan and needs a new approval. Entries expire, and an approval is
 * consumed at most once by the gate that starts the task.
 *
 * The registry is in memory only: after a restart, a sensitive plan needs a
 * fresh on-phone approval.
 */
object PreviewApprovalRegistry {
    const val DEFAULT_TTL_MS = 120_000L

    private val approvals = ConcurrentHashMap<String, Long>()

    fun grant(
        preview: ActionPreview,
        now: Long = System.currentTimeMillis(),
        ttlMs: Long = DEFAULT_TTL_MS
    ): String {
        val hash = preview.fingerprint()
        approvals[hash] = now + ttlMs.coerceAtLeast(1L)
        prune(now)
        return hash
    }

    fun isValid(planHash: String, now: Long = System.currentTimeMillis()): Boolean {
        if (planHash.isBlank()) return false
        val expiresAt = approvals[planHash] ?: return false
        if (now >= expiresAt) {
            approvals.remove(planHash)
            return false
        }
        return true
    }

    fun revoke(planHash: String) {
        approvals.remove(planHash)
    }

    fun clear() = approvals.clear()

    fun size(): Int = approvals.size

    private fun prune(now: Long) {
        approvals.entries.toList().forEach { (hash, expiresAt) ->
            if (now >= expiresAt) approvals.remove(hash, expiresAt)
        }
    }
}
