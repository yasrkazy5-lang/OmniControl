package com.omnicontrol.routines

import com.omnicontrol.engine.TaskStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutineEditingTest {
    private fun step(kind: String, params: Map<String, String> = emptyMap()) =
        TaskStep(id = "", kind = kind, params = params)

    private val base = RoutineEditing.renumber(
        listOf(step("home"), step("wait", mapOf("ms" to "200")), step("back"))
    )

    @Test
    fun `add appends a step and renumbers ids`() {
        val result = RoutineEditing.add(base, step("snapshot"))
        assertEquals(4, result.size)
        assertEquals(listOf("s1", "s2", "s3", "s4"), result.map { it.id })
        assertEquals("snapshot", result.last().kind)
    }

    @Test
    fun `update replaces one step and keeps the order`() {
        val result = RoutineEditing.update(base, 1, step("wait", mapOf("ms" to "900")))
        assertEquals(3, result.size)
        assertEquals("900", result[1].param("ms"))
        assertEquals("home", result[0].kind)
        assertEquals("back", result[2].kind)
    }

    @Test
    fun `remove drops the step and renumbers`() {
        val result = RoutineEditing.remove(base, 0)
        assertEquals(listOf("wait", "back"), result.map { it.kind })
        assertEquals(listOf("s1", "s2"), result.map { it.id })
    }

    @Test
    fun `move up and down swap neighbours and stop at the edges`() {
        val down = RoutineEditing.moveDown(base, 0)
        assertEquals(listOf("wait", "home", "back"), down.map { it.kind })
        val up = RoutineEditing.moveUp(down, 2)
        assertEquals(listOf("wait", "back", "home"), up.map { it.kind })
        assertEquals(base.map { it.kind }, RoutineEditing.moveUp(base, 0).map { it.kind })
        assertEquals(base.map { it.kind }, RoutineEditing.moveDown(base, base.lastIndex).map { it.kind })
    }

    @Test
    fun `invalid indexes leave the list unchanged`() {
        assertEquals(base, RoutineEditing.remove(base, 9))
        assertEquals(base, RoutineEditing.update(base, -1, step("home")))
        assertEquals(base, RoutineEditing.move(base, 0, 9))
    }

    @Test
    fun `validation blocks a routine with a broken step`() {
        val missingText = listOf(step("type_text"))
        val missingLabel = listOf(step("tap_element"))
        val badPackage = listOf(step("launch_app", mapOf("packageName" to "not a package")))
        assertTrue(RoutineEditing.validate("Good", missingText).isNotEmpty())
        assertTrue(RoutineEditing.validate("Good", missingLabel).isNotEmpty())
        assertTrue(RoutineEditing.validate("Good", badPackage).isNotEmpty())
        assertFalse(RoutineEditing.validate("Good", base).isNotEmpty())
        assertTrue(RoutineEditing.validate("", base).isNotEmpty())
    }

    @Test
    fun `duplicate step ids are rejected`() {
        val duplicate = listOf(
            TaskStep(id = "s1", kind = "home"),
            TaskStep(id = "s1", kind = "back")
        )
        assertTrue(RoutineEditing.validate("Good", duplicate).any { it.contains("unique") })
    }

    @Test
    fun `understand_screen is a supported routine step`() {
        assertTrue("understand_screen" in RoutineValidator.supportedKinds)
        assertEquals("Understand the screen", summary(step("understand_screen")))
    }

    private fun summary(step: TaskStep): String =
        com.omnicontrol.engine.ActionPreviewBuilder
            .build(com.omnicontrol.engine.TaskDefinition("e", "", listOf(step)))
            .steps.first().description
}
