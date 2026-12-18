package com.omnicontrol

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omnicontrol.mcp.McpCredentialStore
import com.omnicontrol.mcp.McpServerService
import org.json.JSONObject
import com.omnicontrol.security.DeviceIdentity
import com.omnicontrol.security.PermissionStatus

private val Background = Color(0xFF070B08)
private val Panel = Color(0xFF101A13)
private val Neon = Color(0xFF28E879)
private val Muted = Color(0xFF91A398)

class MainActivity : ComponentActivity() {
    private lateinit var identity: DeviceIdentity
    private val accessibilityState = mutableStateOf("Checking")
    private val overlayState = mutableStateOf("Checking")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        identity = DeviceIdentity(this)
        accessibilityState.value = if (PermissionStatus.accessibilityEnabled(this)) "Enabled" else "Not enabled"
        overlayState.value = if (PermissionStatus.overlayGranted(this)) "Granted" else "Not granted"
        val keyReady = identity.ensureSigningKey()
        startService(Intent(this, McpServerService::class.java))

        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                background = Background,
                surface = Panel,
                primary = Neon,
                onPrimary = Color(0xFF041008),
                onBackground = Color(0xFFE8F1EA),
                onSurface = Color(0xFFE8F1EA)
            )) {
                Dashboard(
                    deviceId = identity.deviceId,
                    keyStatus = if (keyReady) "Secure key ready" else "Keystore unavailable",
                    accessibility = if (PermissionStatus.accessibilityEnabled(this)) "Enabled" else "Not enabled",
                    overlay = if (PermissionStatus.overlayGranted(this)) "Granted" else "Not granted",
                    onCopyMcp = {
                        val token = McpCredentialStore(this).getOrCreateToken()
                        val config = JSONObject().put("url", MCP_URL)
                            .put("headers", JSONObject().put("Authorization", "Bearer $token"))
                        copyText("OmniControl MCP config", config.toString(2))
                    },
                    onCopyName = { copyText("MCP name", MCP_NAME) }
                )
            }
        }
    }

    override fun onResume() {\n        super.onResume()\n        if (::identity.isInitialized) {\n            accessibilityState.value = if (PermissionStatus.accessibilityEnabled(this)) "Enabled" else "Not enabled"\n            overlayState.value = if (PermissionStatus.overlayGranted(this)) "Granted" else "Not granted"\n        }\n    }\n\n    private fun copyText(label: String, value: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(this, "$label copied", Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val MCP_NAME = "OmniControl"
        // Loopback is intentionally local-only. A secure public HTTPS relay is a separate phase.
        private const val MCP_URL = "http://127.0.0.1:8765/mcp"
    }
}

@Composable
private fun Dashboard(
    deviceId: String,
    keyStatus: String,
    accessibility: String,
    overlay: String,
    onCopyMcp: () -> Unit,
    onCopyName: () -> Unit
) {
    Surface(modifier = Modifier.fillMaxSize(), color = Background) {
        Column(
            modifier = Modifier.fillMaxSize().padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("OMNICONTROL", color = Neon, fontSize = 21.sp, fontWeight = FontWeight.Black)
                    Text("DEVICE CONTROL AGENT", color = Muted, fontSize = 10.sp, letterSpacing = 2.sp)
                }
                Text("● LOCAL READY", color = Neon, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }

            Column(
                modifier = Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(20.dp)).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text("MCP CONNECTION", color = Neon, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(deviceId, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Text("Local MCP endpoint", color = Muted, fontSize = 11.sp)
                Text("http://127.0.0.1:8765/mcp", color = Color.White, fontSize = 12.sp)
                Button(
                    onClick = onCopyMcp,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Neon),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("COPY MCP CONFIG", fontWeight = FontWeight.Bold) }
                Button(
                    onClick = onCopyName,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1B2B20)),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("COPY MCP NAME", color = Color.White, fontWeight = FontWeight.Bold) }
                Text("Copies the endpoint and device authorization header. This endpoint is local to this Android device; remote AI access requires a secure HTTPS relay.", color = Muted, fontSize = 10.sp)
            }

            Column(
                modifier = Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(20.dp)).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp)
            ) {
                Text("DEVICE DIAGNOSTICS", color = Neon, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                DiagnosticRow("MCP server", "Starting")
                DiagnosticRow("Device identity", deviceId)
                DiagnosticRow("Android Keystore", keyStatus)
                DiagnosticRow("Accessibility", accessibility)
                DiagnosticRow("Overlay permission", overlay)
            }

            Spacer(Modifier.weight(1f))
            Text(
                "DEVICE-SPECIFIC IDENTITY • LOCAL MCP TRANSPORT",
                modifier = Modifier.align(Alignment.CenterHorizontally),
                color = Muted,
                fontSize = 9.sp,
                letterSpacing = 1.sp
            )
        }
    }
}

@Composable
private fun DiagnosticRow(label: String, status: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Color.White, fontSize = 12.sp)
        Text(status, color = Muted, fontSize = 11.sp)
    }
}
