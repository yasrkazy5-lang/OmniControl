package com.omnicontrol.engine

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskParserTest {

    @Test
    fun `understand_screen is an accepted step`() {
        val steps = org.json.JSONArray().put(org.json.JSONObject().put("kind", "understand_screen"))
        val parsed = TaskParser.parse("Read", steps, "t-read")
        assertEquals("understand_screen", parsed.steps.single().kind)
    }
    @Test
    fun `parses steps with params and top level arguments`() {
        val steps = JSONArray()
            .put(JSONObject().put("kind", "launch_app").put("packageName", "com.mojang.minecraftpe"))
            .put(JSONObject().put("kind", "tap").put("x", 0.5).put("y", 0.75).put("expectElement", "Create"))
            .put(JSONObject().put("kind", "type_text").put("text", "مرحبا").put("params", JSONObject().put("clear", true)))
        val task = TaskParser.parse("Minecraft setup", steps, "task-1")
        assertEquals("task-1", task.taskId)
        assertEquals(3, task.steps.size)
        assertEquals("com.mojang.minecraftpe", task.steps[0].param("packageName"))
        assertEquals("Create", task.steps[1].expectElement)
        assertEquals("true", task.steps[2].param("clear"))
        assertEquals("s1", task.steps[0].id)
        assertEquals("مرحبا", task.steps[2].param("text"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `unknown kind is rejected`() {
        TaskParser.parse("bad", JSONArray().put(JSONObject().put("kind", "teleport")), "t")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `missing required argument is rejected`() {
        TaskParser.parse("bad", JSONArray().put(JSONObject().put("kind", "tap").put("x", 0.5)), "t")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `empty task is rejected`() {
        TaskParser.parse("bad", JSONArray(), "t")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `too many steps are rejected`() {
        val steps = JSONArray()
        repeat(TaskParser.MAX_STEPS + 1) { steps.put(JSONObject().put("kind", "back")) }
        TaskParser.parse("long", steps, "t")
    }

    @Test
    fun `definition survives json`() {
        val definition = TaskParser.parse(
            "title",
            JSONArray().put(JSONObject().put("kind", "back").put("retries", 4).put("timeoutMs", 9000)),
            "t"
        )
        val parsed = TaskDefinition.fromJson(JSONObject(definition.toJson().toString()))
        assertEquals("title", parsed.title)
        assertEquals(4, parsed.steps[0].retries)
        assertEquals(9000L, parsed.steps[0].timeoutMs)
        assertEquals("back", parsed.steps[0].kind)
    }

    @Test
    fun `description defaults are human readable`() {
        val task = TaskParser.parse(
            "x",
            JSONArray().put(JSONObject().put("kind", "press_key").put("key", "ENTER")),
            "t"
        )
        assertTrue(task.steps[0].description.contains("ENTER"))
        assertNull(task.steps[0].expectElement)
    }
}
