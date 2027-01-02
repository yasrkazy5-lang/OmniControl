package com.omnicontrol.drawing

import com.omnicontrol.engine.ScreenSnapshot
import com.omnicontrol.engine.UiElement
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawingTest {
    private val snapshot = ScreenSnapshot(
        width = 1000,
        height = 1000,
        packageName = "com.example.app",
        elements = listOf(
            UiElement(id = "btn-send", text = "Send", left = 700, top = 100, right = 900, bottom = 200, clickable = true),
            UiElement(id = "btn-ok", text = "OK", left = 400, top = 400, right = 600, bottom = 500, clickable = true),
            UiElement(id = "field", text = "Message", left = 100, top = 300, right = 800, bottom = 380, editable = true),
            UiElement(id = "secret", text = "Password", left = 100, top = 600, right = 800, bottom = 700, password = true),
            UiElement(id = "hidden", text = "Gone", left = 0, top = 0, right = 0, bottom = 0)
        )
    )

    private fun circle(left: Float, top: Float, right: Float, bottom: Float) = DrawStroke(
        tool = DrawTool.CIRCLE,
        points = listOf(DrawPoint(left, top), DrawPoint(right, bottom))
    )

    private fun arrow(x1: Float, y1: Float, x2: Float, y2: Float) = DrawStroke(
        tool = DrawTool.ARROW,
        points = listOf(DrawPoint(x1, y1), DrawPoint(x2, y2))
    )

    @Test
    fun `a circle around a button selects the smallest enclosed element`() {
        val result = DrawingInterpreter.interpret(listOf(circle(0.35f, 0.35f, 0.65f, 0.55f)), snapshot)
        assertEquals(1, result.marks.size)
        assertEquals("btn-ok", result.marks[0].elementId)
        assertTrue(result.marks[0].note.contains("OK"))
        assertEquals(listOf("btn-ok"), result.elementIds)
    }

    @Test
    fun `an arrow reports direction and the element near its head`() {
        val result = DrawingInterpreter.interpret(listOf(arrow(0.2f, 0.15f, 0.78f, 0.15f)), snapshot)
        val mark = result.marks.single()
        assertEquals("RIGHT", mark.direction)
        assertEquals("btn-send", mark.elementId)
        assertEquals(listOf("btn-send"), result.elementIds)
    }

    @Test
    fun `an empty circle and a missed arrow invent no element`() {
        val empty = DrawingInterpreter.interpret(listOf(circle(0.01f, 0.01f, 0.02f, 0.02f)), snapshot)
        assertTrue(empty.elementIds.isEmpty())
        val missed = DrawingInterpreter.interpret(listOf(arrow(0.1f, 0.9f, 0.2f, 0.95f)), snapshot)
        assertTrue(missed.elementIds.isEmpty())
        assertTrue(missed.summary.contains("no element"))
    }

    @Test
    fun `select finds the element under the point and excludes password fields`() {
        val select = DrawStroke(tool = DrawTool.SELECT, points = listOf(DrawPoint(0.5f, 0.45f)))
        assertEquals("btn-ok", DrawingInterpreter.interpret(listOf(select), snapshot).elementIds.single())
        val password = DrawStroke(tool = DrawTool.SELECT, points = listOf(DrawPoint(0.5f, 0.65f)))
        assertTrue(DrawingInterpreter.interpret(listOf(password), snapshot).elementIds.isEmpty())
    }

    @Test
    fun `a box selects an element whose center is inside it`() {
        val box = DrawStroke(
            tool = DrawTool.RECT,
            points = listOf(DrawPoint(0.05f, 0.25f), DrawPoint(0.85f, 0.4f))
        )
        assertEquals("field", DrawingInterpreter.interpret(listOf(box), snapshot).elementIds.single())
    }

    @Test
    fun `strokes survive a JSON round trip`() {
        val original = DrawStroke(
            tool = DrawTool.PEN,
            points = listOf(DrawPoint(0.1f, 0.2f), DrawPoint(0.31f, 0.42f)),
            color = 0xFFFF0000.toInt(),
            width = 0.01f
        )
        val restored = DrawStroke.fromJson(original.toJson())!!
        assertEquals(DrawTool.PEN, restored.tool)
        assertEquals(2, restored.points.size)
        assertEquals(0.31f, restored.points[1].x, 0.0001f)
        assertEquals(0xFFFF0000.toInt(), restored.color)
    }

    @Test
    fun `repository keeps the latest annotations and clears them`() {
        DrawingRepository.clear()
        DrawingRepository.publish(listOf(circle(0.1f, 0.1f, 0.2f, 0.2f)))
        assertEquals(1, DrawingRepository.snapshot().size)
        val json = DrawingRepository.toJson()
        assertEquals(1, json.length())
        DrawingRepository.publish(listOf(circle(0.1f, 0.1f, 0.2f, 0.2f), arrow(0.1f, 0.1f, 0.9f, 0.9f)))
        assertEquals(2, DrawingRepository.fromJson(json).size + 1)
        DrawingRepository.clear()
        assertTrue(DrawingRepository.snapshot().isEmpty())
    }

    @Test
    fun `bad drawing JSON is ignored instead of crashing`() {
        assertTrue(DrawingRepository.fromJson(JSONArray().put("{bad").put("x")).isEmpty())
        assertFalse(DrawStroke.fromJson(org.json.JSONObject().put("tool", "TELEPORT")).let { it != null })
    }
}
