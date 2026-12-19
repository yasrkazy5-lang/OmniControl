package com.omnicontrol

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log

private const val TAG = "OmniControlService"
private const val CHANNEL_ID = "omnicontrol_runtime"

/**
 * Starts a foreground service with a low-importance ongoing notification.
 *
 * [foregroundType] must be one of the types declared in AndroidManifest.xml for
 * the service. Android 14 (API 34) throws SecurityException when the type does
 * not match the manifest declaration, and a missing notification channel makes
 * the notification fail as well, so both are handled here.
 */
fun Service.showOngoingControlNotification(
    id: Int,
    title: String,
    text: String,
    foregroundType: Int? = null
) {
    val notification = buildRuntimeNotification(title, text)
    val type = foregroundType ?: if (Build.VERSION.SDK_INT >= 34) {
        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
    } else {
        0
    }
    try {
        if (Build.VERSION.SDK_INT >= 29 && type != 0) {
            startForeground(id, notification, type)
        } else {
            startForeground(id, notification)
        }
    } catch (error: Exception) {
        // Never let a notification problem kill the app. The caller decides
        // what to do (usually: report the error and stop the service).
        Log.e(TAG, "startForeground failed (type=$type): ${error.message}", error)
        throw error
    }
}

private fun Service.buildRuntimeNotification(title: String, text: String): Notification {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "OmniControl runtime", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }
    val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Notification.Builder(this, CHANNEL_ID)
    } else {
        @Suppress("DEPRECATION")
        Notification.Builder(this)
    }
    return builder.setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
        .setContentTitle(title)
        .setContentText(text)
        .setOngoing(true)
        .setCategory(Notification.CATEGORY_SERVICE)
        .build()
}
