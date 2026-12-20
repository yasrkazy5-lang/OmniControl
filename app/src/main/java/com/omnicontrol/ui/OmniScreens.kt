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
import androidx.compose.material3.SwitchDefaults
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
import com.omnicontrol.security.ApprovalMode
import com.omnicontrol.security.ApprovalRules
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
    val bubbleRunning: Boolean = false,
    val drawingRunning: Boolean = false
)

class OmniActions(
    val onApprove: (String) -> Unit = {},
    val onDeny: (String) -> Unit = {},
    val onDisconnectClient: (String) -> Unit = {},
    val onDisconnectAll: () -> Unit = {},
    val onReconnect: () -> Unit = {},
    val onCopyMcp: () -> Unit = {},
    val onCopyName: () -> Unit = {},
    val onToggleControl: () -> Unit = {},
    val onScreenCapture: () -> Unit = {},
    val onAccessibilitySettings: () -> Unit = {},
    val onFloatingControl: () -> Unit = {},
    val onTrustedModeChange: (Boolean) -> Unit = {},
    val onConfirmConsequentialChange: (Boolean) -> Unit = {},
    val onAutoRecoveryChange: (Boolean) -> Unit = {},
    val onApprovalModeChange: (ApprovalMode) -> Unit = {},
    val onAutoAllowRoutineChange: (Boolean) -> Unit = {},
    val onAutoAllowConsequentialChange: (Boolean) -> Unit = {},
    val onOpenDrawing: () -> Unit = {}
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
                    "Device control",
                    color = OmniColor.Text,
                    style = MaterialTheme.typography.headlineMedium
                )
            }
            StatusPill(
                if (connected) "Online" else if (RelayState.connecting) "Connecting" else "Offline",
                if (connected) OmniColor.Accent else if (RelayState.connecting) OmniColor.Warning else OmniColor.Muted,
                filled = true
            )
        }

        SectionCard {
            Text(
                if (connected) "Ready for your AI" else if (RelayState.connecting) "Connecting to the relay" else "Relay is offline",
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
                    if (state.controlEnabled) "Remote on" else "Remote off",
                    if (state.controlEnabled) OmniColor.Accent else OmniColor.Danger,
                    filled = true
                )
                StatusPill(
                    if (state.accessibility == "Enabled") "Accessibility on" else "Accessibility off",
                    if (state.accessibility == "Enabled") OmniColor.AccentSoft else OmniColor.Warning
                )
            }
            DividerLine()
            KeyValueRow("MCP bridge", state.mcpStatus)
            KeyValueRow("Approvals", state.approvalMode.label)
            KeyValueRow(
                "Last sync",
                if (RelayState.lastSyncAt > 0) relativeTime(RelayState.lastSyncAt, now) else "Not yet",
                OmniColor.Muted
            )
            if (RelayState.lastError.isNotBlank()) {
                Text(RelayState.lastError, color = OmniColor.Warning, style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm)) {
                OmniButton("Copy MCP URL", actions.onCopyMcp, Modifier.weight(1f), tone = ButtonTone.ACCENT)
                OmniButton("Reconnect", actions.onReconnect, Modifier.weight(1f))
            }
        }

        if (state.accessibility != "Enabled" || state.overlay != "Granted") {
            SectionCard(title = "Setup needed") {
                Text(
                    "Screen control needs Android Accessibility. The bubble and drawing need display over other apps.",
                    color = OmniColor.Text,
                    style = MaterialTheme.typography.bodyMedium
                )
                if (state.accessibility != "Enabled") {
                    OmniButton("Open accessibility settings", actions.onAccessibilitySettings, Modifier.fillMaxWidth(), tone = ButtonTone.ACCENT)
                }
                if (state.overlay != "Granted") {
                    OmniButton("Grant overlay permission", actions.onFloatingControl, Modifier.fillMaxWidth(), tone = ButtonTone.ACCENT)
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm), modifier = Modifier.fillMaxWidth()) {
            ActionTile(
                "AI bubble",
                if (state.bubbleRunning) "Running" else "Stopped",
                onClick = actions.onFloatingControl,
                modifier = Modifier.weight(1f),
                accent = state.bubbleRunning
            )
            ActionTile(
                "Screen drawing",
                if (state.drawingRunning) "Drawing" else if (marks > 0) "$marks marks" else "Open",
                onClick = actions.onOpenDrawing,
                modifier = Modifier.weight(1f),
                accent = state.drawingRunning
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm), modifier = Modifier.fillMaxWidth()) {
            StatTile("Tasks", if (activeTasks > 0) "$activeTasks active" else "Idle", activeTasks > 0, Modifier.weight(1f))
            StatTile(
                "Capture",
                if (state.captureStatus.startsWith("Running")) "Active" else "Off",
                state.captureStatus.startsWith("Running"),
                Modifier.weight(1f)
            )
        }

        SectionCard(
            title = "Approval system",
            trailing = {
                Text(
                    "CHANGE",
                    color = OmniColor.Accent,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.clickable { open("settings") }.padding(4.dp)
                )
            }
        ) {
            Text(state.approvalMode.label, color = OmniColor.Text, style = MaterialTheme.typography.titleLarge)
            Text(
                ApprovalRules(
                    state.approvalMode,
                    state.autoAllowRoutine,
                    state.autoAllowConsequential
                ).describe(),
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                "Sensitive actions always stop for an approval in the bubble.",
                color = OmniColor.AccentSoft,
                style = MaterialTheme.typography.bodySmall
            )
        }

        if (pending.isNotEmpty()) {
            PendingRequestsCard(pending, now, RelayState.decidingRequestId, actions)
        }

        SectionCard(title = "Quick actions") {
            Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm)) {
                OmniButton(
                    if (state.captureStatus.startsWith("Running")) "Stop capture" else "Start capture",
                    actions.onScreenCapture,
                    Modifier.weight(1f)
                )
                OmniButton(
                    if (state.overlay == "Granted") "AI bubble" else "Grant overlay",
                    actions.onFloatingControl,
                    Modifier.weight(1f),
                    tone = ButtonTone.ACCENT
                )
            }
            OmniButton(
                if (state.controlEnabled) "Emergency stop" else "Enable remote control",
                actions.onToggleControl,
                Modifier.fillMaxWidth(),
                tone = if (state.controlEnabled) ButtonTone.DANGER else ButtonTone.ACCENT
            )
        }

        SectionCard(
            title = "Recent activity",
            trailing = {
                Text(
                    "VIEW ALL",
                    color = OmniColor.Accent,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.clickable { open("activity") }.padding(4.dp)
                )
            }
        ) {
            if (recent.isEmpty()) {
                EmptyState("No activity yet. Actions from the AI appear here.")
            } else {
                recent.forEach { entry -> ActivityRow(entry, now) }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm)) {
            OmniButton("Connection", { open("connection") }, Modifier.weight(1f), tone = ButtonTone.GHOST)
            OmniButton("Smart routines", { open("routines") }, Modifier.weight(1f), tone = ButtonTone.GHOST)
        }
    }
}

@Composable
fun PendingRequestsCard(
    pending: List<PendingAuthRequest>,
    now: Long,
    decidingRequestId: String,
    actions: OmniActions
) {
    SectionCard(title = "Connection requests") {
        pending.forEachIndexed { index, request ->
            if (index > 0) DividerLine()
            Text("${request.clientName} wants to connect", color = OmniColor.Text, style = MaterialTheme.typography.titleMedium)
            Text("Match this code with the browser page", color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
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
                    "Expires in ${remaining / 60000}:${(remaining % 60000 / 1000).toString().padStart(2, '0')}"
                } else {
                    "Expired. The server will close it."
                },
                color = if (remaining > 20000) OmniColor.Muted else OmniColor.Warning,
                style = MaterialTheme.typography.bodySmall
            )
            val busy = decidingRequestId == request.id
            Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm)) {
                OmniButton(
                    if (busy) "Working" else "Approve",
                    { actions.onApprove(request.id) },
                    Modifier.weight(1f),
                    enabled = !busy && remaining > 0,
                    tone = ButtonTone.ACCENT,
                    loading = busy
                )
                OmniButton("Deny", { actions.onDeny(request.id) }, Modifier.weight(1f), enabled = !busy, tone = ButtonTone.DANGER)
            }
        }
    }
}

// ---------------------------------------------------------------- connection

@Composable
fun ConnectionScreen(state: OmniUiState, actions: OmniActions, now: Long, onBack: () -> Unit) {
    ScreenColumn {
        ScreenHeader("Connection", "MCP relay and clients", onBack)

        SectionCard(title = "MCP endpoint") {
            Text("Device identity", color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
            Text(
                state.deviceId,
                color = OmniColor.Text,
                style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace)
            )
            Text("MCP server URL", color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
            Text(state.mcpUrl, color = OmniColor.Text, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm)) {
                OmniButton("Copy URL", actions.onCopyMcp, Modifier.weight(1f), tone = ButtonTone.ACCENT)
                OmniButton("Copy name", actions.onCopyName, Modifier.weight(1f))
            }
            Text(
                "1. Add the URL in ChatGPT as a connector.\n2. Approve the request in OmniControl.\n3. No token to copy.",
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodySmall
            )
        }

        SectionCard(title = "Relay health") {
            KeyValueRow("Transport", if (RelayState.connected) "Connected" else if (RelayState.connecting) "Connecting" else "Offline")
            KeyValueRow("Device registered", if (RelayState.registered) "Yes" else "No")
            KeyValueRow(
                "Backend",
                when (RelayState.backendReachable) {
                    true -> "Online" + if (RelayState.backendVersion.isNotBlank()) " v${RelayState.backendVersion}" else ""
                    false -> "Unreachable"
                    null -> "Checking"
                }
            )
            KeyValueRow("Last sync", if (RelayState.lastSyncAt > 0) relativeTime(RelayState.lastSyncAt, now) else "Not yet")
            KeyValueRow("Android Keystore", state.keyStatus)
            if (RelayState.lastError.isNotBlank()) {
                Text(RelayState.lastError, color = OmniColor.Warning, style = MaterialTheme.typography.bodySmall)
            }
            OmniButton("Reconnect relay", actions.onReconnect, Modifier.fillMaxWidth())
        }

        PendingRequestsCard(RelayState.pending, now, RelayState.decidingRequestId, actions)

        SectionCard(title = "Connected clients") {
            if (RelayState.clients.isEmpty()) {
                EmptyState("No AI client is connected to this device.")
            } else {
                RelayState.clients.forEach { client -> ClientRow(client, actions) }
                OmniButton("Disconnect all clients", actions.onDisconnectAll, Modifier.fillMaxWidth(), tone = ButtonTone.DANGER)
                Text(
                    "Disconnecting revokes access and refresh tokens immediately.",
                    color = OmniColor.Muted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        SectionCard(title = "Connection history") {
            if (RelayState.history.isEmpty()) {
                EmptyState("No connection events yet.")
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
private fun ClientRow(client: ConnectedClient, actions: OmniActions) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(OmniColor.SurfaceHigh, OmniShapeSmall)
            .padding(OmniSpacing.md),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(client.name, color = OmniColor.Text, style = MaterialTheme.typography.titleMedium)
        Text("Scopes: ${client.scopes.joinToString(", ").ifBlank { "mcp" }}", color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
        Text("Access tokens: ${client.accessTokens}. Refresh: ${client.refreshSessions}.", color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
        Text("Connected: ${formatDateTime(client.connectedAt)}", color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
        OmniButton("Disconnect", { actions.onDisconnectClient(client.clientId) }, Modifier.fillMaxWidth())
    }
}

// --------------------------------------------------------------------- tasks

@Composable
fun TasksScreen(now: Long, openRoutines: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val manager = remember { TaskRuntime.get(context) }
    val tasks = remember(now) { manager.list().take(20) }
    val counts = remember(now) { manager.counts() }

    ScreenColumn {
        ScreenHeader("Tasks", "Long running actions", onBack) {
            StatusPill(
                if (counts.optInt("active") > 0) "${counts.optInt("active")} running" else "Idle",
                if (counts.optInt("active") > 0) OmniColor.Accent else OmniColor.Muted
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm)) {
            StatTile("Active", "${counts.optInt("active")}", counts.optInt("active") > 0, Modifier.weight(1f))
            StatTile("Completed", "${counts.optInt("completed")}", false, Modifier.weight(1f))
            StatTile("Failed", "${counts.optInt("failed")}", counts.optInt("failed") > 0, Modifier.weight(1f))
        }

        SectionCard(title = "Smart routines") {
            Text(
                "Save a task as a reusable sequence, review it, then run it again.",
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodyMedium
            )
            OmniButton("Open routines", openRoutines, Modifier.fillMaxWidth(), tone = ButtonTone.ACCENT)
        }

        if (tasks.isEmpty()) {
            SectionCard(title = "Task history") {
                EmptyState("No tasks yet. The AI can start one, or you can run a routine.")
            }
        } else {
            tasks.forEach { run -> TaskCard(run, manager, now) }
        }
    }
}

@Composable
private fun TaskCard(run: TaskRun, manager: com.omnicontrol.mcp.TaskManager, now: Long) {
    val context = LocalContext.current
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    run.definition.title.ifBlank { "Untitled task" },
                    color = OmniColor.Text,
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    "${run.completedSteps}/${run.definition.steps.size} steps. ${relativeTime(run.updatedAt, now)}.",
                    color = OmniColor.Muted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            StatusPill(run.status.name, statusColor(run.status), filled = true)
        }
        ProgressTrack(run.progressPercent / 100f, statusColor(run.status))
        Text(run.lastMessage.ifBlank { "No message yet." }, color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
        if (run.lastFailure.name != "NONE") {
            Text(
                run.lastFailure.name.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() },
                color = OmniColor.Warning,
                style = MaterialTheme.typography.bodySmall
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm)) {
            if (run.status == TaskStatus.PENDING) {
                OmniButton(
                    "Resume",
                    {
                        val result = manager.resume(run.definition.taskId)
                        Toast.makeText(
                            context,
                            if (result.optBoolean("ok")) "Task resumed" else result.optString("error"),
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    Modifier.weight(1f),
                    tone = ButtonTone.ACCENT
                )
            }
            if (run.status == TaskStatus.RUNNING || run.status == TaskStatus.PENDING) {
                OmniButton(
                    "Cancel",
                    {
                        manager.cancel(run.definition.taskId)
                        Toast.makeText(context, "Task cancelled", Toast.LENGTH_SHORT).show()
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
fun ActivityScreen(now: Long) {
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
            "Activity",
            "Privacy safe operation history",
            trailing = {
                Text(
                    "CLEAR",
                    color = OmniColor.Muted,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.clickable { confirmClear = true }.padding(6.dp)
                )
            }
        )

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip("All", filter == "all") { filter = "all" }
            FilterChip("Success", filter == "success") { filter = "success" }
            FilterChip("Failed", filter == "failure") { filter = "failure" }
            FilterChip("Cancelled", filter == "cancelled") { filter = "cancelled" }
        }

        SectionCard(title = "${entries.size} entries") {
            if (entries.isEmpty()) {
                EmptyState("No entries for this filter. Actions appear here with their result.")
            } else {
                entries.forEachIndexed { index, entry ->
                    if (index > 0) DividerLine()
                    ActivityRow(entry, now, detailed = true)
                }
            }
        }
        Text(
            "Typed text, passwords and message contents are never written to this log. The newest 500 entries are kept.",
            color = OmniColor.Faint,
            style = MaterialTheme.typography.bodySmall
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear the activity log?") },
            text = { Text("This removes the local operation history. It does not change a task or a setting.") },
            confirmButton = {
                TextButton(onClick = {
                    log.clear()
                    confirmClear = false
                    Toast.makeText(context, "Activity history cleared", Toast.LENGTH_SHORT).show()
                }) { Text("CLEAR", color = OmniColor.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("KEEP") }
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
            label.uppercase(),
            color = if (selected) OmniColor.AccentSoft else OmniColor.Muted,
            style = MaterialTheme.typography.labelSmall
        )
    }
}

@Composable
private fun ActivityRow(entry: ActivityEntry, now: Long, detailed: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 6.dp).size(6.dp).background(outcomeColor(entry.outcome), CircleShape))
        Spacer(Modifier.size(10.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(entry.action, color = OmniColor.Text, style = MaterialTheme.typography.titleMedium)
                Text(relativeTime(entry.timestamp, now), color = OmniColor.Faint, style = MaterialTheme.typography.bodySmall)
            }
            if (entry.target.isNotBlank()) {
                Text(entry.target, color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
            }
            if (detailed) {
                val parts = buildList {
                    add(entry.outcome.name.lowercase())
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
fun DoctorScreen(now: Long) {
    val context = LocalContext.current
    val monitor = Diagnostics.performance
    val samples = remember(now) { monitor.size() }
    val stats = remember(now) { monitor.stats() }
    val slow = remember(now) { monitor.slowOperations() }
    val failures = remember(now) { monitor.recurringFailures() }
    val recommendations = remember(now) { monitor.recommendations() }

    ScreenColumn {
        ScreenHeader("Performance doctor", "Measured on this phone", trailing = {
            Text(
                "CLEAR",
                color = OmniColor.Muted,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.clickable {
                    Diagnostics.clearPerformance(context)
                    Toast.makeText(context, "Measurements cleared", Toast.LENGTH_SHORT).show()
                }.padding(6.dp)
            )
        })

        Row(horizontalArrangement = Arrangement.spacedBy(OmniSpacing.sm)) {
            StatTile("Samples", "$samples", samples > 0, Modifier.weight(1f))
            StatTile("Slow", "${slow.size}", slow.isNotEmpty(), Modifier.weight(1f))
            StatTile("Failing", "${failures.size}", failures.isNotEmpty(), Modifier.weight(1f))
        }

        SectionCard(title = "Operations") {
            if (stats.isEmpty()) {
                EmptyState("No measurements yet. Run a tool from the AI client.")
            } else {
                stats.forEach { stat -> OperationRow(stat) }
            }
        }

        SectionCard(title = "Recommendations") {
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

        SectionCard(title = "What is not measured") {
            Text(
                "Relay and network latency are not visible on the phone. Only local request handling is measured, " +
                    "from the loopback endpoint to the reply. Durations are real samples, not estimates.",
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun OperationRow(stat: OperationStats) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stat.operation, color = OmniColor.Text, style = MaterialTheme.typography.titleMedium)
            Text("${stat.count} calls", color = OmniColor.Faint, style = MaterialTheme.typography.bodySmall)
        }
        Text(
            "p50 ${stat.p50Ms} ms. p95 ${stat.p95Ms} ms. max ${stat.maxMs} ms. ${stat.failures} failed.",
            color = if (stat.failures > 0) OmniColor.Warning else OmniColor.Muted,
            style = MaterialTheme.typography.bodySmall
        )
    }
}

// ------------------------------------------------------------------ settings

@Composable
fun SettingsScreen(state: OmniUiState, actions: OmniActions, onOpenAbout: () -> Unit, onBack: () -> Unit) {
    ScreenColumn {
        ScreenHeader("Settings", "Approvals, safety and permissions", onBack)

        SectionCard(title = "Approval system") {
            Text(
                "Choose when the phone asks you before the AI acts. Sensitive actions always ask.",
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodyMedium
            )
            ModeCard(
                "Automatic",
                "Routine actions run. Sensitive actions ask for approval.",
                state.approvalMode == ApprovalMode.AUTOMATIC,
                { actions.onApprovalModeChange(ApprovalMode.AUTOMATIC) }
            )
            ModeCard(
                "Approve every action",
                "Each action that changes the phone stops in the bubble.",
                state.approvalMode == ApprovalMode.EVERY_ACTION,
                { actions.onApprovalModeChange(ApprovalMode.EVERY_ACTION) }
            )
            ModeCard(
                "Custom rules",
                "You pick which classes of action run without an approval.",
                state.approvalMode == ApprovalMode.CUSTOM,
                { actions.onApprovalModeChange(ApprovalMode.CUSTOM) }
            )
            if (state.approvalMode == ApprovalMode.CUSTOM) {
                DividerLine()
                SettingSwitch(
                    "Run routine actions automatically",
                    "Taps, typing, scrolling and navigation use the approval rules.",
                    state.autoAllowRoutine,
                    actions.onAutoAllowRoutineChange
                )
                SettingSwitch(
                    "Run consequential actions automatically",
                    "For example submitting text without a separate prompt. Sensitive actions still ask.",
                    state.autoAllowConsequential,
                    actions.onAutoAllowConsequentialChange
                )
            }
        }

        SectionCard(title = "Safety") {
            SettingSwitch(
                "Trusted execution mode",
                "Removes repeated approvals for non-sensitive actions. Off by default.",
                state.trustedMode,
                actions.onTrustedModeChange
            )
            SettingSwitch(
                "Confirm consequential actions",
                "Ask before an action with a lasting effect. Ignored while trusted mode is on.",
                state.confirmConsequential,
                actions.onConfirmConsequentialChange
            )
            SettingSwitch(
                "Resume interrupted tasks",
                "After a restart, resume only safe tasks, at most 3 times, never with a sensitive remaining step.",
                state.autoRecovery,
                actions.onAutoRecoveryChange
            )
            Text(
                "Sending, deleting, publishing and purchasing always need an explicit approval on the phone.",
                color = OmniColor.AccentSoft,
                style = MaterialTheme.typography.bodySmall
            )
        }

        SectionCard(title = "Bubble and drawing") {
            KeyValueRow("Overlay permission", state.overlay, if (state.overlay == "Granted") OmniColor.Accent else OmniColor.Warning)
            KeyValueRow("AI bubble", if (state.bubbleRunning) "Running" else "Stopped", if (state.bubbleRunning) OmniColor.Accent else OmniColor.Muted)
            KeyValueRow("Screen drawing", if (state.drawingRunning) "Open" else "Closed")
            OmniButton(
                if (state.overlay == "Granted") "Start AI bubble" else "Grant overlay permission",
                actions.onFloatingControl,
                Modifier.fillMaxWidth(),
                tone = ButtonTone.ACCENT
            )
            OmniButton("Open screen drawing", actions.onOpenDrawing, Modifier.fillMaxWidth())
            Text(
                "Drawing marks the screen; it never taps the app. The AI reads the marks and their target element.",
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodySmall
            )
        }

        SectionCard(title = "Device access") {
            KeyValueRow("Accessibility", state.accessibility, if (state.accessibility == "Enabled") OmniColor.Accent else OmniColor.Warning)
            KeyValueRow("Screen capture", state.captureStatus)
            KeyValueRow("Remote control", if (state.controlEnabled) "Enabled" else "Off", if (state.controlEnabled) OmniColor.Accent else OmniColor.Danger)
            OmniButton("Accessibility settings", actions.onAccessibilitySettings, Modifier.fillMaxWidth())
            OmniButton(
                if (state.captureStatus.startsWith("Running")) "Stop screen capture" else "Enable screen capture",
                actions.onScreenCapture,
                Modifier.fillMaxWidth()
            )
            OmniButton(
                if (state.controlEnabled) "Emergency stop" else "Enable remote control",
                actions.onToggleControl,
                Modifier.fillMaxWidth(),
                tone = if (state.controlEnabled) ButtonTone.DANGER else ButtonTone.ACCENT
            )
        }

        SectionCard(title = "About") {
            KeyValueRow("App version", OmniVersion.NAME)
            KeyValueRow("Version code", "${OmniVersion.CODE}")
            KeyValueRow("MCP server", state.mcpStatus)
            OmniButton("Version and security details", onOpenAbout, Modifier.fillMaxWidth())
        }
    }
}

@Composable
fun AboutScreen(state: OmniUiState, onBack: () -> Unit) {
    ScreenColumn {
        ScreenHeader("About", "Version and security", onBack)

        SectionCard(title = "Version") {
            KeyValueRow("App", OmniVersion.NAME)
            KeyValueRow("Version code", "${OmniVersion.CODE}")
            KeyValueRow("MCP server version", McpProtocol.SERVER_VERSION)
            KeyValueRow("Modern protocol", McpProtocol.MODERN_VERSION)
            KeyValueRow("Device identity", state.deviceId)
            KeyValueRow("Android Keystore", state.keyStatus)
        }

        SectionCard(title = "Security model") {
            Text(
                "Each device has a unique identity and a random credential encrypted with Android Keystore.\n" +
                    "OAuth 2.1 Authorization Code with PKCE, short-lived access tokens and rotating refresh tokens.\n" +
                    "Only the phone owner can approve a connection request.\n" +
                    "Sensitive actions need explicit on-phone approval.\n" +
                    "The local MCP bridge listens on 127.0.0.1 only.\n" +
                    "Typed text, passwords and message contents are never stored in the activity log.",
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodySmall
            )
        }

        SectionCard(title = "Limits") {
            Text(
                "OCR supports Latin script only.\n" +
                    "Streaming is change-driven frame polling, not continuous video.\n" +
                    "Capture dimensions are fixed when the session starts.\n" +
                    "Drawing understands circles, boxes, arrows and selection points against accessibility elements.",
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

// ------------------------------------------------------------------ routines

@Composable
fun RoutinesScreen(now: Long, onBack: () -> Unit) {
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
        RoutineEditor(editing, store) { editTarget = null }
        return
    }

    val startRoutine: (Routine) -> Unit = { routine ->
        val errors = RoutineEditing.validate(routine.name, routine.steps)
        if (manager.activeCount() > 0) {
            Toast.makeText(context, "Wait for the current task to finish", Toast.LENGTH_SHORT).show()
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
                Toast.makeText(context, "Routine started", Toast.LENGTH_SHORT).show()
            } catch (error: TaskApprovalRequiredException) {
                Toast.makeText(
                    context,
                    error.message ?: "The plan changed. Review it again.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        previewTarget = null
        preview = null
    }

    ScreenColumn {
        ScreenHeader("Smart routines", "Reusable automation", onBack)

        SectionCard(title = "Saved routines") {
            if (routines.isEmpty()) {
                EmptyState("No routines yet. Save a recent task below, then review and run it.")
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
                                StatusPill("Sensitive", OmniColor.Warning, filled = true)
                            }
                        }
                        Text(
                            "${routine.steps.size} steps. ${routine.steps.take(3).joinToString(" then ") { it.kind }}.",
                            color = OmniColor.Muted,
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OmniButton(
                                "Review and run",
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
                            OmniButton("Steps", { editTarget = routine }, Modifier.weight(1f))
                            OmniButton("Rename", { renameTarget = routine }, Modifier.weight(1f))
                        }
                        OmniButton(
                            "Delete routine",
                            {
                                store.delete(routine.id)
                                Toast.makeText(context, "Routine deleted", Toast.LENGTH_SHORT).show()
                            },
                            Modifier.fillMaxWidth(),
                            tone = ButtonTone.DANGER
                        )
                    }
                }
            }
        }

        SectionCard(title = "Save a recent task") {
            if (recentTasks.isEmpty()) {
                EmptyState("No completed or saved task to copy yet.")
            } else {
                recentTasks.forEach { run ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(run.definition.title.ifBlank { "Untitled task" }, color = OmniColor.Text, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${run.definition.steps.size} steps. ${run.status.name.lowercase()}.",
                                color = OmniColor.Muted,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        OmniButton(
                            "Save",
                            {
                                val routine = Routine(
                                    id = "routine-" + UUID.randomUUID().toString().take(8),
                                    name = run.definition.title.ifBlank { "Saved routine" },
                                    description = "Saved from task ${run.definition.taskId}",
                                    steps = run.definition.steps,
                                    createdAt = System.currentTimeMillis(),
                                    updatedAt = System.currentTimeMillis()
                                )
                                if (store.save(routine)) {
                                    Toast.makeText(context, "Routine saved", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(context, "This task cannot be saved as a routine", Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                    }
                }
            }
            Text(
                "A routine is validated before every run. Use Steps to add, edit, reorder or delete steps.",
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
            title = { Text("Rename routine") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Name") }) },
            confirmButton = {
                TextButton(onClick = {
                    val errors = RoutineValidator.validate(name, rename.steps)
                    if (errors.isEmpty() && store.save(rename.copy(name = name, updatedAt = System.currentTimeMillis()))) {
                        renameTarget = null
                    } else {
                        Toast.makeText(context, errors.firstOrNull() ?: "Could not save the routine", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("SAVE", color = OmniColor.Accent) }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("CANCEL") } }
        )
    }

    val target = previewTarget
    val plan = preview
    if (target != null && plan != null) {
        AlertDialog(
            onDismissRequest = { previewTarget = null; preview = null },
            title = { Text("Review: ${plan.title}") },
            text = {
                Column(
                    modifier = Modifier.height(300.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("${plan.totalSteps} planned steps", color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
                    if (plan.targetPackages.isNotEmpty()) {
                        Text("Target apps: ${plan.targetPackages.joinToString(", ")}", color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    plan.steps.forEach { step ->
                        Text(
                            "${step.index}. ${step.description}${if (step.sensitive) "  SENSITIVE" else ""}",
                            color = if (step.sensitive) OmniColor.Warning else OmniColor.Text,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    if (plan.hasSensitiveSteps) {
                        Text(
                            "This routine contains a sensitive step. The phone will ask for approval when that step runs.",
                            color = OmniColor.Warning,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { startRoutine(target) }) { Text("APPROVE AND RUN", color = OmniColor.Accent) }
            },
            dismissButton = {
                TextButton(onClick = { previewTarget = null; preview = null }) { Text("DENY", color = OmniColor.Danger) }
            }
        )
    }
}

// ------------------------------------------------------------ routine editor

@Composable
private fun RoutineEditor(routine: Routine, store: FileRoutineStore, onClose: () -> Unit) {
    val context = LocalContext.current
    var name by remember(routine.id) { mutableStateOf(routine.name) }
    var steps by remember(routine.id) { mutableStateOf(routine.steps) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var addingStep by remember { mutableStateOf(false) }
    val validation = RoutineEditing.validate(name, steps)

    ScreenColumn {
        ScreenHeader("Edit routine", "Step level editing", onClose)

        SectionCard(title = "Routine") {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(RoutineValidator.MAX_NAME) },
                singleLine = true,
                label = { Text("Routine name") },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "${steps.size} of ${RoutineValidator.MAX_STEPS} steps",
                color = OmniColor.Muted,
                style = MaterialTheme.typography.bodySmall
            )
        }

        SectionCard(title = "Steps") {
            if (steps.isEmpty()) {
                EmptyState("This routine has no steps. Add the first step below.")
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
                        StepMiniButton("UP", enabled = index > 0) { steps = RoutineEditing.moveUp(steps, index) }
                        StepMiniButton("DOWN", enabled = index < steps.lastIndex) { steps = RoutineEditing.moveDown(steps, index) }
                        StepMiniButton("EDIT") { editingIndex = index }
                        StepMiniButton("DELETE", danger = true) { steps = RoutineEditing.remove(steps, index) }
                    }
                }
            }
            if (steps.size < RoutineValidator.MAX_STEPS) {
                OmniButton("Add step", { addingStep = true }, Modifier.fillMaxWidth(), tone = ButtonTone.ACCENT)
            }
        }

        if (validation.isNotEmpty()) {
            SectionCard(title = "Check before saving") {
                validation.forEach {
                    Text("• $it", color = OmniColor.Danger, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        OmniButton(
            "Save changes",
            {
                when {
                    validation.isNotEmpty() ->
                        Toast.makeText(context, validation.first(), Toast.LENGTH_LONG).show()
                    store.save(routine.copy(name = name.trim(), steps = steps, updatedAt = System.currentTimeMillis())) -> {
                        Toast.makeText(context, "Routine saved", Toast.LENGTH_SHORT).show()
                        onClose()
                    }
                    else -> Toast.makeText(context, "Could not save the routine", Toast.LENGTH_LONG).show()
                }
            },
            Modifier.fillMaxWidth(),
            tone = ButtonTone.ACCENT
        )
        Text(
            "An invalid step blocks the save and the run. A routine with a sensitive step asks for approval on the phone when it starts.",
            color = OmniColor.Faint,
            style = MaterialTheme.typography.bodySmall
        )
    }

    val index = editingIndex
    if (index != null && index in steps.indices) {
        StepEditDialog(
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
        title = { Text(if (initial == null) "Add step" else "Edit step ${initial.id}") },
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
                    "launch_app" -> EditorField(value("packageName"), { setParam("packageName", it) }, "Package name (com.example.app)")
                    "tap", "long_press", "double_tap" -> {
                        EditorField(value("x"), { setParam("x", it) }, "x (0..1)")
                        EditorField(value("y"), { setParam("y", it) }, "y (0..1)")
                    }
                    "tap_element" -> {
                        EditorField(value("text"), { setParam("text", it) }, "Label on screen")
                        EditorField(value("elementId"), { setParam("elementId", it) }, "Element id (optional)")
                    }
                    "swipe" -> {
                        EditorField(value("startX"), { setParam("startX", it) }, "startX (0..1)")
                        EditorField(value("startY"), { setParam("startY", it) }, "startY (0..1)")
                        EditorField(value("endX"), { setParam("endX", it) }, "endX (0..1)")
                        EditorField(value("endY"), { setParam("endY", it) }, "endY (0..1)")
                    }
                    "scroll" -> EditorField(value("direction", "DOWN"), { setParam("direction", it.uppercase()) }, "Direction (UP, DOWN, LEFT, RIGHT)")
                    "type_text" -> OutlinedTextField(
                        value = value("text"),
                        onValueChange = { setParam("text", it) },
                        label = { Text("Text to type") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    "press_key" -> EditorField(value("key", "ENTER"), { setParam("key", it.uppercase()) }, "Key (ENTER, BACK, HOME...)")
                    "wait" -> EditorField(value("ms", "500"), { setParam("ms", it) }, "Wait time in ms")
                    "wait_element", "verify_element", "verify_text" ->
                        EditorField(value("text"), { setParam("text", it) }, "Text to wait for")
                    else -> Unit
                }
                if (kind in setOf("tap", "tap_element", "long_press", "double_tap", "type_text")) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Sensitive action",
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
                            "Press Enter after typing",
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
                            "Clear the field first",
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
            }) { Text("SAVE STEP", color = OmniColor.Accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("CANCEL") } }
    )
}

// ------------------------------------------------------------------- helpers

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

private fun relativeTime(timestamp: Long, now: Long): String {
    val delta = (now - timestamp).coerceAtLeast(0)
    return when {
        delta < 5_000 -> "just now"
        delta < 60_000 -> "${delta / 1000}s ago"
        delta < 3_600_000 -> "${delta / 60_000}m ago"
        delta < 86_400_000 -> "${delta / 3_600_000}h ago"
        else -> "${delta / 86_400_000}d ago"
    }
}
