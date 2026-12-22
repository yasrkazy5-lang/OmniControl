package com.omnicontrol.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenImageTest {
    /** Minimal JPEG header up to the SOF0 frame header. */
    private fun jpeg(width: Int, height: Int): ByteArray {
        val bytes = mutableListOf<Byte>()
        bytes.addAll(listOf(0xFF.toByte(), 0xD8.toByte()))
        // APP0 segment with two bytes of payload.
        bytes.addAll(listOf(0xFF.toByte(), 0xE0.toByte(), 0x00, 0x04, 0x00, 0x00))
        // SOF0: length 17, precision 8, height, width, 3 components.
        bytes.addAll(listOf(0xFF.toByte(), 0xC0.toByte(), 0x00, 0x11, 0x08))
        bytes.add(((height shr 8) and 0xFF).toByte())
        bytes.add((height and 0xFF).toByte())
        bytes.add(((width shr 8) and 0xFF).toByte())
        bytes.add((width and 0xFF).toByte())
        bytes.addAll(listOf(0x03, 0x01, 0x22, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01))
        return bytes.toByteArray()
    }

    @Test
    fun `reads real jpeg dimensions`() {
        val size = ScreenImage.jpegSize(jpeg(1080, 2400))
        assertEquals(ScreenImage.Size(1080, 2400), size)
    }

    @Test
    fun `rejects non jpeg and truncated frames`() {
        assertNull(ScreenImage.jpegSize(byteArrayOf(1, 2, 3, 4)))
        assertNull(ScreenImage.jpegSize(jpeg(1080, 2400).copyOf(8)))
    }

    @Test
    fun `base64 size matches the real encoding length`() {
        assertEquals(4, ScreenImage.base64Size(3))
        assertEquals(8, ScreenImage.base64Size(4))
        assertEquals(1_333_336, ScreenImage.base64Size(1_000_002))
    }

    @Test
    fun `relay budget keeps base64 under one mib`() {
        assertTrue(ScreenImage.fitsRelay(700_000))
        assertFalse(ScreenImage.fitsRelay(900_000))
        assertTrue(ScreenImage.base64Size(700_000) + 8192 < ScreenImage.RELAY_MESSAGE_LIMIT_BYTES)
    }

    @Test
    fun `long structured text lowers the image budget`() {
        val small = ScreenImage.rawBudgetForText(1_000)
        val large = ScreenImage.rawBudgetForText(400_000)
        assertEquals(ScreenImage.RELAY_SAFE_RAW_BYTES, small)
        assertTrue(large < small)
        assertTrue(
            ScreenImage.base64Size(large) + 400_000 + 32768 <
                ScreenImage.RELAY_MESSAGE_LIMIT_BYTES
        )
    }

    @Test
    fun `oversized frame plans a smaller size`() {
        val next = ScreenImage.nextAttempt(ScreenImage.Size(1080, 2400), 1_600_000)
        assertNotNull(next)
        val (size, quality) = next!!
        assertTrue(size.width < 1080)
        assertTrue(size.height < 2400)
        assertTrue(quality < 80)
        assertTrue(size.width >= 240)
    }

    @Test
    fun `a readable minimum size is never shrunk below the floor`() {
        val next = ScreenImage.nextAttempt(
            ScreenImage.Size(240, 240), 1_600_000, quality = 44
        )
        assertNull(next)
    }

    @Test
    fun `normalised coordinates map inside the real image`() {
        val size = ScreenImage.Size(720, 1600)
        assertEquals(360 to 800, ScreenImage.normalizedToPixels(0.5, 0.5, size))
        assertEquals(0 to 0, ScreenImage.normalizedToPixels(-1.0, -1.0, size))
        assertEquals(719 to 1599, ScreenImage.normalizedToPixels(2.0, 2.0, size))
    }

    @Test
    fun `accessibility pixels map to the scaled image`() {
        val display = ScreenImage.Size(1080, 2400)
        val image = ScreenImage.Size(540, 1200)
        assertEquals(270 to 1200, ScreenImage.mapPoint(display, image, 540, 2400))
    }

    @Test
    fun `coordinate report exposes both sizes and the scale`() {
        val report = ScreenImage.coordinateReport(
            ScreenImage.Size(1080, 2400), ScreenImage.Size(540, 1200)
        )
        assertEquals(1080, report["displayWidth"])
        assertEquals(540, report["imageWidth"])
        assertEquals(0.5, report["scaleX"])
        assertEquals(0.5, report["scaleY"])
    }
}
