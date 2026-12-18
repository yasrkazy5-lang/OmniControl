package com.omnicontrol

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build

fun Service.showOngoingControlNotification(id: Int, title: String, text: String) {
    val channelId = "omnicontrol_runtime"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(channelId, "OmniControl runtime", NotificationManager.IMPORTANCE_LOW)
        )
    }
    val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Notification.Builder(this, channelId)
    } else {
        @Suppress("DEPRECATION")
        Notification.Builder(this)
    }.setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
        .setContentTitle(title)
        .setContentText(text)
        .setOngoing(true)
        .setCategory(Notification.CATEGORY_SERVICE)
        .build()

    if (Build.VERSION.SDK_INT >= 34) {
        startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    } else {
        startForeground(id, notification)
    }
}
