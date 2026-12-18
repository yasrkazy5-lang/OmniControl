package com.omnicontrol

import android.os.Bundle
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3 darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Background = Color(0xFF070B08)
private val Panel = Color(0xFF101A13)
private val Neon = Color(0xFF28E879)
private val Muted = Color(0xFF91A398)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                background = Background,
                surface = Panel,
                primary = Neon,
                onPrimary = Color(0xFF041008),
                onBackground = Color(0xFFE8F1EA),
                onSurface = Color(0xFFE8F1EA)
            )) {
                Dashboard()
            }
        }
    }
}

@Composable
private fun Dashboard() {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Background
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("OMNICONTROL", color = Neon, fontSize = 21.sp, fontWeight = FontWeight.Black)
                    Text("DEVICE CONTROL AGENT", color = Muted, fontSize = 10.sp, letterSpacing = 2.sp)
                }
                Text("● OFFLINE", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }

            Column(
                modifier = Modifier.fillMaxWidth()
                    .background(Panel, RoundedCornerShape(20.dp))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("MCP CONNECTION", color = Neon, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text("Not configured", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("Your device-specific MCP address will appear here after secure setup.", color = Muted, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = { },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = false,
                    colors = ButtonDefaults.buttonColors(containerColor = Neon),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("COPY MCP", fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = { },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = false,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1B2B20)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("COPY MCP NAME", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth()
                    .background(Panel, RoundedCornerShape(20.dp))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp)
            ) {
                Text("CONNECTION DIAGNOSTICS", color = Neon, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                DiagnosticRow("MCP server", "Not started")
                DiagnosticRow("AI client", "Not connected")
                DiagnosticRow("Accessibility", "Not enabled")
                DiagnosticRow("Overlay permission", "Not granted")
            }

            Spacer(Modifier.weight(1f))
            Text(
                "SECURE DEVICE IDENTITY • LOCAL PERMISSION CONTROL",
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
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = Color.White, fontSize = 13.sp)
        Text(status, color = Muted, fontSize = 12.sp)
    }
}
