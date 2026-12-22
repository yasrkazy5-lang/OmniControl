package com.omnicontrol.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionPreviewTest {
    private fun step(
        kind: String,
        params: Map<String, String> = emptyMap(),
        id: String = kind
    ) = TaskStep(id = id, kind = kind, params = params)

    private fun task(vararg steps: TaskStep) =
        TaskDefinition(taskId = "task-1", title = "Send a reply", steps = steps.toList())

    @Test
    fun `preview lists every step with readable text`() {
        val preview = ActionPreviewBuilder.build(
            task(
                step("launch_app", mapOf("packageName" to "com.example.chat")),
                step("tap_element", mapOf("elementId" to "n42")),
                step("type_text", mapOf("text" to "hello there", "submit" to "true"))
            )
        )
        assertEquals(3, preview.steps.size)
        assertEquals("Open com.example.chat", preview.steps[0].description)
        assertTrue(preview.steps[1].description.contains("n42"))
        assertEquals(listOf("com.example.chat"), preview.targetPackages)
        assertTrue(preview.hasSensitiveSteps)
    }

    @Test
    fun `preview never exposes typed text`() {
        val preview = ActionPreviewBuilder.build(
            task(step("type_text", mapOf("text" to "my secret message")))
        )
        assertFalse(preview.toJson().toString().contains("my secret message"))
        assertTrue(preview.toJson().toString().contains("17 characters"))
    }

    @Test
    fun `fingerprint changes when the plan changes`() {
        val first = ActionPreviewBuilder.build(task(step("back")))
        val second = ActionPreviewBuilder.build(task(step("home")))
        assertNotEquals(first.fingerprint(), second.fingerprint())
        assertEquals(first.fingerprint(), ActionPreviewBuilder.build(task(step("back"))).fingerprint())
    }

    @Test
    fun `approval is bound to the exact plan`() {
        val preview = ActionPreviewBuilder.build(task(step("back")))
        val approval = PreviewApproval.grant(preview, now = 1_000)
        assertTrue(approval.isValidFor(preview, now = 2_000))

        val changed = ActionPreviewBuilder.build(task(step("home")))
        assertFalse(approval.isValidFor(changed, now = 2_000))
    }

    @Test
    fun `approval expires`() {
        val preview = ActionPreviewBuilder.build(task(step("back")))
        val approval = PreviewApproval.grant(preview, now = 0, ttlMs = 5_000)
        assertFalse(approval.isValidFor(preview, now = 5_001))
    }

    @Test
    fun `multi-step sensitive plan is flagged`() {
        val preview = ActionPreviewBuilder.build(
            task(
                step("back"),
                step("tap", mapOf("x" to "0.5", "y" to "0.5", "sensitive" to "true"))
            )
        )
        assertTrue(preview.hasSensitiveSteps)
        assertTrue(preview.steps[1].sensitive)
    }
}
