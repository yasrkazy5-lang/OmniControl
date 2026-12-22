package com.omnicontrol.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenModelTest {
    private fun snapshot(vararg elements: UiElement) = ScreenSnapshot(
        width = 1080,
        height = 2400,
        packageName = "com.example.game",
        windowTitle = "Game",
        capturedAt = 1000L,
        elements = elements.toList(),
        windows = listOf(WindowInfo(1, "com.example.game", "Game", "MainActivity", isActive = true))
    )

    private fun element(
        id: String,
        text: String = "",
        clickable: Boolean = false,
        editable: Boolean = false,
        password: Boolean = false,
        focused: Boolean = false,
        left: Int = 0,
        top: Int = 0
    ) = UiElement(
        id = id,
        text = text,
        className = "android.widget.TextView",
        packageName = "com.example.game",
        left = left,
        top = top,
        right = left + 100,
        bottom = top + 50,
        clickable = clickable,
        editable = editable,
        password = password,
        focused = focused
    )

    @Test
    fun `bounds center and json survive a round trip`() {
        val original = snapshot(element("1:0", "Start", clickable = true, left = 20, top = 40))
        val json = original.toJson()
        assertEquals(1080, json.getInt("width"))
        assertEquals(70, json.getJSONArray("elements").getJSONObject(0).getJSONObject("center").getInt("x"))
        assertEquals(65, json.getJSONArray("elements").getJSONObject(0).getJSONObject("center").getInt("y"))
        val parsed = ScreenSnapshot.fromJson(json)
        assertEquals(1, parsed.elements.size)
        assertEquals("Start", parsed.elements[0].text)
        assertEquals(20, parsed.elements[0].left)
        assertTrue(parsed.elements[0].clickable)
    }

    @Test
    fun `fingerprint is stable and changes with content`() {
        val first = snapshot(element("1:0", "A"), element("1:1", "B"))
        val same = snapshot(element("1:0", "A"), element("1:1", "B"))
        val different = snapshot(element("1:0", "A"), element("1:1", "C"))
        assertEquals(first.fingerprint(), same.fingerprint())
        assertFalse(first.fingerprint() == different.fingerprint())
    }

    @Test
    fun `find element prefers clickable match and is case insensitive`() {
        val screen = snapshot(
            element("1:0", "Play now"),
            element("1:1", "PLAY", clickable = true)
        )
        val found = screen.findElement("play", requireClickable = true)
        assertNotNull(found)
        assertEquals("1:1", found!!.id)
        assertNull(screen.findElement("pla", exact = true))
        assertEquals("1:1", screen.findElement("PLAY", exact = true)?.id)
    }

    @Test
    fun `editable field and password detection`() {
        val screen = snapshot(
            element("1:0", "Name", editable = true, focused = true),
            element("1:1", "Password", editable = true, password = true, focused = false)
        )
        assertEquals("1:0", screen.editableField()?.id)
        assertEquals(2, screen.editableCount)
        assertFalse(screen.passwordFieldFocused())
    }

    @Test
    fun `dialogs are reported as popups`() {
        val screen = ScreenSnapshot(
            width = 1080,
            height = 2400,
            packageName = "com.android.systemui",
            elements = listOf(
                UiElement(id = "7:0", text = "Allow OmniControl to record the screen?", windowId = 7)
            ),
            windows = listOf(
                WindowInfo(1, "com.example.app", "App", "MainActivity", isActive = true),
                WindowInfo(7, "com.android.systemui", "Permission", "Dialog", isDialog = true)
            )
        )
        assertEquals(listOf("Allow OmniControl to record the screen?"), screen.popups)
        assertEquals(true, screen.toJson().getJSONArray("popups").length() == 1)
    }
}
