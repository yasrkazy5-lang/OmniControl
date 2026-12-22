package com.omnicontrol.mcp

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpProtocolTest {
    private val tools = JSONArray()
        .put(JSONObject()
            .put("name", "omnicontrol_device_status")
            .put("description", "Device status")
            .put("inputSchema", JSONObject().put("type", "object").put("additionalProperties", false)))
        .put(JSONObject()
            .put("name", "omnicontrol_read_screen")
            .put("description", "Read screen")
            .put("inputSchema", JSONObject().put("type", "object").put("additionalProperties", false)))

    private fun modernRequest(id: Int, method: String, params: JSONObject = JSONObject()): JSONObject {
        val meta = JSONObject()
            .put("io.modelcontextprotocol/protocolVersion", "2026-07-28")
            .put("io.modelcontextprotocol/clientInfo", JSONObject().put("name", "ChatGPT").put("version", "1.0.0"))
            .put("io.modelcontextprotocol/clientCapabilities", JSONObject())
        val merged = JSONObject(params.toString()).put("_meta", meta)
        return JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("method", method)
            .put("params", merged)
    }

    private fun dispatch(
        request: JSONObject,
        version: String? = "2026-07-28",
        methodHeader: String? = request.optString("method"),
        nameHeader: String? = null,
        onCall: (String) -> JSONObject = { name -> McpProtocol.toolResult(9, "called $name", false) }
    ) = McpProtocol.dispatch(
        request = request,
        headerVersion = version,
        headerMethod = methodHeader,
        headerName = nameHeader,
        tools = tools
    ) { name, _, _ -> onCall(name) }

    @Test
    fun `server discover returns a spec compliant DiscoverResult`() {
        val reply = dispatch(modernRequest(1, "server/discover"))
        assertEquals(200, reply.status)
        val result = reply.body!!.getJSONObject("result")
        assertEquals("complete", result.getString("resultType"))
        val versions = result.getJSONArray("supportedVersions")
        assertEquals("2026-07-28", versions.getString(0))
        assertEquals(false, result.getJSONObject("capabilities").getJSONObject("tools").getBoolean("listChanged"))
        assertEquals("OmniControl", result.getJSONObject("_meta")
            .getJSONObject("io.modelcontextprotocol/serverInfo").getString("name"))
        assertEquals(0, result.getInt("ttlMs"))
        assertEquals("private", result.getString("cacheScope"))
        // Regression: discovery must not return a bare tool list.
        assertTrue(!result.has("tools"))
    }

    @Test
    fun `modern tools list includes result type and keeps schemas`() {
        val reply = dispatch(modernRequest(2, "tools/list"))
        assertEquals(200, reply.status)
        val result = reply.body!!.getJSONObject("result")
        assertEquals("complete", result.getString("resultType"))
        assertEquals(2, result.getJSONArray("tools").length())
        assertEquals("omnicontrol_device_status", result.getJSONArray("tools").getJSONObject(0).getString("name"))
        assertEquals("object", result.getJSONArray("tools").getJSONObject(0)
            .getJSONObject("inputSchema").getString("type"))
    }

    @Test
    fun `protocol version header must match body`() {
        val reply = dispatch(modernRequest(3, "tools/list"), version = "2025-06-18")
        assertEquals(400, reply.status)
        assertEquals(-32020, reply.body!!.getJSONObject("error").getInt("code"))
    }

    @Test
    fun `method header must match body`() {
        val reply = dispatch(modernRequest(4, "tools/list"), methodHeader = "tools/call")
        assertEquals(400, reply.status)
        assertEquals(-32020, reply.body!!.getJSONObject("error").getInt("code"))
    }

    @Test
    fun `unsupported modern version returns supported list`() {
        val request = modernRequest(5, "tools/list")
        request.getJSONObject("params").getJSONObject("_meta")
            .put("io.modelcontextprotocol/protocolVersion", "2099-01-01")
        val reply = dispatch(request, version = "2099-01-01")
        assertEquals(400, reply.status)
        val error = reply.body!!.getJSONObject("error")
        assertEquals(-32022, error.getInt("code"))
        assertEquals("2026-07-28", error.getJSONObject("data").getJSONArray("supported").getString(0))
        assertEquals("2099-01-01", error.getJSONObject("data").getString("requested"))
    }

    @Test
    fun `unknown modern method returns 404 method not found`() {
        val reply = dispatch(modernRequest(6, "prompts/get"))
        assertEquals(404, reply.status)
        assertEquals(-32601, reply.body!!.getJSONObject("error").getInt("code"))
    }

    @Test
    fun `legacy initialize negotiates a legacy version`() {
        val request = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", 7)
            .put("method", "initialize")
            .put("params", JSONObject()
                .put("protocolVersion", "2025-06-18")
                .put("clientInfo", JSONObject().put("name", "Legacy")))
        val reply = dispatch(request, version = null)
        assertEquals(200, reply.status)
        val result = reply.body!!.getJSONObject("result")
        assertEquals("2025-06-18", result.getString("protocolVersion"))
        assertEquals("OmniControl", result.getJSONObject("serverInfo").getString("name"))
        assertTrue(result.getJSONObject("capabilities").has("tools"))
    }

    @Test
    fun `legacy tools list works without modern metadata`() {
        val request = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", 8)
            .put("method", "tools/list")
            .put("params", JSONObject())
        val reply = dispatch(request, version = null)
        assertEquals(200, reply.status)
        assertEquals(2, reply.body!!.getJSONObject("result").getJSONArray("tools").length())
    }

    @Test
    fun `notifications get 202 with no body`() {
        val request = JSONObject()
            .put("jsonrpc", "2.0")
            .put("method", "notifications/initialized")
            .put("params", JSONObject())
        val reply = dispatch(request, version = null, methodHeader = null)
        assertEquals(202, reply.status)
        assertNull(reply.body)
    }

    @Test
    fun `tool call name header must match body and calls the tool when valid`() {
        val mismatched = dispatch(
            modernRequest(10, "tools/call", JSONObject().put("name", "omnicontrol_tap")),
            nameHeader = "omnicontrol_read_screen"
        )
        assertEquals(400, mismatched.status)
        assertEquals(-32020, mismatched.body!!.getJSONObject("error").getInt("code"))

        var called = ""
        val ok = dispatch(
            modernRequest(11, "tools/call", JSONObject().put("name", "omnicontrol_device_status")),
            nameHeader = "omnicontrol_device_status"
        ) { name -> called = name; McpProtocol.toolResult(11, "ok", false) }
        assertEquals(200, ok.status)
        assertEquals("omnicontrol_device_status", called)
        assertEquals("complete", ok.body!!.getJSONObject("result").getString("resultType"))
    }

    @Test
    fun `empty prompts list is answered without an error`() {
        val reply = dispatch(modernRequest(12, "prompts/list"))
        assertEquals(200, reply.status)
        assertEquals(0, reply.body!!.getJSONObject("result").getJSONArray("prompts").length())
    }

    @Test
    fun `tool errors still return a complete result with isError`() {
        val error = McpProtocol.toolResult(13, "Accessibility is off", true)
        val result = error.getJSONObject("result")
        assertNotNull(result.getJSONArray("content"))
        assertEquals(true, result.getBoolean("isError"))
        assertEquals("complete", result.getString("resultType"))
    }
}
