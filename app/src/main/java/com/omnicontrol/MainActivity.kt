package com.omnicontrol

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omnicontrol.capture.CaptureRequestGate
import com.omnicontrol.capture.ScreenCaptureService
import com.omnicontrol.capture.ScreenCaptureState
import com.omnicontrol.capture.ScreenshotStoreHolder
import com.omnicontrol.mcp.ConnectedClient
import com.omnicontrol.mcp.McpRelayService
import com.omnicontrol.mcp.McpServerService
import com.omnicontrol.mcp.PendingAuthRequest
import com.omnicontrol.mcp.RelayEvent
import com.omnicontrol.mcp.RelayNotifications
import com.omnicontrol.mcp.RelayState
import com.omnicontrol.overlay.FloatingControlService
import com.omnicontrol.security.ControlSafetyState
import com.omnicontrol.security.DeviceIdentity
import com.omnicontrol.security.PermissionStatus
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Background = Color(0xFF070B08)
private val Panel = Color(0xFF101A13)
private val PanelDeep = Color(0xFF0A130D)
private val PanelButton = Color(0xFF1B2B20)
private val Neon = Color(0xFF28E879)
private val Muted = Color(0xFF91A398)
private val TextMain = Color(0xFFE8F1EA)
private val Danger = Color(0xFF641B1B)
private val Warning = Color(0xFFFFB27A)

class MainActivity : ComponentActivity() {
    private lateinit var identity: DeviceIdentity
    private val accessibilityState = mutableStateOf("Checking")
    private val overlayState = mutableStateOf("Checking")
    private val controlEnabledState = mutableStateOf(true)
    private val keyStatusState = mutableStateOf("Checking")
    private val captureState = mutableStateOf("Not running")
    private val captureGate = CaptureRequestGate()
    private val captureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        val granted = captureGate.onConsentResult(result.resultCode == Activity.RESULT_OK && data != null)
        if (!granted || data == null) {
            captureState.value = "Consent denied"
            Toast.makeText(this, "Screen capture was not granted", Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        try {
            startForegroundService(ScreenCaptureService.startIntent(this, result.resultCode, data))
            captureState.value = "Starting…"
        } catch (error: Throwable) {
            captureState.value = "Cannot start capture: ${error.message ?: error.javaClass.simpleName}"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        identity = DeviceIdentity(this)
        RelayState.deviceId = identity.deviceId
        keyStatusState.value = if (identity.ensureSigningKey()) "Secure key ready" else "Keystore unavailable"
        refreshPermissionStates()
        controlEnabledState.value = ControlSafetyState.isEnabled(this)
        RelayNotifications.ensureChannels(this)
        startForegroundService(Intent(this, McpServerService::class.java))
        startForegroundService(Intent(this, McpRelayService::class.java))
        requestNotificationPermissionIfNeeded()

        setContent {
            val now = rememberTick()
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Background,
                    surface = Panel,
                    primary = Neon,
                    onPrimary = Color(0xFF041008),
                    onBackground = TextMain,
                    onSurface = TextMain
                )
            ) {
                Dashboard(
                    deviceId = identity.deviceId,
                    mcpUrl = "${McpRelayService.RELAY_BASE_URL}/mcp/${identity.deviceId}",
                    now = now,
                    mcpStatus = if (McpServerService.isRunning) "Running (local bridge)" else "Starting…",
                    keyStatus = keyStatusState.value,
                    accessibility = accessibilityState.value,
                    overlay = overlayState.value,
                    captureStatus = liveCaptureStatus(),
                    controlEnabled = controlEnabledState.value,
                    onApprove = { McpRelayService.requestDecision(this, it, "approve") },
                    onDeny = { McpRelayService.requestDecision(this, it, "deny") },
                    onDisconnectClient = { McpRelayService.requestRevoke(this, it) },
                    onDisconnectAll = { McpRelayService.requestRevoke(this, "") },
                    onReconnect = { McpRelayService.requestReconnect(this) },
                    onCopyMcp = { copyText("MCP URL", "${McpRelayService.RELAY_BASE_URL}/mcp/${identity.deviceId}") },
                    onCopyName = { copyText("MCP name", MCP_NAME) },
                    onToggleControl = {
                        val next = !controlEnabledState.value
                        if (!next) McpServerService.emergencyStop()
                        ControlSafetyState.setEnabled(this, next)
                        controlEnabledState.value = next
                    },
                    onScreenCapture = {
                        when (captureGate.onButtonPressed(ScreenCaptureState.running)) {
                            CaptureRequestGate.Action.STOP -> {
                                ScreenCaptureService.stop(this)
                                captureState.value = "Not running"
                            }
                            CaptureRequestGate.Action.IGNORE ->
                                Toast.makeText(this, "Finish the screen-capture prompt first", Toast.LENGTH_SHORT).show()
                            CaptureRequestGate.Action.LAUNCH -> {
                                captureState.value = "Waiting for consent…"
                                try {
                                    val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE)
                                        as android.media.projection.MediaProjectionManager
                                    captureLauncher.launch(manager.createScreenCaptureIntent())
                                } catch (error: Throwable) {
                                    captureGate.onLaunchFailed()
                                    captureState.value =
                                        "Cannot open capture consent: ${error.message ?: error.javaClass.simpleName}"
                                }
                            }
                        }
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

    override fun onResume() {
        super.onResume()
        if (::identity.isInitialized) {
            refreshPermissionStates()
            controlEnabledState.value = ControlSafetyState.isEnabled(this)
            // Picks up pending authorization requests and connected clients
            // whenever the owner opens or returns to the app.
            McpRelayService.requestRefresh(this)
        }
    }

    /** Live capture status: the service state wins over the last button press. */
    private fun liveCaptureStatus(): String = when {
        ScreenCaptureState.running ->
            "Running (${ScreenCaptureState.width}x${ScreenCaptureState.height})"
        captureGate.isRequesting -> "Waiting for consent…"
        ScreenCaptureState.lastError.isNotBlank() -> ScreenCaptureState.lastError
        // Keep clear, actionable messages; drop stale "Starting…" text.
        captureState.value.startsWith("Cannot") || captureState.value.startsWith("Consent") ->
            captureState.value
        else -> "Not running"
    }

    private fun refreshPermissionStates() {
        accessibilityState.value =
            if (PermissionStatus.accessibilityEnabled(this)) "Enabled" else "Not enabled"
        overlayState.value =
            if (PermissionStatus.overlayGranted(this)) "Granted" else "Not granted"
        captureState.value = when {
            ScreenCaptureState.running -> "Running (${ScreenCaptureState.width}x${ScreenCaptureState.height})"
            ScreenCaptureState.lastError.isNotBlank() -> ScreenCaptureState.lastError
            else -> "Not running"
        }
        ScreenshotStoreHolder.store(this)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 501)
        }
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
private fun rememberTick(): Long {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }
    return now
}

@Composable
private fun Dashboard(
    deviceId: String,
    mcpUrl: String,
    now: Long,
    mcpStatus: String,
    keyStatus: String,
    accessibility: String,
    overlay: String,
    captureStatus: String,
    controlEnabled: Boolean,
    onApprove: (String) -> Unit,
    onDeny: (String) -> Unit,
    onDisconnectClient: (String) -> Unit,
    onDisconnectAll: () -> Unit,
    onReconnect: () -> Unit,
    onCopyMcp: () -> Unit,
    onCopyName: () -> Unit,
    onToggleControl: () -> Unit,
    onAccessibilitySettings: () -> Unit,
    onFloatingControl: () -> Unit,
    onScreenCapture: () -> Unit
) {
    val connected = RelayState.connected
    val pending = RelayState.pending
    val clients = RelayState.clients
    val history = RelayState.history
    val lastError = RelayState.lastError

    Surface(modifier = Modifier.fillMaxSize(), color = Background) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("OMNICONTROL", color = Neon, fontSize = 21.sp, fontWeight = FontWeight.Black)
                    Text("SECURE DEVICE CONNECTION", color = Muted, fontSize = 10.sp, letterSpacing = 2.sp)
                }
                val (pillText, pillColor) = when {
                    connected -> "● RELAY ONLINE" to Neon
                    RelayState.connecting -> "● CONNECTING" to Warning
                    else -> "● OFFLINE" to Muted
                }
                Text(pillText, color = pillColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }

            if (lastError.isNotBlank()) {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .background(Color(0xFF2A1712), RoundedCornerShape(16.dp))
                        .border(1.dp, Color(0xFF5A3026), RoundedCornerShape(16.dp))
                        .padding(14.dp)
                ) {
                    Text("CONNECTION NOTICE", color = Warning, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(lastError, color = TextMain, fontSize = 12.sp)
                }
            }

            PendingSection(pending, RelayState.decidingRequestId, now, onApprove, onDeny)
            ConnectSection(deviceId, mcpUrl, connected, onCopyMcp, onCopyName)
            ClientsSection(clients, onDisconnectClient, onDisconnectAll)
            HistorySection(history)
            DiagnosticsSection(
                mcpStatus = mcpStatus,
                keyStatus = keyStatus,
                accessibility = accessibility,
                overlay = overlay,
                registered = RelayState.registered,
                backendReachable = RelayState.backendReachable,
                backendVersion = RelayState.backendVersion,
                lastSyncAt = RelayState.lastSyncAt,
                captureStatus = captureStatus,
                controlEnabled = controlEnabled,
                onReconnect = onReconnect,
                onFloatingControl = onFloatingControl,
                onAccessibilitySettings = onAccessibilitySettings,
                onToggleControl = onToggleControl,
                onScreenCapture = onScreenCapture
            )

            Text(
                "DEVICE-SPECIFIC IDENTITY • OAUTH 2.1 + PKCE • ANDROID KEYSTORE",
                modifier = Modifier.align(Alignment.CenterHorizontally),
                color = Muted,
                fontSize = 9.sp,
                letterSpacing = 1.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(20.dp)).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(title, color = Neon, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
        content()
    }
}

@Composable
private fun PendingSection(
    pending: List<PendingAuthRequest>,
    decidingRequestId: String,
    now: Long,
    onApprove: (String) -> Unit,
    onDeny: (String) -> Unit
) {
    SectionCard("CONNECTION REQUESTS") {
        if (pending.isEmpty()) {
            Text(
                "No pending requests. When ChatGPT (or another AI client) tries to connect, the request appears here and as a notification.",
                color = Muted, fontSize = 12.sp
            )
            return@SectionCard
        }
        pending.forEachIndexed { index, request ->
            if (index > 0) Spacer(Modifier.height(6.dp))
            Column(
                modifier = Modifier.fillMaxWidth()
                    .background(PanelDeep, RoundedCornerShape(16.dp))
                    .border(1.dp, Color(0xFF27402F), RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("${request.clientName} wants to connect", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text("Permissions requested: ${request.scope}", color = Muted, fontSize = 11.sp)
                Text("Match this code with the browser page:", color = Muted, fontSize = 11.sp)
                Text(
                    request.verificationCode.ifBlank { "—" },
                    color = Neon, fontSize = 28.sp, fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace, letterSpacing = 4.sp
                )
                val remainingMs = (request.expiresAt - now).coerceAtLeast(0)
                val minutes = remainingMs / 60000
                val seconds = (remainingMs % 60000) / 1000
                Text(
                    if (remainingMs > 0) "Expires in %d:%02d".format(minutes, seconds) else "Expired — waiting for the server to close it",
                    color = if (remainingMs > 20000) Muted else Warning,
                    fontSize = 11.sp
                )
                val busy = decidingRequestId == request.id
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { onApprove(request.id) },
                        enabled = !busy && remainingMs > 0,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Neon, contentColor = Color(0xFF041008)),
                        shape = RoundedCornerShape(12.dp)
                    ) { Text(if (busy) "WORKING…" else "APPROVE", fontWeight = FontWeight.Bold) }
                    Button(
                        onClick = { onDeny(request.id) },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Danger, contentColor = Color.White),
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("DENY", fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

@Composable
private fun ConnectSection(
    deviceId: String,
    mcpUrl: String,
    connected: Boolean,
    onCopyMcp: () -> Unit,
    onCopyName: () -> Unit
) {
    SectionCard("CONNECT WITH CHATGPT") {
        Text("Device identity", color = Muted, fontSize = 11.sp)
        Text(deviceId, color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        Text("MCP server URL", color = Muted, fontSize = 11.sp)
        Text(mcpUrl, color = TextMain, fontSize = 12.sp)
        Button(
            onClick = onCopyMcp,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Neon, contentColor = Color(0xFF041008)),
            shape = RoundedCornerShape(12.dp)
        ) { Text("COPY MCP URL", fontWeight = FontWeight.Bold) }
        Button(
            onClick = onCopyName,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = PanelButton, contentColor = Color.White),
            shape = RoundedCornerShape(12.dp)
        ) { Text("COPY MCP NAME", fontWeight = FontWeight.Bold) }
        Text(
            "How it works:\n1. In ChatGPT, add the URL above as a connector.\n2. ChatGPT opens a browser page that waits for approval.\n3. Approve the request right here in OmniControl.\nNo tokens to copy or paste.",
            color = Muted, fontSize = 12.sp
        )
        if (!connected) {
            Text("Relay is reconnecting. Approval still works once the relay is online.", color = Warning, fontSize = 11.sp)
        }
    }
}

@Composable
private fun ClientsSection(
    clients: List<ConnectedClient>,
    onDisconnectClient: (String) -> Unit,
    onDisconnectAll: () -> Unit
) {
    SectionCard("CONNECTED CLIENTS") {
        if (clients.isEmpty()) {
            Text("No AI client is connected to this device.", color = Muted, fontSize = 12.sp)
            return@SectionCard
        }
        clients.forEach { client ->
            Column(
                modifier = Modifier.fillMaxWidth()
                    .background(PanelDeep, RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(client.name, color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text("Scopes: ${client.scopes.joinToString(", ").ifBlank { "mcp" }}", color = Muted, fontSize = 11.sp)
                Text(
                    "Access tokens: ${client.accessTokens} · Refresh sessions: ${client.refreshSessions}",
                    color = Muted, fontSize = 11.sp
                )
                Text("Connected: ${formatDateTime(client.connectedAt)}", color = Muted, fontSize = 11.sp)
                Button(
                    onClick = { onDisconnectClient(client.clientId) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = PanelButton, contentColor = Color.White),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("DISCONNECT THIS CLIENT", fontSize = 12.sp) }
            }
        }
        Button(
            onClick = onDisconnectAll,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3A2020), contentColor = Color.White),
            shape = RoundedCornerShape(12.dp)
        ) { Text("DISCONNECT ALL CLIENTS", fontWeight = FontWeight.Bold) }
        Text("Disconnecting revokes access and refresh tokens for the client immediately.", color = Muted, fontSize = 10.sp)
    }
}

@Composable
private fun HistorySection(history: List<RelayEvent>) {
    SectionCard("CONNECTION HISTORY") {
        if (history.isEmpty()) {
            Text("No activity yet.", color = Muted, fontSize = 12.sp)
            return@SectionCard
        }
        history.take(12).forEach { event ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(event.title, color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(event.detail, color = Muted, fontSize = 11.sp)
                }
                Text(formatTime(event.timestamp), color = Muted, fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun DiagnosticsSection(
    mcpStatus: String,
    keyStatus: String,
    accessibility: String,
    overlay: String,
    registered: Boolean,
    backendReachable: Boolean?,
    backendVersion: String,
    lastSyncAt: Long,
    captureStatus: String,
    controlEnabled: Boolean,
    onReconnect: () -> Unit,
    onFloatingControl: () -> Unit,
    onAccessibilitySettings: () -> Unit,
    onToggleControl: () -> Unit,
    onScreenCapture: () -> Unit
) {
    SectionCard("DIAGNOSTICS") {
        DiagnosticRow("Relay connection", if (RelayState.connected) "Connected" else if (RelayState.connecting) "Connecting…" else "Offline")
        DiagnosticRow("Device registered", if (registered) "Yes" else "No")
        DiagnosticRow(
            "Backend health",
            when (backendReachable) {
                true -> "Online" + if (backendVersion.isNotBlank()) " (v$backendVersion)" else ""
                false -> "Unreachable"
                null -> "Checking…"
            }
        )
        DiagnosticRow("Last sync", if (lastSyncAt > 0) formatTime(lastSyncAt) else "—")
        DiagnosticRow("MCP server", mcpStatus)
        DiagnosticRow("Android Keystore", keyStatus)
        DiagnosticRow("Accessibility", accessibility)
        DiagnosticRow("Overlay permission", overlay)
        DiagnosticRow("Screen capture", captureStatus)
        Spacer(Modifier.height(2.dp))
        Button(
            onClick = onReconnect,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = PanelButton, contentColor = Color.White),
            shape = RoundedCornerShape(12.dp)
        ) { Text("RECONNECT RELAY NOW", fontWeight = FontWeight.Bold) }
        Button(
            onClick = onFloatingControl,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Neon, contentColor = Color(0xFF041008)),
            shape = RoundedCornerShape(12.dp)
        ) { Text("ENABLE FLOATING AI BUBBLE", fontWeight = FontWeight.Bold) }
        Button(
            onClick = onScreenCapture,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = PanelButton, contentColor = Color.White),
            shape = RoundedCornerShape(12.dp)
        ) { Text(if (captureStatus.startsWith("Running") || captureStatus == "Starting…") "STOP SCREEN CAPTURE" else "ENABLE SCREEN CAPTURE", color = Color.White) }
        Button(
            onClick = onAccessibilitySettings,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = PanelButton, contentColor = Color.White),
            shape = RoundedCornerShape(12.dp)
        ) { Text("OPEN ACCESSIBILITY SETTINGS", color = Color.White) }
        Button(
            onClick = onToggleControl,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (controlEnabled) Danger else Neon,
                contentColor = if (controlEnabled) Color.White else Color(0xFF041008)
            ),
            shape = RoundedCornerShape(12.dp)
        ) { Text(if (controlEnabled) "EMERGENCY STOP (CANCELS ALL TASKS)" else "ENABLE REMOTE CONTROL", fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun DiagnosticRow(label: String, status: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = TextMain, fontSize = 12.sp)
        Text(status, color = Muted, fontSize = 11.sp)
    }
}

private fun formatTime(timestamp: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))

private fun formatDateTime(timestamp: Long): String =
    SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(timestamp))
