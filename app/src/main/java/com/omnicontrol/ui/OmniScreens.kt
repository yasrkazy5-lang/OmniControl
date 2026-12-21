package com.omnicontrol.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omnicontrol.OmniVersion
import com.omnicontrol.diagnostics.ActivityEntry
import com.omnicontrol.diagnostics.ActivityOutcome
import com.omnicontrol.diagnostics.Diagnostics
import com.omnicontrol.diagnostics.OperationStats
import com.omnicontrol.engine.ActionPreview
import com.omnicontrol.engine.ActionPreviewBuilder
import com.omnicontrol.engine.TaskDefinition
import com.omnicontrol.engine.TaskRun
import com.omnicontrol.engine.TaskStatus
import com.omnicontrol.engine.TaskStep
import com.omnicontrol.drawing.DrawingRepository
import com.omnicontrol.i18n.AppLanguage
import com.omnicontrol.i18n.Strings
import com.omnicontrol.mcp.ConnectedClient
import com.omnicontrol.mcp.McpProtocol
import com.omnicontrol.mcp.PendingAuthRequest
import com.omnicontrol.mcp.RelayState
import com.omnicontrol.mcp.TaskApprovalRequiredException
import com.omnicontrol.mcp.TaskRuntime
import com.omnicontrol.routines.FileRoutineStore
import com.omnicontrol.routines.Routine
import com.omnicontrol.routines.RoutineEditing
import com.omnicontrol.routines.RoutineValidator
import com.omnicontrol.security.ApprovalAuditEntry
import com.omnicontrol.security.ApprovalAuditLog
import com.omnicontrol.security.ApprovalMode
import com.omnicontrol.security.ApprovalReason
import com.omnicontrol.security.PreviewApprovalRegistry
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class OmniUiState(
    val deviceId: String,
    val mcpUrl: String,
    val mcpStatus: String,
    val keyStatus: String,
    val accessibility: String,
    val overlay: String,
    val captureStatus: String,
    val controlEnabled: Boolean,
    val trustedMode: Boolean,
    val confirmConsequential: Boolean,
    val autoRecovery: Boolean,
    val approvalMode: ApprovalMode = ApprovalMode.AUTOMATIC,
    val autoAllowRoutine: Boolean = true,
    val autoAllowConsequential: Boolean = false,
    val autoExecutionStopped: Boolean = false,
    val bubbleRunning: Boolean = false,
    val drawingRunning: Boolean = false,
    val language: AppLanguage = AppLanguage.ENGLISH,
    val bearerHasToken: Boolean = false,
    val bearerPreview: String = "",
    val bearerExpiresAt: Long = 0L,
    val bearerBusy: Boolean = false
)

class OmniActions(
    val onApprove: (String) -> Unit = {},
    val onDeny: (String) -> Unit = {},
    val onDisconnectClient: (String) -> Unit = {},
    val onDisconnectAll: () -> Unit = {},
    val onReconnect: () -> Unit = {},
    val onCopyMcp: () -> Unit = {},
    val onCopyBearerToken: () -> Unit = {},
    val onRevokeBearerToken: () -> Unit = {},
    val onReissueBearerToken: () -> Unit = {},
    val onCopyName: () -> Unit = {},
    val onToggleControl: () -> Unit = {},
    val onScreenCapture: () -> Unit = {},
    val onAccessibilitySettings: () -> Unit = {},
    val onFloatingControl: () -> Unit = {},
    val onTrustedModeChange: (Boolean) -> Unit = {},
    val onConfirmConsequentialChange: (Boolean) -> Unit = {},
    val onAutoRecoveryChange: (Boolean) -> Unit = {},
    val onApprovalModeChange: (ApprovalMode) -> Unit = {},
    val onStopAutomaticExecution: () -> Unit = {},
    val onAutoAllowRoutineChange: (Boolean) -> Unit = {},
    val onAutoAllowConsequentialChange: (Boolean) -> Unit = {},
    val onOpenDrawing: () -> Unit = {},
    val onLanguageChange: (AppLanguage) -> Unit = {}
)

// ----------------------------------------------------------------- dashboard

@Composable
private fun ScreenColumn(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(OmniSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(OmniSpacing.md)
    ) {
        content()
    }
}

@Composable
fun HomeScreen(state: OmniUiState, actions: OmniActions, now: Long, open: (String) -> Unit) {
    val s = Strings(state.language)
    val context = LocalContext.current
    val recent = remember(now) { Diagnostics.activityLog(context).list(4) }
    val connected = RelayState.connected
    val pending = RelayState.pending
    val marks = remember(now) { DrawingRepository.snapshot().size }
    val taskManager = remember { TaskRuntime.get(context) }
    val activeTasks = remember(now) { taskManager.counts().optInt("active") }

    ScreenColumn {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "OMNICONTROL",
                    color = OmniColor.Accent,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, letterSpacing = 1.6.sp)
                )
                Text(
                    s.appName,
                    color = OmniColor.Text,
                    style = MaterialTheme.typography.headlineMedium
                )
            }
            StatusPill(
                if (connected) s.online else if (RelayState.connecting) s.connecting else s.offline,
                if (connected) OmniColor.Accent else if (RelayState.connecting) OmniColor.Warning else OmniColor.Muted,
                filled = true
            )
        }

        SectionCard {
            Text(
                if (connected) s.readyForAi else if (RelayState.connecting) s.relayConnecting else s.relayOffline,
                color = OmniColor.Text,
                style = MaterialTheme.typography.headlineLarge
            )
            Text(
                state.deviceId,
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm)) {
                StatusPill(
                    if (state.controlEnabled) s.remoteOn else s.remoteOff,
                    if (state.controlEnabled) OmniColor.Accent else OmniColor.Danger,
                    filled = true
                )
                StatusPill(
                    if (state.accessibility == "Enabled") s.accessibilityOn else s.accessibilityOff,
                    if (state.accessibility == "Enabled") OmniColor.AccentSoft else OmniColor.Warning
                )
            }
            DividerLine()
            KeyValueRow(s.mcpBridge, statusText(s, state.mcpStatus))
            KeyValueRow(s.approvals, modeLabel(s, state.approvalMode))
            KeyValueRow(
                s.lastSync,
                if (RelayState.lastSyncAt > 0) relativeTime(s, RelayState.lastSyncAt, now) else s.notYet,
                OmniColor.Muted
            )
            if (RelayState.lastError.isNotBlank()) {
                Text(RelayState.lastError, color = OmniColor.Warning, style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm)) {
                OmniButton(s.copyMcpUrl, actions.onCopyMcp, Modifier.weight(1f), tone = ButtonTone.ACCENT)
                OmniButton(s.reconnect, actions.onReconnect, Modifier.weight(1f))
            }
        }

        if (state.accessibility != "Enabled" || state.overlay != "Granted") {
            SectionCard(title = s.setupNeeded) {
                Text(
                    s.setupNeededBody,
                    color = OmniColor.Text,
                    style = MaterialTheme.typography.bodyMedium
                )
                if (state.accessibility != "Enabled") {
                    OmniButton(s.openAccessibilitySettings, actions.onAccessibilitySettings, Modifier.fillMaxWidth(), tone = ButtonTone.ACCENT)
                }
                if (state.overlay != "Granted") {
                    OmniButton(s.grantOverlayPermission, actions.onFloatingControl, Modifier.fillMaxWidth(), tone = ButtonTone.ACCENT)
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm), modifier = Modifier.fillMaxWidth()) {
            ActionTile(
                s.aiBubble,
                if (state.bubbleRunning) s.running else s.stopped,
                onClick = actions.onFloatingControl,
                modifier = Modifier.weight(1f),
                accent = state.bubbleRunning
            )
            ActionTile(
                s.screenDrawing,
                if (state.drawingRunning) s.drawing else if (marks > 0) s.marksCount(marks) else s.open,
                onClick = actions.onOpenDrawing,
                modifier = Modifier.weight(1f),
                accent = state.drawingRunning
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm), modifier = Modifier.fillMaxWidth()) {
            StatTile(s.tasks, if (activeTasks > 0) s.activeCount(activeTasks) else s.idle, activeTasks > 0, Modifier.weight(1f))
            StatTile(
                s.capture,
                if (state.captureStatus.startsWith("Running")) s.active else s.off,
                state.captureStatus.startsWith("Running"),
                Modifier.weight(1f)
            )
        }

        SectionCard(
            title = s.approvalSystem,
            trailing = {
                Text(
                    s.change,
                    color = OmniColor.Accent,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.clickable { open("settings") }.padding(4.dp)
                )
            }
        ) {
            Text(modeLabel(s, state.approvalMode), color = OmniColor.Text, style = MaterialTheme.typography.titleLarge)
            Text(
                modeBody(s, state.approvalMode),
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                s.sensitiveAlways,
                color = OmniColor.AccentSoft,
                style = MaterialTheme.typography.bodySmall
            )
        }

        if (pending.isNotEmpty()) {
            PendingRequestsCard(pending, now, RelayState.decidingRequestId, state.language, actions)
        }

        SectionCard(title = s.quickActions) {
            Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm)) {
                OmniButton(
                    if (state.captureStatus.startsWith("Running")) s.stopCapture else s.startCapture,
                    actions.onScreenCapture,
                    Modifier.weight(1f)
                )
                OmniButton(
                    if (state.overlay == "Granted") s.aiBubble else s.grantOverlay,
                    actions.onFloatingControl,
                    Modifier.weight(1f),
                    tone = ButtonTone.ACCENT
                )
            }
            OmniButton(
                if (state.controlEnabled) s.emergencyStop else s.enableRemote,
                actions.onToggleControl,
                Modifier.fillMaxWidth(),
                tone = if (state.controlEnabled) ButtonTone.DANGER else ButtonTone.ACCENT
            )
        }

        SectionCard(
            title = s.recentActivity,
            trailing = {
                Text(
                    s.viewAll,
                    color = OmniColor.Accent,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.clickable { open("activity") }.padding(4.dp)
                )
            }
        ) {
            if (recent.isEmpty()) {
                EmptyState(s.noActivityYet)
            } else {
                recent.forEach { entry -> ActivityRow(s, entry, now) }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm)) {
            OmniButton(s.connection, { open("connection") }, Modifier.weight(1f), tone = ButtonTone.GHOST)
            OmniButton(s.smartRoutines, { open("routines") }, Modifier.weight(1f), tone = ButtonTone.GHOST)
        }
    }
}

@Composable
fun PendingRequestsCard(
    pending: List<PendingAuthRequest>,
    now: Long,
    decidingRequestId: String,
    language: AppLanguage,
    actions: OmniActions
) {
    val s = Strings(language)
    SectionCard(title = s.connectionRequests) {
        pending.forEachIndexed { index, request ->
            if (index > 0) DividerLine()
            Text(s.wantsToConnect(request.clientName), color = OmniColor.Text, style = MaterialTheme.typography.titleMedium)
            Text(s.matchCode, color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
            Text(
                request.verificationCode.ifBlank { "------" },
                color = OmniColor.Accent,
                fontSize = 28.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 5.sp
            )
            val remaining = (request.expiresAt - now).coerceAtLeast(0)
            Text(
                if (remaining > 0) {
                    s.expiresIn("${remaining / 60000}:${(remaining % 60000 / 1000).toString().padStart(2, '0')}")
                } else {
                    s.expired
                },
                color = if (remaining > 20000) OmniColor.Muted else OmniColor.Warning,
                style = MaterialTheme.typography.bodySmall
            )
            val busy = decidingRequestId == request.id
            Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm)) {
                OmniButton(
                    if (busy) s.working else s.approve,
                    { actions.onApprove(request.id) },
                    Modifier.weight(1f),
                    enabled = !busy && remaining > 0,
                    tone = ButtonTone.ACCENT,
                    loading = busy
                )
                OmniButton(s.deny, { actions.onDeny(request.id) }, Modifier.weight(1f), enabled = !busy, tone = ButtonTone.DANGER)
            }
        }
    }
}

// ---------------------------------------------------------------- connection

@Composable
fun ConnectionScreen(state: OmniUiState, actions: OmniActions, now: Long, onBack: () -> Unit) {
    val s = Strings(state.language)
    ScreenColumn {
        ScreenHeader(s.connection, s.connectionSubtitle, onBack)

        SectionCard(title = s.mcpEndpoint) {
            Text(s.deviceIdentity, color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
            Text(
                state.deviceId,
                color = OmniColor.Text,
                style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace)
            )
            Text(s.mcpServerUrl, color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
            Text(state.mcpUrl, color = OmniColor.Text, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm)) {
                OmniButton(s.copyUrl, actions.onCopyMcp, Modifier.weight(1f), tone = ButtonTone.ACCENT)
                OmniButton(
                    if (state.bearerBusy) s.working else s.copyBearerToken,
                    actions.onCopyBearerToken,
                    Modifier.weight(1f),
                    enabled = !state.bearerBusy,
                    loading = state.bearerBusy
                )
            }
            OmniButton(s.copyName, actions.onCopyName, Modifier.fillMaxWidth())
            Text(
                s.connectorSteps,
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodySmall
            )
        }

        SectionCard(title = s.bearerTokenTitle) {
            Text(
                s.bearerTokenBody,
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                if (state.bearerHasToken) s.bearerTokenActive(state.bearerPreview) else s.bearerTokenNone,
                color = if (state.bearerHasToken) OmniColor.AccentSoft else OmniColor.Muted,
                style = MaterialTheme.typography.bodyMedium
            )
            if (state.bearerHasToken && state.bearerExpiresAt > 0) {
                Text(
                    s.bearerTokenExpiry(formatDateTime(state.bearerExpiresAt)),
                    color = OmniColor.Muted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm)) {
                OmniButton(
                    s.reissueBearerToken,
                    actions.onReissueBearerToken,
                    Modifier.weight(1f),
                    enabled = !state.bearerBusy,
                    loading = state.bearerBusy
                )
                if (state.bearerHasToken) {
                    OmniButton(
                        s.revokeBearerToken,
                        actions.onRevokeBearerToken,
                        Modifier.weight(1f),
                        enabled = !state.bearerBusy,
                        tone = ButtonTone.DANGER
                    )
                }
            }
            Text(
                s.bearerTokenNote,
                color = OmniColor.Faint,
                style = MaterialTheme.typography.bodySmall
            )
        }

        SectionCard(title = s.relayHealth) {
            KeyValueRow(s.transport, if (RelayState.connected) s.connected else if (RelayState.connecting) s.connecting else s.offline)
            KeyValueRow(s.deviceRegistered, if (RelayState.registered) s.yes else s.no)
            KeyValueRow(
                s.backend,
                when (RelayState.backendReachable) {
                    true -> s.online + if (RelayState.backendVersion.isNotBlank()) " v${RelayState.backendVersion}" else ""
                    false -> s.unreachable
                    null -> s.checking
                }
            )
            KeyValueRow(s.lastSync, if (RelayState.lastSyncAt > 0) relativeTime(s, RelayState.lastSyncAt, now) else s.notYet)
            KeyValueRow(s.androidKeystore, statusText(s, state.keyStatus))
            if (RelayState.lastError.isNotBlank()) {
                Text(RelayState.lastError, color = OmniColor.Warning, style = MaterialTheme.typography.bodySmall)
            }
            OmniButton(s.reconnectRelay, actions.onReconnect, Modifier.fillMaxWidth())
        }

        PendingRequestsCard(RelayState.pending, now, RelayState.decidingRequestId, state.language, actions)

        SectionCard(title = s.connectedClients) {
            if (RelayState.clients.isEmpty()) {
                EmptyState(s.noClients)
            } else {
                RelayState.clients.forEach { client -> ClientRow(s, client, actions) }
                OmniButton(s.disconnectAll, actions.onDisconnectAll, Modifier.fillMaxWidth(), tone = ButtonTone.DANGER)
                Text(
                    s.disconnectNote,
                    color = OmniColor.Muted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        SectionCard(title = s.connectionHistory) {
            if (RelayState.history.isEmpty()) {
                EmptyState(s.noConnectionEvents)
            } else {
                RelayState.history.take(12).forEach { event ->
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(event.title, color = OmniColor.Text, style = MaterialTheme.typography.titleMedium)
                            Text(event.detail, color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
                        }
                        Text(formatClock(event.timestamp), color = OmniColor.Faint, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun ClientRow(s: Strings, client: ConnectedClient, actions: OmniActions) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(OmniColor.SurfaceHigh, OmniShapeSmall)
            .padding(OmniSpacing.md),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(client.name, color = OmniColor.Text, style = MaterialTheme.typography.titleMedium)
        Text(s.scopes(client.scopes.joinToString(", ").ifBlank { "mcp" }), color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
        Text(s.accessTokens(client.accessTokens, client.refreshSessions), color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
        Text(s.connectedAt(formatDateTime(client.connectedAt)), color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
        OmniButton(s.disconnect, { actions.onDisconnectClient(client.clientId) }, Modifier.fillMaxWidth())
    }
}

// --------------------------------------------------------------------- tasks

@Composable
fun TasksScreen(language: AppLanguage, now: Long, openRoutines: () -> Unit, onBack: () -> Unit) {
    val s = Strings(language)
    val context = LocalContext.current
    val manager = remember { TaskRuntime.get(context) }
    val tasks = remember(now) { manager.list().take(20) }
    val counts = remember(now) { manager.counts() }

    ScreenColumn {
        ScreenHeader(s.tasks, s.tasksSubtitle, onBack) {
            StatusPill(
                if (counts.optInt("active") > 0) s.runningCount(counts.optInt("active")) else s.idle,
                if (counts.optInt("active") > 0) OmniColor.Accent else OmniColor.Muted
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm)) {
            StatTile(s.active, "${counts.optInt("active")}", counts.optInt("active") > 0, Modifier.weight(1f))
            StatTile(s.completed, "${counts.optInt("completed")}", false, Modifier.weight(1f))
            StatTile(s.failed, "${counts.optInt("failed")}", counts.optInt("failed") > 0, Modifier.weight(1f))
        }

        SectionCard(title = s.smartRoutines) {
            Text(
                s.tasksRoutinesBody,
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodyMedium
            )
            OmniButton(s.openRoutines, openRoutines, Modifier.fillMaxWidth(), tone = ButtonTone.ACCENT)
        }

        if (tasks.isEmpty()) {
            SectionCard(title = s.taskHistory) {
                EmptyState(s.noTasks)
            }
        } else {
            tasks.forEach { run -> TaskCard(s, run, manager, now) }
        }
    }
}

@Composable
private fun TaskCard(s: Strings, run: TaskRun, manager: com.omnicontrol.mcp.TaskManager, now: Long) {
    val context = LocalContext.current
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    run.definition.title.ifBlank { s.untitledTask },
                    color = OmniColor.Text,
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    s.stepsProgress(run.completedSteps, run.definition.steps.size, relativeTime(s, run.updatedAt, now)),
                    color = OmniColor.Muted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            StatusPill(s.status(run.status.name), statusColor(run.status), filled = true)
        }
        ProgressTrack(run.progressPercent / 100f, statusColor(run.status))
        Text(run.lastMessage.ifBlank { s.noMessageYet }, color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
        if (run.lastFailure.name != "NONE") {
            Text(
                s.failure(run.lastFailure.name),
                color = OmniColor.Warning,
                style = MaterialTheme.typography.bodySmall
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm)) {
            if (run.status == TaskStatus.PENDING) {
                OmniButton(
                    s.resume,
                    {
                        val result = manager.resume(run.definition.taskId)
                        Toast.makeText(
                            context,
                            if (result.optBoolean("ok")) s.taskResumed else result.optString("error"),
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    Modifier.weight(1f),
                    tone = ButtonTone.ACCENT
                )
            }
            if (run.status == TaskStatus.RUNNING || run.status == TaskStatus.PENDING) {
                OmniButton(
                    s.cancel,
                    {
                        manager.cancel(run.definition.taskId)
                        Toast.makeText(context, s.taskCancelled, Toast.LENGTH_SHORT).show()
                    },
                    Modifier.weight(1f),
                    tone = ButtonTone.DANGER
                )
            }
        }
    }
}

// ------------------------------------------------------------------ activity

@Composable
fun ActivityScreen(language: AppLanguage, now: Long) {
    val s = Strings(language)
    val context = LocalContext.current
    val log = remember { Diagnostics.activityLog(context) }
    var filter by remember { mutableStateOf("all") }
    var confirmClear by remember { mutableStateOf(false) }
    val entries = remember(now, filter) {
        log.list(150).filter {
            when (filter) {
                "success" -> it.outcome == ActivityOutcome.SUCCESS
                "failure" -> it.outcome == ActivityOutcome.FAILURE || it.outcome == ActivityOutcome.INCOMPLETE
                "cancelled" -> it.outcome == ActivityOutcome.CANCELLED
                else -> true
            }
        }
    }

    ScreenColumn {
        ScreenHeader(
            s.tabActivity,
            s.activitySubtitle,
            trailing = {
                Text(
                    s.clear,
                    color = OmniColor.Muted,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.clickable { confirmClear = true }.padding(6.dp)
                )
            }
        )

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(s.filterAll, filter == "all") { filter = "all" }
            FilterChip(s.filterSuccess, filter == "success") { filter = "success" }
            FilterChip(s.filterFailed, filter == "failure") { filter = "failure" }
            FilterChip(s.filterCancelled, filter == "cancelled") { filter = "cancelled" }
        }

        SectionCard(title = s.entriesCount(entries.size)) {
            if (entries.isEmpty()) {
                EmptyState(s.noEntries)
            } else {
                entries.forEachIndexed { index, entry ->
                    if (index > 0) DividerLine()
                    ActivityRow(s, entry, now, detailed = true)
                }
            }
        }
        Text(
            s.activityPrivacy,
            color = OmniColor.Faint,
            style = MaterialTheme.typography.bodySmall
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(s.clearLogTitle) },
            text = { Text(s.clearLogBody) },
            confirmButton = {
                TextButton(onClick = {
                    log.clear()
                    confirmClear = false
                    Toast.makeText(context, s.activityCleared, Toast.LENGTH_SHORT).show()
                }) { Text(s.clear, color = OmniColor.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(s.keep) }
            }
        )
    }
}

@Composable
private fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .background(if (selected) OmniColor.AccentDim else OmniColor.Surface, CircleShape)
            .border(1.dp, if (selected) OmniColor.Accent.copy(alpha = 0.45f) else OmniColor.Border, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            label,
            color = if (selected) OmniColor.AccentSoft else OmniColor.Muted,
            style = MaterialTheme.typography.labelSmall
        )
    }
}

@Composable
private fun ActivityRow(s: Strings, entry: ActivityEntry, now: Long, detailed: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 6.dp).size(6.dp).background(outcomeColor(entry.outcome), CircleShape))
        Spacer(Modifier.size(10.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(entry.action, color = OmniColor.Text, style = MaterialTheme.typography.titleMedium)
                Text(relativeTime(s, entry.timestamp, now), color = OmniColor.Faint, style = MaterialTheme.typography.bodySmall)
            }
            if (entry.target.isNotBlank()) {
                Text(entry.target, color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
            }
            if (detailed) {
                val parts = buildList {
                    add(s.outcome(entry.outcome.name))
                    add("${entry.durationMs} ms")
                    if (entry.taskId.isNotBlank()) add(entry.taskId)
                }
                Text(parts.joinToString(" · "), color = outcomeColor(entry.outcome), style = MaterialTheme.typography.bodySmall)
                if (entry.detail.isNotBlank()) {
                    Text(entry.detail, color = OmniColor.Faint, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

// -------------------------------------------------------------------- doctor

@Composable
fun DoctorScreen(language: AppLanguage, now: Long) {
    val s = Strings(language)
    val context = LocalContext.current
    val monitor = Diagnostics.performance
    val samples = remember(now) { monitor.size() }
    val stats = remember(now) { monitor.stats() }
    val slow = remember(now) { monitor.slowOperations() }
    val failures = remember(now) { monitor.recurringFailures() }
    val recommendations = remember(now) { monitor.recommendations() }

    ScreenColumn {
        ScreenHeader(s.doctorTitle, s.doctorSubtitle, trailing = {
            Text(
                s.clear,
                color = OmniColor.Muted,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.clickable {
                    Diagnostics.clearPerformance(context)
                    Toast.makeText(context, s.measurementsCleared, Toast.LENGTH_SHORT).show()
                }.padding(6.dp)
            )
        })

        Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm)) {
            StatTile(s.samples, "$samples", samples > 0, Modifier.weight(1f))
            StatTile(s.slow, "${slow.size}", slow.isNotEmpty(), Modifier.weight(1f))
            StatTile(s.failing, "${failures.size}", failures.isNotEmpty(), Modifier.weight(1f))
        }

        SectionCard(title = s.operations) {
            if (stats.isEmpty()) {
                EmptyState(s.noMeasurements)
            } else {
                stats.forEach { stat -> OperationRow(s, stat) }
            }
        }

        SectionCard(title = s.recommendations) {
            recommendations.forEach { item ->
                val color = when (item.severity) {
                    "critical" -> OmniColor.Danger
                    "warning" -> OmniColor.Warning
                    else -> OmniColor.Info
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(item.title, color = color, style = MaterialTheme.typography.titleMedium)
                    Text(item.detail, color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        SectionCard(title = s.notMeasured) {
            Text(
                s.notMeasuredBody,
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun OperationRow(s: Strings, stat: OperationStats) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stat.operation, color = OmniColor.Text, style = MaterialTheme.typography.titleMedium)
            Text(s.callsCount(stat.count), color = OmniColor.Faint, style = MaterialTheme.typography.bodySmall)
        }
        Text(
            s.statsLine(stat.p50Ms, stat.p95Ms, stat.maxMs, stat.failures),
            color = if (stat.failures > 0) OmniColor.Warning else OmniColor.Muted,
            style = MaterialTheme.typography.bodySmall
        )
    }
}

// ------------------------------------------------------------------ settings

@Composable
fun SettingsScreen(state: OmniUiState, actions: OmniActions, onOpenAbout: () -> Unit, onBack: () -> Unit) {
    val s = Strings(state.language)
    val context = LocalContext.current
    val auditEntries = remember(state.language) { ApprovalAuditLog(context).list(8) }

    ScreenColumn {
        ScreenHeader(s.tabSettings, s.settingsSubtitle, onBack)

        SectionCard(title = s.languageTitle) {
            Text(
                s.languageBody,
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodyMedium
            )
            AppLanguage.entries.forEach { language ->
                ModeCard(
                    language.displayName,
                    if (language == AppLanguage.ARABIC) "العربية · RTL" else "English · LTR",
                    state.language == language,
                    { actions.onLanguageChange(language) }
                )
            }
        }

        SectionCard(title = s.approvalSystem) {
            var confirmNoApproval by remember { mutableStateOf(false) }
            Text(
                s.approvalSystemBody,
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodyMedium
            )
            ModeCard(
                s.modeAutomatic,
                s.modeAutomaticBody,
                state.approvalMode == ApprovalMode.AUTOMATIC,
                { actions.onApprovalModeChange(ApprovalMode.AUTOMATIC) }
            )
            ModeCard(
                s.modeEveryAction,
                s.modeEveryActionBody,
                state.approvalMode == ApprovalMode.EVERY_ACTION,
                { actions.onApprovalModeChange(ApprovalMode.EVERY_ACTION) }
            )
            ModeCard(
                s.modeCustom,
                s.modeCustomBody,
                state.approvalMode == ApprovalMode.CUSTOM,
                { actions.onApprovalModeChange(ApprovalMode.CUSTOM) }
            )
            ModeCard(
                s.modeNoApproval,
                s.modeNoApprovalBody,
                state.approvalMode == ApprovalMode.NO_APPROVAL,
                {
                    // Selecting the mode again re-arms it after a quick stop.
                    if (state.approvalMode == ApprovalMode.NO_APPROVAL) {
                        actions.onApprovalModeChange(ApprovalMode.NO_APPROVAL)
                    } else {
                        confirmNoApproval = true
                    }
                }
            )
            if (confirmNoApproval) {
                AlertDialog(
                    onDismissRequest = { confirmNoApproval = false },
                    title = { Text(s.noApprovalWarningTitle, color = OmniColor.Text) },
                    text = { Text(s.noApprovalWarningBody, color = OmniColor.Muted) },
                    confirmButton = {
                        TextButton(onClick = {
                            confirmNoApproval = false
                            actions.onApprovalModeChange(ApprovalMode.NO_APPROVAL)
                        }) { Text(s.noApprovalConfirm, color = OmniColor.Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmNoApproval = false }) {
                            Text(s.noApprovalCancel, color = OmniColor.Muted)
                        }
                    }
                )
            }
            if (state.approvalMode == ApprovalMode.NO_APPROVAL) {
                DividerLine()
                Text(
                    if (state.autoExecutionStopped) s.autoExecutionStopped else s.autoExecutionActive,
                    color = if (state.autoExecutionStopped) OmniColor.Warning else OmniColor.Accent,
                    style = MaterialTheme.typography.bodySmall
                )
                OmniButton(
                    s.stopAutomaticNow,
                    actions.onStopAutomaticExecution,
                    Modifier.fillMaxWidth(),
                    tone = ButtonTone.DANGER
                )
            }
            if (state.approvalMode == ApprovalMode.CUSTOM) {
                DividerLine()
                SettingSwitch(
                    s.autoRoutine,
                    s.autoRoutineBody,
                    state.autoAllowRoutine,
                    actions.onAutoAllowRoutineChange
                )
                SettingSwitch(
                    s.autoConsequential,
                    s.autoConsequentialBody,
                    state.autoAllowConsequential,
                    actions.onAutoAllowConsequentialChange
                )
            }
        }

        SectionCard(title = s.approvalLog) {
            if (auditEntries.isEmpty()) {
                EmptyState(s.approvalLogEmpty)
            } else {
                auditEntries.forEachIndexed { index, entry ->
                    if (index > 0) DividerLine()
                    ApprovalAuditRow(s, entry)
                }
            }
            Text(
                s.approvalLogNote,
                color = OmniColor.Faint,
                style = MaterialTheme.typography.bodySmall
            )
        }

        SectionCard(title = s.safety) {
            SettingSwitch(
                s.trustedMode,
                s.trustedModeBody,
                state.trustedMode,
                actions.onTrustedModeChange
            )
            SettingSwitch(
                s.confirmConsequential,
                s.confirmConsequentialBody,
                state.confirmConsequential,
                actions.onConfirmConsequentialChange
            )
            SettingSwitch(
                s.autoRecovery,
                s.autoRecoveryBody,
                state.autoRecovery,
                actions.onAutoRecoveryChange
            )
            Text(
                s.sensitiveNote,
                color = OmniColor.AccentSoft,
                style = MaterialTheme.typography.bodySmall
            )
        }

        SectionCard(title = s.bubbleAndDrawing) {
            KeyValueRow(s.overlayPermission, statusText(s, state.overlay), if (state.overlay == "Granted") OmniColor.Accent else OmniColor.Warning)
            KeyValueRow(s.aiBubble, if (state.bubbleRunning) s.running else s.stopped, if (state.bubbleRunning) OmniColor.Accent else OmniColor.Muted)
            KeyValueRow(s.screenDrawing, if (state.drawingRunning) s.open else s.closed)
            OmniButton(
                if (state.overlay == "Granted") s.startBubble else s.grantOverlayPermission,
                actions.onFloatingControl,
                Modifier.fillMaxWidth(),
                tone = ButtonTone.ACCENT
            )
            OmniButton(s.openDrawing, actions.onOpenDrawing, Modifier.fillMaxWidth())
            Text(
                s.drawingNote,
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodySmall
            )
        }

        SectionCard(title = s.deviceAccess) {
            KeyValueRow(s.accessibility, statusText(s, state.accessibility), if (state.accessibility == "Enabled") OmniColor.Accent else OmniColor.Warning)
            KeyValueRow(s.screenCapture, statusText(s, state.captureStatus))
            KeyValueRow(s.remoteControl, if (state.controlEnabled) s.enabled else s.off, if (state.controlEnabled) OmniColor.Accent else OmniColor.Danger)
            OmniButton(s.accessibilitySettings, actions.onAccessibilitySettings, Modifier.fillMaxWidth())
            OmniButton(
                if (state.captureStatus.startsWith("Running")) s.stopScreenCapture else s.enableScreenCapture,
                actions.onScreenCapture,
                Modifier.fillMaxWidth()
            )
            OmniButton(
                if (state.controlEnabled) s.emergencyStop else s.enableRemote,
                actions.onToggleControl,
                Modifier.fillMaxWidth(),
                tone = if (state.controlEnabled) ButtonTone.DANGER else ButtonTone.ACCENT
            )
        }

        SectionCard(title = s.about) {
            KeyValueRow(s.appVersion, OmniVersion.NAME)
            KeyValueRow(s.versionCode, "${OmniVersion.CODE}")
            KeyValueRow(s.mcpServer, statusText(s, state.mcpStatus))
            OmniButton(s.versionSecurityDetails, onOpenAbout, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ApprovalAuditRow(s: Strings, entry: ApprovalAuditEntry) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(entry.action, color = OmniColor.Text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            val decision = when (entry.decision) {
                "approved" -> s.decisionApproved
                "auto" -> s.decisionAuto
                "stopped" -> s.decisionStopped
                else -> s.decisionDenied
            }
            Text(
                decision,
                color = if (entry.decision == "approved" || entry.decision == "auto") OmniColor.Accent else OmniColor.Warning,
                style = MaterialTheme.typography.bodySmall
            )
        }
        Text(
            s.approvals + ": " + modeLabel(s, entry.mode) + " · " + s.risk(entry.risk.name) + " · " + reasonLabel(s, entry.reason),
            color = OmniColor.Muted,
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
fun AboutScreen(state: OmniUiState, onBack: () -> Unit) {
    val s = Strings(state.language)
    ScreenColumn {
        ScreenHeader(s.about, s.aboutSubtitle, onBack)

        SectionCard(title = s.version) {
            KeyValueRow(s.app, OmniVersion.NAME)
            KeyValueRow(s.versionCode, "${OmniVersion.CODE}")
            KeyValueRow(s.mcpServerVersion, McpProtocol.SERVER_VERSION)
            KeyValueRow(s.modernProtocol, McpProtocol.MODERN_VERSION)
            KeyValueRow(s.deviceIdentity, state.deviceId)
            KeyValueRow(s.androidKeystore, statusText(s, state.keyStatus))
        }

        SectionCard(title = s.securityModel) {
            Text(
                s.securityModelBody,
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodySmall
            )
        }

        SectionCard(title = s.limits) {
            Text(
                s.limitsBody,
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

// ------------------------------------------------------------------ routines

@Composable
fun RoutinesScreen(language: AppLanguage, now: Long, onBack: () -> Unit) {
    val s = Strings(language)
    val context = LocalContext.current
    val store = remember { FileRoutineStore(File(context.filesDir, "routines/routines.json")) }
    val manager = remember { TaskRuntime.get(context) }
    val routines = remember(now) { store.list() }
    val recentTasks = remember(now) {
        manager.list().filter { it.definition.steps.isNotEmpty() }.take(5)
    }
    var renameTarget by remember { mutableStateOf<Routine?>(null) }
    var previewTarget by remember { mutableStateOf<Routine?>(null) }
    var preview by remember { mutableStateOf<ActionPreview?>(null) }
    var editTarget by remember { mutableStateOf<Routine?>(null) }

    val editing = editTarget
    if (editing != null) {
        RoutineEditor(s, editing, store) { editTarget = null }
        return
    }

    val startRoutine: (Routine) -> Unit = { routine ->
        val errors = RoutineEditing.validate(routine.name, routine.steps)
        if (manager.activeCount() > 0) {
            Toast.makeText(context, s.waitingCurrentTask, Toast.LENGTH_SHORT).show()
        } else if (errors.isNotEmpty()) {
            Toast.makeText(context, errors.first(), Toast.LENGTH_SHORT).show()
        } else {
            val definition = routine.toDefinition("routine-" + UUID.randomUUID().toString().take(8))
            val plan = ActionPreviewBuilder.build(definition)
            val planHash = PreviewApprovalRegistry.grant(plan)
            try {
                manager.start(definition, planHash)
                Diagnostics.log(context).record(
                    action = "routine",
                    durationMs = 0,
                    target = routine.name,
                    outcome = ActivityOutcome.SUCCESS,
                    detail = "Started ${plan.totalSteps} step routine"
                )
                Toast.makeText(context, s.routineStarted, Toast.LENGTH_SHORT).show()
            } catch (error: TaskApprovalRequiredException) {
                Toast.makeText(
                    context,
                    s.planChanged,
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        previewTarget = null
        preview = null
    }

    ScreenColumn {
        ScreenHeader(s.routinesTitle, s.routinesSubtitle, onBack)

        SectionCard(title = s.savedRoutines) {
            if (routines.isEmpty()) {
                EmptyState(s.noRoutines)
            } else {
                routines.forEachIndexed { index, routine ->
                    if (index > 0) DividerLine()
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                routine.name,
                                color = OmniColor.Text,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f)
                            )
                            if (RoutineValidator.hasSensitiveSteps(routine.steps)) {
                                StatusPill(s.sensitive, OmniColor.Warning, filled = true)
                            }
                        }
                        Text(
                            s.routineSteps(
                                routine.steps.size,
                                routine.steps.take(3).joinToString(s.thenWord) { it.kind }
                            ),
                            color = OmniColor.Muted,
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OmniButton(
                                s.reviewAndRun,
                                {
                                    val errors = RoutineEditing.validate(routine.name, routine.steps)
                                    if (errors.isNotEmpty()) {
                                        Toast.makeText(context, errors.first(), Toast.LENGTH_LONG).show()
                                    } else {
                                        preview = ActionPreviewBuilder.build(routine.toDefinition("routine-preview"))
                                        previewTarget = routine
                                    }
                                },
                                Modifier.weight(1f),
                                tone = ButtonTone.ACCENT
                            )
                            OmniButton(s.steps, { editTarget = routine }, Modifier.weight(1f))
                            OmniButton(s.rename, { renameTarget = routine }, Modifier.weight(1f))
                        }
                        OmniButton(
                            s.deleteRoutine,
                            {
                                store.delete(routine.id)
                                Toast.makeText(context, s.routineDeleted, Toast.LENGTH_SHORT).show()
                            },
                            Modifier.fillMaxWidth(),
                            tone = ButtonTone.DANGER
                        )
                    }
                }
            }
        }

        SectionCard(title = s.saveRecentTask) {
            if (recentTasks.isEmpty()) {
                EmptyState(s.noRecentTask)
            } else {
                recentTasks.forEach { run ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(run.definition.title.ifBlank { s.untitledTask }, color = OmniColor.Text, style = MaterialTheme.typography.titleMedium)
                            Text(
                                s.stepsProgress(run.definition.steps.size, run.definition.steps.size, s.status(run.status.name)),
                                color = OmniColor.Muted,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        OmniButton(
                            s.save,
                            {
                                val routine = Routine(
                                    id = "routine-" + UUID.randomUUID().toString().take(8),
                                    name = run.definition.title.ifBlank { s.savedRoutine },
                                    description = "Saved from task ${run.definition.taskId}",
                                    steps = run.definition.steps,
                                    createdAt = System.currentTimeMillis(),
                                    updatedAt = System.currentTimeMillis()
                                )
                                if (store.save(routine)) {
                                    Toast.makeText(context, s.routineSaved, Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(context, s.routineCannotSave, Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                    }
                }
            }
            Text(
                s.routineValidated,
                color = OmniColor.Faint,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }

    val rename = renameTarget
    if (rename != null) {
        var name by remember(rename.id) { mutableStateOf(rename.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(s.renameRoutine) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text(s.name) }) },
            confirmButton = {
                TextButton(onClick = {
                    val errors = RoutineValidator.validate(name, rename.steps)
                    if (errors.isEmpty() && store.save(rename.copy(name = name, updatedAt = System.currentTimeMillis()))) {
                        renameTarget = null
                    } else {
                        Toast.makeText(context, errors.firstOrNull() ?: s.couldNotSaveRoutine, Toast.LENGTH_SHORT).show()
                    }
                }) { Text(s.saveUpper, color = OmniColor.Accent) }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text(s.cancelUpper) } }
        )
    }

    val target = previewTarget
    val plan = preview
    if (target != null && plan != null) {
        AlertDialog(
            onDismissRequest = { previewTarget = null; preview = null },
            title = { Text(s.reviewTitle(plan.title)) },
            text = {
                Column(
                    modifier = Modifier.height(300.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(s.plannedSteps(plan.totalSteps), color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
                    if (plan.targetPackages.isNotEmpty()) {
                        Text(s.targetApps(plan.targetPackages.joinToString(", ")), color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    plan.steps.forEach { step ->
                        Text(
                            "${step.index}. ${step.description}${if (step.sensitive) "  " + s.sensitive.uppercase() else ""}",
                            color = if (step.sensitive) OmniColor.Warning else OmniColor.Text,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    if (plan.hasSensitiveSteps) {
                        Text(
                            s.sensitiveStepNote,
                            color = OmniColor.Warning,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { startRoutine(target) }) { Text(s.approveAndRun, color = OmniColor.Accent) }
            },
            dismissButton = {
                TextButton(onClick = { previewTarget = null; preview = null }) { Text(s.deny, color = OmniColor.Danger) }
            }
        )
    }
}

// ------------------------------------------------------------ routine editor

@Composable
private fun RoutineEditor(s: Strings, routine: Routine, store: FileRoutineStore, onClose: () -> Unit) {
    val context = LocalContext.current
    var name by remember(routine.id) { mutableStateOf(routine.name) }
    var steps by remember(routine.id) { mutableStateOf(routine.steps) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var addingStep by remember { mutableStateOf(false) }
    val validation = RoutineEditing.validate(name, steps)

    ScreenColumn {
        ScreenHeader(s.editRoutine, s.editRoutineSubtitle, onClose)

        SectionCard(title = s.routine) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(RoutineValidator.MAX_NAME) },
                singleLine = true,
                label = { Text(s.routineName) },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                s.stepsOf(steps.size, RoutineValidator.MAX_STEPS),
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodySmall
            )
        }

        SectionCard(title = s.steps) {
            if (steps.isEmpty()) {
                EmptyState(s.noSteps)
            }
            steps.forEachIndexed { index, step ->
                if (index > 0) DividerLine()
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${index + 1}. ${routineStepSummary(step)}",
                            color = OmniColor.Text,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Text(step.kind, color = OmniColor.Faint, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StepMiniButton(s.up, enabled = index > 0) { steps = RoutineEditing.moveUp(steps, index) }
                        StepMiniButton(s.down, enabled = index < steps.lastIndex) { steps = RoutineEditing.moveDown(steps, index) }
                        StepMiniButton(s.edit) { editingIndex = index }
                        StepMiniButton(s.delete, danger = true) { steps = RoutineEditing.remove(steps, index) }
                    }
                }
            }
            if (steps.size < RoutineValidator.MAX_STEPS) {
                OmniButton(s.addStep, { addingStep = true }, Modifier.fillMaxWidth(), tone = ButtonTone.ACCENT)
            }
        }

        if (validation.isNotEmpty()) {
            SectionCard(title = s.checkBeforeSave) {
                validation.forEach {
                    Text("• " + it, color = OmniColor.Danger, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        OmniButton(
            s.saveChanges,
            {
                when {
                    validation.isNotEmpty() ->
                        Toast.makeText(context, validation.first(), Toast.LENGTH_LONG).show()
                    store.save(routine.copy(name = name.trim(), steps = steps, updatedAt = System.currentTimeMillis())) -> {
                        Toast.makeText(context, s.routineSaved, Toast.LENGTH_SHORT).show()
                        onClose()
                    }
                    else -> Toast.makeText(context, s.couldNotSaveRoutine, Toast.LENGTH_LONG).show()
                }
            },
            Modifier.fillMaxWidth(),
            tone = ButtonTone.ACCENT
        )
        Text(
            s.invalidStepNote,
            color = OmniColor.Faint,
            style = MaterialTheme.typography.bodySmall
        )
    }

    val index = editingIndex
    if (index != null && index in steps.indices) {
        StepEditDialog(
            s = s,
            initial = steps[index],
            onDismiss = { editingIndex = null },
            onSave = { edited ->
                steps = RoutineEditing.update(steps, index, edited)
                editingIndex = null
            }
        )
    }
    if (addingStep) {
        StepEditDialog(
            s = s,
            initial = null,
            onDismiss = { addingStep = false },
            onSave = { added ->
                steps = RoutineEditing.add(steps, added)
                addingStep = false
            }
        )
    }
}

private fun routineStepSummary(step: TaskStep): String =
    ActionPreviewBuilder.build(TaskDefinition("editor", "", listOf(step))).steps.firstOrNull()?.description
        ?: step.kind

@Composable
private fun StepMiniButton(
    label: String,
    enabled: Boolean = true,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .background(
                if (danger) OmniColor.Danger.copy(alpha = 0.14f) else OmniColor.SurfaceHigh,
                RoundedCornerShape(8.dp)
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            label,
            color = when {
                !enabled -> OmniColor.Faint.copy(alpha = 0.5f)
                danger -> OmniColor.Danger
                else -> OmniColor.Accent
            },
            style = MaterialTheme.typography.labelSmall
        )
    }
}

@Composable
private fun EditorField(value: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun StepEditDialog(
    s: Strings,
    initial: TaskStep?,
    onDismiss: () -> Unit,
    onSave: (TaskStep) -> Unit
) {
    var kind by remember { mutableStateOf(initial?.kind ?: "tap_element") }
    var params by remember { mutableStateOf(initial?.params.orEmpty()) }
    var kindMenu by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    fun setParam(key: String, value: String) {
        params = params + (key to value)
    }

    fun value(key: String, fallback: String = ""): String = params[key] ?: fallback

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) s.addStep else s.editStep(initial.id)) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box {
                    OmniButton(kind.uppercase(), { kindMenu = true }, Modifier.fillMaxWidth(), tone = ButtonTone.NEUTRAL)
                    DropdownMenu(expanded = kindMenu, onDismissRequest = { kindMenu = false }) {
                        RoutineValidator.supportedKinds.forEach { supported ->
                            DropdownMenuItem(
                                text = { Text(supported) },
                                onClick = {
                                    kind = supported
                                    kindMenu = false
                                }
                            )
                        }
                    }
                }
                when (kind) {
                    "launch_app" -> EditorField(value("packageName"), { setParam("packageName", it) }, s.packageNameLabel)
                    "tap", "long_press", "double_tap" -> {
                        EditorField(value("x"), { setParam("x", it) }, s.xLabel)
                        EditorField(value("y"), { setParam("y", it) }, s.yLabel)
                    }
                    "tap_element" -> {
                        EditorField(value("text"), { setParam("text", it) }, s.labelOnScreen)
                        EditorField(value("elementId"), { setParam("elementId", it) }, s.elementIdOptional)
                    }
                    "swipe" -> {
                        EditorField(value("startX"), { setParam("startX", it) }, "startX (0..1)")
                        EditorField(value("startY"), { setParam("startY", it) }, "startY (0..1)")
                        EditorField(value("endX"), { setParam("endX", it) }, "endX (0..1)")
                        EditorField(value("endY"), { setParam("endY", it) }, "endY (0..1)")
                    }
                    "scroll" -> EditorField(value("direction", "DOWN"), { setParam("direction", it.uppercase()) }, s.directionLabel)
                    "type_text" -> OutlinedTextField(
                        value = value("text"),
                        onValueChange = { setParam("text", it) },
                        label = { Text(s.textToType) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    "press_key" -> EditorField(value("key", "ENTER"), { setParam("key", it.uppercase()) }, s.keyLabel)
                    "wait" -> EditorField(value("ms", "500"), { setParam("ms", it) }, s.waitMsLabel)
                    "wait_element", "verify_element", "verify_text" ->
                        EditorField(value("text"), { setParam("text", it) }, s.textToWaitFor)
                    else -> Unit
                }
                if (kind in setOf("tap", "tap_element", "long_press", "double_tap", "type_text")) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            s.sensitiveAction,
                            color = OmniColor.Text,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = value("sensitive") == "true",
                            onCheckedChange = { setParam("sensitive", it.toString()) }
                        )
                    }
                }
                if (kind == "type_text") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            s.pressEnter,
                            color = OmniColor.Text,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = value("submit") == "true",
                            onCheckedChange = { setParam("submit", it.toString()) }
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            s.clearFieldFirst,
                            color = OmniColor.Text,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = value("clear") == "true",
                            onCheckedChange = { setParam("clear", it.toString()) }
                        )
                    }
                }
                if (error.isNotBlank()) Text(error, color = OmniColor.Danger, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val built = TaskStep(id = "", kind = kind, params = params)
                val errors = RoutineEditing.validate("step", listOf(built))
                if (errors.isNotEmpty()) error = errors.first()
                else onSave(built)
            }) { Text(s.saveStep, color = OmniColor.Accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.cancelUpper) } }
    )
}

// ------------------------------------------------------------------- helpers

/** Translates the internal service status words. Never changes the stored value. */
private fun statusText(s: Strings, value: String): String = when {
    value == "Enabled" -> s.enabled
    value == "Not enabled" -> s.notEnabled
    value == "Granted" -> s.granted
    value == "Not granted" -> s.notGranted
    value == "Not running" -> s.captureNotRunning
    value == "Checking" -> s.checking
    value == "Waiting for consent…" -> s.waitingConsent
    value == "Starting…" -> s.starting
    value == "Consent denied" -> s.consentDenied
    value.startsWith("Running (local") -> s.mcpRunningLocal
    value.startsWith("Running (") -> s.running
    value.startsWith("Secure key") -> s.secureKeyReady
    value.startsWith("Keystore") -> s.keystoreUnavailable
    else -> value
}

private fun modeLabel(s: Strings, mode: ApprovalMode): String = when (mode) {
    ApprovalMode.AUTOMATIC -> s.modeAutomatic
    ApprovalMode.EVERY_ACTION -> s.modeEveryAction
    ApprovalMode.CUSTOM -> s.modeCustom
    ApprovalMode.NO_APPROVAL -> s.modeNoApproval
}

private fun modeBody(s: Strings, mode: ApprovalMode): String = when (mode) {
    ApprovalMode.AUTOMATIC -> s.modeAutomaticBody
    ApprovalMode.EVERY_ACTION -> s.modeEveryActionBody
    ApprovalMode.CUSTOM -> s.modeCustomBody
    ApprovalMode.NO_APPROVAL -> s.modeNoApprovalBody
}

private fun reasonLabel(s: Strings, reason: ApprovalReason): String = when (reason) {
    ApprovalReason.SENSITIVE_PROTECTED -> s.reasonSensitive
    ApprovalReason.MODE_EVERY_ACTION -> s.reasonEveryAction
    ApprovalReason.CONFIRM_CONSEQUENTIAL -> s.reasonConfirmConsequential
    ApprovalReason.CUSTOM_ROUTINE_ASKS -> s.reasonCustomRoutine
    ApprovalReason.CUSTOM_CONSEQUENTIAL_ASKS -> s.reasonCustomConsequential
    ApprovalReason.READ_ONLY -> s.reasonReadOnly
    ApprovalReason.EMERGENCY -> s.reasonEmergency
    ApprovalReason.PLAN_APPROVED -> s.decisionApproved
    ApprovalReason.MODE_NO_APPROVAL -> s.reasonNoApproval
    ApprovalReason.NO_APPROVAL_STOPPED -> s.reasonNoApprovalStopped
    ApprovalReason.MODE_AUTOMATIC, ApprovalReason.NONE -> s.reasonAutomatic
}

private fun outcomeColor(outcome: ActivityOutcome): Color = when (outcome) {
    ActivityOutcome.SUCCESS -> OmniColor.Accent
    ActivityOutcome.FAILURE -> OmniColor.Danger
    ActivityOutcome.CANCELLED -> OmniColor.Warning
    ActivityOutcome.INCOMPLETE -> OmniColor.Info
}

private fun statusColor(status: TaskStatus): Color = when (status) {
    TaskStatus.RUNNING -> OmniColor.Accent
    TaskStatus.PENDING -> OmniColor.Warning
    TaskStatus.COMPLETED -> OmniColor.AccentSoft
    TaskStatus.FAILED -> OmniColor.Danger
    TaskStatus.CANCELLED -> OmniColor.Muted
}

private fun formatClock(timestamp: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))

private fun formatDateTime(timestamp: Long): String =
    SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(timestamp))

private fun relativeTime(s: Strings, timestamp: Long, now: Long): String {
    val delta = (now - timestamp).coerceAtLeast(0)
    return when {
        delta < 5_000 -> s.relativeNow
        delta < 60_000 -> s.relativeSeconds(delta / 1000)
        delta < 3_600_000 -> s.relativeMinutes(delta / 60_000)
        delta < 86_400_000 -> s.relativeHours(delta / 3_600_000)
        else -> s.relativeDays(delta / 86_400_000)
    }
}
