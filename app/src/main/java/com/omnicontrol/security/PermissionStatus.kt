package com.omnicontrol.security

import android.content.Context
import android.provider.Settings

object PermissionStatus {
    fun accessibilityEnabled(context: Context): Boolean {
        val expected = context.packageName
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(':').any { it.contains(expected, ignoreCase = true) }
    }

    fun overlayGranted(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun notificationListenerEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        return enabled.contains(context.packageName)
    }
}
