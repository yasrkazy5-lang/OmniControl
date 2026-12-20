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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * OmniControl design language: near-black surfaces, one green accent, clear
 * hierarchy. Tokens live here so every screen uses the same spacing, radius and
 * type scale. Green is reserved for primary actions and live state.
 */
object OmniColor {
    val Background = Color(0xFF040705)
    val Surface = Color(0xFF0A100C)
    val SurfaceHigh = Color(0xFF111A14)
    val SurfaceRaised = Color(0xFF16211A)
    val Border = Color(0xFF1D2B22)
    val BorderStrong = Color(0xFF2B3E32)
    val Accent = Color(0xFF3BE37C)
    val AccentSoft = Color(0xFFA8F5C6)
    val AccentDim = Color(0xFF0F2A1C)
    val Text = Color(0xFFEDF5EF)
    val Muted = Color(0xFF93A79A)
    val Faint = Color(0xFF5F7166)
    val Danger = Color(0xFFFF7A7A)
    val DangerDim = Color(0xFF2E1414)
    val Warning = Color(0xFFFFC978)
    val WarningDim = Color(0xFF2B2110)
    val Info = Color(0xFF7CC7FF)
}

object OmniSpacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
}

val OmniShape = RoundedCornerShape(20.dp)
val OmniShapeSmall = RoundedCornerShape(12.dp)

private val omniTypography = Typography(
    headlineLarge = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
    headlineMedium = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 13.sp, lineHeight = 19.sp),
    bodySmall = TextStyle(fontSize = 11.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontSize = 9.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
)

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
            onSurfaceVariant = OmniColor.Muted,
            error = OmniColor.Danger
        ),
        typography = omniTypography,
        content = content
    )
}

/** A labelled section. Borders are used, shadows are not. */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(OmniColor.Surface, OmniShape)
            .border(1.dp, OmniColor.Border, OmniShape)
            .padding(OmniSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(OmniSpacing.md)
    ) {
        if (title != null || trailing != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    title.orEmpty().uppercase(),
                    color = OmniColor.Muted,
                    style = MaterialTheme.typography.labelSmall
                )
                trailing?.invoke()
            }
        }
        content()
    }
}

@Composable
fun StatusPill(text: String, color: Color, filled: Boolean = false) {
    Row(
        modifier = Modifier
            .background(if (filled) color.copy(alpha = 0.12f) else Color.Transparent, CircleShape)
            .border(1.dp, color.copy(alpha = 0.4f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(Modifier.size(5.dp).background(color, CircleShape))
        Text(text.uppercase(), color = color, style = MaterialTheme.typography.labelSmall)
    }
}

enum class ButtonTone { ACCENT, NEUTRAL, DANGER, GHOST }

@Composable
fun OmniButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tone: ButtonTone = ButtonTone.NEUTRAL,
    loading: Boolean = false
) {
    val container = when (tone) {
        ButtonTone.ACCENT -> OmniColor.Accent
        ButtonTone.NEUTRAL -> OmniColor.SurfaceHigh
        ButtonTone.DANGER -> OmniColor.DangerDim
        ButtonTone.GHOST -> Color.Transparent
    }
    val contentColor = when (tone) {
        ButtonTone.ACCENT -> Color(0xFF04150B)
        ButtonTone.NEUTRAL, ButtonTone.GHOST -> OmniColor.Text
        ButtonTone.DANGER -> OmniColor.Danger
    }
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = modifier.height(46.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = contentColor,
            disabledContainerColor = OmniColor.SurfaceHigh,
            disabledContentColor = OmniColor.Faint
        ),
        shape = OmniShapeSmall
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                color = contentColor,
                strokeWidth = 2.dp
            )
        } else {
            Text(text.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
        }
    }
}

@Composable
fun StatTile(label: String, value: String, active: Boolean, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(OmniColor.Surface, OmniShape)
            .border(1.dp, if (active) OmniColor.Accent.copy(alpha = 0.3f) else OmniColor.Border, OmniShape)
            .padding(OmniSpacing.md),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(label.uppercase(), color = OmniColor.Faint, style = MaterialTheme.typography.labelSmall)
        Text(
            value,
            color = if (active) OmniColor.Text else OmniColor.Muted,
            style = MaterialTheme.typography.titleMedium
        )
    }
}

@Composable
fun KeyValueRow(label: String, value: String, valueColor: Color = OmniColor.Text) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(label, color = OmniColor.Muted, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.size(12.dp))
        Text(
            value,
            color = valueColor,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
            textAlign = androidx.compose.ui.text.style.TextAlign.End
        )
    }
}

@Composable
fun ScreenHeader(
    title: String,
    subtitle: String = "",
    onBack: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Column(verticalArrangement = Arrangement.spacedBy(OmniSpacing.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(OmniSpacing.md)) {
            if (onBack != null) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(OmniColor.SurfaceHigh, CircleShape)
                        .border(1.dp, OmniColor.Border, CircleShape)
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center
                ) {
                    Text("‹", color = OmniColor.Text, fontSize = 24.sp, fontWeight = FontWeight.Medium)
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = OmniColor.Text, style = MaterialTheme.typography.headlineMedium)
                if (subtitle.isNotBlank()) {
                    Text(subtitle.uppercase(), color = OmniColor.Faint, style = MaterialTheme.typography.labelSmall)
                }
            }
            trailing?.invoke()
        }
    }
}

@Composable
fun EmptyState(text: String) {
    Text(
        text,
        color = OmniColor.Muted,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(vertical = OmniSpacing.xs)
    )
}

@Composable
fun MonoText(text: String, size: Int = 12, color: Color = OmniColor.Text) {
    Text(text, color = color, fontSize = size.sp, fontFamily = FontFamily.Monospace)
}

@Composable
fun DividerLine() {
    Spacer(Modifier.fillMaxWidth().height(1.dp).background(OmniColor.Border))
}

/** A large selectable option, used for the three approval modes. */
@Composable
fun ModeCard(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(if (selected) OmniColor.AccentDim else OmniColor.SurfaceHigh, OmniShapeSmall)
            .border(1.dp, if (selected) OmniColor.Accent.copy(alpha = 0.55f) else OmniColor.Border, OmniShapeSmall)
            .clickable(onClick = onClick)
            .padding(OmniSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(OmniSpacing.md)
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .background(if (selected) OmniColor.Accent else Color.Transparent, CircleShape)
                .border(2.dp, if (selected) OmniColor.Accent else OmniColor.BorderStrong, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (selected) Box(Modifier.size(7.dp).background(Color(0xFF04150B), CircleShape))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = OmniColor.Text, style = MaterialTheme.typography.titleMedium)
            Text(description, color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** A compact action tile with a title and a live value. */
@Composable
fun ActionTile(
    title: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false
) {
    Column(
        modifier = modifier
            .background(if (accent) OmniColor.AccentDim else OmniColor.Surface, OmniShape)
            .border(1.dp, if (accent) OmniColor.Accent.copy(alpha = 0.35f) else OmniColor.Border, OmniShape)
            .clickable(onClick = onClick)
            .padding(OmniSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(OmniSpacing.sm)
    ) {
        Text(title.uppercase(), color = if (accent) OmniColor.AccentSoft else OmniColor.Muted, style = MaterialTheme.typography.labelSmall)
        Text(value, color = OmniColor.Text, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
fun ProgressTrack(progress: Float, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(6.dp)
            .background(OmniColor.SurfaceHigh, CircleShape)
    ) {
        Box(
            Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(6.dp)
                .background(color, CircleShape)
        )
    }
}

@Composable
fun SettingSwitch(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = OmniColor.Text, style = MaterialTheme.typography.titleMedium)
            Text(description, color = OmniColor.Muted, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.size(12.dp))
        androidx.compose.material3.Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = androidx.compose.material3.SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF04150B),
                checkedTrackColor = OmniColor.Accent,
                uncheckedThumbColor = OmniColor.Faint,
                uncheckedTrackColor = OmniColor.SurfaceHigh
            )
        )
    }
}
