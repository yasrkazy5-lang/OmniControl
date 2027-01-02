package com.omnicontrol.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GesturesTest {
    @Test
    fun `scroll paths stay inside the screen`() {
        Gestures.directions.forEach { direction ->
            val path = Gestures.scrollPath(direction, 0.8)
            assertNotNull(path)
            path!!.forEach { value ->
                assertTrue("$direction: $value", value in 0f..1f)
            }
        }
    }

    @Test
    fun `scrolling down moves the finger up`() {
        val path = Gestures.scrollPath("DOWN")!!
        assertTrue(path[1] > path[3])
        val up = Gestures.scrollPath("up")!!
        assertTrue(up[3] > up[1])
    }

    @Test
    fun `invalid direction returns null`() {
        assertNull(Gestures.scrollPath("DIAGONAL"))
    }

    @Test
    fun `durations are clamped`() {
        assertEquals(Gestures.MIN_DURATION_MS, Gestures.duration(1))
        assertEquals(Gestures.MAX_DURATION_MS, Gestures.duration(999_999))
        assertEquals(Gestures.DEFAULT_TAP_MS, Gestures.duration(0))
    }

    @Test
    fun `amount falls back and clamps`() {
        assertEquals(0.6, Gestures.amount(0.0), 0.0001)
        assertEquals(1.0, Gestures.amount(4.0), 0.0001)
        assertEquals(0.1, Gestures.amount(0.01), 0.0001)
    }

    @Test
    fun `normalised points become pixels`() {
        val pixels = Gestures.toPixels(0.5f, 0.5f, 1f, 0f, 1000, 2000)
        assertEquals(500f, pixels[0], 0.01f)
        assertEquals(1000f, pixels[1], 0.01f)
        assertEquals(1000f, pixels[2], 0.01f)
        assertEquals(0f, pixels[3], 0.01f)
    }

    @Test
    fun `short moves are taps`() {
        assertTrue(Gestures.isTapDistance(0.5f, 0.5f, 0.51f, 0.505f))
        assertFalse(Gestures.isTapDistance(0.2f, 0.2f, 0.8f, 0.8f))
    }

    @Test
    fun `out of range input is clamped to the screen`() {
        val pixels = Gestures.toPixels(1.4f, -0.2f, 2f, -3f, 1000, 2000)
        assertEquals(1000f, pixels[0], 0.01f)
        assertEquals(0f, pixels[1], 0.01f)
        assertEquals(1000f, pixels[2], 0.01f)
        assertEquals(0f, pixels[3], 0.01f)
    }

    @Test
    fun `every scroll gesture has a real length`() {
        Gestures.directions.forEach { direction ->
            val p = Gestures.scrollPath(direction, 0.6)!!
            // Coordinates here are normalised, so a real move is a large fraction of the axis.
            assertTrue("$direction", Gestures.pathLength(p[0], p[1], p[2], p[3]) > 0.1)
        }
    }

    @Test
    fun `scroll amounts change the distance but stay on screen`() {
        val small = Gestures.scrollPath("DOWN", 0.1)!!
        val large = Gestures.scrollPath("DOWN", 1.0)!!
        assertTrue(Gestures.pathLength(large[0], large[1], large[2], large[3]) >
            Gestures.pathLength(small[0], small[1], small[2], small[3]))
        assertTrue(large[1] <= 1f && large[3] >= 0f)
    }

    @Test
    fun `swipe and long press durations never exceed the system limit`() {
        assertEquals(Gestures.MAX_DURATION_MS, Gestures.duration(10_000L, Gestures.DEFAULT_SWIPE_MS))
        // A non-positive request falls back to the caller's default, clamped.
        assertEquals(Gestures.LONG_PRESS_MS, Gestures.duration(-5L, Gestures.LONG_PRESS_MS))
        assertEquals(Gestures.MIN_DURATION_MS, Gestures.duration(1L, Gestures.LONG_PRESS_MS))
    }
}
