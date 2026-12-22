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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omnicontrol.i18n.Strings

private data class Tab(val route: String, val label: String, val icon: ImageVector)

@Composable
fun OmniApp(state: OmniUiState, actions: OmniActions, now: Long) {
    val s = Strings(state.language)
    val tabs = listOf(
        Tab("home", s.tabHome, Icons.Filled.Home),
        Tab("tasks", s.tabTasks, Icons.AutoMirrored.Filled.List),
        Tab("activity", s.tabActivity, Icons.Filled.Notifications),
        Tab("doctor", s.tabDoctor, Icons.Filled.Build),
        Tab("settings", s.tabSettings, Icons.Filled.Settings)
    )
    val direction = if (state.language.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr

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

    CompositionLocalProvider(LocalLayoutDirection provides direction) {
        OmniTheme {
            Scaffold(
                containerColor = OmniColor.Background,
                bottomBar = {
                    OmniBottomBar(activeTab, tabs) { selected ->
                        tab = selected
                        detail = ""
                    }
                }
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    when (route) {
                        "home" -> HomeScreen(state, actions, now, open = { detail = it })
                        "connection" -> ConnectionScreen(state, actions, now) { detail = "" }
                        "tasks" -> TasksScreen(
                            state.language,
                            now,
                            openRoutines = { detail = "routines" },
                            onBack = { tab = "home" }
                        )
                        "activity" -> ActivityScreen(state.language, now)
                        "doctor" -> DoctorScreen(state.language, now)
                        "settings" -> SettingsScreen(
                            state = state,
                            actions = actions,
                            onOpenAbout = { detail = "about" },
                            onBack = { tab = "home" }
                        )
                        "about" -> AboutScreen(state) { detail = "" }
                        "routines" -> RoutinesScreen(state.language, now) { detail = "" }
                        else -> HomeScreen(state, actions, now, open = { detail = it })
                    }
                }
            }
        }
    }
}

@Composable
private fun OmniBottomBar(active: String, tabs: List<Tab>, onSelect: (String) -> Unit) {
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
                                if (selected) OmniColor.AccentDim else Color.Transparent,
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
