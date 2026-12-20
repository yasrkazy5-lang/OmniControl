package com.omnicontrol.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("home", "Home", Icons.Filled.Home),
    Tab("tasks", "Tasks", Icons.AutoMirrored.Filled.List),
    Tab("activity", "Activity", Icons.Filled.Notifications),
    Tab("doctor", "Doctor", Icons.Filled.Build),
    Tab("settings", "Settings", Icons.Filled.Settings)
)

@Composable
fun OmniApp(state: OmniUiState, actions: OmniActions, now: Long) {
    var tab by rememberSaveable { mutableStateOf("home") }
    var detail by rememberSaveable { mutableStateOf("") }

    BackHandler(enabled = detail.isNotEmpty()) { detail = "" }

    val route = detail.ifEmpty { tab }
    val activeTab = when (detail) {
        "routines" -> "tasks"
        "connection" -> "home"
        "about" -> "settings"
        else -> tab
    }

    OmniTheme {
        Scaffold(
            containerColor = OmniColor.Background,
            bottomBar = {
                OmniBottomBar(activeTab) { selected ->
                    tab = selected
                    detail = ""
                }
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when (route) {
                    "home" -> HomeScreen(state, actions, now, open = { detail = it })
                    "connection" -> ConnectionScreen(state, actions, now) { detail = "" }
                    "tasks" -> TasksScreen(now, openRoutines = { detail = "routines" }, onBack = { tab = "home" })
                    "activity" -> ActivityScreen(now)
                    "doctor" -> DoctorScreen(now)
                    "settings" -> SettingsScreen(
                        state = state,
                        actions = actions,
                        onOpenAbout = { detail = "about" },
                        onBack = { tab = "home" }
                    )
                    "about" -> AboutScreen(state) { detail = "" }
                    "routines" -> RoutinesScreen(now) { detail = "" }
                    else -> HomeScreen(state, actions, now, open = { detail = it })
                }
            }
        }
    }
}

@Composable
private fun OmniBottomBar(active: String, onSelect: (String) -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(OmniColor.Surface)
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEach { item ->
                val selected = item.route == active
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelect(item.route) }
                        .padding(vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .background(
                                if (selected) OmniColor.AccentDim else androidx.compose.ui.graphics.Color.Transparent,
                                RoundedCornerShape(50)
                            )
                            .padding(horizontal = if (selected) 16.dp else 8.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            item.icon,
                            contentDescription = item.label,
                            tint = if (selected) OmniColor.Accent else OmniColor.Faint,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        item.label,
                        color = if (selected) OmniColor.AccentSoft else OmniColor.Faint,
                        fontSize = 9.sp,
                        fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Medium,
                        letterSpacing = 0.4.sp
                    )
                }
            }
        }
        Box(
            Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .height(1.dp)
                .background(OmniColor.Border)
        )
    }
}
