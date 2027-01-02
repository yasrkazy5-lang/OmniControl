package com.omnicontrol.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandLedgerTest {
    @Test
    fun `the same command id returns the first task`() {
        val ledger = CommandLedger()
        assertTrue(ledger.remember("cmd-1", "task-a"))
        assertEquals("task-a", ledger.taskIdFor("cmd-1"))
        // A retry must not create a second task.
        assertFalse(ledger.remember("cmd-1", "task-b"))
        assertEquals("task-a", ledger.taskIdFor("cmd-1"))
    }

    @Test
    fun `blank ids are ignored`() {
        val ledger = CommandLedger()
        assertFalse(ledger.remember("", "task-a"))
        assertNull(ledger.taskIdFor(""))
        assertNull(ledger.taskIdFor("missing"))
    }

    @Test
    fun `the ledger survives a JSON round trip`() {
        val ledger = CommandLedger()
        ledger.remember("cmd-1", "task-a")
        ledger.remember("cmd-2", "task-b")
        val reloaded = CommandLedger.parse(ledger.toJson().toString())
        assertEquals("task-a", reloaded.taskIdFor("cmd-1"))
        assertEquals("task-b", reloaded.taskIdFor("cmd-2"))
        assertEquals(2, reloaded.snapshot().size)
    }

    @Test
    fun `broken stored json starts an empty ledger`() {
        val ledger = CommandLedger.parse("{not json")
        assertTrue(ledger.snapshot().isEmpty())
    }
}
