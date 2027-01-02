package com.omnicontrol.mcp

import com.omnicontrol.engine.StreamingActionParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Session state must survive between calls, so a split command still runs once. */
class CommandStreamsTest {
    @Test
    fun `a session keeps its unfinished tail between calls`() {
        val streams = CommandStreams()
        val session = streams.openOrGet("", "open instagram", 3)
        val first = session.parser.feed("{\"commandId\":\"c1\",\"kind\":\"tap\",\"params\":{\"x\":")
        assertEquals(0, first.commands.size)
        val same = streams.openOrGet(session.id, "", 3)
        assertEquals(session.id, same.id)
        val second = same.parser.feed("0.5,\"y\":0.5}}")
        assertEquals(1, second.commands.size)
        assertEquals("c1", StreamingActionParser.commandIdOf(second.commands[0]))
    }

    @Test
    fun `a replayed chunk does not start a second run`() {
        val streams = CommandStreams()
        val session = streams.openOrGet("s1", "likes", 5)
        val text = "{\"commandId\":\"c1\",\"kind\":\"tap\",\"params\":{\"x\":0.5,\"y\":0.5}}"
        assertEquals(1, session.parser.feed(text).commands.size)
        val replay = session.parser.feed(text)
        assertEquals(0, replay.commands.size)
        assertEquals(listOf("c1"), replay.duplicates)
    }

    @Test
    fun `cancel drops the pending text`() {
        val streams = CommandStreams()
        val session = streams.openOrGet("s2", "", 5)
        session.parser.feed("{\"commandId\":\"c1\",\"kind\":\"ta")
        assertTrue(session.parser.pendingBytes() > 0)
        session.parser.reset()
        assertEquals(0, session.parser.pendingBytes())
        assertTrue(session.parser.feed("{\"commandId\":\"c1\",\"kind\":\"tap\"}").commands.isNotEmpty())
    }

    @Test
    fun `idle sessions are pruned`() {
        val streams = CommandStreams(maxSessions = 2)
        val a = streams.openOrGet("a", "", 5, now = 1_000L)
        streams.openOrGet("b", "", 5, now = 1_000L)
        streams.openOrGet("c", "", 5, now = 1_000L)
        assertEquals(2, streams.all().size)
        assertNull(streams.get("a"))
        assertNotNull(a.id)
        streams.prune(now = 1_000L + 16 * 60_000L)
        assertEquals(0, streams.all().size)
    }
}
