package com.omnicontrol

import com.omnicontrol.mcp.McpProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards the version mismatch that shipped in 0.3.0: the APK said 0.3.1 while
 * the MCP server still reported 0.3.0. There is now one source of truth and
 * this test fails when Gradle, the runtime constants or the protocol drift.
 */
class OmniVersionConsistencyTest {
    private fun buildFile(): File {
        val candidates = listOf(File("build.gradle.kts"), File("app/build.gradle.kts"))
        return candidates.firstOrNull { it.exists() }
            ?: throw AssertionError("Cannot find build.gradle.kts from ${File(".").absolutePath}")
    }

    @Test
    fun `gradle version matches the runtime version`() {
        val text = buildFile().readText()
        val versionName = Regex("versionName\\s*=\\s*\"([^\"]+)\"").find(text)?.groupValues?.get(1)
        val versionCode = Regex("versionCode\\s*=\\s*(\\d+)").find(text)?.groupValues?.get(1)?.toInt()
        assertEquals("versionName in build.gradle.kts", OmniVersion.NAME, versionName)
        assertEquals("versionCode in build.gradle.kts", OmniVersion.CODE, versionCode)
    }

    @Test
    fun `mcp server info uses the app version`() {
        assertEquals(OmniVersion.NAME, McpProtocol.SERVER_VERSION)
        val serverInfo = McpProtocol.discoverResult()
            .getJSONObject("_meta")
            .getJSONObject("io.modelcontextprotocol/serverInfo")
        assertEquals(OmniVersion.NAME, serverInfo.getString("version"))
        assertEquals("OmniControl", serverInfo.getString("name"))
    }

    @Test
    fun `version name and code are positive`() {
        assertTrue(OmniVersion.NAME.matches(Regex("\\d+\\.\\d+\\.\\d+")))
        assertTrue(OmniVersion.CODE > 0)
    }
}
