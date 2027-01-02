package com.omnicontrol.mcp

import com.omnicontrol.engine.TaskDefinition
import com.omnicontrol.engine.TaskRun
import com.omnicontrol.engine.TaskStatus
import com.omnicontrol.engine.TaskStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileTaskStateStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun run(taskId: String, status: TaskStatus, completed: Int, updatedAt: Long) = TaskRun(
        definition = TaskDefinition(
            taskId,
            "Task $taskId",
            listOf(TaskStep(id = "s1", kind = "tap"), TaskStep(id = "s2", kind = "back"))
        ),
        status = status,
        completedSteps = completed,
        updatedAt = updatedAt
    )

    @Test
    fun `saves and loads a task through JSON`() {
        val store = FileTaskStateStore(folder.newFile("state.json"))
        store.save(run("t1", TaskStatus.RUNNING, 1, 10))
        val loaded = store.load("t1")
        assertEquals(TaskStatus.RUNNING, loaded?.status)
        assertEquals(1, loaded?.completedSteps)
        assertEquals(2, loaded?.definition?.steps?.size)
    }

    @Test
    fun `lists newest first and removes`() {
        val store = FileTaskStateStore(folder.newFile("state.json"))
        store.save(run("old", TaskStatus.COMPLETED, 2, 10))
        store.save(run("new", TaskStatus.CANCELLED, 0, 20))
        assertEquals(listOf("new", "old"), store.list().map { it.definition.taskId })
        store.remove("new")
        assertEquals(listOf("old"), store.list().map { it.definition.taskId })
        assertNull(store.load("new"))
    }

    @Test
    fun `the approved plan hash survives a save and load`() {
        val store = FileTaskStateStore(folder.newFile("state.json"))
        store.save(run("t1", TaskStatus.RUNNING, 0, 10).apply { approvedPlanHash = "abc123" })
        assertEquals("abc123", store.load("t1")?.approvedPlanHash)
        assertEquals("abc123", store.list().single().approvedPlanHash)
    }

    @Test
    fun `an old saved run without a plan hash loads as empty`() {
        val file = folder.newFile("state.json")
        file.writeText(
            """{"t1":{"definition":{"taskId":"t1","title":"T","steps":[]},"status":"PENDING"}}"""
        )
        val store = FileTaskStateStore(file)
        assertEquals("", store.load("t1")?.approvedPlanHash)
        assertEquals(TaskStatus.PENDING, store.load("t1")?.status)
    }

    @Test
    fun `a corrupted file is treated as empty instead of crashing`() {
        val file = folder.newFile("state.json")
        file.writeText("{not json")
        val store = FileTaskStateStore(file)
        assertTrue(store.list().isEmpty())
        assertNull(store.load("t1"))
        store.save(run("t1", TaskStatus.PENDING, 0, 1))
        assertEquals(1, store.list().size)
    }
}
