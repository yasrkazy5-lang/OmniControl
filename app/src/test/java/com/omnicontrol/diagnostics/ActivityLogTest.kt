package com.omnicontrol.diagnostics

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ActivityLogTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun log(max: Int = 500) = FileActivityLog(File(folder.root, "activity.json"), maxEntries = max)

    @Test
    fun `records success failure and cancellation`() {
        val log = log()
        log.record("tap", 12, outcome = ActivityOutcome.SUCCESS)
        log.record("tap", 30, outcome = ActivityOutcome.FAILURE, detail = "not completed")
        log.record("task", 300, outcome = ActivityOutcome.CANCELLED, taskId = "task-1")

        val entries = log.list()
        assertEquals(3, entries.size)
        assertEquals(ActivityOutcome.CANCELLED, entries[0].outcome)
        assertEquals("task-1", entries[0].taskId)
        assertEquals(1, log.counts()[ActivityOutcome.FAILURE])
    }

    @Test
    fun `history survives a new instance`() {
        log().record("device_status", 8, outcome = ActivityOutcome.SUCCESS)
        val reopened = log()
        assertEquals(1, reopened.list().size)
        assertEquals("device_status", reopened.list()[0].action)
    }

    @Test
    fun `retention keeps the newest entries only`() {
        val log = log(max = 3)
        repeat(6) { index -> log.record("op$index", 1) }
        val entries = log.list()
        assertEquals(3, entries.size)
        assertEquals("op5", entries[0].action)
        assertEquals("op3", entries[2].action)
    }

    @Test
    fun `typed text is never stored`() {
        val args = JSONObject().put("text", "private message contents 12345").put("submit", true)
        val target = ActivityRedaction.safeTarget("omnicontrol_type_text", args)
        assertFalse(target.contains("private"))
        assertEquals("text field (30 chars)", target)
    }

    @Test
    fun `quoted labels and line breaks are removed from failure details`() {
        val detail = ActivityRedaction.safeFailure("Element 'My private chat' was not found\nretry")
        assertFalse(detail.contains("My private chat"))
        assertFalse(detail.contains("\n"))
        assertTrue(detail.contains("…"))
    }

    @Test
    fun `corrupt storage returns an empty list and still records`() {
        val file = File(folder.root, "activity.json")
        file.writeText("{not json")
        val log = FileActivityLog(file)
        assertTrue(log.list().isEmpty())
        log.record("tap", 1)
        assertEquals(1, log.list().size)
    }

    @Test
    fun `clear deletes history`() {
        val log = log()
        log.record("tap", 1)
        log.clear()
        assertTrue(log.list().isEmpty())
    }
}
