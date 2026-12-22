package com.omnicontrol.engine

/**
 * Geometry and timing rules for accessibility gestures.
 *
 * Coordinates travel as normalised values (0..1) so they work on any screen
 * size; the service converts them to pixels at dispatch time.
 */
object Gestures {
    const val MIN_DURATION_MS = 40L
    const val MAX_DURATION_MS = 3000L
    const val DEFAULT_TAP_MS = 60L
    const val LONG_PRESS_MS = 800L
    const val DEFAULT_SWIPE_MS = 260L

    val directions = listOf("UP", "DOWN", "LEFT", "RIGHT")

    fun clampUnit(value: Double): Double = value.coerceIn(0.0, 1.0)

    fun duration(rawMs: Long, fallback: Long = DEFAULT_TAP_MS): Long =
        (if (rawMs <= 0L) fallback else rawMs).coerceIn(MIN_DURATION_MS, MAX_DURATION_MS)

    fun amount(raw: Double): Double = if (raw.isNaN() || raw <= 0.0) 0.6 else raw.coerceIn(0.1, 1.0)

    /**
     * Start and end points for a scroll gesture, in normalised coordinates.
     * Scrolling DOWN means the content moves down, so the finger moves up.
     */
    fun scrollPath(direction: String, amount: Double = 0.6): FloatArray? {
        val d = direction.trim().uppercase()
        if (d !in directions) return null
        val span = (Gestures.amount(amount).toFloat() * 0.8f).coerceAtMost(0.8f)
        return when (d) {
            "DOWN" -> floatArrayOf(0.5f, 0.5f + span / 2, 0.5f, 0.5f - span / 2)
            "UP" -> floatArrayOf(0.5f, 0.5f - span / 2, 0.5f, 0.5f + span / 2)
            "LEFT" -> floatArrayOf(0.5f + span / 2, 0.5f, 0.5f - span / 2, 0.5f)
            else -> floatArrayOf(0.5f - span / 2, 0.5f, 0.5f + span / 2, 0.5f)
        }
    }

    fun toPixels(startX: Float, startY: Float, endX: Float, endY: Float, width: Int, height: Int): FloatArray =
        floatArrayOf(
            (clampUnit(startX.toDouble()) * width).toFloat(),
            (clampUnit(startY.toDouble()) * height).toFloat(),
            (clampUnit(endX.toDouble()) * width).toFloat(),
            (clampUnit(endY.toDouble()) * height).toFloat()
        )

    fun pathLength(startX: Float, startY: Float, endX: Float, endY: Float): Double =
        Math.hypot((endX - startX).toDouble(), (endY - startY).toDouble())

    /** Moves shorter than this are treated as taps, not swipes. */
    fun isTapDistance(startX: Float, startY: Float, endX: Float, endY: Float): Boolean =
        pathLength(startX, startY, endX, endY) < 0.02
}
