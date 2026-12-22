package com.omnicontrol.mcp

import org.json.JSONObject

/**
 * Remembers which task each client command id already started.
 *
 * A retried MCP request after a reconnect carries the same commandId, so the
 * second request returns the existing task instead of running the plan again.
 * Pure Kotlin so the JVM tests can prove the duplicate rule.
 */
class CommandLedger(initial: Map<String, String> = emptyMap()) {
    private val lock = Any()
    private val ids = LinkedHashMap<String, String>(initial)

    fun taskIdFor(commandId: String): String? {
        if (commandId.isBlank()) return null
        return synchronized(lock) { ids[commandId] }
    }

    /** Returns false when this command id was already accepted. */
    fun remember(commandId: String, taskId: String): Boolean {
        if (commandId.isBlank() || taskId.isBlank()) return false
        return synchronized(lock) {
            if (ids.containsKey(commandId)) false
            else {
                ids[commandId] = taskId
                true
            }
        }
    }

    fun snapshot(): Map<String, String> = synchronized(lock) { LinkedHashMap(ids) }

    fun toJson(): JSONObject {
        val json = JSONObject()
        snapshot().forEach { (key, value) -> json.put(key, value) }
        return json
    }

    companion object {
        fun fromJson(json: JSONObject): CommandLedger {
            val map = LinkedHashMap<String, String>()
            json.keys().forEach { key -> map[key] = json.optString(key) }
            return CommandLedger(map)
        }

        fun parse(text: String): CommandLedger =
            runCatching { fromJson(JSONObject(text)) }.getOrDefault(CommandLedger())
    }
}
