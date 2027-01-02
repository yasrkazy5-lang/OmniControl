package com.omnicontrol.capture

import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure image helpers for the screen-vision path. No Android APIs, so the JVM
 * tests can prove the size budget and the coordinate mapping.
 *
 * Why this exists: the relay forwards each MCP reply over one WebSocket
 * message. Cloudflare rejects a message above 1 MiB, and base64 adds 33%. A
 * full 1080 x 2400 JPEG at quality 85 can pass that limit, so the frame never
 * reaches the AI. [RELAY_SAFE_RAW_BYTES] keeps raw JPEG + base64 + JSON under
 * the limit with room to spare.
 */
object ScreenImage {
    /** One MiB, the relay WebSocket message ceiling. */
    const val RELAY_MESSAGE_LIMIT_BYTES = 1024 * 1024
    /** Raw JPEG budget: 700 KB becomes about 934 KB in base64. */
    const val RELAY_SAFE_RAW_BYTES = 700_000
    /** Below this a screenshot stops being readable. */
    const val MIN_RAW_BYTES = 90_000

    data class Size(val width: Int, val height: Int) {
        val valid: Boolean get() = width > 0 && height > 0
    }

    /** Base64 length for [raw] bytes, without padding mistakes. */
    fun base64Size(raw: Int): Int = if (raw <= 0) 0 else ((raw + 2) / 3) * 4

    /** True when the encoded JPEG fits the relay message with JSON overhead. */
    fun fitsRelay(rawBytes: Int, maxRawBytes: Int = RELAY_SAFE_RAW_BYTES): Boolean {
        if (rawBytes <= 0) return false
        val budget = maxRawBytes.coerceIn(MIN_RAW_BYTES, RELAY_SAFE_RAW_BYTES)
        if (rawBytes > budget) return false
        return base64Size(rawBytes) + 8192 <= RELAY_MESSAGE_LIMIT_BYTES
    }

    /**
     * Raw JPEG budget for a reply that also carries [textChars] of JSON.
     * Keeps base64 + text + escaping under the relay message limit.
     */
    fun rawBudgetForText(
        textChars: Int,
        requested: Int = RELAY_SAFE_RAW_BYTES
    ): Int {
        val overhead = textChars.coerceAtLeast(0) + 32768 + 64
        val available = (RELAY_MESSAGE_LIMIT_BYTES - overhead).coerceAtLeast(16_384)
        val cap = (available * 3 / 4).coerceAtLeast(MIN_RAW_BYTES)
        return minOf(requested.coerceIn(MIN_RAW_BYTES, RELAY_SAFE_RAW_BYTES), cap)
    }

    /**
     * Next encode attempt when [rawBytes] is above the budget.
     * Returns null when the image is already too small to shrink safely.
     */
    fun nextAttempt(
        current: Size,
        rawBytes: Int,
        maxRawBytes: Int = RELAY_SAFE_RAW_BYTES,
        quality: Int = 80
    ): Pair<Size, Int>? {
        if (!current.valid || rawBytes <= 0) return null
        val factor = sqrt(maxRawBytes.toDouble() / rawBytes.toDouble()).coerceIn(0.5, 0.92)
        val width = (current.width * factor).roundToInt().coerceAtLeast(240)
        val height = (current.height * factor).roundToInt().coerceAtLeast(240)
        if (width >= current.width && quality <= 46) return null
        return Size(width, height) to (quality - 6).coerceAtLeast(42)
    }

    /**
     * Reads width and height from a JPEG header. Returns null for a non-JPEG or
     * a truncated frame, which lets the caller report a real failure instead of
     * a wrong size.
     */
    fun jpegSize(bytes: ByteArray): Size? {
        if (bytes.size < 4) return null
        if (u8(bytes, 0) != 0xFF || u8(bytes, 1) != 0xD8) return null
        var index = 2
        while (index + 9 < bytes.size) {
            if (u8(bytes, index) != 0xFF) {
                index++
                continue
            }
            var marker = u8(bytes, index + 1)
            while (marker == 0xFF && index + 2 < bytes.size) {
                index++
                marker = u8(bytes, index + 1)
            }
            index += 2
            if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) continue
            if (marker == 0xD9 || marker == 0xDA) return null
            if (index + 2 > bytes.size) return null
            val length = (u8(bytes, index) shl 8) or u8(bytes, index + 1)
            if (length < 2 || index + length > bytes.size) return null
            val isSof = marker in 0xC0..0xC3 || marker in 0xC5..0xC7 ||
                marker in 0xC9..0xCB || marker in 0xCD..0xCF
            if (isSof) {
                if (index + 7 > bytes.size) return null
                val height = (u8(bytes, index + 3) shl 8) or u8(bytes, index + 4)
                val width = (u8(bytes, index + 5) shl 8) or u8(bytes, index + 6)
                return Size(width, height).takeIf { it.valid }
            }
            index += length
        }
        return null
    }

    /** Normalised point (0..1) to pixel coordinates in [size]. */
    fun normalizedToPixels(x: Double, y: Double, size: Size): Pair<Int, Int> {
        if (!size.valid) return 0 to 0
        val px = (x.coerceIn(0.0, 1.0) * (size.width - 1)).roundToInt()
        val py = (y.coerceIn(0.0, 1.0) * (size.height - 1)).roundToInt()
        return px to py
    }

    /**
     * Converts a point measured in [from] pixels to the same relative point in
     * [to]. This is the fix for an accessibility tree that uses window metrics
     * while the JPEG uses real display metrics (or a reduced scale).
     */
    fun mapPoint(from: Size, to: Size, x: Int, y: Int): Pair<Int, Int> {
        if (!from.valid || !to.valid) return 0 to 0
        val nx = x.toDouble() / from.width
        val ny = y.toDouble() / from.height
        return (nx * to.width).roundToInt() to (ny * to.height).roundToInt()
    }

    /** Small JSON-ready map that tells the AI how to read coordinates. */
    fun coordinateReport(display: Size, image: Size): Map<String, Any> = linkedMapOf(
        "displayWidth" to display.width,
        "displayHeight" to display.height,
        "imageWidth" to image.width,
        "imageHeight" to image.height,
        "scaleX" to if (display.valid) image.width.toDouble() / display.width else 0.0,
        "scaleY" to if (display.valid) image.height.toDouble() / display.height else 0.0,
        "space" to "normalized-0..1",
        "note" to "Send tap x/y as 0..1. Accessibility bounds are display pixels; " +
            "multiply them by scaleX/scaleY to get image pixels."
    )

    private fun u8(bytes: ByteArray, index: Int): Int = bytes[index].toInt() and 0xFF
}
