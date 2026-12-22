package com.omnicontrol.mcp

import android.annotation.SuppressLint
import android.content.Context

/**
 * One TaskManager for the whole process. The MCP service and the Compose
 * screens must see the same running tasks, so neither creates its own copy.
 */
// Holds only a TaskManager built from the application context, so it cannot
// leak an Activity.
@SuppressLint("StaticFieldLeak")
object TaskRuntime {
    @Volatile private var instance: TaskManager? = null

    fun get(context: Context): TaskManager =
        instance ?: synchronized(this) {
            instance ?: TaskManager(context.applicationContext).also { instance = it }
        }
}
