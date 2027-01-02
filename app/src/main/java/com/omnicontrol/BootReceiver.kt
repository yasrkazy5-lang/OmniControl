package com.omnicontrol

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.omnicontrol.mcp.McpRelayService
import com.omnicontrol.mcp.McpServerService

/**
 * Restarts the relay after a phone reboot or app update. The device identity
 * and credential are persisted in Keystore-backed storage, so the same device
 * reconnects to the same Durable Object and picks up pending authorization
 * requests on open.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                runCatching { context.startForegroundService(Intent(context, McpServerService::class.java)) }
                runCatching { context.startForegroundService(Intent(context, McpRelayService::class.java)) }
            }
        }
    }
}
