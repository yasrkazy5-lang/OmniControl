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
import com.omnicontrol.i18n.AppLanguage
import com.omnicontrol.i18n.LanguageSettings
import com.omnicontrol.i18n.Strings
import com.omnicontrol.mcp.BearerTokenApi
import com.omnicontrol.mcp.BearerTokenRules
import com.omnicontrol.mcp.BearerTokenStore
import com.omnicontrol.mcp.McpRelayService
import com.omnicontrol.mcp.McpServerService
import com.omnicontrol.mcp.RelayNotifications
import com.omnicontrol.mcp.RelayState
import com.omnicontrol.overlay.FloatingControlService
import com.omnicontrol.overlay.OverlayCommandBus
import com.omnicontrol.security.ApprovalMode
import com.omnicontrol.security.ApprovalSettings
import com.omnicontrol.security.AutoExecutionState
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
    private lateinit var languageSettings: LanguageSettings
    private lateinit var bearerStore: BearerTokenStore
    private lateinit var bearerApi: BearerTokenApi
    private val bearerExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val bearerHasToken = mutableStateOf(false)
    private val bearerPreview = mutableStateOf("")
    private val bearerExpiresAt = mutableLongStateOf(0L)
    private val bearerBusy = mutableStateOf(false)

    private val accessibilityState = mutableStateOf("Checking")
    private val overlayState = mutableStateOf("Checking")
    private val controlEnabledState = mutableStateOf(true)
    private val keyStatusState = mutableStateOf("Checking")
    private val captureState = mutableStateOf("Not running")
    private val trustedModeState = mutableStateOf(false)
    private val confirmConsequentialState = mutableStateOf(false)
    private val autoRecoveryState = mutableStateOf(false)
    private val languageState = mutableStateOf(AppLanguage.ENGLISH)
    private val approvalModeState = mutableStateOf(ApprovalMode.AUTOMATIC)
    private val autoAllowRoutineState = mutableStateOf(true)
    private val autoAllowConsequentialState = mutableStateOf(false)
    private val autoExecutionStoppedState = mutableStateOf(false)
    private val captureGate = CaptureRequestGate()

    private val captureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        val granted = captureGate.onConsentResult(result.resultCode == Activity.RESULT_OK && data != null)
        if (!granted || data == null) {
            captureState.value = "Consent denied"
            Toast.makeText(this, Strings(languageState.value).consentDenied, Toast.LENGTH_SHORT).show()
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
        languageSettings = LanguageSettings(this)
        bearerStore = BearerTokenStore(this)
        bearerApi = BearerTokenApi(this)
        languageState.value = languageSettings.language
        RelayState.deviceId = identity.deviceId
        keyStatusState.value = if (identity.ensureSigningKey()) "Secure key ready" else "Keystore unavailable"
        refreshPermissionStates()
        refreshSafetyStates()
        loadBearerState()
        syncBearerStatus()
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
                    autoExecutionStopped = autoExecutionStoppedState.value,
                    bubbleRunning = FloatingControlService.isRunning,
                    drawingRunning = DrawingOverlayService.isRunning,
                    language = languageState.value,
                    bearerHasToken = bearerHasToken.value,
                    bearerPreview = bearerPreview.value,
                    bearerExpiresAt = bearerExpiresAt.longValue,
                    bearerBusy = bearerBusy.value
                ),
                actions = OmniActions(
                    onApprove = { McpRelayService.requestDecision(this, it, "approve") },
                    onDeny = { McpRelayService.requestDecision(this, it, "deny") },
                    onDisconnectClient = { McpRelayService.requestRevoke(this, it) },
                    onDisconnectAll = { McpRelayService.requestRevoke(this, "") },
                    onReconnect = { McpRelayService.requestReconnect(this) },
                    onCopyMcp = {
                        val s = Strings(languageState.value)
                        copyText(s.copiedMcpUrl, "${McpRelayService.RELAY_BASE_URL}/mcp/${identity.deviceId}")
                    },
                    onCopyBearerToken = { copyBearerToken() },
                    onReissueBearerToken = { reissueBearerToken() },
                    onRevokeBearerToken = { revokeBearerToken() },
                    onCopyName = { copyText(Strings(languageState.value).mcpNameLabel, MCP_NAME) },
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
                            Toast.makeText(this, Strings(languageState.value).bubbleStarted, Toast.LENGTH_SHORT).show()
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
                        val previous = approvalSettings.rules.mode
                        // Leaving no-approval mode stops the following steps at once.
                        if (previous == ApprovalMode.NO_APPROVAL && mode != ApprovalMode.NO_APPROVAL) {
                            McpServerService.stopAutomaticExecution()
                        }
                        if (mode == ApprovalMode.NO_APPROVAL) {
                            // Selecting the mode again re-arms it after a quick stop.
                            AutoExecutionState.rearm()
                            Toast.makeText(
                                this,
                                Strings(languageState.value).autoExecutionActive,
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        approvalSettings.setMode(mode)
                        approvalModeState.value = mode
                        autoExecutionStoppedState.value = AutoExecutionState.stopped
                        Diagnostics.log(this).record(
                            action = "approval_mode",
                            durationMs = 0,
                            target = mode.name.lowercase(),
                            outcome = ActivityOutcome.SUCCESS,
                            detail = "Changed by the phone owner"
                        )
                    },
                    onStopAutomaticExecution = {
                        McpServerService.stopAutomaticExecution()
                        autoExecutionStoppedState.value = true
                        Diagnostics.log(this).record(
                            action = "auto_execution_stopped",
                            durationMs = 0,
                            target = "no_approval",
                            outcome = ActivityOutcome.SUCCESS,
                            detail = "Stopped by the phone owner"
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
                    onOpenDrawing = { openScreenDrawing() },
                    onLanguageChange = { language -> applyLanguage(language) }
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
            if (::bearerApi.isInitialized) syncBearerStatus()
        }
    }

    /** Saves the owner's language and applies it to the app, the bubble and the log. */
    private fun applyLanguage(language: AppLanguage) {
        if (languageSettings.language == language) return
        languageSettings.language = language
        languageState.value = language
        OverlayCommandBus.publishLanguage(this, language.tag)
        Diagnostics.log(this).record(
            action = "language",
            durationMs = 0,
            target = language.tag,
            outcome = ActivityOutcome.SUCCESS,
            detail = "Changed by the phone owner"
        )
        Toast.makeText(this, Strings(language).languageSaved, Toast.LENGTH_SHORT).show()
    }

    private fun refreshSafetyStates() {
        trustedModeState.value = trustedMode.enabled
        confirmConsequentialState.value = safetySettings.confirmConsequential
        autoRecoveryState.value = safetySettings.autoRecovery
        val rules = approvalSettings.rules
        approvalModeState.value = rules.mode
        autoAllowRoutineState.value = rules.autoAllowRoutine
        autoAllowConsequentialState.value = rules.autoAllowConsequential
        autoExecutionStoppedState.value = AutoExecutionState.stopped
    }

    private fun openScreenDrawing() {
        if (!PermissionStatus.overlayGranted(this)) {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }
        startForegroundService(Intent(this, DrawingOverlayService::class.java))
        Toast.makeText(this, Strings(languageState.value).drawingOpened, Toast.LENGTH_SHORT).show()
    }

    private fun toggleScreenCapture() {
        when (captureGate.onButtonPressed(ScreenCaptureState.running)) {
            CaptureRequestGate.Action.STOP -> {
                ScreenCaptureService.stop(this)
                captureState.value = "Not running"
            }
            CaptureRequestGate.Action.IGNORE ->
                Toast.makeText(this, Strings(languageState.value).finishCapturePrompt, Toast.LENGTH_SHORT).show()
            CaptureRequestGate.Action.LAUNCH -> {
                captureState.value = "Waiting for consent…"
                try {
                    val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE)
                        as android.media.projection.MediaProjectionManager
                    captureLauncher.launch(manager.createScreenCaptureIntent())
                } catch (error: Throwable) {
                    captureGate.onLaunchFailed()
                    captureState.value =
                        Strings(languageState.value).startCaptureFailed + ": ${error.message ?: error.javaClass.simpleName}"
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

    private fun loadBearerState() {
        bearerHasToken.value = bearerStore.hasToken() && !bearerStore.isExpired()
        bearerPreview.value = bearerStore.preview()
        bearerExpiresAt.longValue = bearerStore.expiresAt()
    }

    // Ask the relay for the authoritative status: if the token was revoked or
    // expired elsewhere, the local copy is dropped so it is never copied again.
    private fun syncBearerStatus() {
        bearerExecutor.execute {
            bearerApi.status().onSuccess { status ->
                runOnUiThread {
                    if (status.hasToken) {
                        bearerPreview.value = status.preview.ifBlank { bearerStore.preview() }
                        bearerExpiresAt.longValue = status.expiresAt
                        bearerHasToken.value = bearerStore.hasToken() &&
                            !BearerTokenRules.isExpired(status.expiresAt, System.currentTimeMillis())
                    } else {
                        bearerStore.clear()
                        bearerHasToken.value = false
                        bearerPreview.value = ""
                        bearerExpiresAt.longValue = 0L
                    }
                }
            }
        }
    }

    private fun copyBearerToken() {
        if (bearerBusy.value) return
        val strings = Strings(languageState.value)
        bearerBusy.value = true
        bearerExecutor.execute {
            val existing = bearerStore.getToken()
            if (existing != null && BearerTokenRules.isWellFormed(existing) && !bearerStore.isExpired()) {
                runOnUiThread {
                    bearerBusy.value = false
                    copyBearerSecret(existing)
                }
                return@execute
            }
            bearerApi.issue()
                .onSuccess { issued ->
                    bearerStore.save(issued.token, issued.createdAt, issued.expiresAt, issued.preview)
                    runOnUiThread {
                        bearerBusy.value = false
                        bearerHasToken.value = true
                        bearerPreview.value = issued.preview
                        bearerExpiresAt.longValue = issued.expiresAt
                        copyBearerSecret(issued.token)
                    }
                }
                .onFailure {
                    runOnUiThread {
                        bearerBusy.value = false
                        Toast.makeText(this, strings.bearerTokenFailed, Toast.LENGTH_LONG).show()
                    }
                }
        }
    }

    private fun reissueBearerToken() {
        if (bearerBusy.value) return
        val strings = Strings(languageState.value)
        bearerBusy.value = true
        bearerExecutor.execute {
            bearerApi.issue()
                .onSuccess { issued ->
                    bearerStore.save(issued.token, issued.createdAt, issued.expiresAt, issued.preview)
                    runOnUiThread {
                        bearerBusy.value = false
                        bearerHasToken.value = true
                        bearerPreview.value = issued.preview
                        bearerExpiresAt.longValue = issued.expiresAt
                        Toast.makeText(this, strings.bearerTokenReissued, Toast.LENGTH_LONG).show()
                    }
                }
                .onFailure {
                    runOnUiThread {
                        bearerBusy.value = false
                        Toast.makeText(this, strings.bearerTokenFailed, Toast.LENGTH_LONG).show()
                    }
                }
        }
    }

    private fun revokeBearerToken() {
        if (bearerBusy.value) return
        val strings = Strings(languageState.value)
        bearerBusy.value = true
        bearerExecutor.execute {
            val dropped = {
                bearerStore.clear()
                runOnUiThread {
                    bearerBusy.value = false
                    bearerHasToken.value = false
                    bearerPreview.value = ""
                    bearerExpiresAt.longValue = 0L
                }
            }
            bearerApi.revoke()
                .onSuccess {
                    dropped()
                    runOnUiThread { Toast.makeText(this, strings.bearerTokenRevoked, Toast.LENGTH_SHORT).show() }
                }
                .onFailure {
                    // Drop the local copy anyway so a stale value can never be
                    // copied. The next status sync reports the server truth.
                    dropped()
                    runOnUiThread { Toast.makeText(this, strings.bearerTokenFailed, Toast.LENGTH_LONG).show() }
                }
        }
    }

    // Copies only the token value: no spaces and no quotes.
    private fun copyBearerSecret(value: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Bearer Token", value))
        Toast.makeText(this, Strings(languageState.value).copiedBearerToken, Toast.LENGTH_SHORT).show()
    }

    private fun copyText(label: String, value: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(this, Strings(languageState.value).labelCopied(label), Toast.LENGTH_SHORT).show()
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
