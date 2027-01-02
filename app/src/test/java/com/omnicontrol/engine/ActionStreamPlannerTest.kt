package com.omnicontrol.engine

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Batching rules for streamed commands: speed without skipping safety. */
class ActionStreamPlannerTest {
    private fun tap(id: String, x: Double = 0.5, y: Double = 0.5) = JSONObject()
        .put("commandId", id)
        .put("kind", "tap")
        .put("params", JSONObject().put("x", x).put("y", y))

    private fun tapElement(id: String, elementId: String) = JSONObject()
        .put("commandId", id)
        .put("kind", "tap_element")
        .put("elementId", elementId)

    @Test
    fun `consecutive plain taps become one local batch`() {
        val plan = ActionStreamPlanner.plan(
            "open feed",
            listOf(tap("c1"), tap("c2"), tap("c3")),
            "stream-a"
        )
        assertEquals(1, plan.batches.size)
        assertEquals(3, plan.batches[0].definition.steps.size)
        assertEquals(listOf("c1", "c2", "c3"), plan.batches[0].commandIds)
    }

    @Test
    fun `the tap limit splits a long run`() {
        val plan = ActionStreamPlanner.plan(
            "taps",
            listOf(tap("c1"), tap("c2"), tap("c3"), tap("c4"), tap("c5")),
            "stream-a",
            maxTapsTogether = 2
        )
        assertEquals(listOf(2, 2, 1), plan.batches.map { it.definition.steps.size })
    }

    @Test
    fun `a tap that waits for a screen change never joins a batch`() {
        val waiting = tap("c2").put("expectElement", "Search")
        val plan = ActionStreamPlanner.plan(
            "search",
            listOf(tap("c1"), waiting, tap("c3")),
            "stream-a"
        )
        assertEquals(3, plan.batches.size)
        assertEquals(1, plan.batches[1].definition.steps.size)
        assertEquals("c2", plan.batches[1].commandIds.single())
    }

    @Test
    fun `a sensitive tap runs alone`() {
        val sensitive = tap("c2").put("params", JSONObject().put("x", "0.5").put("y", "0.9").put("sensitive", "true"))
        val plan = ActionStreamPlanner.plan(
            "buy",
            listOf(tap("c1"), sensitive),
            "stream-a"
        )
        assertEquals(2, plan.batches.size)
        assertEquals(1, plan.batches[1].definition.steps.size)
    }

    @Test
    fun `element taps batch together`() {
        val plan = ActionStreamPlanner.plan(
            "likes",
            listOf(tapElement("c1", "e1"), tapElement("c2", "e2")),
            "stream-a"
        )
        assertEquals(1, plan.batches.size)
        assertEquals(listOf("e1", "e2"), plan.batches[0].definition.steps.map { it.param("elementId") })
    }

    @Test
    fun `an unknown kind is rejected with a clear error`() {
        val plan = ActionStreamPlanner.plan(
            "bad",
            listOf(JSONObject().put("commandId", "c9").put("kind", "teleport")),
            "stream-a"
        )
        assertEquals(0, plan.batches.size)
        assertEquals(listOf("c9"), plan.rejectedCommandIds)
        assertTrue(plan.errors.single().contains("teleport"))
    }

    @Test
    fun `each run gets a stable unique task id`() {
        val plan = ActionStreamPlanner.plan(
            "mixed",
            listOf(tap("c1"), JSONObject().put("commandId", "c2").put("kind", "back")),
            "stream-a"
        )
        assertEquals(2, plan.batches.size)
        assertEquals("stream-a-b0", plan.batches[0].definition.taskId)
        assertEquals("stream-a-b1", plan.batches[1].definition.taskId)
    }
}
