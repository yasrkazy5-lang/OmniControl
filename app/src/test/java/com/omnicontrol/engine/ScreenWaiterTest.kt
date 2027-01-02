package com.omnicontrol.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenWaiterTest {
    private var now = 0L
    private val sleeper: (Long) -> Unit = { now += it }
    private val waiter = ScreenWaiter(clock = { now }, sleeper = sleeper)

    private fun screen(vararg labels: String) = ScreenSnapshot(
        width = 1080, height = 2400, packageName = "app",
        elements = labels.map { UiElement(id = it, text = it, left = 0, top = 0, right = 100, bottom = 40) }
    )

    @Test
    fun `returns as soon as the screen changes`() {
        val before = screen("Home")
        val changed = screen("Home", "Settings")
        val started = now
        val result = waiter.awaitChange(before, timeoutMs = 5000) { changed }
        assertTrue(result.satisfied)
        assertTrue(result.elapsedMs < 5000)
        assertEquals(started, now)
    }

    @Test
    fun `times out when the screen never changes`() {
        var polls = 0
        val before = screen("Home")
        val result = waiter.awaitChange(before, timeoutMs = 1000, pollIntervalMs = 100) {
            polls++
            before
        }
        assertFalse(result.satisfied)
        assertTrue(polls >= 5)
        assertTrue(now >= 1000)
    }

    @Test
    fun `waits for an element and stops when it appears`() {
        val result = waiter.awaitElement("Continue", timeoutMs = 4000) {
            if (now >= 300) screen("Continue") else screen("Loading")
        }
        assertTrue(result.satisfied)
        assertTrue(now >= 300)
    }

    @Test
    fun `waits for an element to disappear`() {
        var calls = 0
        val result = waiter.awaitGone("Loading", timeoutMs = 4000) {
            calls++
            if (calls >= 2) screen("Ready") else screen("Loading")
        }
        assertTrue(result.satisfied)
    }

    @Test
    fun `detects changed text in the same element`() {
        val before = ScreenSnapshot(1080, 2400, "app", elements = listOf(UiElement(id = "1", text = "10%")))
        val after = ScreenSnapshot(1080, 2400, "app", elements = listOf(UiElement(id = "1", text = "20%")))
        val result = waiter.awaitChange(before, timeoutMs = 1000) { after }
        assertTrue(result.satisfied)
        assertEquals("screen changed", result.reason)
    }

    @Test
    fun `detects a switch to another app even with identical elements`() {
        val before = ScreenSnapshot(1080, 2400, "app.one", elements = listOf(UiElement(id = "1", text = "Home")))
        val after = ScreenSnapshot(1080, 2400, "app.two", elements = listOf(UiElement(id = "1", text = "Home")))
        val result = waiter.awaitChange(before, timeoutMs = 1000) { after }
        assertTrue(result.satisfied)
        assertTrue(ScreenDiff.compare(before, after).packageChanged)
    }

    @Test
    fun `reports a change from an accessibility event when the tree is identical`() {
        val before = screen("Video")
        var token = 0L
        var polls = 0
        val result = waiter.awaitChange(
            before,
            timeoutMs = 1000,
            changedSignal = { token == 1L }
        ) {
            polls++
            if (polls == 2) token = 1L
            before
        }
        assertTrue(result.satisfied)
        assertTrue(result.changedBySignal)
        assertFalse(ScreenDiff.compare(before, result.snapshot).changed)
    }

    @Test
    fun `a cancelled wait returns at once without a timeout`() {
        val before = screen("Home")
        var polls = 0
        val result = waiter.awaitChange(
            before,
            timeoutMs = 5000,
            cancelled = { polls >= 1 }
        ) {
            polls++
            before
        }
        assertFalse(result.satisfied)
        assertEquals("cancelled", result.reason)
        assertTrue(now < 5000)
    }

    @Test
    fun `element wait can be cancelled`() {
        val result = waiter.awaitElement("Never", timeoutMs = 5000, cancelled = { true }) { screen("Other") }
        assertFalse(result.satisfied)
        assertEquals("cancelled", result.reason)
    }
}
