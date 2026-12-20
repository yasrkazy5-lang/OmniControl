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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.omnicontrol.capture.CaptureRequestGate
import com.omnicontrol.capture.ScreenCaptureService
import com.omnicontrol.capture.ScreenCaptureState
import com.omnicontrol.capture.ScreenshotStoreHolder
import com.omnicontrol.diagnostics.ActivityOutcome
import com.omnicontrol.diagnostics.Diagnostics
import com.omnicontrol.drawing.DrawingOverlayService
import com.omnicontrol.mcp.McpRelayService
import com.omnicontrol.mcp.McpServerService
import com.omnicontrol.mcp.RelayNotifications
import com.omnicontrol.mcp.RelayState
import com.omnicontrol.overlay.FloatingControlService
import com.omnicontrol.security.ApprovalMode
import com.omnicontrol.security.ApprovalSettings
import com.omnicontrol.security.ControlSafetyState
import com.omnicontrol.security.DeviceIdentity
import com.omnicontrol.security.PermissionStatus
import com.omnicontrol.security.SafetySettings
import com.omnicontrol.security.TrustedExecutionMode
import com.omnicontrol.ui.OmniActions
import com.omnicontrol.ui.OmniApp
import com.omnicontrol.ui.OmniUiState
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private lateinit var identity: DeviceIdentity
    private lateinit var safetySettings: SafetySettings
    private lateinit var trustedMode: TrustedExecutionMode
    private lateinit var approvalSettings: ApprovalSettings

    private val accessibilityState = mutableStateOf("Checking")
    private val overlayState = mutableStateOf("Checking")
    private val controlEnabledState = mutableStateOf(true)
    private val keyStatusState = mutableStateOf("Checking")
    private val captureState = mutableStateOf("Not running")
    private val trustedModeState = mutableStateOf(false)
    private val confirmConsequentialState = mutableStateOf(false)
    private val autoRecoveryState = mutableStateOf(false)
    private val approvalModeState = mutableStateOf(ApprovalMode.AUTOMATIC)
    private val autoAllowRoutineState = mutableStateOf(true)
    private val autoAllowConsequentialState = mutableStateOf(false)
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
        safetySettings = SafetySettings(this)
        trustedMode = TrustedExecutionMode(this)
        approvalSettings = ApprovalSettings(this)
        RelayState.deviceId = identity.deviceId
        keyStatusState.value = if (identity.ensureSigningKey()) "Secure key ready" else "Keystore unavailable"
        refreshPermissionStates()
        refreshSafetyStates()
        RelayNotifications.ensureChannels(this)
        startForegroundService(Intent(this, McpServerService::class.java))
        startForegroundService(Intent(this, McpRelayService::class.java))
        requestNotificationPermissionIfNeeded()

        setContent {
            val now = rememberTick()
            OmniApp(
                state = OmniUiState(
                    deviceId = identity.deviceId,
                    mcpUrl = "${McpRelayService.RELAY_BASE_URL}/mcp/${identity.deviceId}",
                    mcpStatus = if (McpServerService.isRunning) "Running (local bridge)" else "Starting…",
                    keyStatus = keyStatusState.value,
                    accessibility = accessibilityState.value,
                    overlay = overlayState.value,
                    captureStatus = liveCaptureStatus(),
                    controlEnabled = controlEnabledState.value,
                    trustedMode = trustedModeState.value,
                    confirmConsequential = confirmConsequentialState.value,
                    autoRecovery = autoRecoveryState.value,
                    approvalMode = approvalModeState.value,
                    autoAllowRoutine = autoAllowRoutineState.value,
                    autoAllowConsequential = autoAllowConsequentialState.value,
                    bubbleRunning = FloatingControlService.isRunning,
                    drawingRunning = DrawingOverlayService.isRunning
                ),
                actions = OmniActions(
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
                    onScreenCapture = { toggleScreenCapture() },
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
                    },
                    onTrustedModeChange = { next ->
                        trustedMode.setEnabled(next)
                        trustedModeState.value = next
                        Diagnostics.log(this).record(
                            action = "trusted_mode",
                            durationMs = 0,
                            target = if (next) "enabled" else "disabled",
                            outcome = ActivityOutcome.SUCCESS,
                            detail = "Changed by the phone owner"
                        )
                    },
                    onConfirmConsequentialChange = { next ->
                        safetySettings.confirmConsequential = next
                        confirmConsequentialState.value = next
                    },
                    onAutoRecoveryChange = { next ->
                        safetySettings.autoRecovery = next
                        autoRecoveryState.value = next
                    },
                    onApprovalModeChange = { mode ->
                        approvalSettings.setMode(mode)
                        approvalModeState.value = mode
                        Diagnostics.log(this).record(
                            action = "approval_mode",
                            durationMs = 0,
                            target = mode.name.lowercase(),
                            outcome = ActivityOutcome.SUCCESS,
                            detail = "Changed by the phone owner"
                        )
                    },
                    onAutoAllowRoutineChange = { next ->
                        approvalSettings.setAutoAllowRoutine(next)
                        autoAllowRoutineState.value = next
                    },
                    onAutoAllowConsequentialChange = { next ->
                        approvalSettings.setAutoAllowConsequential(next)
                        autoAllowConsequentialState.value = next
                    },
                    onOpenDrawing = { openScreenDrawing() }
                ),
                now = now
            )
        }
    }

    override fun onResume() {
        super.onResume()
        if (::identity.isInitialized) {
            refreshPermissionStates()
            refreshSafetyStates()
            controlEnabledState.value = ControlSafetyState.isEnabled(this)
            // Picks up pending authorization requests and connected clients
            // whenever the owner opens or returns to the app.
            McpRelayService.requestRefresh(this)
        }
    }

    private fun refreshSafetyStates() {
        trustedModeState.value = trustedMode.enabled
        confirmConsequentialState.value = safetySettings.confirmConsequential
        autoRecoveryState.value = safetySettings.autoRecovery
        val rules = approvalSettings.rules
        approvalModeState.value = rules.mode
        autoAllowRoutineState.value = rules.autoAllowRoutine
        autoAllowConsequentialState.value = rules.autoAllowConsequential
    }

    private fun openScreenDrawing() {
        if (!PermissionStatus.overlayGranted(this)) {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }
        startForegroundService(Intent(this, DrawingOverlayService::class.java))
        Toast.makeText(this, "Drawing is open. Tap DONE to close it.", Toast.LENGTH_SHORT).show()
    }

    private fun toggleScreenCapture() {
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

@androidx.compose.runtime.Composable
private fun rememberTick(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }
    return now
}
