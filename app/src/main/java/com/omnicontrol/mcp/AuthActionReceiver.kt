package com.omnicontrol.mcp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Handles the Approve / Deny actions on the authorization notification. The
 * decision is sent to the relay service, which calls the authenticated device
 * endpoint (POST /device/{deviceId}/approve).
 */
class AuthActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val requestId = intent.getStringExtra(EXTRA_REQUEST_ID) ?: return
        val decision = if (intent.action == ACTION_APPROVE) "approve" else "deny"
        val serviceIntent = Intent(context, McpRelayService::class.java)
            .setAction(McpRelayService.ACTION_DECISION)
            .putExtra(McpRelayService.EXTRA_REQUEST_ID, requestId)
            .putExtra(McpRelayService.EXTRA_DECISION, decision)
        runCatching { context.startForegroundService(serviceIntent) }
    }

    companion object {
        const val ACTION_APPROVE = "com.omnicontrol.action.AUTH_APPROVE"
        const val ACTION_DENY = "com.omnicontrol.action.AUTH_DENY"
        const val EXTRA_REQUEST_ID = "request_id"
    }
}
