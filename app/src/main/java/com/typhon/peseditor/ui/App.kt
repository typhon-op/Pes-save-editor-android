package com.typhon.peseditor.ui

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.typhon.peseditor.save.CareerMode

@Composable
fun TyphonRoot(
    state: EditorState,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onForceLandscape: () -> Unit
) {
    var bypassRotation by remember { mutableStateOf(false) }
    val configuration = LocalConfiguration.current
    val landscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    TyphonTheme {
        Box(Modifier.fillMaxSize().background(Cyber.Background)) {
            StadiumBackdrop(state.accent.color)
            if (!landscape && !bypassRotation) {
                RotationGate(
                    onRetry = onForceLandscape,
                    onContinue = { bypassRotation = true }
                )
            } else {
                Row(Modifier.fillMaxSize()) {
                    NavRail(state, state.accent.color)
                    Column(Modifier.fillMaxSize()) {
                        TopBar(state, state.accent.color, onImport, onExport)
                        Box(Modifier.fillMaxSize()) {
                            when (state.screen) {
                                Screen.HOME -> HomeScreen(state, state.accent.color, onImport) { entry ->
                                    state.openFile(entry.file)
                                }
                                Screen.MASTER_LEAGUE -> MasterLeagueWorkspace(state, state.accent.color, onExport)
                                Screen.EXPORT -> ExportWorkspace(state, state.accent.color, onExport)
                                Screen.SAVE_MANAGER -> SaveManagerScreen(state, state.accent.color, onImport, onExport)
                                Screen.COMPARE -> CompareScreen(state, state.accent.color)
                                Screen.SETTINGS -> SettingsScreen(state, state.accent.color) { state.refreshLists() }
                                Screen.ABOUT -> AboutScreen(state.accent.color)
                                // Legacy Xbox 360 flow, not shown in the rail.
                                Screen.PLAYER_DB -> PlayerDatabaseScreen(state, state.accent.color)
                                Screen.CAREER -> CareerScreen(state, state.accent.color, onExport)
                                Screen.EDITOR -> MasterLeagueWorkspace(state, state.accent.color, onExport)
                            }
                        }
                    }
                }
            }

            state.busy?.let { BusyOverlay(it, state.accent.color) }

            state.banner?.let { message ->
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp)
                ) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Cyber.PanelHigh)
                            .border(1.dp, state.accent.color.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(message, style = MaterialTheme.typography.bodyMedium, color = Cyber.Text)
                        Spacer(Modifier.width(14.dp))
                        Text(
                            "DISMISS",
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 10.sp),
                            color = state.accent.color,
                            modifier = Modifier.clickable { state.banner = null }
                        )
                    }
                }
            }

            DiagnosticsDialog(state)

            state.lastError?.let { error ->
                AlertDialog(
                    onDismissRequest = { state.clearError() },
                    title = { Text("Could not complete that action", color = Cyber.Text) },
                    text = { Text(error, color = Cyber.TextMuted) },
                    confirmButton = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (state.diagnostics.isNotEmpty()) {
                                TextButton(
                                    onClick = {
                                        state.clearError()
                                        state.showDiagnostics()
                                    }
                                ) {
                                    Text("TECHNICAL REPORT", color = Cyber.Purple)
                                }
                            }
                            TextButton(onClick = { state.clearError() }) {
                                Text("OK", color = state.accent.color)
                            }
                        }
                    },
                    containerColor = Cyber.Panel
                )
            }
        }
    }
}

@Composable
private fun NavRail(state: EditorState, accent: Color) {
    Column(
        Modifier
            .width(96.dp)
            .fillMaxHeight()
            .background(Brush.horizontalGradient(listOf(Cyber.BackgroundAlt, Cyber.Surface.copy(alpha = 0.6f))))
            .border(1.dp, Cyber.Border.copy(alpha = 0.5f))
            .verticalScroll(rememberScrollState())
            .padding(vertical = 10.dp, horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            "TY",
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Black, letterSpacing = 1.sp),
            color = accent,
            modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
        )
        RailItem(state, Screen.HOME, accent) { state.screen = it }
        RailCaption("CAREER EDITOR")
        RailItem(state, Screen.MASTER_LEAGUE, accent, indent = true) { state.openCareer(Screen.MASTER_LEAGUE) }
        Spacer(Modifier.height(8.dp))
        RailItem(state, Screen.SAVE_MANAGER, accent) { state.screen = it }
        RailItem(state, Screen.COMPARE, accent) { state.screen = it }
        RailItem(state, Screen.EXPORT, accent) { state.screen = it }
        Spacer(Modifier.height(8.dp))
        RailItem(state, Screen.SETTINGS, accent) { state.screen = it }
        RailItem(state, Screen.ABOUT, accent) { state.screen = it }
    }
}

@Composable
private fun RailItem(
    state: EditorState,
    screen: Screen,
    accent: Color,
    indent: Boolean = false,
    onSelect: (Screen) -> Unit
) {
    val selected = state.screen == screen
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) accent.copy(alpha = 0.16f) else Color.Transparent)
            .border(
                1.dp,
                if (selected) accent.copy(alpha = 0.55f) else Color.Transparent,
                RoundedCornerShape(9.dp)
            )
            .clickable { onSelect(screen) }
            .padding(start = if (indent) 13.dp else 8.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(if (selected) accent.copy(alpha = 0.25f) else Cyber.PanelHigh),
            contentAlignment = Alignment.Center
        ) {
            Text(
                screen.glyph,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp, fontWeight = FontWeight.Bold),
                color = if (selected) accent else Cyber.TextMuted
            )
        }
        Spacer(Modifier.width(7.dp))
        Text(
            screen.label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
            color = if (selected) Cyber.Text else Cyber.TextMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun TopBar(state: EditorState, accent: Color, onImport: () -> Unit, onExport: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .background(Cyber.BackgroundAlt.copy(alpha = 0.7f))
            .border(1.dp, Cyber.Border.copy(alpha = 0.4f))
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "TYPHON LHOUCINE",
            style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 3.sp),
            color = Cyber.Text
        )
        Spacer(Modifier.width(14.dp))
        Box(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(Cyber.PanelHigh)
                .border(1.dp, Cyber.Border, RoundedCornerShape(50))
                .padding(horizontal = 10.dp, vertical = 3.dp)
        ) {
            Text(
                "PES 2018 · XBOX 360 EU",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                color = Cyber.TextMuted
            )
        }
        Spacer(Modifier.weight(1f))
        state.session?.let { session ->
            Text(
                "${session.profile.displayName} · ${session.database.changesCount()} edited",
                style = MaterialTheme.typography.labelMedium,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.width(12.dp))
        }
        state.activeSlot?.let { slot ->
            Text(
                "${slot.label} · ${slot.workspace.changedCount} edited",
                style = MaterialTheme.typography.labelMedium,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.width(12.dp))
        }
        NeonButton("Import", onImport, accent = accent)
        Spacer(Modifier.width(8.dp))
        NeonButton("Export", onExport, accent = accent, enabled = state.canExport, filled = true)
    }
}

@Composable
private fun BusyOverlay(label: String, accent: Color) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xCC04060A)),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = accent, strokeWidth = 2.dp)
            Spacer(Modifier.height(14.dp))
            Text(label.uppercase(), style = MaterialTheme.typography.labelLarge, color = Cyber.Text)
            Spacer(Modifier.height(4.dp))
            Text(
                "Pure-Kotlin engine · no network access",
                style = MaterialTheme.typography.labelSmall,
                color = Cyber.TextFaint
            )
        }
    }
}

@Composable
private fun RotationGate(onRetry: () -> Unit, onContinue: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    listOf(Color(0xFF0B1420), Cyber.Background)
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(24.dp)
        ) {
            Box(
                Modifier
                    .size(width = 120.dp, height = 68.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Cyber.Panel)
                    .border(2.dp, Cyber.Cyan.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
            )
            Spacer(Modifier.height(18.dp))
            Text(
                "LANDSCAPE REQUIRED",
                style = MaterialTheme.typography.headlineLarge,
                color = Cyber.Text
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "This editor is built for a landscape pitch view. Rotate the device, or force the orientation from here.",
                style = MaterialTheme.typography.bodyMedium,
                color = Cyber.TextMuted
            )
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NeonButton("TRY LANDSCAPE", onRetry, accent = Cyber.Cyan, filled = true)
                NeonButton("CONTINUE ANYWAY", onContinue, accent = Cyber.Purple)
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "If the device ignores the request (fixed-mount tablets), continue anyway - controls reflow to the available width.",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                color = Cyber.TextFaint
            )
        }
    }
}
