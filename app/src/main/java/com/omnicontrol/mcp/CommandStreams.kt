package com.omnicontrol.mcp

import com.omnicontrol.engine.StreamingActionParser
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Keeps the live streamed-command sessions of one MCP endpoint.
 *
 * A session holds the unfinished tail of the AI's message and the ids of the
 * runs it already started. That is what makes "run each command as it arrives"
 * safe across many small requests: the parser state survives every call, and a
 * replayed chunk can never start the same action twice.
 *
 * Pure Kotlin so the JVM tests can drive it without Android.
 */
class CommandStreams(private val maxSessions: Int = 8) {

    class Session(
        val id: String,
        var title: String,
        val maxTapsTogether: Int
    ) {
        val parser = StreamingActionParser()
        val taskIds = CopyOnWriteArrayList<String>()
        @Volatile var acceptedCommands: Int = 0
        @Volatile var batchesStarted: Int = 0
        @Volatile var lastUsedAt: Long = System.currentTimeMillis()
        @Volatile var firstCommandAt: Long = 0L
        @Volatile var firstActionStartedAt: Long = 0L

        fun touch(now: Long = System.currentTimeMillis()) {
            lastUsedAt = now
        }

        fun statusJson(): org.json.JSONObject = org.json.JSONObject()
            .put("sessionId", id)
            .put("title", title)
            .put("maxTapsTogether", maxTapsTogether)
            .put("acceptedCommands", acceptedCommands)
            .put("batchesStarted", batchesStarted)
            .put("pendingBytes", parser.pendingBytes())
            .put("taskIds", org.json.JSONArray(taskIds.toList()))
            .put("firstCommandAt", firstCommandAt)
            .put("firstActionStartedAt", firstActionStartedAt)
            .put("timeToFirstActionMs", if (firstCommandAt > 0 && firstActionStartedAt > 0) firstActionStartedAt - firstCommandAt else -1)
    }

    private val sessions = ConcurrentHashMap<String, Session>()

    fun openOrGet(
        sessionId: String,
        title: String,
        maxTapsTogether: Int,
        now: Long = System.currentTimeMillis()
    ): Session {
        val key = sessionId.trim().take(64)
        if (key.isNotBlank()) {
            sessions[key]?.let { existing ->
                if (title.isNotBlank()) existing.title = title.trim().take(200)
                existing.touch(now)
                return existing
            }
            val created = Session(key, title.trim().take(200), maxTapsTogether)
            created.touch(now)
            sessions[key] = created
            prune(now)
            return created
        }
        val created = Session(
            id = "stream-" + UUID.randomUUID().toString().take(8),
            title = title.trim().take(200),
            maxTapsTogether = maxTapsTogether
        )
        created.touch(now)
        sessions[created.id] = created
        prune(now)
        return created
    }

    fun get(sessionId: String): Session? = sessions[sessionId.trim()]

    fun all(): List<Session> = sessions.values.sortedByDescending { it.lastUsedAt }

    /** Drops idle sessions so a long-lived service does not grow forever. */
    fun prune(now: Long = System.currentTimeMillis(), maxIdleMs: Long = 15 * 60_000L) {
        sessions.entries.removeIf { (_, session) -> now - session.lastUsedAt > maxIdleMs }
        if (sessions.size <= maxSessions) return
        sessions.values
            .sortedBy { it.lastUsedAt }
            .take(sessions.size - maxSessions)
            .forEach { sessions.remove(it.id) }
    }
}
