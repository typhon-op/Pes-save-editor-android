package com.typhon.peseditor.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import com.typhon.peseditor.i18n.AppLanguage
import com.typhon.peseditor.i18n.LanguageState
import com.typhon.peseditor.i18n.tr
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The ten UI shells. Every variant drives the same [BudgetState] and [Pes13State] engine and
 * reuses the same editing panels; only navigation, layout, background and visual identity change.
 */
private fun statusText(state: BudgetState, pes13: Pes13State, folder: Boolean): String = if (folder) {
    tr(TyphonStatus.of(pes13.isLoaded, pes13.hasUnsaved).label)
} else {
    tr(TyphonStatus.of(state.isLoaded, state.hasUnsaved).label)
}

private fun variantPalette(variant: Int): AppTheme = when (variant) {
    2 -> AppTheme(
        id = "v02", name = "Parchment Almanac",
        background = Color(0xFFF3EAD3), backgroundAlt = Color(0xFFE8DCBE),
        surface = Color(0xFFFBF5E6), panel = Color(0xFFFBF5E6), panelHigh = Color(0xFFEFE3C8),
        border = Color(0xFFB7A57C), accent = Color(0xFFB3261E), accentAlt = Color(0xFF1F5F4B),
        text = Color(0xFF241E17), textMuted = Color(0xFF5E5243), textFaint = Color(0xFF8A7C67),
        isLight = true
    )
    3 -> AppTheme(
        id = "v03", name = "Midnight Arcade",
        background = Color(0xFF05050A), backgroundAlt = Color(0xFF0A0A16),
        surface = Color(0xFF0D0D1C), panel = Color(0xFF101024), panelHigh = Color(0xFF18183A),
        border = Color(0xFF3B2C7A), accent = Color(0xFFFF2BD6), accentAlt = Color(0xFF2BF5FF),
        text = Color(0xFFF5F3FF), textMuted = Color(0xFFB2ADE0), textFaint = Color(0xFF7770AD)
    )
    4 -> AppTheme(
        id = "v04", name = "Control Room",
        background = Color(0xFF0C1116), backgroundAlt = Color(0xFF10171F),
        surface = Color(0xFF121A22), panel = Color(0xFF151D26), panelHigh = Color(0xFF1D2833),
        border = Color(0xFF2B3B4A), accent = Color(0xFFFF8A00), accentAlt = Color(0xFF3CC8B4),
        text = Color(0xFFEAF1F7), textMuted = Color(0xFF9FB0BF), textFaint = Color(0xFF6A7C8C)
    )
    5 -> AppTheme(
        id = "v05", name = "Five Step Caddy",
        background = Color(0xFFF5EFE2), backgroundAlt = Color(0xFFEDE4D2),
        surface = Color(0xFFFFFDF7), panel = Color(0xFFFFFDF7), panelHigh = Color(0xFFF1E8D6),
        border = Color(0xFFC9BEAA), accent = Color(0xFF2E6B4F), accentAlt = Color(0xFFC46A2B),
        text = Color(0xFF26241F), textMuted = Color(0xFF625C50), textFaint = Color(0xFF8E8676),
        isLight = true
    )
    6 -> AppTheme(
        id = "v06", name = "Green Screen Terminal",
        background = Color(0xFF020A04), backgroundAlt = Color(0xFF04120A),
        surface = Color(0xFF05150B), panel = Color(0xFF06180B), panelHigh = Color(0xFF0A2412),
        border = Color(0xFF1E7A3A), accent = Color(0xFF39FF6A), accentAlt = Color(0xFFC6FF00),
        text = Color(0xFFB9FFCB), textMuted = Color(0xFF6BCB84), textFaint = Color(0xFF3F8551)
    )
    7 -> AppTheme(
        id = "v07", name = "Matchday Magazine",
        background = Color(0xFFF7F4EF), backgroundAlt = Color(0xFFEDE7DE),
        surface = Color(0xFFFFFFFF), panel = Color(0xFFFFFFFF), panelHigh = Color(0xFFF1ECE5),
        border = Color(0xFFD8D1C7), accent = Color(0xFFE4572E), accentAlt = Color(0xFF1D3557),
        text = Color(0xFF161616), textMuted = Color(0xFF5C5852), textFaint = Color(0xFF8D8880),
        isLight = true
    )
    8 -> AppTheme(
        id = "v08", name = "Split Console",
        background = Color(0xFF0A1024), backgroundAlt = Color(0xFF0D152E),
        surface = Color(0xFF0F1830), panel = Color(0xFF131C38), panelHigh = Color(0xFF1B274A),
        border = Color(0xFF2C3B66), accent = Color(0xFFFFB703), accentAlt = Color(0xFF4CC9F0),
        text = Color(0xFFF1F5FF), textMuted = Color(0xFFAAB8D8), textFaint = Color(0xFF7383A8)
    )
    9 -> AppTheme(
        id = "v09", name = "Retro Scoreboard",
        background = Color(0xFF1A0B08), backgroundAlt = Color(0xFF22100B),
        surface = Color(0xFF26120E), panel = Color(0xFF2A130F), panelHigh = Color(0xFF3A1B14),
        border = Color(0xFF6B3325), accent = Color(0xFFFFB000), accentAlt = Color(0xFFFFE08A),
        text = Color(0xFFFFF1D6), textMuted = Color(0xFFD9BFA0), textFaint = Color(0xFF9E8270)
    )
    10 -> AppTheme(
        id = "v10", name = "Carousel Deck",
        background = Color(0xFF050914), backgroundAlt = Color(0xFF081126),
        surface = Color(0xFF0B1529), panel = Color(0xFF0E1A33), panelHigh = Color(0xFF15264A),
        border = Color(0xFF2D4675), accent = Color(0xFF7CF7C4), accentAlt = Color(0xFFFFD166),
        text = Color(0xFFEAF4FF), textMuted = Color(0xFFA9BDD9), textFaint = Color(0xFF6F85A6)
    )
    else -> Themes.default
}

@Composable
fun VariantRoot(
    variant: Int,
    state: BudgetState,
    pes13: Pes13State,
    appGame: AppGame,
    onSelectGame: (AppGame) -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onImportFolder: () -> Unit,
    onExportFolder: () -> Unit,
    onShareExport: () -> Unit,
    onOpenExport: () -> Unit,
    onGithub: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val theme = remember(variant) { variantPalette(variant) }
    TyphonTheme(theme) {
        val pal = LocalPalette.current
        val direction = if (LanguageState.language == AppLanguage.ARABIC) {
            LayoutDirection.Rtl
        } else {
            LayoutDirection.Ltr
        }
        CompositionLocalProvider(
            LocalPalette provides pal,
            LocalGameAccent provides appGame.accent,
            LocalLayoutDirection provides direction
        ) {
            Box(Modifier.fillMaxSize().background(pal.background).testTag("variant_root_$variant")) {
                VariantBackdrop(variant, pal)
                when (variant) {
                    2 -> AlmanacShell(state, pes13, appGame, pal, onSelectGame, onImport, onExport, onImportFolder, onExportFolder, onShareExport, onOpenExport)
                    3 -> ArcadeShell(state, pes13, appGame, pal, onSelectGame, onImport, onExport, onImportFolder, onExportFolder, onShareExport, onOpenExport)
                    4 -> ControlRoomShell(state, pes13, appGame, pal, onSelectGame, onImport, onExport, onImportFolder, onExportFolder, onShareExport, onOpenExport, onGithub)
                    5 -> CaddyShell(state, pes13, appGame, pal, onSelectGame, onImport, onExport, onImportFolder, onExportFolder, onShareExport, onOpenExport)
                    6 -> TerminalShell(state, pes13, appGame, pal, onSelectGame, onImport, onExport, onImportFolder, onExportFolder, onShareExport, onOpenExport, onGithub)
                    7 -> MagazineShell(state, pes13, appGame, pal, onSelectGame, onImport, onExport, onImportFolder, onExportFolder, onShareExport, onOpenExport)
                    8 -> SplitShell(state, pes13, appGame, pal, onSelectGame, onImport, onExport, onImportFolder, onExportFolder, onShareExport, onOpenExport)
                    9 -> ScoreboardShell(state, pes13, appGame, pal, onSelectGame, onImport, onExport, onImportFolder, onExportFolder, onShareExport, onOpenExport)
                    10 -> DeckShell(state, pes13, appGame, pal, onSelectGame, onImport, onExport, onImportFolder, onExportFolder, onShareExport, onOpenExport)
                }
                VariantOverlays(state, pes13, pal, onImport, onOpenUrl)
            }
        }
    }
}

// ------------------------------------------------------------------ backgrounds

@Composable
private fun VariantBackdrop(variant: Int, pal: AppTheme) {
    when (variant) {
        2 -> Canvas(Modifier.fillMaxSize()) {
            val step = 28.dp.toPx()
            var y = 0f
            while (y < size.height) {
                drawLine(pal.border.copy(alpha = 0.25f), Offset(0f, y), Offset(size.width, y), 1f)
                y += step
            }
        }
        3 -> Canvas(Modifier.fillMaxSize()) {
            val step = 42.dp.toPx()
            var x = 0f
            while (x < size.width) {
                drawLine(Color(0xFF2A1358), Offset(x, 0f), Offset(x, size.height), 1f)
                x += step
            }
            var y = 0f
            while (y < size.height) {
                drawLine(Color(0xFF2A1358), Offset(0f, y), Offset(size.width, y), 1f)
                y += step
            }
        }
        4 -> Canvas(Modifier.fillMaxSize()) {
            val step = 24.dp.toPx()
            var y = 0f
            while (y < size.height) {
                drawLine(pal.border.copy(alpha = 0.18f), Offset(0f, y), Offset(size.width, y), 1f)
                y += step
            }
        }
        6 -> Canvas(Modifier.fillMaxSize()) {
            var y = 0f
            while (y < size.height) {
                drawLine(Color(0xFF0B2A14), Offset(0f, y), Offset(size.width, y), 2f)
                y += 4.dp.toPx()
            }
        }
        7 -> Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFFFFE9D6), pal.background), startY = 0f, endY = 520f)))
        8 -> Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(pal.background, pal.backgroundAlt, pal.background))))
        9 -> Canvas(Modifier.fillMaxSize()) {
            val step = 54.dp.toPx()
            var x = 0f
            while (x < size.width) {
                drawLine(pal.accent.copy(alpha = 0.05f), Offset(x, 0f), Offset(x, size.height), step / 3f)
                x += step
            }
        }
        10 -> Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0xFF18356A), pal.background), center = Offset(900f, 200f), radius = 1500f)))
    }
}

// ------------------------------------------------------------------ shared pieces

@Composable
private fun GameSwitch(appGame: AppGame, onSelectGame: (AppGame) -> Unit, pill: Boolean) {
    val pal = LocalPalette.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (option in AppGame.entries) {
            val selected = option == appGame
            val modifier = if (pill) {
                Modifier.weight(1f).clip(RoundedCornerShape(50))
                    .background(if (selected) pal.accent else pal.panel)
            } else {
                Modifier.weight(1f).border(1.dp, if (selected) pal.accent else pal.border, RoundedCornerShape(4.dp))
                    .background(if (selected) pal.accent.copy(alpha = 0.18f) else Color.Transparent)
            }
            Box(modifier.testTag("variant_game_${option.name}").clickable { onSelectGame(option) }.padding(vertical = 7.dp), contentAlignment = Alignment.Center) {
                Text(
                    tr(option.label),
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 10.sp, fontFamily = FontFamily.Monospace),
                    color = if (pill && selected) pal.onAccent else if (selected) pal.accent else pal.textMuted,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ImportExportRow(
    folder: Boolean,
    state: BudgetState,
    pes13: Pes13State,
    pal: AppTheme,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onImportFolder: () -> Unit,
    onExportFolder: () -> Unit,
    filled: Boolean = true
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton(
            if (folder) "Import folder" else "Import save",
            if (folder) onImportFolder else onImport,
            modifier = Modifier.weight(1f),
            accent = pal.accent,
            filled = filled,
            icon = FootballIcon.IMPORT
        )
        ActionButton(
            if (folder) "Export folder" else "Export save",
            if (folder) onExportFolder else onExport,
            modifier = Modifier.weight(1f),
            accent = pal.accent,
            filled = false,
            enabled = if (folder) pes13.canExport else state.canExport,
            icon = FootballIcon.EXPORT
        )
    }
}

@Composable
private fun NativePage(
    page: Int,
    state: BudgetState,
    pes13: Pes13State,
    onShare: () -> Unit,
    onOpen: () -> Unit
) {
    val pal = LocalPalette.current
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        if (!state.isLoaded) {
            KickoffCard(state, Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
        }
        when (page) {
            0 -> {
                if (state.isLoaded) CareerManagerCard(state)
                Spacer(Modifier.height(10.dp))
                StorageCard(state, pes13)
            }
            1 -> {
                val active = state.activeCareer
                val showMl = !state.isLoaded || active == null || active.isMasterLeague
                val showBal = !state.isLoaded || active == null || !active.isMasterLeague
                if (showMl) {
                    TransferCard(state, Modifier.fillMaxWidth())
                    Spacer(Modifier.height(10.dp))
                    if (state.layout.showSalary) SalaryCard(state, Modifier.fillMaxWidth())
                    else SalaryNoticeCard(state, Modifier.fillMaxWidth())
                    Spacer(Modifier.height(10.dp))
                }
                if (showBal) FocusCard(state, Modifier.fillMaxWidth())
            }
            else -> {
                ExportCard(state, onShare, onOpen)
                Spacer(Modifier.height(10.dp))
                StorageCard(state, pes13)
            }
        }
    }
}

@Composable
private fun FolderContent(
    pes13: Pes13State,
    onImportFolder: () -> Unit,
    onExportFolder: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        Pes13Content(pes13, onImportFolder, onExportFolder, portrait = true)
    }
}

@Composable
private fun Footer(state: BudgetState, pes13: Pes13State, appGame: AppGame) {
    if (appGame.isFolderWorkspace) Pes13BottomBar(pes13) else BottomBar(state)
}

@Composable
private fun SectionTitle(text: String, color: Color, modifier: Modifier = Modifier, serif: Boolean = false) {
    Text(
        tr(text),
        modifier = modifier,
        style = MaterialTheme.typography.headlineMedium.copy(
            fontFamily = if (serif) FontFamily.Serif else FontFamily.Monospace,
            fontWeight = FontWeight.Black,
            letterSpacing = 1.sp
        ),
        color = color
    )
}

@Composable
private fun TabStrip(labels: List<String>, page: Int, onPage: (Int) -> Unit, accent: Color, outlined: Boolean = false) {
    val pal = LocalPalette.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        labels.forEachIndexed { index, label ->
            val selected = index == page
            Box(
                Modifier.weight(1f)
                    .clip(if (outlined) RoundedCornerShape(4.dp) else RoundedCornerShape(50))
                    .background(if (selected) accent else Color.Transparent)
                    .border(1.dp, if (selected) accent else pal.border, if (outlined) RoundedCornerShape(4.dp) else RoundedCornerShape(50))
                    .testTag("variant_tab_$index")
                    .clickable { onPage(index) }
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    tr(label),
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 9.sp, fontFamily = FontFamily.Monospace),
                    color = if (selected) pal.onAccent else pal.textMuted,
                    maxLines = 1
                )
            }
        }
    }
}

// ------------------------------------------------------------------ variant 2: editorial almanac

@Composable
private fun AlmanacShell(
    state: BudgetState, pes13: Pes13State, appGame: AppGame, pal: AppTheme,
    onSelectGame: (AppGame) -> Unit, onImport: () -> Unit, onExport: () -> Unit,
    onImportFolder: () -> Unit, onExportFolder: () -> Unit,
    onShareExport: () -> Unit, onOpenExport: () -> Unit
) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    val folder = appGame.isFolderWorkspace
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text(tr("THE SAVE ALMANAC"), style = MaterialTheme.typography.headlineLarge.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Black, letterSpacing = 2.sp), color = pal.text)
                Text(tr("Vol. 193 · Football data weekly · ${appGame.label}"), style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Serif), color = pal.textMuted)
            }
            StatusBadge(statusText(state, pes13, folder), pal.accent)
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(3.dp).background(pal.text))
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(pal.border))
        Spacer(Modifier.height(8.dp))
        GameSwitch(appGame, onSelectGame, pill = false)
        Spacer(Modifier.height(8.dp))
        ImportExportRow(folder, state, pes13, pal, onImport, onExport, onImportFolder, onExportFolder, filled = false)
        Spacer(Modifier.height(8.dp))
        TabStrip(if (folder) listOf("FOLDER", "FOLD") else listOf("CLUB DESK", "FINANCE", "LEDGER"), page, { page = it }, pal.accent, outlined = true)
        Spacer(Modifier.height(10.dp))
        Box(Modifier.weight(1f)) {
            if (folder) FolderContent(pes13, onImportFolder, onExportFolder)
            else NativePage(page, state, pes13, onShareExport, onOpenExport)
        }
        Footer(state, pes13, appGame)
    }
}

// ------------------------------------------------------------------ variant 3: arcade

@Composable
private fun ArcadeShell(
    state: BudgetState, pes13: Pes13State, appGame: AppGame, pal: AppTheme,
    onSelectGame: (AppGame) -> Unit, onImport: () -> Unit, onExport: () -> Unit,
    onImportFolder: () -> Unit, onExportFolder: () -> Unit,
    onShareExport: () -> Unit, onOpenExport: () -> Unit
) {
    var page by rememberSaveable { mutableIntStateOf(1) }
    val folder = appGame.isFolderWorkspace
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("PES//EDIT"), style = MaterialTheme.typography.headlineLarge.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Black, fontSize = 28.sp), color = pal.accent)
            Spacer(Modifier.width(8.dp))
            Text(tr("ARCADE"), style = MaterialTheme.typography.labelLarge, color = pal.accentAlt)
            Spacer(Modifier.weight(1f))
            Text(tr("INSERT SAVE"), style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
        }
        Spacer(Modifier.height(8.dp))
        GameSwitch(appGame, onSelectGame, pill = true)
        Spacer(Modifier.height(8.dp))
        ImportExportRow(folder, state, pes13, pal, onImport, onExport, onImportFolder, onExportFolder, filled = true)
        Spacer(Modifier.height(8.dp))
        TabStrip(if (folder) listOf("STAGE 1", "STAGE 2", "STAGE 3") else listOf("SCORES", "POWER-UPS", "HIGH SCORE"), page, { page = it }, pal.accentAlt)
        Spacer(Modifier.height(8.dp))
        Box(Modifier.weight(1f)) {
            if (folder) FolderContent(pes13, onImportFolder, onExportFolder)
            else NativePage(page, state, pes13, onShareExport, onOpenExport)
        }
        Footer(state, pes13, appGame)
    }
}

// ------------------------------------------------------------------ variant 4: control room

@Composable
private fun ControlRoomShell(
    state: BudgetState, pes13: Pes13State, appGame: AppGame, pal: AppTheme,
    onSelectGame: (AppGame) -> Unit, onImport: () -> Unit, onExport: () -> Unit,
    onImportFolder: () -> Unit, onExportFolder: () -> Unit,
    onShareExport: () -> Unit, onOpenExport: () -> Unit, onGithub: () -> Unit
) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    val folder = appGame.isFolderWorkspace
    Row(Modifier.fillMaxSize()) {
        Column(
            Modifier.width(62.dp).fillMaxSize().background(pal.backgroundAlt).padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(tr("CR"), style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black), color = pal.accent)
            val labels = listOf("01", "02", "03")
            labels.forEachIndexed { i, label ->
                val sel = i == page
                Column(
                    Modifier.clip(RoundedCornerShape(8.dp))
                        .background(if (sel) pal.accent else Color.Transparent)
                        .testTag("variant_tab_$i")
                        .clickable { page = i }.padding(horizontal = 6.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(tr(label), style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace), color = if (sel) pal.onAccent else pal.textMuted)
                    Text(tr(listOf("CAREER", "BUDGET", "OUTPUT")[i]), style = MaterialTheme.typography.labelSmall.copy(fontSize = 7.sp), color = if (sel) pal.onAccent else pal.textFaint)
                }
            }
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(36.dp).clip(CircleShape).border(1.dp, pal.accentAlt, CircleShape).clickable { onGithub() }, contentAlignment = Alignment.Center) {
                Text(tr("i"), style = MaterialTheme.typography.titleLarge, color = pal.accentAlt)
            }
        }
        Column(Modifier.weight(1f).fillMaxSize().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("CONTROL ROOM"), style = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace, letterSpacing = 2.sp), color = pal.accentAlt)
                    Text(tr("${appGame.label} workspace · ${statusText(state, pes13, folder)}"), style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
                }
            }
            Spacer(Modifier.height(8.dp))
            GameSwitch(appGame, onSelectGame, pill = false)
            Spacer(Modifier.height(8.dp))
            ImportExportRow(folder, state, pes13, pal, onImport, onExport, onImportFolder, onExportFolder, filled = true)
            Spacer(Modifier.height(10.dp))
            Box(Modifier.weight(1f)) {
                if (folder) FolderContent(pes13, onImportFolder, onExportFolder)
                else NativePage(page, state, pes13, onShareExport, onOpenExport)
            }
            Footer(state, pes13, appGame)
        }
    }
}

// ------------------------------------------------------------------ variant 5: five step wizard

@Composable
private fun CaddyShell(
    state: BudgetState, pes13: Pes13State, appGame: AppGame, pal: AppTheme,
    onSelectGame: (AppGame) -> Unit, onImport: () -> Unit, onExport: () -> Unit,
    onImportFolder: () -> Unit, onExportFolder: () -> Unit,
    onShareExport: () -> Unit, onOpenExport: () -> Unit
) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    val folder = appGame.isFolderWorkspace
    val titles = listOf("TEE OFF", "PICK CAREER", "EDIT", "REVIEW", "CLUBHOUSE")
    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Text(tr("THE FIVE STEP CADDY"), style = MaterialTheme.typography.headlineMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold), color = pal.accent)
        Spacer(Modifier.height(4.dp))
        Text(tr("Step ${step + 1} of 5 · ${titles[step]} · ${appGame.label}"), style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (i in 0 until 5) {
                Box(
                    Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(50))
                        .background(if (i <= step) pal.accent else pal.border)
                        .testTag("variant_tab_$i")
                        .clickable { step = i }
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        GameSwitch(appGame, onSelectGame, pill = true)
        Spacer(Modifier.height(8.dp))
        Box(Modifier.weight(1f)) {
            if (folder && step != 0 && step != 3) {
                // FolderContent has its own vertical scroll. Do not nest it in another scroll.
                FolderContent(pes13, onImportFolder, onExportFolder)
            } else {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    when {
                        folder -> when (step) {
                            0 -> {
                                ImportExportRow(true, state, pes13, pal, onImport, onExport, onImportFolder, onExportFolder)
                                Spacer(Modifier.height(10.dp))
                                Text(tr("Import your KONAMI folder to start. The caddy keeps your originals untouched."), color = pal.textMuted, style = MaterialTheme.typography.bodySmall)
                            }
                            else -> {
                                val rows = CareerCatalogUi.pes13Rows(pes13)
                                rows.forEach { row ->
                                    Text(tr("• $row"), color = pal.text, style = MaterialTheme.typography.bodyMedium)
                                    Spacer(Modifier.height(4.dp))
                                }
                                Spacer(Modifier.height(8.dp))
                                ActionButton("SAVE CHANGES", { pes13.saveChanges() }, modifier = Modifier.fillMaxWidth(), accent = pal.accent, filled = true, enabled = pes13.isLoaded)
                            }
                        }
                        step == 0 -> {
                            ImportExportRow(false, state, pes13, pal, onImport, onExport, onImportFolder, onExportFolder)
                            Spacer(Modifier.height(10.dp))
                            KickoffCard(state, Modifier.fillMaxWidth())
                        }
                        step == 1 -> CareerManagerCard(state)
                        step == 2 -> {
                            val active = state.activeCareer
                            val showMl = !state.isLoaded || active == null || active.isMasterLeague
                            val showBal = !state.isLoaded || active == null || !active.isMasterLeague
                            if (showMl) {
                                TransferCard(state, Modifier.fillMaxWidth())
                                Spacer(Modifier.height(10.dp))
                                if (state.layout.showSalary) SalaryCard(state, Modifier.fillMaxWidth()) else SalaryNoticeCard(state, Modifier.fillMaxWidth())
                                Spacer(Modifier.height(10.dp))
                            }
                            if (showBal) FocusCard(state, Modifier.fillMaxWidth())
                        }
                        step == 3 -> {
                            Text(tr("REVIEW BEFORE SAVING"), style = MaterialTheme.typography.labelLarge, color = pal.accentAlt)
                            Spacer(Modifier.height(6.dp))
                            val reviews = state.reviewChanges()
                            if (reviews.isEmpty()) Text(tr("No pending drafts. Edit a value on step 3 first."), color = pal.textMuted, style = MaterialTheme.typography.bodySmall)
                            reviews.forEach { r ->
                                Column(Modifier.padding(vertical = 4.dp)) {
                                    Text(tr("${r.displayName} (${r.slot}) · ${r.modeLabel}"), color = pal.text, style = MaterialTheme.typography.titleMedium)
                                    Text(r.summary, color = if (r.valid) pal.accentAlt else pal.accent, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            ActionButton("SAVE CHANGES", { state.saveChanges() }, modifier = Modifier.fillMaxWidth(), accent = pal.accent, filled = true, enabled = state.canSave)
                        }
                        else -> {
                            ExportCard(state, onShareExport, onOpenExport)
                            Spacer(Modifier.height(10.dp))
                            StorageCard(state, pes13)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton("Back", { if (step > 0) step -= 1 }, modifier = Modifier.weight(1f), accent = pal.textMuted, compact = true, enabled = step > 0)
            ActionButton("Next", { if (step < 4) step += 1 }, modifier = Modifier.weight(1f), accent = pal.accent, compact = true, enabled = step < 4)
        }
        if (!folder) Footer(state, pes13, appGame) else Pes13BottomBar(pes13)
    }
}

private object CareerCatalogUi {
    fun pes13Rows(pes13: Pes13State): List<String> =
        pes13.layout?.saves?.values?.map { it.header.summary() } ?: emptyList()
}

// ------------------------------------------------------------------ variant 6: terminal

@Composable
private fun TerminalShell(
    state: BudgetState, pes13: Pes13State, appGame: AppGame, pal: AppTheme,
    onSelectGame: (AppGame) -> Unit, onImport: () -> Unit, onExport: () -> Unit,
    onImportFolder: () -> Unit, onExportFolder: () -> Unit,
    onShareExport: () -> Unit, onOpenExport: () -> Unit, onGithub: () -> Unit
) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    val folder = appGame.isFolderWorkspace
    val mono = FontFamily.Monospace
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text(tr("TYPHON://SAVE_EDITOR"), style = MaterialTheme.typography.titleLarge.copy(fontFamily = mono, fontWeight = FontWeight.Bold), color = pal.accent)
        Text(tr("user@device:~$ session --game=${appGame.label.replace(" ", "")} --status=${statusText(state, pes13, folder)}"), style = MaterialTheme.typography.labelSmall.copy(fontFamily = mono), color = pal.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (option in AppGame.entries) {
                val sel = option == appGame
                Text(
                    tr("[${option.label}]"),
                    modifier = Modifier.testTag("variant_game_${option.name}").clickable { onSelectGame(option) }.padding(vertical = 4.dp),
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = mono),
                    color = if (sel) pal.accentAlt else pal.textMuted
                )
            }
            Spacer(Modifier.weight(1f))
            Text(tr("[github]"), modifier = Modifier.clickable { onGithub() }.padding(vertical = 4.dp), style = MaterialTheme.typography.labelSmall.copy(fontFamily = mono), color = pal.textFaint)
        }
        ImportExportRow(folder, state, pes13, pal, onImport, onExport, onImportFolder, onExportFolder, filled = false)
        Spacer(Modifier.height(6.dp))
        Text(
            tr(if (folder) "\$ ls KONAMI/" else "\$ ./edit --fields"),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = mono), color = pal.textFaint
        )
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf("01_CAREER", "02_FINANCE", "03_OUTPUT").forEachIndexed { i, label ->
                Text(
                    if (i == page) "> $label" else "  $label",
                    modifier = Modifier.testTag("variant_tab_$i").clickable { page = i }.padding(vertical = 4.dp),
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = mono, fontSize = 10.sp),
                    color = if (i == page) pal.accent else pal.textMuted
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(tr("-").repeat(64), style = MaterialTheme.typography.labelSmall.copy(fontFamily = mono), color = pal.border, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Box(Modifier.weight(1f)) {
            if (folder) FolderContent(pes13, onImportFolder, onExportFolder)
            else NativePage(page, state, pes13, onShareExport, onOpenExport)
        }
        Footer(state, pes13, appGame)
    }
}

// ------------------------------------------------------------------ variant 7: magazine

@Composable
private fun MagazineShell(
    state: BudgetState, pes13: Pes13State, appGame: AppGame, pal: AppTheme,
    onSelectGame: (AppGame) -> Unit, onImport: () -> Unit, onExport: () -> Unit,
    onImportFolder: () -> Unit, onExportFolder: () -> Unit,
    onShareExport: () -> Unit, onOpenExport: () -> Unit
) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    val folder = appGame.isFolderWorkspace
    Column(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxWidth().height(132.dp)
                .background(Brush.linearGradient(listOf(Color(0xFF1D3557), Color(0xFFE4572E)))),
            contentAlignment = Alignment.BottomStart
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(Color.White.copy(alpha = 0.07f), radius = 150.dp.toPx(), center = Offset(size.width - 40f, 40f))
                drawCircle(Color.White.copy(alpha = 0.06f), radius = 100.dp.toPx(), center = Offset(60f, size.height))
            }
            Column(Modifier.padding(16.dp)) {
                Text(tr("MATCHDAY"), style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Black, fontSize = 34.sp, letterSpacing = 3.sp), color = Color.White)
                Text(tr("THE SAVE EDITOR ISSUE · ${appGame.label}"), style = MaterialTheme.typography.labelLarge, color = Color(0xFFFFE9D6))
            }
            Text(
                tr("SPECIAL\nEDITION"),
                modifier = Modifier.align(Alignment.TopEnd).padding(14.dp),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, textAlign = TextAlign.End),
                color = Color(0xFFFFE9D6)
            )
        }
        Column(Modifier.padding(horizontal = 14.dp).padding(top = 10.dp).weight(1f)) {
            GameSwitch(appGame, onSelectGame, pill = true)
            Spacer(Modifier.height(8.dp))
            ImportExportRow(folder, state, pes13, pal, onImport, onExport, onImportFolder, onExportFolder, filled = true)
            Spacer(Modifier.height(8.dp))
            TabStrip(if (folder) listOf("FOLDER", "FOLDER", "FOLDER") else listOf("COVER STORY", "MONEY", "BACK PAGE"), page, { page = it }, pal.accentAlt)
            Spacer(Modifier.height(8.dp))
            Box(Modifier.weight(1f)) {
                if (folder) FolderContent(pes13, onImportFolder, onExportFolder)
                else NativePage(page, state, pes13, onShareExport, onOpenExport)
            }
            Footer(state, pes13, appGame)
        }
    }
}

// ------------------------------------------------------------------ variant 8: split console

@Composable
private fun SplitShell(
    state: BudgetState, pes13: Pes13State, appGame: AppGame, pal: AppTheme,
    onSelectGame: (AppGame) -> Unit, onImport: () -> Unit, onExport: () -> Unit,
    onImportFolder: () -> Unit, onExportFolder: () -> Unit,
    onShareExport: () -> Unit, onOpenExport: () -> Unit
) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    val folder = appGame.isFolderWorkspace
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("SPLIT CONSOLE"), style = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold), color = pal.accent)
            Spacer(Modifier.width(8.dp))
            Text(tr("/ ${appGame.label}"), style = MaterialTheme.typography.labelLarge, color = pal.accentAlt)
        }
        Spacer(Modifier.height(6.dp))
        GameSwitch(appGame, onSelectGame, pill = false)
        Spacer(Modifier.height(6.dp))
        ImportExportRow(folder, state, pes13, pal, onImport, onExport, onImportFolder, onExportFolder, filled = false)
        Spacer(Modifier.height(8.dp))
        // Master list: careers or PES 2013 slots on the left/top.
        if (!folder && state.isLoaded) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (cs in state.careers) {
                    val sel = cs.id == state.activeCareer?.id
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                            .background(if (sel) pal.accent.copy(alpha = 0.22f) else pal.panel)
                            .border(1.dp, if (sel) pal.accent else pal.border, RoundedCornerShape(8.dp))
                            .clickable { state.setActiveCareer(cs.id) }.padding(8.dp)
                    ) {
                        Column {
                            Text(cs.slot, style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace), color = if (sel) pal.accent else pal.text, maxLines = 1)
                            Text(cs.displayName, style = MaterialTheme.typography.labelSmall, color = pal.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (cs.isMasterLeague) "ML" else "BAL", style = MaterialTheme.typography.labelSmall, color = pal.accentAlt)
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        TabStrip(if (folder) listOf("FOLDER", "FILES", "INFO") else listOf("FINANCE", "CAREERS", "OUTPUT"), page, { page = it }, pal.accent, outlined = true)
        Spacer(Modifier.height(8.dp))
        Box(Modifier.weight(1f)) {
            if (folder) FolderContent(pes13, onImportFolder, onExportFolder)
            else when (page) {
                1 -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    CareerManagerCard(state)
                }
                2 -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    ExportCard(state, onShareExport, onOpenExport)
                    Spacer(Modifier.height(10.dp))
                    StorageCard(state, pes13)
                }
                else -> {
                    val active = state.activeCareer
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                        if (!state.isLoaded) KickoffCard(state, Modifier.fillMaxWidth()) else {
                            val showMl = active == null || active.isMasterLeague
                            val showBal = active == null || !active.isMasterLeague
                            if (showMl) {
                                TransferCard(state, Modifier.fillMaxWidth())
                                Spacer(Modifier.height(10.dp))
                                if (state.layout.showSalary) SalaryCard(state, Modifier.fillMaxWidth()) else SalaryNoticeCard(state, Modifier.fillMaxWidth())
                                Spacer(Modifier.height(10.dp))
                            }
                            if (showBal) FocusCard(state, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
        Footer(state, pes13, appGame)
    }
}

// ------------------------------------------------------------------ variant 9: retro scoreboard

@Composable
private fun ScoreboardShell(
    state: BudgetState, pes13: Pes13State, appGame: AppGame, pal: AppTheme,
    onSelectGame: (AppGame) -> Unit, onImport: () -> Unit, onExport: () -> Unit,
    onImportFolder: () -> Unit, onExportFolder: () -> Unit,
    onShareExport: () -> Unit, onOpenExport: () -> Unit
) {
    var page by rememberSaveable { mutableIntStateOf(1) }
    val folder = appGame.isFolderWorkspace
    val mono = FontFamily.Monospace
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(pal.panel)
                .border(2.dp, pal.accent, RoundedCornerShape(12.dp)).padding(12.dp)
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("HOME"), style = MaterialTheme.typography.labelLarge.copy(fontFamily = mono), color = pal.accentAlt)
                    Spacer(Modifier.weight(1f))
                    Text(tr("88:88"), style = MaterialTheme.typography.labelLarge.copy(fontFamily = mono, fontSize = 16.sp), color = pal.accent)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    statusText(state, pes13, folder),
                    style = MaterialTheme.typography.headlineLarge.copy(fontFamily = mono, fontWeight = FontWeight.Black, fontSize = 30.sp, letterSpacing = 4.sp),
                    color = pal.accent
                )
                Text(tr("TYPHON SCOREBOARD · ${appGame.label}"), style = MaterialTheme.typography.labelSmall.copy(fontFamily = mono), color = pal.textMuted)
            }
        }
        Spacer(Modifier.height(8.dp))
        GameSwitch(appGame, onSelectGame, pill = false)
        Spacer(Modifier.height(6.dp))
        ImportExportRow(folder, state, pes13, pal, onImport, onExport, onImportFolder, onExportFolder, filled = true)
        Spacer(Modifier.height(8.dp))
        TabStrip(if (folder) listOf("PERIOD 1", "PERIOD 2", "PERIOD 3") else listOf("LINE-UP", "SCORE", "RESULTS"), page, { page = it }, pal.accent, outlined = true)
        Spacer(Modifier.height(8.dp))
        Box(Modifier.weight(1f)) {
            if (folder) FolderContent(pes13, onImportFolder, onExportFolder)
            else NativePage(page, state, pes13, onShareExport, onOpenExport)
        }
        Footer(state, pes13, appGame)
    }
}

// ------------------------------------------------------------------ variant 10: card deck

@Composable
private fun DeckShell(
    state: BudgetState, pes13: Pes13State, appGame: AppGame, pal: AppTheme,
    onSelectGame: (AppGame) -> Unit, onImport: () -> Unit, onExport: () -> Unit,
    onImportFolder: () -> Unit, onExportFolder: () -> Unit,
    onShareExport: () -> Unit, onOpenExport: () -> Unit
) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    val folder = appGame.isFolderWorkspace
    val labels = if (folder) listOf("FOLDER DECK", "FILES DECK", "EXPORT DECK") else listOf("SETUP DECK", "TRANSFER DECK", "SALARY DECK", "OUTPUT DECK")
    val last = labels.lastIndex
    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("DECK"), style = MaterialTheme.typography.headlineLarge.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Black), color = pal.accent)
            Spacer(Modifier.width(8.dp))
            Text(tr("CARD ${page + 1}/${labels.size} · ${labels[page]}"), style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = pal.accentAlt)
            Spacer(Modifier.weight(1f))
            Text(appGame.label, style = MaterialTheme.typography.labelLarge, color = pal.textMuted)
        }
        Spacer(Modifier.height(6.dp))
        GameSwitch(appGame, onSelectGame, pill = true)
        Spacer(Modifier.height(6.dp))
        ImportExportRow(folder, state, pes13, pal, onImport, onExport, onImportFolder, onExportFolder, filled = false)
        Spacer(Modifier.height(8.dp))
        Box(Modifier.weight(1f)) {
            if (folder) FolderContent(pes13, onImportFolder, onExportFolder)
            else when (page) {
                0 -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    if (!state.isLoaded) KickoffCard(state, Modifier.fillMaxWidth()) else CareerManagerCard(state)
                }
                1 -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    TransferCard(state, Modifier.fillMaxWidth())
                }
                2 -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    if (state.layout.showSalary) SalaryCard(state, Modifier.fillMaxWidth()) else SalaryNoticeCard(state, Modifier.fillMaxWidth())
                    Spacer(Modifier.height(10.dp))
                    FocusCard(state, Modifier.fillMaxWidth())
                }
                else -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    ExportCard(state, onShareExport, onOpenExport)
                    Spacer(Modifier.height(10.dp))
                    StorageCard(state, pes13)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Text(tr("◀ PREV"), modifier = Modifier.testTag("variant_prev").clickable { if (page > 0) page -= 1 }.padding(10.dp), style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace), color = if (page > 0) pal.accent else pal.textFaint)
            repeat(labels.size) { i ->
                Box(Modifier.padding(horizontal = 3.dp).size(if (i == page) 10.dp else 7.dp).clip(CircleShape).background(if (i == page) pal.accent else pal.border))
            }
            Text(tr("NEXT ▶"), modifier = Modifier.testTag("variant_next").clickable { if (page < last) page += 1 }.padding(10.dp), style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace), color = if (page < last) pal.accent else pal.textFaint)
        }
        Footer(state, pes13, appGame)
    }
}

// ------------------------------------------------------------------ shared overlays

@Composable
private fun VariantOverlays(
    state: BudgetState,
    pes13: Pes13State,
    pal: AppTheme,
    onImport: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    state.busy?.let { label ->
        Box(Modifier.fillMaxSize().background(pal.background.copy(alpha = 0.85f)), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = pal.accent, strokeWidth = 2.dp)
                Spacer(Modifier.height(12.dp))
                Text(tr(label.uppercase()), style = MaterialTheme.typography.labelLarge, color = pal.text)
            }
        }
    }
    pes13.busy?.let { label ->
        Box(Modifier.fillMaxSize().background(pal.background.copy(alpha = 0.85f)), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = pal.accent, strokeWidth = 2.dp)
                Spacer(Modifier.height(12.dp))
                Text(tr(label.uppercase()), style = MaterialTheme.typography.labelLarge, color = pal.text)
            }
        }
    }
    (state.lastError ?: pes13.lastError)?.let { error ->
        val clear = {
            state.clearError()
            pes13.clearError()
        }
        AlertDialog(
            onDismissRequest = clear,
            title = { Text(tr("Could not complete that action"), color = pal.text) },
            text = { Text(error, color = pal.textMuted) },
            confirmButton = { TextButton(onClick = clear) { Text(tr("OK"), color = pal.accent) } },
            containerColor = pal.panel
        )
    }
    if (state.confirmImport) {
        AlertDialog(
            onDismissRequest = { state.confirmImport = false },
            title = { Text(tr("Replace the loaded save?"), color = pal.text) },
            text = { Text(tr("The loaded save has changes that are not exported. Importing another save discards them."), color = pal.textMuted) },
            confirmButton = {
                TextButton(onClick = { state.confirmImport = false; onImport() }) { Text(tr("IMPORT"), color = pal.accent) }
            },
            dismissButton = { TextButton(onClick = { state.confirmImport = false }) { Text(tr("CANCEL"), color = pal.textMuted) } },
            containerColor = pal.panel
        )
    }
    if (state.updateDialog) {
        val result = state.updateResult
        val release = when (result) {
            is UpdateChecker.Result.Available -> result.release
            is UpdateChecker.Result.UpToDate -> result.release
            else -> null
        }
        AlertDialog(
            onDismissRequest = { state.updateDialog = false },
            title = { Text(tr("Check for updates"), color = pal.text) },
            text = {
                val text = when (result) {
                    null -> "No answer from GitHub."
                    is UpdateChecker.Result.Available ->
                        "An update is available. GitHub release ${result.release.name}. This app is ${result.installed}." +
                            (result.release.integrityProblem?.let {
                                " The APK file cannot be verified: $it Open the release page."
                            } ?: "")
                    is UpdateChecker.Result.UpToDate -> "You are up to date. GitHub release ${result.release.name}. This app is ${result.installed}."
                    is UpdateChecker.Result.NoRelease -> "GitHub has no published release yet. This app is ${result.installed}."
                    is UpdateChecker.Result.Failed -> "The update check failed: ${result.reason} This app is ${result.installed}."
                }
                Text(text, color = pal.textMuted)
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (release?.apkUrl != null) {
                        TextButton(onClick = {
                            state.updateDialog = false
                            onOpenUrl(release.apkUrl)
                        }) { Text(tr("GET APK"), color = pal.accent) }
                    }
                    if (release != null) {
                        TextButton(onClick = {
                            state.updateDialog = false
                            onOpenUrl(release.pageUrl)
                        }) { Text(tr("RELEASE PAGE"), color = pal.accent) }
                    }
                    TextButton(onClick = { state.updateDialog = false }) { Text(tr("CLOSE"), color = pal.textMuted) }
                }
            },
            containerColor = pal.panel
        )
    }
    if (state.collisionName != null) {
        val existing = state.collisionName
        AlertDialog(
            onDismissRequest = { state.cancelDelivery() },
            title = { Text(tr("The file already exists"), color = pal.text) },
            text = { Text(tr("The folder you picked already holds $existing. Overwrite it, or save the new file as ${state.collisionRename ?: "a new name"}?"), color = pal.textMuted) },
            confirmButton = { TextButton(onClick = { state.confirmOverwrite() }) { Text(tr("OVERWRITE"), color = pal.accent) } },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (state.collisionRename != null) TextButton(onClick = { state.confirmRename() }) { Text(tr("RENAME"), color = pal.accentAlt) }
                    TextButton(onClick = { state.cancelDelivery() }) { Text(tr("CANCEL"), color = pal.textMuted) }
                }
            },
            containerColor = pal.panel
        )
    }
}
