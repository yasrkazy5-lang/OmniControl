package com.omnicontrol.engine

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The streamed channel must never run half a command. These tests feed the
 * parser the same way a network does: in small, uneven pieces.
 */
class StreamingActionParserTest {
    private fun command(id: String, kind: String = "tap"): String =
        JSONObject()
            .put("commandId", id)
            .put("kind", kind)
            .put("params", JSONObject().put("x", "0.5").put("y", "0.5"))
            .toString()

    @Test
    fun `a command is emitted as soon as its closing brace arrives`() {
        val parser = StreamingActionParser()
        val text = command("c1")
        val cut = text.length - 3
        val first = parser.feed(text.substring(0, cut))
        assertEquals(0, first.commands.size)
        assertTrue("the tail must stay buffered", parser.pendingBytes() > 0)

        val second = parser.feed(text.substring(cut))
        assertEquals(1, second.commands.size)
        assertEquals("c1", StreamingActionParser.commandIdOf(second.commands[0]))
        assertEquals(0, parser.pendingBytes())
    }

    @Test
    fun `two commands in one chunk are both emitted, in order`() {
        val parser = StreamingActionParser()
        val outcome = parser.feed(command("c1") + command("c2"))
        assertEquals(listOf("c1", "c2"), outcome.commands.map { StreamingActionParser.commandIdOf(it) })
        assertTrue(outcome.errors.isEmpty())
    }

    @Test
    fun `newline separated commands work like JSON lines`() {
        val parser = StreamingActionParser()
        val outcome = parser.feed(command("c1") + "\n\n" + command("c2") + "\n")
        assertEquals(2, outcome.commands.size)
        assertEquals(0, parser.pendingBytes())
    }

    @Test
    fun `a replayed command id is reported and never emitted twice`() {
        val parser = StreamingActionParser()
        parser.feed(command("c1"))
        val repeated = parser.feed(command("c1"))
        assertEquals(0, repeated.commands.size)
        assertEquals(listOf("c1"), repeated.duplicates)
    }

    @Test
    fun `braces inside text values do not end the command early`() {
        val parser = StreamingActionParser()
        val text = JSONObject()
            .put("commandId", "c1")
            .put("kind", "type_text")
            .put("params", JSONObject().put("text", "a}b{c\"d"))
            .toString()
        val outcome = parser.feed(text)
        assertEquals(1, outcome.commands.size)
        assertEquals(
            "a}b{c\"d",
            outcome.commands[0].getJSONObject("params").getString("text")
        )
    }

    @Test
    fun `broken JSON is dropped with an error and stays out of execution`() {
        val parser = StreamingActionParser()
        val outcome = parser.feed("{\"commandId\":\"c1\",\"kind\":},")
        assertEquals(0, outcome.commands.size)
        assertTrue(outcome.errors.isNotEmpty())
    }

    @Test
    fun `plain text is dropped instead of guessed`() {
        val parser = StreamingActionParser()
        val outcome = parser.feed("tap(element_3)\n" + command("c2"))
        assertEquals(1, outcome.commands.size)
        assertEquals("c2", StreamingActionParser.commandIdOf(outcome.commands[0]))
        assertTrue(outcome.errors.any { it.contains("Not a JSON command") })
    }

    @Test
    fun `an oversized buffer is cleared instead of growing`() {
        val parser = StreamingActionParser(maxBufferBytes = 64)
        val outcome = parser.feed("{\"kind\":\"" + "x".repeat(200))
        assertEquals(0, outcome.commands.size)
        assertTrue(outcome.errors.isNotEmpty())
        assertEquals(0, parser.pendingBytes())
    }
}
