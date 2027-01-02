package com.omnicontrol.routines

import com.omnicontrol.engine.TaskStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RoutinesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun store() = FileRoutineStore(File(folder.root, "routines.json"))

    private fun routine(
        id: String = "routine-1",
        name: String = "Open chat",
        steps: List<TaskStep> = listOf(TaskStep(id = "s1", kind = "back"))
    ) = Routine(id = id, name = name, steps = steps, createdAt = 1, updatedAt = 1)

    @Test
    fun `validates name and steps`() {
        assertTrue(RoutineValidator.validate("", emptyList()).size >= 2)
        assertTrue(RoutineValidator.validate("ok", listOf(TaskStep("1", "not_a_kind"))).isNotEmpty())
        assertTrue(RoutineValidator.validate("ok", listOf(TaskStep("1", "back"))).isEmpty())
    }

    @Test
    fun `saves lists and deletes routines`() {
        val store = store()
        assertTrue(store.save(routine()))
        assertTrue(store.save(routine(id = "routine-2", name = "Second")))
        assertEquals(2, store.list().size)

        assertTrue(store.delete("routine-1"))
        assertEquals(listOf("routine-2"), store.list().map { it.id })
        assertNull(store.list().firstOrNull { it.id == "routine-1" })
    }

    @Test
    fun `rename keeps one record and persists`() {
        val store = store()
        store.save(routine())
        store.save(routine(name = "Renamed"))
        val saved = store.list()
        assertEquals(1, saved.size)
        assertEquals("Renamed", saved[0].name)

        val reopened = store()
        assertEquals("Renamed", reopened.list()[0].name)
    }

    @Test
    fun `invalid routine is rejected by the store`() {
        assertFalse(store().save(routine(name = "")))
        assertFalse(store().save(routine(steps = emptyList())))
        assertTrue(store().list().isEmpty())
    }

    @Test
    fun `routine becomes a task definition`() {
        val definition = routine().toDefinition("task-9")
        assertEquals("task-9", definition.taskId)
        assertEquals("Open chat", definition.title)
        assertEquals(1, definition.steps.size)
        assertEquals("back", definition.steps[0].kind)
    }

    @Test
    fun `step order is preserved`() {
        val steps = listOf(
            TaskStep("1", "launch_app", mapOf("packageName" to "com.example")),
            TaskStep("2", "wait", mapOf("ms" to "100")),
            TaskStep("3", "back")
        )
        store().save(routine(steps = steps))
        val reopened = store().list().single()
        assertEquals(listOf("launch_app", "wait", "back"), reopened.steps.map { it.kind })
    }

    @Test
    fun `sensitive steps are detected for the preview`() {
        assertTrue(
            RoutineValidator.hasSensitiveSteps(
                listOf(TaskStep("1", "type_text", mapOf("text" to "hi", "submit" to "true")))
            )
        )
        assertFalse(RoutineValidator.hasSensitiveSteps(listOf(TaskStep("1", "back"))))
    }
}
