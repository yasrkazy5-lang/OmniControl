package com.omnicontrol.engine

/**
 * Pure text/key logic for the keyboard engine.
 *
 * The accessibility service applies the results with ACTION_SET_TEXT (atomic,
 * no lost characters) and falls back to clipboard paste for fields that ignore
 * SET_TEXT. No text is ever logged; [redact] is used in status messages.
 */
enum class KeyCommand {
    SUBMIT,        // Enter / IME action
    DELETE_LAST,   // Backspace / Delete (no cursor access: deletes the tail)
    NEXT_FIELD,    // Tab
    GLOBAL_BACK,   // Escape
    INSERT_SPACE
}

object TextEngine {
    const val MAX_LENGTH = 4000
    const val CHUNK_SIZE = 600

    val supportedKeys = listOf("ENTER", "BACKSPACE", "DELETE", "TAB", "ESCAPE", "SPACE")

    fun normalizeKey(raw: String): String? {
        val key = raw.trim().uppercase()
        return when (key) {
            "ENTER", "RETURN", "SUBMIT" -> "ENTER"
            "BACKSPACE", "DEL_BACK" -> "BACKSPACE"
            "DELETE", "DEL" -> "DELETE"
            "TAB" -> "TAB"
            "ESC", "ESCAPE" -> "ESCAPE"
            "SPACE" -> "SPACE"
            else -> null
        }
    }

    fun commandFor(key: String): KeyCommand? = when (normalizeKey(key)) {
        "ENTER" -> KeyCommand.SUBMIT
        "BACKSPACE", "DELETE" -> KeyCommand.DELETE_LAST
        "TAB" -> KeyCommand.NEXT_FIELD
        "ESCAPE" -> KeyCommand.GLOBAL_BACK
        "SPACE" -> KeyCommand.INSERT_SPACE
        else -> null
    }

    /** New text after a DELETE_LAST command, or null when the field is empty. */
    fun deleteLast(current: String): String? {
        if (current.isEmpty()) return null
        val end = if (current.length >= 2 && Character.isLowSurrogate(current[current.length - 1]) &&
            Character.isHighSurrogate(current[current.length - 2])
        ) current.length - 2 else current.length - 1
        return current.substring(0, end)
    }

    /** Cuts [text] into chunks that never split a surrogate pair. */
    fun chunk(text: String, chunkSize: Int = CHUNK_SIZE): List<String> {
        if (text.isEmpty()) return emptyList()
        val size = chunkSize.coerceIn(1, 2000)
        val chunks = mutableListOf<String>()
        var index = 0
        while (index < text.length) {
            var end = (index + size).coerceAtMost(text.length)
            if (end < text.length && Character.isLowSurrogate(text[end]) && Character.isHighSurrogate(text[end - 1])) {
                end -= 1
            }
            if (end == index) end = (index + 1).coerceAtMost(text.length)
            chunks.add(text.substring(index, end))
            index = end
        }
        return chunks
    }

    fun displayLength(text: String): Int = text.codePointCount(0, text.length)

    /** Cursor is assumed at the end after a full-field set. */
    fun append(current: String, addition: String, replace: Boolean): String {
        val base = if (replace) "" else current
        return (base + addition).take(MAX_LENGTH)
    }

    fun redact(text: String, secret: Boolean): String = if (secret) "••••" else text

    /** True when the text contains characters outside Basic Latin (Arabic etc.). */
    fun needsUnicodePath(text: String): Boolean = text.any { it.code > 0x7E }
}
