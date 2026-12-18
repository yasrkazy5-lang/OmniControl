package com.omnicontrol.mcp

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import com.omnicontrol.MainActivity
import com.omnicontrol.R

/** Notification channels and the high-priority authorization prompt. */
object RelayNotifications {
    const val CHANNEL_RUNTIME = "omnicontrol_runtime"
    const val CHANNEL_AUTH = "omnicontrol_auth"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_RUNTIME, "OmniControl runtime", NotificationManager.IMPORTANCE_LOW)
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_AUTH, "Connection approvals", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Requests from AI clients to connect to this device"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
    }

    fun notificationId(requestId: String): Int = 5000 + ((requestId.hashCode() and 0x3FFFFFFF) % 100000)

    private fun canNotify(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun showAuthRequest(context: Context, request: PendingAuthRequest) {
        if (!canNotify(context)) return
        ensureChannels(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val requestId = request.id

        val approveIntent = PendingIntent.getBroadcast(
            context,
            notificationId(requestId) * 2,
            Intent(context, AuthActionReceiver::class.java)
                .setAction(AuthActionReceiver.ACTION_APPROVE)
                .putExtra(AuthActionReceiver.EXTRA_REQUEST_ID, requestId)
                .setPackage(context.packageName),
            flags
        )
        val denyIntent = PendingIntent.getBroadcast(
            context,
            notificationId(requestId) * 2 + 1,
            Intent(context, AuthActionReceiver::class.java)
                .setAction(AuthActionReceiver.ACTION_DENY)
                .putExtra(AuthActionReceiver.EXTRA_REQUEST_ID, requestId)
                .setPackage(context.packageName),
            flags
        )
        val openIntent = PendingIntent.getActivity(
            context,
            notificationId(requestId) * 2 + 2,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("focus_request_id", requestId),
            flags
        )

        val approveIcon = Icon.createWithResource(context, R.drawable.ic_omnicontrol)
        val denyIcon = Icon.createWithResource(context, android.R.drawable.ic_menu_close_clear_cancel)
        val text = "Tap to review the request. Match code ${request.verificationCode} with the browser page."

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_AUTH)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context).setPriority(Notification.PRIORITY_HIGH)
        }
        val notification = builder
            .setSmallIcon(R.drawable.ic_omnicontrol)
            .setContentTitle("${request.clientName} wants to connect")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openIntent)
            .setAutoCancel(false)
            .setOngoing(false)
            .setCategory(Notification.CATEGORY_CALL)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(Notification.Action.Builder(approveIcon, "Approve", approveIntent).build())
            .addAction(Notification.Action.Builder(denyIcon, "Deny", denyIntent).build())
            .build()
        runCatching { manager.notify(notificationId(requestId), notification) }
    }

    fun cancel(context: Context, requestId: String) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { manager.cancel(notificationId(requestId)) }
    }

}
