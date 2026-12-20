package com.omnicontrol.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenUnderstandingTest {
    private fun element(
        id: String,
        text: String = "",
        clickable: Boolean = false,
        editable: Boolean = false,
        password: Boolean = false,
        focused: Boolean = false,
        scrollable: Boolean = false,
        className: String = "android.widget.TextView",
        left: Int = 0,
        top: Int = 0
    ) = UiElement(
        id = id,
        text = text,
        className = className,
        packageName = "com.example.shop",
        left = left,
        top = top,
        right = left + 200,
        bottom = top + 60,
        clickable = clickable,
        editable = editable,
        password = password,
        focused = focused,
        scrollable = scrollable
    )

    private fun snapshot(
        vararg elements: UiElement,
        packageName: String = "com.example.shop",
        windows: List<WindowInfo> = listOf(WindowInfo(1, packageName, "Shop", "MainActivity", isActive = true))
    ) = ScreenSnapshot(
        width = 1080,
        height = 2400,
        packageName = packageName,
        windowTitle = "Shop",
        elements = elements.toList(),
        windows = windows
    )

    @Test
    fun `a form is detected with its field and primary action`() {
        val insight = ScreenUnderstanding.analyze(
            snapshot(
                element("1:0", "Checkout", top = 100),
                element("1:1", "Email", editable = true, left = 40, top = 400),
                element("1:2", "Continue", clickable = true, left = 40, top = 900),
                element("1:3", "Cancel", clickable = true, left = 400, top = 900)
            )
        )
        assertEquals(ScreenKind.FORM, insight.kind)
        assertEquals("Checkout", insight.title)
        assertEquals(1, insight.inputs.size)
        assertEquals("1:1", insight.inputs.first().elementId)
        assertTrue(insight.actions.any { it.label == "Continue" && it.role == "primary" })
        assertTrue(insight.actions.any { it.label == "Cancel" && it.role == "navigation" })
        assertTrue(insight.suggestions.any { it.contains("Continue") })
        assertTrue(insight.confidence >= 70)
    }

    @Test
    fun `a permission dialog is reported with its risk`() {
        val insight = ScreenUnderstanding.analyze(
            snapshot(
                element("7:0", "Allow OmniControl to record the screen?", left = 100, top = 800),
                element("7:1", "Allow", clickable = true, left = 100, top = 1200),
                element("7:2", "Deny", clickable = true, left = 500, top = 1200),
                packageName = "com.android.systemui",
                windows = listOf(
                    WindowInfo(1, "com.example.shop", "Shop", "MainActivity", isActive = true),
                    WindowInfo(7, "com.android.systemui", "Permission", "Dialog", isDialog = true)
                )
            )
        )
        assertEquals(ScreenKind.PERMISSION, insight.kind)
        assertEquals(1, insight.dialogs.size)
        assertTrue(insight.risks.any { it.contains("dialog") })
        assertTrue(insight.suggestions.any { it.contains("Review the dialog") })
    }

    @Test
    fun `a password screen is marked locked and leaks no text`() {
        val insight = ScreenUnderstanding.analyze(
            snapshot(
                element("1:0", "Sign in", top = 80),
                element("1:1", "secret", editable = true, password = true, focused = true, left = 40, top = 600),
                element("1:2", "Unlock", clickable = true, left = 40, top = 900)
            )
        )
        assertEquals(ScreenKind.LOCKED, insight.kind)
        assertTrue(insight.risks.any { it.contains("password") })
        assertTrue(insight.suggestions.any { it.contains("unlock") })
        assertFalse(insight.toJson().toString().contains("secret"))
        assertEquals("password field", insight.inputs.first().label)
    }

    @Test
    fun `a list screen suggests scrolling`() {
        val insight = ScreenUnderstanding.analyze(
            snapshot(
                element("1:0", "Inbox", top = 60),
                element("1:1", "Message one", clickable = true, top = 300),
                element("1:2", "", scrollable = true, className = "androidx.recyclerview.widget.RecyclerView", top = 200)
            )
        )
        assertEquals(ScreenKind.LIST, insight.kind)
        assertTrue(insight.suggestions.any { it.contains("Scroll") })
    }

    @Test
    fun `sensitive and destructive labels are classified`() {
        assertEquals("sensitive", ScreenUnderstanding.roleFor("Send message"))
        assertEquals("destructive", ScreenUnderstanding.roleFor("Delete account"))
        assertEquals("primary", ScreenUnderstanding.roleFor("Save"))
        assertEquals("navigation", ScreenUnderstanding.roleFor("Not now"))
        assertEquals("action", ScreenUnderstanding.roleFor("Blue shirt"))
        assertTrue(ScreenUnderstanding.isSensitiveLabel("Publish post"))
        assertFalse(ScreenUnderstanding.isSensitiveLabel("Next"))
    }

    @Test
    fun `an empty screen is honest about missing data`() {
        val insight = ScreenUnderstanding.analyze(snapshot())
        assertEquals(ScreenKind.EMPTY, insight.kind)
        assertEquals(0, insight.confidence)
        assertTrue(insight.suggestions.any { it.contains("screenshot") })
    }

    @Test
    fun `json carries every field the client reads`() {
        val json = ScreenUnderstanding.analyze(
            snapshot(element("1:0", "Home", clickable = true))
        ).toJson()
        listOf(
            "appPackage", "appName", "title", "kind", "summary", "dialogs", "actions",
            "inputs", "risks", "suggestions", "elementCount", "confidence", "fingerprint"
        ).forEach { assertTrue("missing $it", json.has(it)) }
    }
}
