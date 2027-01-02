package com.omnicontrol.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenDiffTest {
    private fun element(text: String, top: Int = 0) = UiElement(
        id = text,
        text = text,
        className = "android.widget.Button",
        left = 0, top = top, right = 100, bottom = top + 40,
        clickable = true
    )

    private fun screen(pkg: String, vararg elements: UiElement) = ScreenSnapshot(
        width = 1080, height = 2400, packageName = pkg, elements = elements.toList()
    )

    @Test
    fun `identical screens are reported unchanged`() {
        val a = screen("app", element("One"), element("Two"))
        val b = screen("app", element("One"), element("Two"))
        val diff = ScreenDiff.compare(a, b)
        assertFalse(diff.changed)
        assertFalse(diff.packageChanged)
        assertEquals(0, diff.elementDelta)
        assertTrue(diff.appeared.isEmpty())
    }

    @Test
    fun `new element is reported with its label`() {
        val before = screen("app", element("One"))
        val after = screen("app", element("One"), element("Continue"))
        val diff = ScreenDiff.compare(before, after)
        assertTrue(diff.changed)
        assertEquals(listOf("Continue"), diff.appeared)
        assertEquals(1, diff.elementDelta)
    }

    @Test
    fun `removed element is reported and package change is flagged`() {
        val before = screen("app", element("One"), element("Two", top = 60))
        val after = screen("other", element("Two", top = 60))
        val diff = ScreenDiff.compare(before, after)
        assertTrue(diff.changed)
        assertTrue(diff.packageChanged)
        assertEquals(listOf("One"), diff.disappeared)
    }

    @Test
    fun `newly visible helper compares labels`() {
        val before = screen("app", element("Home"))
        val after = screen("app", element("Home"), element("Settings"))
        assertTrue(ScreenDiff.newlyVisible(before, after, "sett"))
        assertFalse(ScreenDiff.newlyVisible(before, after, "home"))
        assertTrue(ScreenDiff.disappeared(before, screen("app"), "home"))
    }

    @Test
    fun `null snapshots count as a change`() {
        val diff = ScreenDiff.compare(null, screen("app"))
        assertTrue(diff.changed)
        assertEquals("", diff.fingerprintBefore)
    }
}
