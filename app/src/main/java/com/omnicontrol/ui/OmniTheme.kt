package com.omnicontrol.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One visual language for every screen: deep charcoal, green accent. */
object OmniColor {
    val Background = Color(0xFF050806)
    val Surface = Color(0xFF0C120E)
    val SurfaceHigh = Color(0xFF121B15)
    val Border = Color(0xFF1E2B22)
    val Accent = Color(0xFF2BE37A)
    val AccentSoft = Color(0xFFA8F5C6)
    val AccentDim = Color(0xFF11301F)
    val Text = Color(0xFFE9F2EC)
    val Muted = Color(0xFF8CA294)
    val Danger = Color(0xFFFF7A7A)
    val DangerDim = Color(0xFF311414)
    val Warning = Color(0xFFFFC978)
    val Info = Color(0xFF7CC7FF)
}

val OmniShape = RoundedCornerShape(16.dp)

@Composable
fun OmniTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            background = OmniColor.Background,
            surface = OmniColor.Surface,
            surfaceVariant = OmniColor.SurfaceHigh,
            primary = OmniColor.Accent,
            onPrimary = Color(0xFF04150B),
            secondary = OmniColor.AccentSoft,
            onBackground = OmniColor.Text,
            onSurface = OmniColor.Text,
            error = OmniColor.Danger
        ),
        content = content
    )
}

@Composable
fun SectionCard(
    title: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(OmniColor.Surface, OmniShape)
            .border(1.dp, OmniColor.Border, OmniShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (title != null || trailing != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    title.orEmpty(),
                    color = OmniColor.AccentSoft,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp
                )
                trailing?.invoke()
            }
        }
        content()
    }
}

@Composable
fun StatusPill(text: String, color: Color, filled: Boolean = false) {
    Box(
        modifier = Modifier
            .background(if (filled) color.copy(alpha = 0.14f) else Color.Transparent, RoundedCornerShape(50))
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(50))
            .padding(horizontal = 9.dp, vertical = 3.dp)
    ) {
        Text(text, color = color, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
    }
}

enum class ButtonTone { ACCENT, NEUTRAL, DANGER }

@Composable
fun OmniButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tone: ButtonTone = ButtonTone.NEUTRAL
) {
    val container = when (tone) {
        ButtonTone.ACCENT -> OmniColor.Accent
        ButtonTone.NEUTRAL -> OmniColor.SurfaceHigh
        ButtonTone.DANGER -> OmniColor.DangerDim
    }
    val contentColor = when (tone) {
        ButtonTone.ACCENT -> Color(0xFF04150B)
        ButtonTone.NEUTRAL -> OmniColor.Text
        ButtonTone.DANGER -> OmniColor.Danger
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = contentColor,
            disabledContainerColor = OmniColor.SurfaceHigh,
            disabledContentColor = OmniColor.Muted
        ),
        shape = RoundedCornerShape(12.dp)
    ) {
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp)
    }
}

@Composable
fun StatTile(label: String, value: String, active: Boolean, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(OmniColor.Surface, OmniShape)
            .border(1.dp, if (active) OmniColor.Accent.copy(alpha = 0.35f) else OmniColor.Border, OmniShape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(label, color = OmniColor.Muted, fontSize = 10.sp, letterSpacing = 0.6.sp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                Modifier
                    .size(6.dp)
                    .background(if (active) OmniColor.Accent else OmniColor.Muted, RoundedCornerShape(50))
            )
            Text(value, color = if (active) OmniColor.Text else OmniColor.Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun KeyValueRow(label: String, value: String, valueColor: Color = OmniColor.Text) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(label, color = OmniColor.Muted, fontSize = 12.sp)
        Spacer(Modifier.size(12.dp))
        Text(
            value,
            color = valueColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f, fill = false)
        )
    }
}

@Composable
fun ScreenHeader(title: String, subtitle: String = "", onBack: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (onBack != null) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .background(OmniColor.SurfaceHigh, RoundedCornerShape(10.dp))
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                Text("‹", color = OmniColor.Text, fontSize = 22.sp)
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = OmniColor.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp)
            if (subtitle.isNotBlank()) {
                Text(subtitle, color = OmniColor.Muted, fontSize = 10.sp, letterSpacing = 1.sp)
            }
        }
        trailing?.invoke()
    }
}

@Composable
fun EmptyState(text: String) {
    Text(text, color = OmniColor.Muted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp))
}

@Composable
fun MonoText(text: String, size: Int = 12, color: Color = OmniColor.Text) {
    Text(text, color = color, fontSize = size.sp, fontFamily = FontFamily.Monospace)
}

@Composable
fun DividerLine() {
    Spacer(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(OmniColor.Border)
    )
}
