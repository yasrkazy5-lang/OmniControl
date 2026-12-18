package com.omnicontrol.security

import android.content.Context
import android.content.Intent
import com.omnicontrol.overlay.FloatingControlService
import com.omnicontrol.overlay.OverlayCommandBus
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object ActionApprovalManager {
    private val pending = ConcurrentHashMap<String, CompletableFuture<Boolean>>()

    fun request(context: Context, description: String, timeoutSeconds: Long = 20): Boolean {
        if (!FloatingControlService.isRunning) return false
        val id = UUID.randomUUID().toString()
        val future = CompletableFuture<Boolean>()
        pending[id] = future
        context.sendBroadcast(
            Intent(OverlayCommandBus.ACTION_APPROVAL_REQUEST)
                .setPackage(context.packageName)
                .putExtra("approvalId", id)
                .putExtra("description", description.take(240))
        )
        return try {
            future.get(timeoutSeconds, TimeUnit.SECONDS)
        } catch (_: Exception) {
            false
        } finally {
            pending.remove(id)
        }
    }

    fun resolve(id: String, approved: Boolean): Boolean {
        return pending.remove(id)?.complete(approved) ?: false
    }
}
