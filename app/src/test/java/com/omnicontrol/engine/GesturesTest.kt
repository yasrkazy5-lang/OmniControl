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
}
