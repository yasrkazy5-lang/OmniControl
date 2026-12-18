package com.omnicontrol.security

import android.content.Context
import android.provider.Settings
import android.net.Uri
import android.os.Build
import android.provider.Settings as SystemSettings

object PermissionStatus {
    fun accessibilityEnabled(context: Context): Boolean {
        val expected = context.packageName
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(':').any { it.contains(expected, ignoreCase = true) }
    }

    fun overlayGranted(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || SystemSettings.canDrawOverlays(context)

    fun notificationListenerEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        return enabled.contains(context.packageName)
    }
}
