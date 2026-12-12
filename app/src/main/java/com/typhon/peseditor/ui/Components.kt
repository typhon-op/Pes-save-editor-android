package com.typhon.peseditor.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.min

@Composable
fun StadiumBackdrop(accent: Color) {
    val pal = LocalPalette.current
    val transition = rememberInfiniteTransition(label = "stadium")
    val sweep by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(14000, easing = LinearEasing), RepeatMode.Restart),
        label = "sweep"
    )
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        drawRect(
            Brush.verticalGradient(listOf(pal.background, pal.backgroundAlt, pal.background))
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(accent.copy(alpha = if (pal.isLight) 0.10f else 0.16f), Color.Transparent),
                center = Offset(w * (0.2f + 0.6f * sweep), -h * 0.15f),
                radius = w * 0.7f
            ),
            radius = w * 0.7f,
            center = Offset(w * (0.2f + 0.6f * sweep), -h * 0.15f)
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(pal.accentAlt.copy(alpha = if (pal.isLight) 0.08f else 0.12f), Color.Transparent),
                center = Offset(w * 0.9f, h * 1.05f),
                radius = w * 0.55f
            ),
            radius = w * 0.55f,
            center = Offset(w * 0.9f, h * 1.05f)
        )
        val line = pal.border
        val cx = w * 0.62f
        val cy = h * 0.55f
        val r = min(w, h) * 0.36f
        drawCircle(line.copy(alpha = 0.45f), radius = r, center = Offset(cx, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f))
        drawLine(line.copy(alpha = 0.4f), Offset(cx - r * 1.9f, cy), Offset(cx + r * 1.9f, cy), 1.5f)
        drawCircle(line.copy(alpha = 0.4f), radius = 4f, center = Offset(cx, cy))
        drawRect(
            line.copy(alpha = 0.35f),
            topLeft = Offset(cx - r * 1.9f, cy - r * 0.55f),
            size = androidx.compose.ui.geometry.Size(r * 0.5f, r * 1.1f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(1.2f)
        )
        drawRect(
            line.copy(alpha = 0.35f),
            topLeft = Offset(cx + r * 1.4f, cy - r * 0.55f),
            size = androidx.compose.ui.geometry.Size(r * 0.5f, r * 1.1f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(1.2f)
        )
        drawLine(
            brush = Brush.horizontalGradient(
                listOf(Color.Transparent, accent.copy(alpha = 0.22f), Color.Transparent)
            ),
            start = Offset(0f, h * sweep),
            end = Offset(w, h * sweep),
            strokeWidth = 1.5f
        )
    }
}

@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    accent: Color,
    glow: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val pal = LocalPalette.current
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(
                Brush.verticalGradient(
                    listOf(pal.panel.copy(alpha = 0.97f), pal.surface.copy(alpha = 0.95f))
                )
            )
            .border(1.dp, if (glow) accent.copy(alpha = 0.5f) else pal.border, RoundedCornerShape(14.dp))
            .padding(14.dp),
        content = content
    )
}

@Composable
fun SectionHeader(title: String, subtitle: String? = null, accent: Color) {
    val pal = LocalPalette.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(width = 4.dp, height = 20.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Brush.verticalGradient(listOf(accent, pal.accentAlt)))
        )
        Spacer(Modifier.width(9.dp))
        Column {
            Text(
                title.uppercase(),
                style = MaterialTheme.typography.labelLarge,
                color = pal.text,
                fontSize = 11.sp
            )
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
            }
        }
    }
}

@Composable
fun ActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color,
    enabled: Boolean = true,
    filled: Boolean = false,
    compact: Boolean = false
) {
    val pal = LocalPalette.current
    val alpha = if (enabled) 1f else 0.35f
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (filled) {
                    Brush.verticalGradient(
                        listOf(accent.copy(alpha = if (pal.isLight) 0.22f else 0.24f), accent.copy(alpha = 0.10f))
                    )
                } else {
                    Brush.verticalGradient(listOf(pal.panelHigh, pal.surface))
                }
            )
            .border(1.dp, accent.copy(alpha = alpha * 0.75f), RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(
                horizontal = if (compact) 12.dp else 16.dp,
                vertical = if (compact) 8.dp else 11.dp
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text.uppercase(),
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = if (compact) 10.sp else 11.sp,
                letterSpacing = if (compact) 0.9.sp else 1.2.sp
            ),
            color = if (enabled) accent else pal.textFaint,
            maxLines = 1
        )
    }
}

@Composable
fun ThemeSwatch(
    theme: AppTheme,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pal = LocalPalette.current
    Row(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) theme.accent.copy(alpha = 0.14f) else pal.panelHigh.copy(alpha = 0.7f))
            .border(
                1.dp,
                if (selected) theme.accent.copy(alpha = 0.95f) else pal.border,
                RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(theme.background, theme.panel, theme.accent)
                    )
                )
                .border(
                    2.dp,
                    if (selected) theme.accent else theme.border,
                    CircleShape
                )
        )
        Spacer(Modifier.width(8.dp))
        Text(
            theme.name,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = if (selected) pal.text else pal.textMuted,
            maxLines = 1
        )
    }
}

@Composable
fun Divider(alpha: Float = 0.8f) {
    val pal = LocalPalette.current
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(pal.border.copy(alpha = alpha))
    )
}
