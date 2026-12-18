package com.omnicontrol

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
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
import com.omnicontrol.mcp.McpRelayService
import com.omnicontrol.mcp.McpServerService
import com.omnicontrol.overlay.FloatingControlService
import com.omnicontrol.security.ControlSafetyState
import com.omnicontrol.security.DeviceIdentity
import com.omnicontrol.security.PermissionStatus
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private val Background = Color(0xFF070B08)
private val Panel = Color(0xFF101A13)
private val Neon = Color(0xFF28E879)
private val Muted = Color(0xFF91A398)

class MainActivity : ComponentActivity() {
    private lateinit var identity: DeviceIdentity
    private val accessibilityState = mutableStateOf("Checking")
    private val overlayState = mutableStateOf("Checking")
    private val controlEnabledState = mutableStateOf(true)
    private val relayState = mutableStateOf("Connecting")
    private val mcpUrlState = mutableStateOf("")
    private val pairingCodeState = mutableStateOf("")
    private val manualTokenState = mutableStateOf("")
    private val tokenActionState = mutableStateOf("Ready")
    private val relayReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            relayState.value = if (intent?.getBooleanExtra("connected", false) == true) "Connected" else "Disconnected / retrying"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        identity = DeviceIdentity(this)
        refreshPermissionStates()
        controlEnabledState.value = ControlSafetyState.isEnabled(this)
        relayState.value = if (McpRelayService.isConnected) "Connected" else "Connecting"
        val keyReady = identity.ensureSigningKey()
        startForegroundService(Intent(this, McpServerService::class.java))
        startForegroundService(Intent(this, McpRelayService::class.java))
        val publicLinkKey = McpCredentialStore(this).getOrCreatePublicLinkKey()
        mcpUrlState.value = "${McpRelayService.RELAY_BASE_URL}/mcp/${identity.deviceId}/$publicLinkKey"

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
                    mcpStatus = if (McpServerService.isRunning) "Running (local bridge)" else "Failed to start",
                    relayStatus = relayState.value,
                    mcpUrl = mcpUrlState.value,
                    pairingCode = pairingCodeState.value,
                    manualToken = manualTokenState.value,
                    tokenActionStatus = tokenActionState.value,
                    onGeneratePairingCode = { requestDeviceCredential("pairing-code", "pairing_code") { pairingCodeState.value = it } },
                    onCopyPairingCode = { if (pairingCodeState.value.isNotBlank()) copyText("Pairing code", pairingCodeState.value) },
                    onCopyManualToken = { if (manualTokenState.value.isNotBlank()) copyText("OmniControl access token", manualTokenState.value) },
                    onGenerateManualToken = { requestDeviceCredential("manual-token", "access_token") { manualTokenState.value = it } },
                    onRevokeManualTokens = { requestDeviceCredential("revoke-tokens", "revoked") { manualTokenState.value = ""; tokenActionState.value = "Tokens revoked: $it" } },
                    accessibility = accessibilityState.value,
                    overlay = overlayState.value,
                    controlEnabled = controlEnabledState.value,
                    onCopyMcp = {
                        copyText("OmniControl MCP URL", mcpUrlState.value)
                    },
                    onCopyName = { copyText("MCP name", MCP_NAME) },
                    onRotateMcp = {
                        runCatching {
                            val newKey = McpCredentialStore(this).rotatePublicLinkKey()
                            mcpUrlState.value = "${McpRelayService.RELAY_BASE_URL}/mcp/${identity.deviceId}/$newKey"
                            startForegroundService(
                                Intent(this, McpRelayService::class.java).setAction(McpRelayService.ACTION_RECONNECT)
                            )
                            Toast.makeText(this, "New MCP link created. The old link will be revoked after relay reconnects.", Toast.LENGTH_LONG).show()
                        }.onFailure {
                            Toast.makeText(this, "Could not rotate MCP link: ${it.message ?: "unknown error"}", Toast.LENGTH_LONG).show()
                        }
                    },
                    onToggleControl = {
                        val next = !controlEnabledState.value
                        ControlSafetyState.setEnabled(this, next)
                        controlEnabledState.value = next
                    },
                    onAccessibilitySettings = {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    onFloatingControl = {
                        if (PermissionStatus.overlayGranted(this)) {
                            startForegroundService(Intent(this, FloatingControlService::class.java))
                            Toast.makeText(this, "Floating AI bubble started", Toast.LENGTH_SHORT).show()
                        } else {
                            startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:$packageName")
                                )
                            )
                        }
                    }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = android.content.IntentFilter(McpRelayService.ACTION_CONNECTION_STATE)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(relayReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(relayReceiver, filter)
        }
        relayState.value = if (McpRelayService.isConnected) "Connected" else "Connecting"
    }

    override fun onStop() {
        runCatching { unregisterReceiver(relayReceiver) }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (::identity.isInitialized) {
            refreshPermissionStates()
            controlEnabledState.value = ControlSafetyState.isEnabled(this)
            relayState.value = if (McpRelayService.isConnected) "Connected" else "Connecting"
            if (PermissionStatus.overlayGranted(this) && !FloatingControlService.isRunning) {
                startForegroundService(Intent(this, FloatingControlService::class.java))
            }
        }
    }

    private fun refreshPermissionStates() {
        accessibilityState.value =
            if (PermissionStatus.accessibilityEnabled(this)) "Enabled" else "Not enabled"
        overlayState.value =
            if (PermissionStatus.overlayGranted(this)) "Granted" else "Not granted"
    }

    private fun requestDeviceCredential(endpoint: String, responseField: String, onSuccess: (String) -> Unit) {
        tokenActionState.value = "Working…"
        Thread {
            var connection: HttpURLConnection? = null
            try {
                val credential = McpCredentialStore(this).getOrCreateToken()
                connection = (URL("${McpRelayService.RELAY_BASE_URL}/device/${identity.deviceId}/$endpoint").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15000
                    readTimeout = 15000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer $credential")
                    setRequestProperty("Content-Type", "application/json")
                }
                connection.outputStream.use { it.write("{}".toByteArray()) }
                val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
                val payload = stream.bufferedReader().use { it.readText() }
                if (connection.responseCode !in 200..299) throw IllegalStateException(JSONObject(payload).optString("error", "HTTP ${connection.responseCode}"))
                val value = JSONObject(payload).optString(responseField)
                runOnUiThread { onSuccess(value); tokenActionState.value = "Ready" }
            } catch (error: Exception) {
                runOnUiThread { tokenActionState.value = "Failed: ${error.message ?: "network error"}"; Toast.makeText(this, tokenActionState.value, Toast.LENGTH_LONG).show() }
            } finally { connection?.disconnect() }
        }.start()
    }

    private fun copyText(label: String, value: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(this, "$label copied", Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val MCP_NAME = "OmniControl"
    }
}

@Composable
private fun Dashboard(
    deviceId: String,
    keyStatus: String,
    mcpStatus: String,
    relayStatus: String,
    mcpUrl: String,
    pairingCode: String,
    manualToken: String,
    tokenActionStatus: String,
    onGeneratePairingCode: () -> Unit,
    onCopyPairingCode: () -> Unit,
    onGenerateManualToken: () -> Unit,
    onCopyManualToken: () -> Unit,
    onRevokeManualTokens: () -> Unit,
    accessibility: String,
    overlay: String,
    controlEnabled: Boolean,
    onCopyMcp: () -> Unit,
    onCopyName: () -> Unit,
    onRotateMcp: () -> Unit,
    onToggleControl: () -> Unit,
    onAccessibilitySettings: () -> Unit,
    onFloatingControl: () -> Unit
) {
    val showRotateDialog = remember { mutableStateOf(false) }
    Surface(modifier = Modifier.fillMaxSize(), color = Background) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            if (showRotateDialog.value) {
                AlertDialog(
                    onDismissRequest = { showRotateDialog.value = false },
                    title = { Text("Regenerate MCP link?") },
                    text = { Text("This creates a new private link for this phone. The previous link will stop working after the phone reconnects to Cloudflare. Update the MCP connection in ChatGPT afterward.") },
                    confirmButton = {
                        TextButton(onClick = {
                            showRotateDialog.value = false
                            onRotateMcp()
                        }) { Text("Regenerate") }
                    },
                    dismissButton = {
                        TextButton(onClick = { showRotateDialog.value = false }) { Text("Cancel") }
                    }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("OMNICONTROL", color = Neon, fontSize = 21.sp, fontWeight = FontWeight.Black)
                    Text("DEVICE CONTROL AGENT", color = Muted, fontSize = 10.sp, letterSpacing = 2.sp)
                }
                Text(if (mcpStatus.startsWith("Running")) "● LOCAL ONLINE" else "● OFFLINE", color = if (mcpStatus.startsWith("Running")) Neon else Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }

            Column(
                modifier = Modifier.fillMaxWidth()
                    .background(Panel, RoundedCornerShape(20.dp)).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text("MCP CONNECTION", color = Neon, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(deviceId, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Text("Remote MCP endpoint", color = Muted, fontSize = 11.sp)
                Text(mcpUrl, color = Color.White, fontSize = 12.sp)
                Button(
                    onClick = onCopyMcp,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Neon),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("COPY MCP", fontWeight = FontWeight.Bold) }
                Button(
                    onClick = onCopyName,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1B2B20)),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("COPY MCP NAME", color = Color.White, fontWeight = FontWeight.Bold) }
                Button(
                    onClick = { showRotateDialog.value = true },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3A2420)),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("REGENERATE MCP LINK", color = Color.White, fontWeight = FontWeight.Bold) }
                Text("OAuth 2.1 + PKCE endpoint. The URL is not a secret; access requires an approved token.", color = Muted, fontSize = 10.sp)
                Button(onClick = onGeneratePairingCode, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1B2B20)), shape = RoundedCornerShape(12.dp)) { Text("GENERATE 5-MINUTE PAIRING CODE", color = Color.White) }
                if (pairingCode.isNotBlank()) {
                    Text("PAIRING CODE: $pairingCode", color = Neon, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                    Button(onClick = onCopyPairingCode, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1B2B20))) { Text("COPY PAIRING CODE", color = Color.White) }
                }
                Button(onClick = onGenerateManualToken, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Neon), shape = RoundedCornerShape(12.dp)) { Text("GENERATE MANUAL ACCESS TOKEN", fontWeight = FontWeight.Bold) }
                if (manualToken.isNotBlank()) {
                    Text("MANUAL TOKEN — copy it now; it is only displayed in this session.", color = Muted, fontSize = 10.sp)
                    Text(manualToken, color = Color.White, fontSize = 11.sp)
                    Button(onClick = onCopyManualToken, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1B2B20))) { Text("COPY ACCESS TOKEN", color = Color.White) }
                }
                Button(onClick = onRevokeManualTokens, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3A2420)), shape = RoundedCornerShape(12.dp)) { Text("REVOKE ALL ACCESS TOKENS", color = Color.White) }
                Text(tokenActionStatus, color = Muted, fontSize = 10.sp)
            }

            Column(
                modifier = Modifier.fillMaxWidth()
                    .background(Panel, RoundedCornerShape(20.dp)).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp)
            ) {
                Text("DEVICE DIAGNOSTICS", color = Neon, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                DiagnosticRow("MCP server", mcpStatus)
                DiagnosticRow("Cloudflare relay", relayStatus)
                DiagnosticRow("Device identity", deviceId)
                DiagnosticRow("Android Keystore", keyStatus)
                DiagnosticRow("Accessibility", accessibility)
                DiagnosticRow("Overlay permission", overlay)
                Button(
                    onClick = onFloatingControl,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Neon),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("ENABLE FLOATING AI BUBBLE", fontWeight = FontWeight.Bold) }
                Button(
                    onClick = onAccessibilitySettings,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1B2B20)),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("OPEN ACCESSIBILITY SETTINGS", color = Color.White) }
                Button(
                    onClick = onToggleControl,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = if (controlEnabled) Color(0xFF641B1B) else Neon),
                    shape = RoundedCornerShape(12.dp)
                ) { Text(if (controlEnabled) "EMERGENCY STOP" else "ENABLE REMOTE CONTROL", color = Color.White, fontWeight = FontWeight.Bold) }
            }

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
