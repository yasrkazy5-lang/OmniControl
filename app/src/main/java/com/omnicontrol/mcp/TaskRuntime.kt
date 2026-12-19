package com.omnicontrol.mcp

import android.content.Context

/**
 * One TaskManager for the whole process. The MCP service and the Compose
 * screens must see the same running tasks, so neither creates its own copy.
 */
object TaskRuntime {
    @Volatile private var instance: TaskManager? = null

    fun get(context: Context): TaskManager =
        instance ?: synchronized(this) {
            instance ?: TaskManager(context.applicationContext).also { instance = it }
        }
}
