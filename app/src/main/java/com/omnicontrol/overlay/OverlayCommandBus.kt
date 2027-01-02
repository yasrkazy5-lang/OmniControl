package com.omnicontrol.overlay

import android.content.Context
import android.content.Intent

object OverlayCommandBus {
    const val ACTION_STATUS = "com.omnicontrol.action.TASK_STATUS"
    const val ACTION_POINTER = "com.omnicontrol.action.POINTER"
    const val ACTION_APPROVAL_REQUEST = "com.omnicontrol.action.APPROVAL_REQUEST"
    const val ACTION_CLIENT_IDENTITY = "com.omnicontrol.action.CLIENT_IDENTITY"
    const val ACTION_LANGUAGE = "com.omnicontrol.action.LANGUAGE_CHANGED"

    /** Tells the bubble and the drawing overlay that the owner changed language. */
    fun publishLanguage(context: Context, tag: String) {
        context.sendBroadcast(
            Intent(ACTION_LANGUAGE)
                .setPackage(context.packageName)
                .putExtra("language", tag)
        )
    }

    fun publishClientIdentity(context: Context, name: String) {
        context.sendBroadcast(
            Intent(ACTION_CLIENT_IDENTITY)
                .setPackage(context.packageName)
                .putExtra("clientName", name.take(48))
        )
    }

    fun publishStatus(
        context: Context,
        state: String,
        message: String,
        title: String = "",
        step: Int = 0,
        total: Int = 0,
        percent: Int = -1,
        error: String = ""
    ) {
        context.sendBroadcast(
            Intent(ACTION_STATUS)
                .setPackage(context.packageName)
                .putExtra("state", state.take(40))
                .putExtra("message", message.take(240))
                .putExtra("title", title.take(80))
                .putExtra("step", step)
                .putExtra("total", total)
                .putExtra("percent", percent)
                .putExtra("error", error.take(240))
        )
    }

    fun publishPointer(context: Context, x: Double, y: Double, pressed: Boolean, visible: Boolean = true) {
        context.sendBroadcast(
            Intent(ACTION_POINTER)
                .setPackage(context.packageName)
                .putExtra("x", x.coerceIn(0.0, 1.0))
                .putExtra("y", y.coerceIn(0.0, 1.0))
                .putExtra("pressed", pressed)
                .putExtra("visible", visible)
        )
    }
}
