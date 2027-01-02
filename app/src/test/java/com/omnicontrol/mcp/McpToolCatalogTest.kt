package com.omnicontrol.mcp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpToolCatalogTest {
    private val tools = McpToolCatalog.build()

    private fun names(): List<String> =
        (0 until tools.length()).map { tools.getJSONObject(it).getString("name") }

    @Test
    fun `original tools keep their names`() {
        val names = names()
        listOf(
            "omnicontrol_read_screen", "omnicontrol_device_status", "omnicontrol_set_task_status",
            "omnicontrol_move_pointer", "omnicontrol_list_apps", "omnicontrol_launch_app",
            "omnicontrol_tap", "omnicontrol_type_text", "omnicontrol_go_back"
        ).forEach { assertTrue("missing $it", it in names) }
    }

    @Test
    fun `new engine tools exist`() {
        val names = names()
        listOf(
            "omnicontrol_screen_snapshot", "omnicontrol_understand_screen", "omnicontrol_find_element", "omnicontrol_wait_for_change",
            "omnicontrol_screen_ocr", "omnicontrol_tap_element", "omnicontrol_long_press",
            "omnicontrol_double_tap", "omnicontrol_swipe", "omnicontrol_scroll", "omnicontrol_press_key",
            "omnicontrol_capture_status", "omnicontrol_get_screenshot", "omnicontrol_screenshot", "omnicontrol_stream_start",
            "omnicontrol_stream_frame", "omnicontrol_stream_stop", "omnicontrol_task_start",
            "omnicontrol_task_status", "omnicontrol_task_cancel", "omnicontrol_task_resume",
            "omnicontrol_task_list", "omnicontrol_emergency_stop",
            "omnicontrol_actions_stream", "omnicontrol_actions_cancel"
        ).forEach { assertTrue("missing $it", it in names) }
    }

    @Test
    fun `tool names are unique`() {
        val names = names()
        assertEquals(names.size, names.distinct().size)
    }

    @Test
    fun `every tool has a closed object schema`() {
        (0 until tools.length()).forEach { index ->
            val tool = tools.getJSONObject(index)
            val schema = tool.optJSONObject("inputSchema")
            assertNotNull(tool.getString("name"), schema)
            assertEquals("object", schema!!.getString("type"))
            assertNotNull(schema.getJSONObject("properties"))
            assertEquals(false, schema.getBoolean("additionalProperties"))
            assertTrue(tool.getString("description").length > 20)
        }
    }

    @Test
    fun `get_screenshot is a dedicated image tool`() {
        val tool = (0 until tools.length())
            .map { tools.getJSONObject(it) }
            .first { it.getString("name") == "omnicontrol_get_screenshot" }
        val description = tool.getString("description")
        assertTrue(description.contains("image content block"))
        assertTrue(description.contains("image/jpeg"))
        assertTrue(description.contains("omnicontrol_read_screen"))
        val properties = tool.getJSONObject("inputSchema").getJSONObject("properties")
        assertTrue(properties.has("quality"))
        assertTrue(properties.has("scale"))
        assertTrue(properties.has("maxBytes"))
        // The text-only reader must stay available next to the image tool.
        assertTrue("omnicontrol_read_screen" in names())
    }

    @Test
    fun `read_screen also offers the real screen image`() {
        val tool = (0 until tools.length())
            .map { tools.getJSONObject(it) }
            .first { it.getString("name") == "omnicontrol_read_screen" }
        val description = tool.getString("description")
        assertTrue(description.contains("image/jpeg"))
        assertTrue(description.contains("includeImage=false"))
        // A client that cached the old tool list can still ask for the image.
        val properties = tool.getJSONObject("inputSchema").getJSONObject("properties")
        assertTrue(properties.has("includeImage"))
        assertTrue(properties.has("quality"))
        assertTrue(properties.has("scale"))
    }

    @Test
    fun `image tool result carries mcp image content`() {
        val reply = McpProtocol.toolResultWithImage(7, "meta", "image/jpeg", "QUJD")
        val content = reply.getJSONObject("result").getJSONArray("content")
        assertEquals(2, content.length())
        assertEquals("image", content.getJSONObject(1).getString("type"))
        assertEquals("image/jpeg", content.getJSONObject(1).getString("mimeType"))
        assertEquals("QUJD", content.getJSONObject(1).getString("data"))
        assertEquals(false, reply.getJSONObject("result").getBoolean("isError"))
    }

    @Test
    fun `discovery advertises the new server version`() {
        val discover = McpProtocol.discoverResult()
        assertEquals(com.omnicontrol.OmniVersion.NAME, discover.getJSONObject("_meta")
            .getJSONObject("io.modelcontextprotocol/serverInfo").getString("version"))
        val toolsList = McpProtocol.toolsListResult(tools)
        assertEquals(tools.length(), toolsList.getJSONArray("tools").length())
        assertTrue(toolsList.getInt("ttlMs") >= 0)
        assertEquals("private", JSONObject(toolsList.toString()).getString("cacheScope"))
    }
}
