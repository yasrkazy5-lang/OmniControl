package com.omnicontrol.mcp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Small local persistence for non-secret relay state: pending authorization
 * prompts (so a notification tap or app restart can still show them) and the
 * connection history shown on the dashboard. No credentials or tokens are
 * stored here.
 */
object RelayStore {
    private const val PREFS = "relay_store"
    private const val KEY_PENDING = "pending_requests"
    private const val KEY_HISTORY = "history"
    private const val MAX_HISTORY = 30

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun loadPending(context: Context): List<PendingAuthRequest> {
        val raw = prefs(context).getString(KEY_PENDING, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                PendingAuthRequest(
                    id = item.optString("id"),
                    clientName = item.optString("client_name", "MCP client"),
                    scope = item.optString("scope", "mcp"),
                    verificationCode = item.optString("verification_code", ""),
                    createdAt = item.optLong("created_at"),
                    expiresAt = item.optLong("expires_at")
                )
            }.filter { it.id.isNotBlank() && it.expiresAt > System.currentTimeMillis() }
        }.getOrDefault(emptyList())
    }

    fun savePending(context: Context, requests: List<PendingAuthRequest>) {
        val array = JSONArray()
        requests.forEach { request ->
            array.put(
                JSONObject()
                    .put("id", request.id)
                    .put("client_name", request.clientName)
                    .put("scope", request.scope)
                    .put("verification_code", request.verificationCode)
                    .put("created_at", request.createdAt)
                    .put("expires_at", request.expiresAt)
            )
        }
        prefs(context).edit().putString(KEY_PENDING, array.toString()).apply()
    }

    fun loadHistory(context: Context): List<RelayEvent> {
        val raw = prefs(context).getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                RelayEvent(
                    timestamp = item.optLong("timestamp"),
                    title = item.optString("title"),
                    detail = item.optString("detail")
                )
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun addHistory(context: Context, title: String, detail: String) {
        val current = loadHistory(context).toMutableList()
        current.add(0, RelayEvent(System.currentTimeMillis(), title, detail))
        while (current.size > MAX_HISTORY) current.removeAt(current.size - 1)
        val array = JSONArray()
        current.forEach { event ->
            array.put(
                JSONObject()
                    .put("timestamp", event.timestamp)
                    .put("title", event.title)
                    .put("detail", event.detail)
            )
        }
        prefs(context).edit().putString(KEY_HISTORY, array.toString()).apply()
    }
}
