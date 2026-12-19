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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class Tab(val route: String, val label: String)

private val tabs = listOf(
    Tab("home", "HOME"),
    Tab("tasks", "TASKS"),
    Tab("activity", "ACTIVITY"),
    Tab("doctor", "DOCTOR"),
    Tab("settings", "SETTINGS")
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
        "" -> tab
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
    Column {
        Box(
            Modifier
                .fillMaxWidth()
                .background(OmniColor.Surface)
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEach { item ->
                    val selected = item.route == active
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onSelect(item.route) }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            Modifier
                                .size(if (selected) 6.dp else 4.dp)
                                .background(
                                    if (selected) OmniColor.Accent else OmniColor.Border,
                                    RoundedCornerShape(50)
                                )
                        )
                        Text(
                            item.label,
                            color = if (selected) OmniColor.Accent else OmniColor.Muted,
                            fontSize = 9.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            letterSpacing = 0.5.sp
                        )
                    }
                }
            }
        }
    }
}
