package com.omnicontrol.mcp

import com.omnicontrol.capture.ScreenImage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * Proves the exact MCP reply shape for the visual tool on a real JPEG frame.
 *
 * These tests use the same protocol code the phone runs and a real 720x1600
 * JPEG from `test/resources`. They cannot prove that a phone's screen was
 * captured; that needs a device and an MCP client. They do prove that a
 * 720x1600 JPEG becomes an `image` content block with the right MIME type,
 * keeps its bytes, and fits the relay message budget.
 */
class McpScreenshotResultTest {
    private fun jpeg(): ByteArray {
        val stream = javaClass.getResourceAsStream("/screen-720x1600.jpg")
        assertNotNull("test frame is missing", stream)
        return stream!!.use { it.readBytes() }
    }

    @Test
    fun `720x1600 jpeg is returned as an mcp image content block`() {
        val bytes = jpeg()
        assertEquals(ScreenImage.Size(720, 1600), ScreenImage.jpegSize(bytes))
        assertTrue("test frame must fit the relay budget", ScreenImage.fitsRelay(bytes.size))
        val base64 = Base64.getEncoder().encodeToString(bytes)
        val reply = McpProtocol.toolResultWithImage(
            42,
            JSONObject()
                .put("tool", "omnicontrol_get_screenshot")
                .put("mimeType", "image/jpeg")
                .put("imageWidth", 720)
                .put("imageHeight", 1600)
                .toString(),
            "image/jpeg",
            base64
        )

        val result = reply.getJSONObject("result")
        val content = result.getJSONArray("content")
        assertEquals(2, content.length())
        assertEquals("text", content.getJSONObject(0).getString("type"))
        val image = content.getJSONObject(1)
        assertEquals("image", image.getString("type"))
        assertEquals("image/jpeg", image.getString("mimeType"))
        assertEquals(base64, image.getString("data"))
        assertEquals(false, result.getBoolean("isError"))

        // The client decodes the same bytes the phone encoded.
        val decoded = Base64.getDecoder().decode(image.getString("data"))
        assertEquals(ScreenImage.Size(720, 1600), ScreenImage.jpegSize(decoded))
        assertTrue(decoded.contentEquals(bytes))

        // Text metadata tells the model the real image size.
        val meta = JSONObject(content.getJSONObject(0).getString("text"))
        assertEquals(720, meta.getInt("imageWidth"))
        assertEquals(1600, meta.getInt("imageHeight"))

        // One WebSocket message must carry the whole reply.
        assertTrue(
            reply.toString().toByteArray(Charsets.UTF_8).size < ScreenImage.RELAY_MESSAGE_LIMIT_BYTES
        )
    }

    @Test
    fun `tools call for get_screenshot returns image content through dispatch`() {
        val base64 = Base64.getEncoder().encodeToString(jpeg())
        val request = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", 7)
            .put("method", "tools/call")
            .put(
                "params",
                JSONObject()
                    .put("name", "omnicontrol_get_screenshot")
                    .put("arguments", JSONObject())
                    .put(
                        "_meta",
                        JSONObject()
                            .put("io.modelcontextprotocol/protocolVersion", "2026-07-28")
                    )
            )
        val reply = McpProtocol.dispatch(
            request = request,
            headerVersion = "2026-07-28",
            headerMethod = "tools/call",
            headerName = "omnicontrol_get_screenshot",
            tools = McpToolCatalog.build()
        ) { name, _, id ->
            assertEquals("omnicontrol_get_screenshot", name)
            McpProtocol.toolResultWithImage(id, "{}", "image/jpeg", base64)
        }

        assertEquals(200, reply.status)
        assertNotNull(reply.body)
        val image = reply.body!!
            .getJSONObject("result")
            .getJSONArray("content")
            .getJSONObject(1)
        assertEquals("image", image.getString("type"))
        assertEquals("image/jpeg", image.getString("mimeType"))
        assertEquals(base64, image.getString("data"))
    }

    @Test
    fun `read_screen text plus image stays under the relay limit`() {
        val bytes = jpeg()
        // A long accessibility tree, like a chat list with many rows.
        val text = (1..600).joinToString("\n") { "node $it text='message row' bounds=[0,$it][720,${it + 40}]" }
        val budget = ScreenImage.rawBudgetForText(text.length)
        assertTrue("the frame must fit the budget left by the text", bytes.size <= budget)
        val reply = McpProtocol.toolResultWithImage(
            9, text, "image/jpeg", Base64.getEncoder().encodeToString(bytes)
        )
        val content = reply.getJSONObject("result").getJSONArray("content")
        // The text block is byte-identical, so old clients still parse it.
        assertEquals(text, content.getJSONObject(0).getString("text"))
        assertEquals("image", content.getJSONObject(1).getString("type"))
        val replyBytes = reply.toString().toByteArray(Charsets.UTF_8).size
        assertTrue(
            "reply $replyBytes must stay under the relay limit",
            replyBytes < ScreenImage.RELAY_MESSAGE_LIMIT_BYTES
        )
    }

    @Test
    fun `a large frame is shrunk until it fits the relay`() {
        var size = ScreenImage.Size(1440, 3200)
        var quality = 95
        var rawBytes = 2_400_000
        var attempts = 0
        while (!ScreenImage.fitsRelay(rawBytes) && attempts < 6) {
            val next = ScreenImage.nextAttempt(size, rawBytes, quality = quality)
            assertNotNull("frame can always be shrunk from 1440x3200", next)
            size = next!!.first
            quality = next.second
            rawBytes = (rawBytes * 0.55).toInt()
            attempts++
        }
        assertTrue(ScreenImage.fitsRelay(rawBytes))
        assertTrue(size.width < 1440)
        assertTrue(quality < 95)
    }
}
