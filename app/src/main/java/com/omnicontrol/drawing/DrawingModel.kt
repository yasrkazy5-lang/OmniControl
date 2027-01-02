package com.omnicontrol.drawing

import com.omnicontrol.engine.ScreenSnapshot
import com.omnicontrol.engine.UiElement
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Freehand and shape annotations drawn over other apps.
 *
 * Everything here is Android-free: the overlay view only renders [DrawStroke]s
 * and the AI client reads the same interpretation the unit tests assert.
 * Coordinates are normalised to 0..1 so a stroke survives rotation and scale.
 */
enum class DrawTool { PEN, CIRCLE, RECT, ARROW, SELECT }

data class DrawPoint(val x: Float, val y: Float) {
    fun clamped(): DrawPoint = DrawPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
}

data class StrokeBounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
}

data class DrawStroke(
    val tool: DrawTool,
    val points: List<DrawPoint>,
    val color: Int = DEFAULT_COLOR,
    val width: Float = 0.006f
) {
    val bounds: StrokeBounds
        get() {
            if (points.isEmpty()) return StrokeBounds(0f, 0f, 0f, 0f)
            var left = 1f
            var top = 1f
            var right = 0f
            var bottom = 0f
            points.forEach { point ->
                left = min(left, point.x)
                top = min(top, point.y)
                right = max(right, point.x)
                bottom = max(bottom, point.y)
            }
            return StrokeBounds(left, top, right, bottom)
        }

    val start: DrawPoint? get() = points.firstOrNull()
    val end: DrawPoint? get() = points.lastOrNull()

    fun toJson(): JSONObject {
        val array = JSONArray()
        points.forEach { point ->
            array.put(JSONObject().put("x", round(point.x)).put("y", round(point.y)))
        }
        return JSONObject()
            .put("tool", tool.name)
            .put("color", color)
            .put("width", round(width))
            .put("points", array)
    }

    companion object {
        const val DEFAULT_COLOR = 0xFF3BE37C.toInt()
        const val MAX_POINTS = 2_000

        fun fromJson(json: JSONObject): DrawStroke? {
            val tool = runCatching { DrawTool.valueOf(json.optString("tool").uppercase()) }.getOrNull()
                ?: return null
            val array = json.optJSONArray("points") ?: return null
            if (array.length() == 0) return null
            val points = ArrayList<DrawPoint>(min(array.length(), MAX_POINTS))
            for (index in 0 until min(array.length(), MAX_POINTS)) {
                val point = array.optJSONObject(index) ?: continue
                points.add(DrawPoint(point.optDouble("x").toFloat(), point.optDouble("y").toFloat()).clamped())
            }
            if (points.isEmpty()) return null
            return DrawStroke(
                tool = tool,
                points = points,
                color = json.optInt("color", DEFAULT_COLOR),
                width = json.optDouble("width", 0.006).toFloat().coerceIn(0.001f, 0.05f)
            )
        }

        private fun round(value: Float): Double = (value * 10_000).toInt() / 10_000.0
    }
}

/** The annotation an AI client receives for one stroke. */
data class DrawingMark(
    val stroke: DrawStroke,
    val elementId: String = "",
    val elementLabel: String = "",
    val direction: String = "",
    val note: String = ""
) {
    fun toJson(): JSONObject = JSONObject()
        .put("stroke", stroke.toJson())
        .put("elementId", elementId)
        .put("elementLabel", elementLabel)
        .put("direction", direction)
        .put("note", note)
}

data class DrawingInterpretation(
    val marks: List<DrawingMark>,
    val elementIds: List<String>,
    val summary: String
) {
    fun toJson(): JSONObject {
        val array = JSONArray()
        marks.forEach { array.put(it.toJson()) }
        return JSONObject()
            .put("markCount", marks.size)
            .put("marks", array)
            .put("elementIds", JSONArray(elementIds))
            .put("summary", summary)
    }
}

/**
 * Turns drawn marks into meaning against the current screen:
 * a circle around a button selects that button, an arrow points at the element
 * near its head and reports the direction, a box selects the elements inside.
 *
 * It never invents an element. When nothing matches, the mark stays descriptive
 * and the AI is told to read the screen again.
 */
object DrawingInterpreter {
    private const val NEAR_RADIUS = 0.12f
    private const val MAX_ELEMENTS = 12

    fun interpret(strokes: List<DrawStroke>, snapshot: ScreenSnapshot?): DrawingInterpretation {
        val elements = snapshot?.elements
            ?.filter { it.visible && !it.password }
            ?.take(400)
            .orEmpty()
        val width = snapshot?.width?.coerceAtLeast(1) ?: 1
        val height = snapshot?.height?.coerceAtLeast(1) ?: 1

        fun norm(element: UiElement): StrokeBounds = StrokeBounds(
            element.left.toFloat() / width,
            element.top.toFloat() / height,
            element.right.toFloat() / width,
            element.bottom.toFloat() / height
        )

        fun best(candidates: List<UiElement>): UiElement? = candidates.minWithOrNull(
            compareBy<UiElement> { norm(it).width * norm(it).height }
                .thenByDescending { it.clickable }
        )

        val marks = strokes.map { stroke ->
            when (stroke.tool) {
                DrawTool.CIRCLE -> {
                    val box = stroke.bounds
                    val radiusX = box.width / 2f
                    val radiusY = box.height / 2f
                    if (radiusX <= 0f || radiusY <= 0f) {
                        DrawingMark(stroke, note = "Empty circle. Draw around an element.")
                    } else {
                        val inside = elements.filter { element ->
                            val b = norm(element)
                            val dx = (b.centerX - box.centerX) / radiusX
                            val dy = (b.centerY - box.centerY) / radiusY
                            dx * dx + dy * dy <= 1f
                        }
                        val target = best(inside)
                        if (target == null) {
                            DrawingMark(stroke, note = "Circle does not enclose a visible accessibility element.")
                        } else {
                            DrawingMark(
                                stroke,
                                elementId = target.id,
                                elementLabel = target.label.take(80),
                                note = "The circle selects '${target.label.take(60)}'."
                            )
                        }
                    }
                }
                DrawTool.RECT -> {
                    val box = stroke.bounds
                    val inside = elements.filter { element ->
                        val b = norm(element)
                        b.centerX in box.left..box.right && b.centerY in box.top..box.bottom
                    }
                    val target = best(inside)
                    if (target == null) {
                        DrawingMark(stroke, note = "Box does not enclose a visible accessibility element.")
                    } else {
                        DrawingMark(
                            stroke,
                            elementId = target.id,
                            elementLabel = target.label.take(80),
                            note = "The box selects '${target.label.take(60)}'."
                        )
                    }
                }
                DrawTool.ARROW -> {
                    val start = stroke.start
                    val end = stroke.end
                    if (start == null || end == null) {
                        DrawingMark(stroke, note = "Empty arrow. Draw from a start point to a target.")
                    } else {
                        val direction = when {
                            abs(end.x - start.x) >= abs(end.y - start.y) ->
                                if (end.x >= start.x) "RIGHT" else "LEFT"
                            else -> if (end.y >= start.y) "DOWN" else "UP"
                        }
                        val target = elements
                            .map { it to distance(norm(it), end) }
                            .filter { it.second <= NEAR_RADIUS }
                            .minByOrNull { it.second }
                            ?.first
                        if (target == null) {
                            DrawingMark(
                                stroke,
                                direction = direction,
                                note = "The arrow points $direction but its head is not near an element."
                            )
                        } else {
                            DrawingMark(
                                stroke,
                                elementId = target.id,
                                elementLabel = target.label.take(80),
                                direction = direction,
                                note = "The arrow points $direction at '${target.label.take(60)}'."
                            )
                        }
                    }
                }
                DrawTool.SELECT -> {
                    val point = stroke.end
                    val target = if (point == null) null else elements
                        .filter { element ->
                            val b = norm(element)
                            point.x in b.left..b.right && point.y in b.top..b.bottom
                        }
                        .minByOrNull { norm(it).width * norm(it).height }
                    if (target == null) {
                        DrawingMark(stroke, note = "No element is under the selected point.")
                    } else {
                        DrawingMark(
                            stroke,
                            elementId = target.id,
                            elementLabel = target.label.take(80),
                            note = "Selected '${target.label.take(60)}'."
                        )
                    }
                }
                DrawTool.PEN -> {
                    val box = stroke.bounds
                    val inside = elements.filter { element ->
                        val b = norm(element)
                        b.centerX in box.left..box.right && b.centerY in box.top..box.bottom
                    }
                    val target = best(inside)
                    if (target == null) {
                        DrawingMark(stroke, note = "Freehand mark does not enclose a visible element.")
                    } else {
                        DrawingMark(
                            stroke,
                            elementId = target.id,
                            elementLabel = target.label.take(80),
                            note = "The freehand mark surrounds '${target.label.take(60)}'."
                        )
                    }
                }
            }
        }

        val ids = marks.mapNotNull { it.elementId.takeIf { id -> id.isNotBlank() } }.distinct()
        val summary = when {
            strokes.isEmpty() -> "No drawing annotations."
            ids.isEmpty() -> "${strokes.size} annotation(s), no element matched. Read the screen again."
            else -> "${strokes.size} annotation(s); the drawing refers to ${ids.size} on-screen element(s)."
        }
        return DrawingInterpretation(marks.take(MAX_ELEMENTS), ids, summary)
    }

    private fun distance(bounds: StrokeBounds, point: DrawPoint): Float =
        hypot(bounds.centerX - point.x, bounds.centerY - point.y)
}

/** Latest annotations shared by the overlay service and the MCP tools. */
object DrawingRepository {
    @Volatile
    private var strokes: List<DrawStroke> = emptyList()

    @Volatile
    var updatedAt: Long = 0L
        private set

    @Synchronized
    fun publish(newStrokes: List<DrawStroke>) {
        strokes = newStrokes.takeLast(DrawStroke.MAX_POINTS / 20)
        updatedAt = System.currentTimeMillis()
    }

    @Synchronized
    fun snapshot(): List<DrawStroke> = strokes

    @Synchronized
    fun clear() {
        strokes = emptyList()
        updatedAt = System.currentTimeMillis()
    }

    fun toJson(): JSONArray {
        val array = JSONArray()
        snapshot().forEach { array.put(it.toJson()) }
        return array
    }

    fun fromJson(array: JSONArray): List<DrawStroke> {
        val result = ArrayList<DrawStroke>()
        for (index in 0 until array.length()) {
            array.optJSONObject(index)?.let { json -> DrawStroke.fromJson(json)?.let(result::add) }
        }
        return result
    }
}
