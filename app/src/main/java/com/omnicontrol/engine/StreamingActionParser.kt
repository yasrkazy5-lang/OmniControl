package com.omnicontrol.engine

import org.json.JSONObject

/** What one `feed` call produced. Only complete commands are ever returned. */
data class StreamParseOutcome(
    val commands: List<JSONObject> = emptyList(),
    val duplicates: List<String> = emptyList(),
    val errors: List<String> = emptyList()
)

/**
 * Parses a streamed command channel that arrives in pieces.
 *
 * The client sends each command as one JSON object; the objects can arrive in
 * any chunk size, alone, concatenated, or split in the middle of a key. The
 * parser keeps the unfinished tail in a buffer and returns a command the
 * instant its closing brace arrives, so the phone can start that action while
 * the rest of the message is still arriving.
 *
 * Rules it enforces:
 *  - incomplete JSON is never emitted and never executed;
 *  - a command with a repeated `commandId` is reported as a duplicate and not
 *    emitted again, so a retried or replayed chunk cannot run an action twice;
 *  - text that is not a JSON object (for example `tap(element_3)`) is dropped
 *    with a clear error instead of being guessed;
 *  - the buffer is bounded, so a broken stream cannot grow without limit.
 *
 * Android-free, so `StreamingActionParserTest` runs on the JVM.
 */
class StreamingActionParser(private val maxBufferBytes: Int = 262_144) {
    private val buffer = StringBuilder()
    private val seenCommandIds = LinkedHashSet<String>()

    fun pendingBytes(): Int = buffer.length

    fun pendingText(): String = buffer.toString()

    fun acceptedIds(): Set<String> = LinkedHashSet(seenCommandIds)

    fun reset() {
        buffer.setLength(0)
        seenCommandIds.clear()
    }

    fun feed(chunk: String): StreamParseOutcome {
        if (chunk.isNotEmpty()) buffer.append(chunk)
        if (buffer.length > maxBufferBytes) {
            val dropped = buffer.length
            buffer.setLength(0)
            return StreamParseOutcome(
                errors = listOf("Stream buffer above $maxBufferBytes bytes ($dropped). Pending text dropped.")
            )
        }
        val commands = ArrayList<JSONObject>()
        val duplicates = ArrayList<String>()
        val errors = ArrayList<String>()
        var guard = 0
        while (guard++ < 1000) {
            dropSeparators()
            if (buffer.isEmpty()) break
            if (buffer[0] != '{') {
                val junkEnd = nextOpenBrace()
                val junk = if (junkEnd < 0) buffer.toString() else buffer.substring(0, junkEnd)
                if (junkEnd < 0) {
                    // Nothing usable yet: maybe the rest of this token arrives next.
                    if (junk.length >= maxBufferBytes) buffer.setLength(0)
                    break
                }
                buffer.delete(0, junkEnd)
                errors.add("Not a JSON command, dropped: " + junk.trim().take(80))
                continue
            }
            val end = objectEnd()
            if (end < 0) break // wait for more bytes: incomplete JSON
            val text = buffer.substring(0, end + 1)
            buffer.delete(0, end + 1)
            val json = runCatching { JSONObject(text) }.getOrNull()
            if (json == null) {
                errors.add("Invalid JSON command dropped: " + text.take(80))
                continue
            }
            val commandId = commandIdOf(json)
            if (commandId.isNotBlank() && !seenCommandIds.add(commandId)) {
                duplicates.add(commandId)
                continue
            }
            commands.add(json)
        }
        return StreamParseOutcome(commands, duplicates, errors)
    }

    private fun dropSeparators() {
        var cut = 0
        while (cut < buffer.length && (buffer[cut].isWhitespace() || buffer[cut] == ',')) cut++
        if (cut > 0) buffer.delete(0, cut)
    }

    private fun nextOpenBrace(): Int = buffer.indexOf("{")

    /** Index of the `}` that closes the object at 0, or -1 when it is incomplete. */
    private fun objectEnd(): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (index in buffer.indices) {
            val c = buffer[index]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return index
                }
            }
        }
        return -1
    }

    companion object {
        fun commandIdOf(json: JSONObject): String =
            json.optString("commandId").ifBlank { json.optString("id") }.trim().take(80)
    }
}
