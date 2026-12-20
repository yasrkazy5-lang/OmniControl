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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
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
import com.omnicontrol.mcp.ConnectedClient
import com.omnicontrol.mcp.McpProtocol
import com.omnicontrol.mcp.PendingAuthRequest
import com.omnicontrol.mcp.RelayEvent
import com.omnicontrol.mcp.RelayState
import com.omnicontrol.mcp.TaskRuntime
import com.omnicontrol.mcp.TaskApprovalRequiredException
import com.omnicontrol.routines.FileRoutineStore
import com.omnicontrol.routines.Routine
import com.omnicontrol.routines.RoutineEditing
import com.omnicontrol.routines.RoutineValidator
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
    val autoRecovery: Boolean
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
    val onAutoRecoveryChange: (Boolean) -> Unit = {}
)

// ----------------------------------------------------------------- dashboard

@Composable
fun HomeScreen(state: OmniUiState, actions: OmniActions, now: Long, open: (String) -> Unit) {
    val context = LocalContext.current
    val recent = remember(now) { Diagnostics.activityLog(context).list(4) }
    val connected = RelayState.connected
    val pending = RelayState.pending

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text("OMNICONTROL", color = OmniColor.Accent, fontSize = 19.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                Text("SECURE DEVICE CONTROL · v${OmniVersion.NAME}", color = OmniColor.Muted, fontSize = 9.sp, letterSpacing = 1.2.sp)
            }
            StatusPill(
                if (connected) "RELAY ONLINE" else if (RelayState.connecting) "CONNECTING" else "RELAY OFFLINE",
                if (connected) OmniColor.Accent else if (RelayState.connecting) OmniColor.Warning else OmniColor.Muted,
                filled = true
            )
        }

        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (connected) "Ready for your AI" else if (RelayState.connecting) "Connecting…" else "Relay offline",
                        color = OmniColor.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold
                    )
                    Text(state.deviceId, color = OmniColor.Muted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
                StatusPill(if (state.controlEnabled) "REMOTE ON" else "REMOTE OFF", if (state.controlEnabled) OmniColor.Accent else OmniColor.Danger, filled = true)
            }
            DividerLine()
            KeyValueRow("MCP bridge", state.mcpStatus)
            KeyValueRow(
                "Last sync",
                if (RelayState.lastSyncAt > 0) relativeTime(RelayState.lastSyncAt, now) else "—",
                OmniColor.Muted
            )
            if (RelayState.lastError.isNotBlank()) {
                Text(RelayState.lastError, color = OmniColor.Warning, fontSize = 11.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OmniButton("COPY MCP URL", actions.onCopyMcp, Modifier.weight(1f), tone = ButtonTone.ACCENT)
                OmniButton("RECONNECT", actions.onReconnect, Modifier.weight(1f))
            }
        }

        if (state.accessibility != "Enabled") {
            SectionCard(title = "SETUP NEEDED") {
                Text(
                    "Android Accessibility is not enabled, so screen reading and gestures cannot work.",
                    color = OmniColor.Text, fontSize = 12.sp
                )
                OmniButton("OPEN ACCESSIBILITY SETTINGS", actions.onAccessibilitySettings, Modifier.fillMaxWidth(), tone = ButtonTone.ACCENT)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            StatTile("ACCESSIBILITY", state.accessibility, state.accessibility == "Enabled", Modifier.weight(1f))
            StatTile("BUBBLE", if (state.overlay == "Granted") "Ready" else state.overlay, state.overlay == "Granted", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            StatTile("CAPTURE", if (state.captureStatus.startsWith("Running")) "Active" else "Off", state.captureStatus.startsWith("Running"), Modifier.weight(1f))
            StatTile("TASKS", "${TaskRuntime.get(context).activeCount()} active", TaskRuntime.get(context).activeCount() > 0, Modifier.weight(1f))
        }

        if (pending.isNotEmpty()) {
            PendingRequestsCard(pending, now, RelayState.decidingRequestId, actions)
        }

        SectionCard(title = "QUICK ACTIONS") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OmniButton(
                    if (state.captureStatus.startsWith("Running")) "STOP CAPTURE" else "START CAPTURE",
                    actions.onScreenCapture, Modifier.weight(1f)
                )
                OmniButton(
                    if (state.overlay == "Granted") "AI BUBBLE" else "GRANT OVERLAY",
                    actions.onFloatingControl, Modifier.weight(1f), tone = ButtonTone.ACCENT
                )
            }
            OmniButton(
                if (state.controlEnabled) "EMERGENCY STOP" else "ENABLE REMOTE CONTROL",
                actions.onToggleControl,
                Modifier.fillMaxWidth(),
                tone = if (state.controlEnabled) ButtonTone.DANGER else ButtonTone.ACCENT
            )
        }

        SectionCard(
            title = "RECENT ACTIVITY",
            trailing = {
                Text(
                    "VIEW ALL",
                    color = OmniColor.Accent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { open("activity") }
                )
            }
        ) {
            if (recent.isEmpty()) {
                EmptyState("No activity yet. Actions from the AI appear here.")
            } else {
                recent.forEach { entry -> ActivityRow(entry, now) }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "CONNECTION",
                color = OmniColor.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .weight(1f)
                    .background(OmniColor.Surface, RoundedCornerShape(10.dp))
                    .clickable { open("connection") }
                    .padding(12.dp)
            )
            Text(
                "SMART ROUTINES",
                color = OmniColor.Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .weight(1f)
                    .background(OmniColor.Surface, RoundedCornerShape(10.dp))
                    .clickable { open("routines") }
                    .padding(12.dp)
            )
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
    SectionCard(title = "CONNECTION REQUESTS") {
        pending.forEachIndexed { index, request ->
            if (index > 0) DividerLine()
            Text("${request.clientName} wants to connect", color = OmniColor.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text("Match this code with the browser page", color = OmniColor.Muted, fontSize = 11.sp)
            Text(
                request.verificationCode.ifBlank { "—" },
                color = OmniColor.Accent, fontSize = 26.sp, fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace, letterSpacing = 4.sp
            )
            val remaining = (request.expiresAt - now).coerceAtLeast(0)
            Text(
                if (remaining > 0) "Expires in ${remaining / 60000}:${(remaining % 60000 / 1000).toString().padStart(2, '0')}"
                else "Expired — the server will close it",
                color = if (remaining > 20000) OmniColor.Muted else OmniColor.Warning,
                fontSize = 11.sp
            )
            val busy = decidingRequestId == request.id
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OmniButton(
                    if (busy) "WORKING…" else "APPROVE",
                    { actions.onApprove(request.id) },
                    Modifier.weight(1f),
                    enabled = !busy && remaining > 0,
                    tone = ButtonTone.ACCENT
                )
                OmniButton("DENY", { actions.onDeny(request.id) }, Modifier.weight(1f), enabled = !busy, tone = ButtonTone.DANGER)
            }
        }
    }
}

// ---------------------------------------------------------------- connection

@Composable
fun ConnectionScreen(state: OmniUiState, actions: OmniActions, now: Long, onBack: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ScreenHeader("Connection", "MCP RELAY AND CLIENTS", onBack)

        SectionCard(title = "MCP ENDPOINT") {
            Text("Device identity", color = OmniColor.Muted, fontSize = 11.sp)
            Text(state.deviceId, color = OmniColor.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Text("MCP server URL", color = OmniColor.Muted, fontSize = 11.sp)
            Text(state.mcpUrl, color = OmniColor.Text, fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OmniButton("COPY URL", actions.onCopyMcp, Modifier.weight(1f), tone = ButtonTone.ACCENT)
                OmniButton("COPY NAME", actions.onCopyName, Modifier.weight(1f))
            }
            Text(
                "1. Add the URL in ChatGPT as a connector.\n2. Approve the request in OmniControl.\n3. No token to copy.",
                color = OmniColor.Muted, fontSize = 11.sp
            )
        }

        SectionCard(title = "RELAY HEALTH") {
            KeyValueRow("Transport", if (RelayState.connected) "Connected" else if (RelayState.connecting) "Connecting…" else "Offline")
            KeyValueRow("Device registered", if (RelayState.registered) "Yes" else "No")
            KeyValueRow(
                "Backend",
                when (RelayState.backendReachable) {
                    true -> "Online" + if (RelayState.backendVersion.isNotBlank()) " v${RelayState.backendVersion}" else ""
                    false -> "Unreachable"
                    null -> "Checking…"
                }
            )
            KeyValueRow("Last sync", if (RelayState.lastSyncAt > 0) relativeTime(RelayState.lastSyncAt, now) else "—")
            KeyValueRow("Android Keystore", state.keyStatus)
            if (RelayState.lastError.isNotBlank()) Text(RelayState.lastError, color = OmniColor.Warning, fontSize = 11.sp)
            OmniButton("RECONNECT RELAY", actions.onReconnect, Modifier.fillMaxWidth())
        }

        PendingRequestsCard(RelayState.pending, now, RelayState.decidingRequestId, actions)

        SectionCard(title = "CONNECTED CLIENTS") {
            if (RelayState.clients.isEmpty()) {
                EmptyState("No AI client is connected to this device.")
            } else {
                RelayState.clients.forEach { client -> ClientRow(client, actions) }
                OmniButton("DISCONNECT ALL CLIENTS", actions.onDisconnectAll, Modifier.fillMaxWidth(), tone = ButtonTone.DANGER)
                Text("Disconnecting revokes access and refresh tokens immediately.", color = OmniColor.Muted, fontSize = 10.sp)
            }
        }

        SectionCard(title = "CONNECTION HISTORY") {
            if (RelayState.history.isEmpty()) {
                EmptyState("No connection events yet.")
            } else {
                RelayState.history.take(12).forEach { event ->
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(event.title, color = OmniColor.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text(event.detail, color = OmniColor.Muted, fontSize = 11.sp)
                        }
                        Text(formatClock(event.timestamp), color = OmniColor.Muted, fontSize = 10.sp)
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
            .background(OmniColor.SurfaceHigh, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(client.name, color = OmniColor.Text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text("Scopes: ${client.scopes.joinToString(", ").ifBlank { "mcp" }}", color = OmniColor.Muted, fontSize = 11.sp)
        Text("Access tokens: ${client.accessTokens} · Refresh: ${client.refreshSessions}", color = OmniColor.Muted, fontSize = 11.sp)
        Text("Connected: ${formatDateTime(client.connectedAt)}", color = OmniColor.Muted, fontSize = 11.sp)
        OmniButton("DISCONNECT", { actions.onDisconnectClient(client.clientId) }, Modifier.fillMaxWidth())
    }
}

// --------------------------------------------------------------------- tasks

@Composable
fun TasksScreen(now: Long, openRoutines: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val manager = remember { TaskRuntime.get(context) }
    val tasks = remember(now) { manager.list().take(20) }
    val counts = remember(now) { manager.counts() }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ScreenHeader("Tasks", "LONG-RUNNING ACTIONS", onBack)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile("ACTIVE", "${counts.optInt("active")}", counts.optInt("active") > 0, Modifier.weight(1f))
            StatTile("COMPLETED", "${counts.optInt("completed")}", false, Modifier.weight(1f))
            StatTile("FAILED", "${counts.optInt("failed")}", counts.optInt("failed") > 0, Modifier.weight(1f))
        }

        SectionCard(title = "SMART ROUTINES") {
            Text("Save a task as a reusable sequence, review it, then run it again.", color = OmniColor.Muted, fontSize = 12.sp)
            OmniButton("OPEN ROUTINES", openRoutines, Modifier.fillMaxWidth(), tone = ButtonTone.ACCENT)
        }

        if (tasks.isEmpty()) {
            SectionCard(title = "TASK HISTORY") { EmptyState("No tasks yet. The AI can start one, or you can run a routine.") }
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
                Text(run.definition.title.ifBlank { "Untitled task" }, color = OmniColor.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(
                    "${run.completedSteps}/${run.definition.steps.size} steps · ${relativeTime(run.updatedAt, now)}",
                    color = OmniColor.Muted, fontSize = 11.sp
                )
            }
            StatusPill(run.status.name, statusColor(run.status), filled = true)
        }
        LinearProgressIndicator(
            progress = { run.progressPercent / 100f },
            modifier = Modifier.fillMaxWidth().height(5.dp),
            color = statusColor(run.status),
            trackColor = OmniColor.SurfaceHigh
        )
        Text(run.lastMessage.ifBlank { "—" }, color = OmniColor.Muted, fontSize = 11.sp)
        if (run.lastFailure.name != "NONE") {
            Text(run.lastFailure.name.replace('_', ' ').lowercase(), color = OmniColor.Warning, fontSize = 10.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (run.status == TaskStatus.PENDING) {
                OmniButton(
                    "RESUME",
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
                    "CANCEL",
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

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ScreenHeader(
            "Activity",
            "PRIVACY-SAFE OPERATION HISTORY",
            trailing = {
                Text(
                    "CLEAR",
                    color = OmniColor.Muted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { confirmClear = true }.padding(6.dp)
                )
            }
        )

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip("ALL", filter == "all") { filter = "all" }
            FilterChip("SUCCESS", filter == "success") { filter = "success" }
            FilterChip("FAILED", filter == "failure") { filter = "failure" }
            FilterChip("CANCELLED", filter == "cancelled") { filter = "cancelled" }
        }

        SectionCard(title = "${entries.size} ENTRIES") {
            if (entries.isEmpty()) {
                EmptyState("No entries for this filter. The AI's actions appear here with their result.")
            } else {
                entries.forEachIndexed { index, entry ->
                    if (index > 0) DividerLine()
                    ActivityRow(entry, now, detailed = true)
                }
            }
        }
        Text(
            "Typed text, passwords and message contents are never written to this log. The newest 500 entries are kept.",
            color = OmniColor.Muted, fontSize = 10.sp
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear the activity log?") },
            text = { Text("This removes the local operation history. It does not change any task or setting.") },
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
            .background(if (selected) OmniColor.AccentDim else OmniColor.Surface, RoundedCornerShape(50))
            .border(1.dp, if (selected) OmniColor.Accent.copy(alpha = 0.5f) else OmniColor.Border, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(label, color = if (selected) OmniColor.AccentSoft else OmniColor.Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ActivityRow(entry: ActivityEntry, now: Long, detailed: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .padding(top = 5.dp)
                .size(7.dp)
                .background(outcomeColor(entry.outcome), RoundedCornerShape(50))
        )
        Spacer(Modifier.size(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(entry.action, color = OmniColor.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(relativeTime(entry.timestamp, now), color = OmniColor.Muted, fontSize = 10.sp)
            }
            if (entry.target.isNotBlank()) {
                Text(entry.target, color = OmniColor.Muted, fontSize = 11.sp)
            }
            if (detailed) {
                val parts = buildList {
                    add(entry.outcome.name.lowercase())
                    add("${entry.durationMs} ms")
                    if (entry.taskId.isNotBlank()) add(entry.taskId)
                }
                Text(parts.joinToString(" · "), color = outcomeColor(entry.outcome), fontSize = 10.sp)
                if (entry.detail.isNotBlank()) Text(entry.detail, color = OmniColor.Muted, fontSize = 10.sp)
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

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ScreenHeader("Performance Doctor", "MEASURED ON THIS PHONE", trailing = {
            Text(
                "CLEAR",
                color = OmniColor.Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable {
                    Diagnostics.clearPerformance(context)
                    Toast.makeText(context, "Measurements cleared", Toast.LENGTH_SHORT).show()
                }.padding(6.dp)
            )
        })

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile("SAMPLES", "$samples", samples > 0, Modifier.weight(1f))
            StatTile("SLOW", "${slow.size}", slow.isNotEmpty(), Modifier.weight(1f))
            StatTile("FAILING", "${failures.size}", failures.isNotEmpty(), Modifier.weight(1f))
        }

        SectionCard(title = "OPERATIONS") {
            if (stats.isEmpty()) {
                EmptyState("No measurements yet. Run a tool from the AI client.")
            } else {
                stats.forEach { stat -> OperationRow(stat) }
            }
        }

        SectionCard(title = "RECOMMENDATIONS") {
            recommendations.forEach { item ->
                val color = when (item.severity) {
                    "critical" -> OmniColor.Danger
                    "warning" -> OmniColor.Warning
                    else -> OmniColor.Info
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(item.title, color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(item.detail, color = OmniColor.Muted, fontSize = 11.sp)
                }
            }
        }

        SectionCard(title = "WHAT IS NOT MEASURED") {
            Text(
                "Relay and network latency are not visible on the phone. Only local request handling is measured: " +
                    "from the loopback endpoint to the reply. Durations are real samples, not estimates.",
                color = OmniColor.Muted, fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun OperationRow(stat: OperationStats) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stat.operation, color = OmniColor.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text("${stat.count} calls", color = OmniColor.Muted, fontSize = 10.sp)
        }
        Text(
            "p50 ${stat.p50Ms} ms · p95 ${stat.p95Ms} ms · max ${stat.maxMs} ms · ${stat.failures} failed",
            color = if (stat.failures > 0) OmniColor.Warning else OmniColor.Muted,
            fontSize = 10.sp
        )
    }
}

// ------------------------------------------------------------------ settings

@Composable
fun SettingsScreen(state: OmniUiState, actions: OmniActions, onOpenAbout: () -> Unit, onBack: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ScreenHeader("Settings", "SAFETY, PERMISSIONS AND ABOUT", onBack)

        SectionCard(title = "TRUSTED EXECUTION MODE") {
            SettingSwitch(
                "Trusted execution mode",
                "Less friction for routine low-risk actions. Sensitive actions always need approval. Off by default.",
                state.trustedMode,
                actions.onTrustedModeChange
            )
            SettingSwitch(
                "Confirm consequential actions",
                "Ask before sending a message or another consequential action. Ignored while trusted mode is on.",
                state.confirmConsequential,
                actions.onConfirmConsequentialChange
            )
            Text(
                "Sensitive actions (sending, deleting, publishing, purchasing) always require the on-phone approval bubble.",
                color = OmniColor.Muted, fontSize = 10.sp
            )
        }

        SectionCard(title = "AUTO RECOVERY") {
            SettingSwitch(
                "Resume interrupted tasks",
                "After a restart, resume only safe tasks, at most 3 times, never a task with a sensitive remaining step.",
                state.autoRecovery,
                actions.onAutoRecoveryChange
            )
        }

        SectionCard(title = "DEVICE ACCESS") {
            KeyValueRow("Accessibility", state.accessibility, if (state.accessibility == "Enabled") OmniColor.Accent else OmniColor.Warning)
            KeyValueRow("Overlay permission", state.overlay, if (state.overlay == "Granted") OmniColor.Accent else OmniColor.Warning)
            KeyValueRow("Screen capture", state.captureStatus)
            KeyValueRow("Remote control", if (state.controlEnabled) "Enabled" else "Off", if (state.controlEnabled) OmniColor.Accent else OmniColor.Danger)
            OmniButton("ACCESSIBILITY SETTINGS", actions.onAccessibilitySettings, Modifier.fillMaxWidth())
            OmniButton("START FLOATING AI BUBBLE", actions.onFloatingControl, Modifier.fillMaxWidth())
            OmniButton(
                if (state.captureStatus.startsWith("Running")) "STOP SCREEN CAPTURE" else "ENABLE SCREEN CAPTURE",
                actions.onScreenCapture, Modifier.fillMaxWidth()
            )
            OmniButton(
                if (state.controlEnabled) "EMERGENCY STOP" else "ENABLE REMOTE CONTROL",
                actions.onToggleControl,
                Modifier.fillMaxWidth(),
                tone = if (state.controlEnabled) ButtonTone.DANGER else ButtonTone.ACCENT
            )
        }

        SectionCard(title = "ABOUT") {
            KeyValueRow("App version", OmniVersion.NAME)
            KeyValueRow("Version code", "${OmniVersion.CODE}")
            KeyValueRow("MCP server", state.mcpStatus)
            OmniButton("VERSION AND SECURITY DETAILS", onOpenAbout, Modifier.fillMaxWidth())
        }
    }
}

@Composable
fun AboutScreen(state: OmniUiState, onBack: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ScreenHeader("About", "VERSION AND SECURITY", onBack)

        SectionCard(title = "VERSION") {
            KeyValueRow("App", OmniVersion.NAME)
            KeyValueRow("Version code", "${OmniVersion.CODE}")
            KeyValueRow("MCP server version", McpProtocol.SERVER_VERSION)
            KeyValueRow("Modern protocol", McpProtocol.MODERN_VERSION)
            KeyValueRow("Device identity", state.deviceId)
            KeyValueRow("Android Keystore", state.keyStatus)
        }

        SectionCard(title = "SECURITY MODEL") {
            Text(
                "• Each device has a unique identity and a random credential encrypted with Android Keystore.\n" +
                    "• OAuth 2.1 Authorization Code with PKCE; short-lived access tokens and rotating refresh tokens.\n" +
                    "• Only the phone owner can approve a connection request.\n" +
                    "• Sensitive actions need explicit on-phone approval.\n" +
                    "• The local MCP bridge listens on 127.0.0.1 only.\n" +
                    "• Typed text, passwords and message contents are never stored in the activity log.",
                color = OmniColor.Muted, fontSize = 11.sp
            )
        }

        SectionCard(title = "LIMITS") {
            Text(
                "• OCR supports Latin script only.\n" +
                    "• Streaming is change-driven frame polling, not continuous video.\n" +
                    "• Capture dimensions are fixed when the session starts.",
                color = OmniColor.Muted, fontSize = 11.sp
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

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ScreenHeader("Smart Routines", "REUSABLE AUTOMATION", onBack)

        SectionCard(title = "SAVED ROUTINES") {
            if (routines.isEmpty()) {
                EmptyState("No routines yet. Save a recent task below, then review and run it.")
            } else {
                routines.forEachIndexed { index, routine ->
                    if (index > 0) DividerLine()
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(routine.name, color = OmniColor.Text, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            if (RoutineValidator.hasSensitiveSteps(routine.steps)) {
                                StatusPill("SENSITIVE", OmniColor.Warning, filled = true)
                            }
                        }
                        Text("${routine.steps.size} steps · ${routine.steps.take(3).joinToString(" → ") { it.kind }}", color = OmniColor.Muted, fontSize = 11.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OmniButton(
                                "REVIEW & RUN",
                                {
                                    val errors = RoutineEditing.validate(routine.name, routine.steps)
                                    if (errors.isNotEmpty()) {
                                        Toast.makeText(context, errors.first(), Toast.LENGTH_LONG).show()
                                    } else {
                                        val plan = ActionPreviewBuilder.build(routine.toDefinition("routine-preview"))
                                        preview = plan
                                        previewTarget = routine
                                    }
                                },
                                Modifier.weight(1f),
                                tone = ButtonTone.ACCENT
                            )
                            OmniButton("STEPS", { editTarget = routine }, Modifier.weight(1f))
                            OmniButton("RENAME", { renameTarget = routine }, Modifier.weight(1f))
                        }
                        OmniButton(
                            "DELETE ROUTINE",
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

        SectionCard(title = "SAVE A RECENT TASK") {
            if (recentTasks.isEmpty()) {
                EmptyState("No completed or saved task to copy yet.")
            } else {
                recentTasks.forEach { run ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(run.definition.title.ifBlank { "Untitled task" }, color = OmniColor.Text, fontSize = 12.sp)
                            Text("${run.definition.steps.size} steps · ${run.status.name.lowercase()}", color = OmniColor.Muted, fontSize = 10.sp)
                        }
                        OmniButton(
                            "SAVE",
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
                "A routine is validated before every run. Use STEPS to add, edit, reorder or delete steps.",
                color = OmniColor.Muted, fontSize = 10.sp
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
                    Text("${plan.totalSteps} planned steps", color = OmniColor.Muted, fontSize = 11.sp)
                    if (plan.targetPackages.isNotEmpty()) {
                        Text("Target apps: ${plan.targetPackages.joinToString(", ")}", color = OmniColor.Muted, fontSize = 11.sp)
                    }
                    plan.steps.forEach { step ->
                        Text(
                            "${step.index}. ${step.description}${if (step.sensitive) "  ·  SENSITIVE" else ""}",
                            color = if (step.sensitive) OmniColor.Warning else OmniColor.Text,
                            fontSize = 12.sp
                        )
                    }
                    if (plan.hasSensitiveSteps) {
                        Text(
                            "This routine contains a sensitive step. The phone will ask for approval when that step runs.",
                            color = OmniColor.Warning, fontSize = 11.sp
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { startRoutine(target) }) { Text("APPROVE & RUN", color = OmniColor.Accent) }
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

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ScreenHeader("Edit routine", "STEP-LEVEL EDITING", onClose)

        SectionCard(title = "ROUTINE") {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(RoutineValidator.MAX_NAME) },
                singleLine = true,
                label = { Text("Routine name") },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "${steps.size} of ${RoutineValidator.MAX_STEPS} steps",
                color = OmniColor.Muted, fontSize = 11.sp
            )
        }

        SectionCard(title = "STEPS") {
            if (steps.isEmpty()) {
                EmptyState("This routine has no steps. Add the first step below.")
            }
            steps.forEachIndexed { index, step ->
                if (index > 0) DividerLine()
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${index + 1}. ${routineStepSummary(step)}",
                            color = OmniColor.Text, fontSize = 12.sp, modifier = Modifier.weight(1f)
                        )
                        Text(step.kind, color = OmniColor.Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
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
                OmniButton("ADD STEP", { addingStep = true }, Modifier.fillMaxWidth(), tone = ButtonTone.ACCENT)
            }
        }

        if (validation.isNotEmpty()) {
            SectionCard(title = "CHECK BEFORE SAVING") {
                validation.forEach { Text("• $it", color = OmniColor.Danger, fontSize = 11.sp) }
            }
        }

        OmniButton(
            "SAVE CHANGES",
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
            "An invalid step blocks the save and the run. A routine with a sensitive step still asks for approval on the phone when it starts.",
            color = OmniColor.Muted, fontSize = 10.sp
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
                if (danger) OmniColor.Danger.copy(alpha = 0.16f) else OmniColor.SurfaceHigh,
                RoundedCornerShape(6.dp)
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            label,
            color = when {
                !enabled -> OmniColor.Muted.copy(alpha = 0.4f)
                danger -> OmniColor.Danger
                else -> OmniColor.Accent
            },
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold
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
                        Text("Sensitive action", color = OmniColor.Text, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Switch(
                            checked = value("sensitive") == "true",
                            onCheckedChange = { setParam("sensitive", it.toString()) }
                        )
                    }
                }
                if (kind == "type_text") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Press Enter after typing", color = OmniColor.Text, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Switch(
                            checked = value("submit") == "true",
                            onCheckedChange = { setParam("submit", it.toString()) }
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Clear the field first", color = OmniColor.Text, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Switch(
                            checked = value("clear") == "true",
                            onCheckedChange = { setParam("clear", it.toString()) }
                        )
                    }
                }
                if (error.isNotBlank()) Text(error, color = OmniColor.Danger, fontSize = 11.sp)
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

@Composable
private fun SettingSwitch(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = OmniColor.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(description, color = OmniColor.Muted, fontSize = 10.sp)
        }
        Spacer(Modifier.size(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF04150B),
                checkedTrackColor = OmniColor.Accent,
                uncheckedThumbColor = OmniColor.Muted,
                uncheckedTrackColor = OmniColor.SurfaceHigh
            )
        )
    }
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
