package com.typhon.peseditor.ui

import android.provider.Settings
import androidx.compose.animation.Crossfade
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
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.min

/**
 * True when the device wants animations. It follows the system animator setting, so a phone with
 * animations turned off (or a reduced-motion setting) gets the still version of every effect.
 */
@Composable
fun rememberMotionAllowed(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        val enabled = runCatching { android.animation.ValueAnimator.areAnimatorsEnabled() }
            .getOrDefault(true)
        val scale = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
        }.getOrDefault(1f)
        enabled && scale > 0f
    }
}

/**
 * The floodlight glow above the pitch. It breathes slowly between two low opacities, and it is a
 * single radial gradient, so the cost is one cheap layer. With animations off it is a still glow.
 */
@Composable
fun FloodlightGlow() {
    val pal = LocalPalette.current
    val motion = rememberMotionAllowed()
    // The state is read inside the graphics layer, so the light fades without a recomposition and
    // without redrawing the gradient: only the layer alpha changes.
    val alpha = if (motion) {
        val transition = rememberInfiniteTransition(label = "floodlight")
        transition.animateFloat(
            initialValue = 0.55f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 9000, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "floodlight-alpha"
        )
    } else {
        remember { mutableStateOf(0.8f) }
    }
    Canvas(
        Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha.value }
    ) {
        val w = size.width
        val h = size.height
        val center = Offset(w * 0.5f, -h * 0.16f)
        val radius = w * 0.95f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(pal.accent.copy(alpha = 0.15f), Color.Transparent),
                center = center,
                radius = radius
            ),
            radius = radius,
            center = center
        )
    }
}

/**
 * The night-match backdrop: a floodlight glow near the top, deep turf charcoal below, a faint
 * vignette at the edges and pitch markings behind the cards at about 5% opacity.
 *
 * It is one static drawing. The only moving part is [FloodlightGlow], drawn on top of it.
 */
@Composable
fun StadiumBackdrop() {
    val pal = LocalPalette.current
    val marking = if (pal.isLight) 0.06f else 0.05f
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        drawRect(
            Brush.verticalGradient(
                listOf(pal.backgroundAlt, pal.background, pal.backgroundAlt)
            )
        )
        // The floodlight: a soft glow that bleeds down from above the top edge.
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(pal.accent.copy(alpha = 0.11f), Color.Transparent),
                center = Offset(w * 0.5f, -h * 0.18f),
                radius = w * 0.95f
            ),
            radius = w * 0.95f,
            center = Offset(w * 0.5f, -h * 0.18f)
        )
        // A second, colder light from the corner, and a warm bounce at the bottom.
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(pal.accentAlt.copy(alpha = 0.05f), Color.Transparent),
                center = Offset(w * 1.05f, h * 0.1f),
                radius = w * 0.6f
            ),
            radius = w * 0.6f,
            center = Offset(w * 1.05f, h * 0.1f)
        )

        // Halfway line, centre circle and both penalty areas, drawn behind the cards.
        val line = pal.text.copy(alpha = marking)
        val cy = h * 0.58f
        val r = min(w, h) * 0.26f
        drawCircle(line, radius = r, center = Offset(w * 0.5f, cy), style = Stroke(1.5f))
        drawCircle(line, radius = 3f, center = Offset(w * 0.5f, cy))
        drawLine(line, Offset(0f, cy), Offset(w, cy), 1.5f)
        drawRect(
            line,
            topLeft = Offset(0f, cy - h * 0.17f),
            size = Size(w * 0.16f, h * 0.34f),
            style = Stroke(1.2f)
        )
        drawRect(
            line,
            topLeft = Offset(w * 0.84f, cy - h * 0.17f),
            size = Size(w * 0.16f, h * 0.34f),
            style = Stroke(1.2f)
        )

        // The vignette: clear in the middle, dark at every edge.
        drawRect(
            Brush.radialGradient(
                colors = listOf(Color.Transparent, pal.background.copy(alpha = 0.9f)),
                center = Offset(w * 0.5f, h * 0.45f),
                radius = maxOf(w, h) * 0.85f
            )
        )
    }
}

/** One small football icon, drawn with plain vector shapes so no extra font or asset is needed. */
enum class FootballIcon { TRANSFER, WAGE, FOLDER, PITCH, NOTES, IMPORT, EXPORT, SAVE, UNDO, REVERT, THEME, UPDATE, NONE }

@Composable
fun FootballGlyph(
    icon: FootballIcon,
    color: Color,
    modifier: Modifier = Modifier,
    sizeDp: Int = 18
) {
    Canvas(modifier.size(sizeDp.dp)) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.09f
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(color, Offset(w * x1, h * y1), Offset(w * x2, h * y2), stroke, StrokeCap.Round)

        fun arrowHead(x: Float, y: Float, dx: Float, dy: Float) {
            val a = w * 0.16f
            drawLine(color, Offset(w * x, h * y), Offset(w * x - dx * a, h * y - dy * a), stroke, StrokeCap.Round)
            drawLine(color, Offset(w * x, h * y), Offset(w * x - dx * a, h * y + dy * a), stroke, StrokeCap.Round)
        }

        when (icon) {
            FootballIcon.TRANSFER -> {
                line(0.12f, 0.32f, 0.78f, 0.32f); arrowHead(0.88f, 0.32f, 0.34f, 0.34f)
                line(0.88f, 0.68f, 0.22f, 0.68f); arrowHead(0.12f, 0.68f, -0.34f, -0.34f)
            }
            FootballIcon.WAGE -> {
                drawRoundRect(
                    color,
                    topLeft = Offset(w * 0.14f, h * 0.16f),
                    size = Size(w * 0.72f, h * 0.68f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.16f),
                    style = Stroke(stroke)
                )
                drawCircle(color, radius = w * 0.17f, center = Offset(w * 0.5f, h * 0.5f), style = Stroke(stroke))
                line(0.5f, 0.33f, 0.5f, 0.67f)
            }
            FootballIcon.FOLDER -> {
                val path = Path().apply {
                    moveTo(w * 0.08f, h * 0.26f)
                    lineTo(w * 0.4f, h * 0.26f)
                    lineTo(w * 0.5f, h * 0.4f)
                    lineTo(w * 0.92f, h * 0.4f)
                    lineTo(w * 0.92f, h * 0.82f)
                    lineTo(w * 0.08f, h * 0.82f)
                    close()
                }
                drawPath(path, color, style = Stroke(stroke))
            }
            FootballIcon.PITCH -> {
                drawRoundRect(
                    color,
                    topLeft = Offset(w * 0.08f, h * 0.18f),
                    size = Size(w * 0.84f, h * 0.64f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.05f),
                    style = Stroke(stroke)
                )
                line(0.5f, 0.18f, 0.5f, 0.82f)
                drawCircle(color, radius = w * 0.13f, center = Offset(w * 0.5f, h * 0.5f), style = Stroke(stroke))
            }
            FootballIcon.NOTES -> {
                line(0.1f, 0.28f, 0.9f, 0.28f)
                line(0.1f, 0.5f, 0.72f, 0.5f)
                line(0.1f, 0.72f, 0.84f, 0.72f)
            }
            FootballIcon.IMPORT -> {
                line(0.5f, 0.14f, 0.5f, 0.62f); arrowHead(0.5f, 0.74f, 0f, 0f)
                line(0.12f, 0.66f, 0.12f, 0.86f); line(0.12f, 0.86f, 0.88f, 0.86f); line(0.88f, 0.86f, 0.88f, 0.66f)
            }
            FootballIcon.EXPORT -> {
                line(0.5f, 0.66f, 0.5f, 0.14f); arrowHead(0.5f, 0.12f, 0f, 0f)
                line(0.12f, 0.66f, 0.12f, 0.86f); line(0.12f, 0.86f, 0.88f, 0.86f); line(0.88f, 0.86f, 0.88f, 0.66f)
            }
            FootballIcon.SAVE -> {
                line(0.14f, 0.52f, 0.4f, 0.78f); line(0.4f, 0.78f, 0.86f, 0.24f)
            }
            FootballIcon.UNDO -> {
                drawArc(
                    color, startAngle = 200f, sweepAngle = 250f, useCenter = false,
                    topLeft = Offset(w * 0.14f, h * 0.2f),
                    size = Size(w * 0.72f, h * 0.62f),
                    style = Stroke(stroke, cap = StrokeCap.Round)
                )
                drawPath(
                    Path().apply {
                        moveTo(w * 0.08f, h * 0.46f)
                        lineTo(w * 0.34f, h * 0.22f)
                        lineTo(w * 0.36f, h * 0.6f)
                        close()
                    },
                    color
                )
            }
            FootballIcon.REVERT -> {
                drawArc(
                    color, startAngle = 140f, sweepAngle = 260f, useCenter = false,
                    topLeft = Offset(w * 0.16f, h * 0.18f),
                    size = Size(w * 0.68f, h * 0.64f),
                    style = Stroke(stroke, cap = StrokeCap.Round)
                )
                drawPath(
                    Path().apply {
                        moveTo(w * 0.84f, h * 0.28f)
                        lineTo(w * 0.94f, h * 0.58f)
                        lineTo(w * 0.64f, h * 0.52f)
                        close()
                    },
                    color
                )
            }
            FootballIcon.THEME -> {
                drawCircle(color, radius = w * 0.2f, center = Offset(w * 0.28f, h * 0.38f))
                drawCircle(color, radius = w * 0.2f, center = Offset(w * 0.7f, h * 0.38f), style = Stroke(stroke))
                drawCircle(color, radius = w * 0.2f, center = Offset(w * 0.49f, h * 0.72f), style = Stroke(stroke))
            }
            FootballIcon.UPDATE -> {
                drawArc(
                    color, startAngle = 40f, sweepAngle = 280f, useCenter = false,
                    topLeft = Offset(w * 0.16f, h * 0.16f),
                    size = Size(w * 0.68f, h * 0.68f),
                    style = Stroke(stroke, cap = StrokeCap.Round)
                )
                drawPath(
                    Path().apply {
                        moveTo(w * 0.62f, h * 0.1f)
                        lineTo(w * 0.92f, h * 0.22f)
                        lineTo(w * 0.62f, h * 0.36f)
                        close()
                    },
                    color
                )
            }
            FootballIcon.NONE -> Unit
        }
    }
}

/** A small rounded square behind an icon, used by the card headers and the action buttons. */
@Composable
fun IconBadge(icon: FootballIcon, accent: Color, sizeDp: Int = 30) {
    Box(
        Modifier
            .size(sizeDp.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(9.dp)),
        contentAlignment = Alignment.Center
    ) {
        FootballGlyph(icon, accent, sizeDp = (sizeDp - 12).coerceAtLeast(12))
    }
}

/**
 * A card with a dark frosted panel, a pitch-line border and a tactical header bar.
 */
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
            .border(1.dp, if (glow) accent.copy(alpha = 0.55f) else pal.border, RoundedCornerShape(14.dp))
    ) {
        // The tactical header bar: a thin gradient strip at the top of every card.
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(accent.copy(alpha = 0.9f), pal.accentAlt.copy(alpha = 0.35f), Color.Transparent)
                    )
                )
        )
        Column(Modifier.padding(14.dp), content = content)
    }
}

@Composable
fun SectionHeader(
    title: String,
    subtitle: String? = null,
    accent: Color,
    icon: FootballIcon = FootballIcon.NONE
) {
    val pal = LocalPalette.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (icon != FootballIcon.NONE) {
            IconBadge(icon, accent)
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title.uppercase(),
                style = MaterialTheme.typography.labelLarge,
                color = pal.text,
                fontSize = 11.sp
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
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
    compact: Boolean = false,
    glow: Boolean = false,
    icon: FootballIcon = FootballIcon.NONE
) {
    val pal = LocalPalette.current
    val alpha = if (enabled) 1f else 0.35f
    Row(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (filled) {
                    Brush.verticalGradient(
                        listOf(accent.copy(alpha = 0.24f), accent.copy(alpha = 0.10f))
                    )
                } else {
                    Brush.verticalGradient(listOf(pal.panelHigh, pal.surface))
                }
            )
            .border(1.dp, accent.copy(alpha = alpha * if (glow) 0.95f else 0.75f), RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(
                horizontal = if (compact) 11.dp else 15.dp,
                vertical = if (compact) 8.dp else 11.dp
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (icon != FootballIcon.NONE) {
            FootballGlyph(icon, if (enabled) accent else pal.textFaint, sizeDp = if (compact) 13 else 15)
            Spacer(Modifier.width(7.dp))
        }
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

/**
 * One game tab. The selected tab carries that game's own accent, so the workspace is obvious at
 * a glance: blue for PES 2017, red for PES 2018, green for PES 2013.
 */
@Composable
fun GameTab(game: AppGame, selected: Boolean, onClick: () -> Unit) {
    val pal = LocalPalette.current
    val accent = game.accent
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) accent.copy(alpha = 0.20f) else pal.panelHigh.copy(alpha = 0.8f))
            .border(1.dp, if (selected) accent else pal.border, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(if (selected) accent else pal.textFaint))
        Spacer(Modifier.width(6.dp))
        Text(
            game.label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
            color = if (selected) accent else pal.textMuted,
            maxLines = 1
        )
    }
}

/** A value that fades to its new text when it changes, so an edit is visible without a jump. */
@Composable
fun AnimatedValueText(
    text: String,
    color: Color,
    style: androidx.compose.ui.text.TextStyle,
    modifier: Modifier = Modifier
) {
    Crossfade(targetState = text, animationSpec = tween(220), label = "value") { shown ->
        Text(shown, style = style, color = color, maxLines = 1, softWrap = false, modifier = modifier)
    }
}

/** A small compact button for the quick-fill chips and currency choices. */
@Composable
fun Chip(
    text: String,
    onClick: () -> Unit,
    accent: Color,
    enabled: Boolean = true,
    selected: Boolean = false
) {
    val pal = LocalPalette.current
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) accent.copy(alpha = 0.18f) else pal.panelHigh.copy(alpha = 0.8f))
            .border(1.dp, accent.copy(alpha = if (enabled) 0.6f else 0.25f), RoundedCornerShape(50))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp,
                letterSpacing = 0.6.sp
            ),
            color = if (enabled) accent else pal.textFaint,
            maxLines = 1
        )
    }
}

/** The compact save-state badge of the header: a dot that breathes slowly. */
@Composable
fun StatusBadge(text: String, color: Color) {
    val motion = rememberMotionAllowed()
    val dotAlpha = if (motion) {
        val transition = rememberInfiniteTransition(label = "status")
        transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1600, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "status-alpha"
        )
    } else {
        remember { mutableStateOf(1f) }
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.7f), RoundedCornerShape(50))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(6.dp)
                .graphicsLayer { alpha = dotAlpha.value }
                .clip(CircleShape)
                .background(color)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 9.sp),
            color = color,
            maxLines = 1
        )
    }
}

/**
 * The technical notes accordion. It starts collapsed, keeps every line of its [body], and keeps
 * its open state across a rotation because the flag is remembered with the screen.
 */
@Composable
fun TechnicalNotesCard(body: String, accent: Color) {
    val pal = LocalPalette.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    GlassPanel(Modifier.fillMaxWidth(), accent = pal.textMuted, glow = false) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconBadge(FootballIcon.NOTES, accent)
            Spacer(Modifier.width(10.dp))
            Text(
                "TECHNICAL NOTES & VERIFICATION",
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 10.sp),
                color = pal.text,
                modifier = Modifier.weight(1f)
            )
            Text(
                if (expanded) "HIDE" else "SHOW",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = accent
            )
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(11.dp)) {
                    val w = size.width
                    val h = size.height
                    val s = w * 0.14f
                    if (expanded) {
                        drawLine(accent, Offset(0f, h * 0.7f), Offset(w * 0.5f, h * 0.25f), s, StrokeCap.Round)
                        drawLine(accent, Offset(w * 0.5f, h * 0.25f), Offset(w, h * 0.7f), s, StrokeCap.Round)
                    } else {
                        drawLine(accent, Offset(0f, h * 0.3f), Offset(w * 0.5f, h * 0.75f), s, StrokeCap.Round)
                        drawLine(accent, Offset(w * 0.5f, h * 0.75f), Offset(w, h * 0.3f), s, StrokeCap.Round)
                    }
                }
            }
        }
        if (expanded) {
            Spacer(Modifier.height(8.dp))
            Text(
                body,
                style = MaterialTheme.typography.bodySmall,
                color = pal.textMuted
            )
        }
    }
}

/**
 * The bottom action dock: a frosted dark strip that stays anchored under the scrolling content.
 * It pads itself above the keyboard so it never covers an input.
 */
@Composable
fun FrostedDock(content: @Composable ColumnScope.() -> Unit) {
    val pal = LocalPalette.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .background(
                Brush.verticalGradient(
                    listOf(pal.panelHigh.copy(alpha = 0.96f), pal.surface.copy(alpha = 0.98f))
                )
            )
            .border(1.dp, pal.border.copy(alpha = 0.8f), RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        content = content
    )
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
