package com.typhon.peseditor.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.typhon.peseditor.R
import com.typhon.peseditor.i18n.AppLanguage
import com.typhon.peseditor.i18n.LanguageState
import com.typhon.peseditor.i18n.tr
import com.typhon.peseditor.save.Currency
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.PesGame
import kotlinx.coroutines.delay
import kotlin.random.Random

/**
 * The whole app on one screen, in the night-match style: a stadium backdrop, a compact matchday
 * header, scoreboard finance cards and a frosted action dock.
 *
 * The layout follows the phone: cards stack in portrait and sit side by side in landscape. All
 * values live in [BudgetState], so a rotation keeps the loaded save and every draft.
 */
@Composable
fun TyphonRoot(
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
    TyphonTheme(state.theme) {
        val theme = LocalPalette.current
        // The theme sets the atmosphere; the selected game sets the accent.
        val pal = theme.copy(accent = appGame.accent)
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
        Box(Modifier.fillMaxSize().background(pal.background).testTag("variant_root_1")) {
            StadiumBackdrop()
            FloodlightGlow()
            BoxWithConstraints(
                Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                val portrait = ResponsiveLayout.stacksCards(maxWidth.value)
                Column(Modifier.fillMaxSize().imePadding()) {
                    MatchdayHeader(
                        state = state,
                        pes13 = pes13,
                        appGame = appGame,
                        portrait = portrait,
                        onSelectGame = onSelectGame,
                        onImport = {
                            if (state.hasUnsaved) state.confirmImport = true else onImport()
                        },
                        onExport = onExport,
                        onImportFolder = onImportFolder,
                        onExportFolder = onExportFolder,
                        onGithub = onGithub
                    )
                    Spacer(Modifier.height(10.dp))
                    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) scroll@{
                        if (appGame.isFolderWorkspace) {
                            Pes13Content(
                                state = pes13,
                                onImportFolder = onImportFolder,
                                onExportFolder = onExportFolder,
                                portrait = portrait
                            )
                            Spacer(Modifier.height(10.dp))
                            StorageCard(state, pes13)
                            return@scroll
                        }
                        // The Master League cards are part of the screen for both games, before
                        // and after a save is loaded. Their values stay empty until a real save
                        // was read, and every input and action stays disabled until then.
                        val layout = state.layout
                        if (!state.isLoaded) {
                            KickoffCard(state, Modifier.fillMaxWidth())
                            Spacer(Modifier.height(10.dp))
                        } else {
                            CareerManagerCard(state)
                            Spacer(Modifier.height(10.dp))
                        }
                        val activeCareer = state.activeCareer
                        val showMl = !state.isLoaded || activeCareer == null || activeCareer.isMasterLeague
                        val showBal = !state.isLoaded || activeCareer == null || !activeCareer.isMasterLeague
                        if (showMl) {
                            if (portrait) {
                                TransferCard(state, Modifier.fillMaxWidth())
                                Spacer(Modifier.height(10.dp))
                                if (layout.showSalary) {
                                    SalaryCard(state, Modifier.fillMaxWidth())
                                } else {
                                    SalaryNoticeCard(state, Modifier.fillMaxWidth())
                                }
                            } else {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    TransferCard(state, Modifier.weight(1f))
                                    if (layout.showSalary) {
                                        SalaryCard(state, Modifier.weight(1f))
                                    } else {
                                        SalaryNoticeCard(state, Modifier.weight(1f))
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                        }
                        if (showBal) {
                            FocusCard(state, Modifier.fillMaxWidth())
                            Spacer(Modifier.height(10.dp))
                        }
                        AnimatedVisibility(
                            visible = state.lastExport != null,
                            enter = fadeIn(tween(220)) + expandVertically(tween(220)),
                            exit = fadeOut(tween(160)) + shrinkVertically(tween(160))
                        ) {
                            Column {
                                Spacer(Modifier.height(10.dp))
                                ExportCard(state, onShareExport, onOpenExport)
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        StorageCard(state, pes13)
                    }
                    Spacer(Modifier.height(8.dp))
                    if (appGame.isFolderWorkspace) Pes13BottomBar(pes13) else BottomBar(state)
                }
            }

            if (state.themePanel) ThemePanel(state)
            if (state.languagePanel) LanguagePanel(state)

            state.busy?.let { label ->
                Box(
                    Modifier.fillMaxSize().background(pal.background.copy(alpha = 0.82f)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = pal.accent, strokeWidth = 2.dp)
                        Spacer(Modifier.height(12.dp))
                        LText(label.uppercase(), style = MaterialTheme.typography.labelLarge, color = pal.text)
                    }
                }
            }

            state.lastError?.let { error ->
                AlertDialog(
                    onDismissRequest = { state.clearError() },
                    title = { LText("Could not complete that action", color = pal.text) },
                    text = { LText(error, color = pal.textMuted) },
                    confirmButton = {
                        TextButton(onClick = { state.clearError() }) {
                            LText("OK", color = pal.accent)
                        }
                    },
                    containerColor = pal.panel
                )
            }

            if (state.confirmImport) {
                AlertDialog(
                    onDismissRequest = { state.confirmImport = false },
                    title = { LText("Replace the loaded save?", color = pal.text) },
                    text = {
                        LText(
                            "The loaded save has changes that are not exported. Importing another " +
                                "save discards them.",
                            color = pal.textMuted
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            state.confirmImport = false
                            onImport()
                        }) { LText("IMPORT", color = pal.accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { state.confirmImport = false }) {
                            LText("CANCEL", color = pal.textMuted)
                        }
                    },
                    containerColor = pal.panel
                )
            }

            state.collisionName?.let { existing ->
                AlertDialog(
                    onDismissRequest = { state.cancelDelivery() },
                    title = { LText("The file already exists", color = pal.text) },
                    text = {
                        LText(
                            "The folder you picked already holds $existing. Overwrite it, or " +
                                "save the new file as ${state.collisionRename ?: "a new name"}?",
                            color = pal.textMuted
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = { state.confirmOverwrite() }) {
                            LText("OVERWRITE", color = pal.accent)
                        }
                    },
                    dismissButton = {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (state.collisionRename != null) {
                                TextButton(onClick = { state.confirmRename() }) {
                                    LText("RENAME", color = pal.accentAlt)
                                }
                            }
                            TextButton(onClick = { state.cancelDelivery() }) {
                                LText("CANCEL", color = pal.textMuted)
                            }
                        }
                    },
                    containerColor = pal.panel
                )
            }

            if (state.updateDialog) {
                val result = state.updateResult
                AlertDialog(
                    onDismissRequest = { state.updateDialog = false },
                    title = { LText("Check for updates", color = pal.text) },
                    text = { LText(updateMessage(result), color = pal.textMuted) },
                    confirmButton = {
                        val release = when (result) {
                            is UpdateChecker.Result.Available -> result.release
                            is UpdateChecker.Result.UpToDate -> result.release
                            else -> null
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (release?.apkUrl != null) {
                                TextButton(onClick = {
                                    state.updateDialog = false
                                    onOpenUrl(release.apkUrl)
                                }) { LText("GET APK", color = pal.accent) }
                            }
                            if (release != null) {
                                TextButton(onClick = {
                                    state.updateDialog = false
                                    onOpenUrl(release.pageUrl)
                                }) { LText("RELEASE PAGE", color = pal.accent) }
                            }
                            TextButton(onClick = { state.updateDialog = false }) {
                                LText("CLOSE", color = pal.textMuted)
                            }
                        }
                    },
                    containerColor = pal.panel
                )
            }
        }
        }
    }
}

private fun updateMessage(result: UpdateChecker.Result?): String = when (result) {
    null -> "No answer from GitHub."
    is UpdateChecker.Result.Available ->
        "An update is available. GitHub release ${result.release.name}. " +
            "This app is ${result.installed}." +
            (result.release.integrityProblem?.let {
                " The APK file cannot be verified: $it Open the release page."
            } ?: "")
    is UpdateChecker.Result.UpToDate ->
        "You are up to date. GitHub release ${result.release.name}. " +
            "This app is ${result.installed}."
    is UpdateChecker.Result.NoRelease ->
        "GitHub has no published release yet. This app is ${result.installed}."
    is UpdateChecker.Result.Failed ->
        "The update check failed: ${result.reason} This app is ${result.installed}."
}

// ------------------------------------------------------------------ matchday header

/** The colour of each status badge. Amber waits, emerald is loaded, the theme accent is pending. */
private fun statusColor(status: MatchStatus, accent: Color): Color = when (status) {
    MatchStatus.AWAITING -> Color(0xFFF5A524)
    MatchStatus.LOADED -> Color(0xFF2BE07F)
    MatchStatus.PENDING -> accent
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MatchdayHeader(
    state: BudgetState,
    pes13: Pes13State,
    appGame: AppGame,
    portrait: Boolean,
    onSelectGame: (AppGame) -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onImportFolder: () -> Unit,
    onExportFolder: () -> Unit,
    onGithub: () -> Unit
) {
    val pal = LocalPalette.current
    val folder = appGame.isFolderWorkspace
    val loaded = if (folder) pes13.isLoaded else state.isLoaded
    val unsaved = if (folder) pes13.hasUnsaved else state.hasUnsaved
    val status = TyphonStatus.of(loaded, unsaved)
    // Subtle title motion: the colour fades between the theme colours, and at random the logo
    // shrinks a little and grows back. graphicsLayer changes only the drawing, not the layout.
    val titleScale = remember { Animatable(1f) }
    var titleColorIndex by remember { mutableStateOf(0) }
    val titlePalette = listOf(pal.accent, pal.accentAlt, pal.text)
    val titleColor by animateColorAsState(
        targetValue = titlePalette[titleColorIndex % titlePalette.size],
        animationSpec = tween(durationMillis = 1400),
        label = "typhonTitleColor"
    )
    LaunchedEffect(pal.accent, pal.accentAlt, pal.text) {
        titleColorIndex = 0
        while (true) {
            delay(Random.nextLong(3500L, 6500L))
            titleColorIndex += 1
            titleScale.animateTo(0.93f, tween(durationMillis = 420))
            titleScale.animateTo(1f, tween(durationMillis = 520))
        }
    }
    // A thin glow ring just outside the GitHub button, pulsing on and off.
    val glowTransition = rememberInfiniteTransition(label = "githubGlow")
    val glowAlpha by glowTransition.animateFloat(
        initialValue = 0.08f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 850), RepeatMode.Reverse),
        label = "githubGlowAlpha"
    )
    val glowWidth by glowTransition.animateFloat(
        initialValue = 1.2f,
        targetValue = 2.8f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 850), RepeatMode.Reverse),
        label = "githubGlowWidth"
    )
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LText(
                "TYPHON",
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Black),
                color = titleColor,
                modifier = Modifier.graphicsLayer {
                    scaleX = titleScale.value
                    scaleY = titleScale.value
                }
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                LText(
                    "${appGame.label} · ${appGame.subtitle.uppercase()}",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = if (portrait) 9.sp else 10.sp,
                        letterSpacing = 0.8.sp
                    ),
                    color = pal.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                StatusBadge(status.label, statusColor(status, pal.accent))
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .size(38.dp)
                    .drawBehind {
                        drawCircle(
                            color = pal.accent.copy(alpha = glowAlpha),
                            radius = size.minDimension / 2f + glowWidth.dp.toPx() / 2f,
                            style = Stroke(width = glowWidth.dp.toPx())
                        )
                    }
                    .clip(CircleShape)
                    .border(1.dp, pal.border, CircleShape)
                    .clickable(onClick = onGithub),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_github),
                    contentDescription = tr("Open the project on GitHub"),
                    tint = pal.text,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        // The game switch is the editing context: a save of the other game is refused. PES 2013
        // is its own folder workspace, with its own detection, offsets and currency rules.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (option in AppGame.entries) {
                GameTab(
                    game = option,
                    selected = option == appGame,
                    onClick = { onSelectGame(option) }
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton(
                if (folder) "Import folder" else "Import save",
                if (folder) onImportFolder else onImport,
                modifier = Modifier.weight(1f),
                accent = pal.accent,
                filled = true,
                icon = FootballIcon.IMPORT
            )
            ActionButton(
                if (folder) "Export folder" else "Export save",
                if (folder) onExportFolder else onExport,
                modifier = Modifier.weight(1f),
                accent = pal.accent,
                                    enabled = if (folder) pes13.canExport else state.canExport,
                icon = FootballIcon.EXPORT
            )
        }
        if (!folder) {
            state.lastImportName?.let { name ->
                Spacer(Modifier.height(4.dp))
                LText(
                    "Last imported: $name" + (state.lastImportLocation?.let { " from $it" } ?: ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = pal.textMuted
                )
            }
            state.lastDestination?.let { destination ->
                Spacer(Modifier.height(2.dp))
                LText(
                    "Last export destination: $destination",
                    style = MaterialTheme.typography.labelSmall,
                    color = pal.textMuted
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Chip("THEME", { state.themePanel = true }, accent = pal.accentAlt)
            val context = LocalContext.current
            Chip(
                if (state.updateBusy) "CHECKING…" else "CHECK FOR UPDATES",
                { state.checkUpdates() },
                accent = pal.textMuted,
                enabled = !state.updateBusy
            )
            Chip(
                "LANGUAGE",
                { state.languagePanel = true },
                accent = pal.accent,
                modifier = Modifier.testTag("language_button")
            )
        }
    }
}

// -------------------------------------------------------------------------- cards

/** The empty state before a save is loaded. */
@Composable
internal fun KickoffCard(state: BudgetState, modifier: Modifier) {
    val pal = LocalPalette.current
    GlassPanel(modifier, accent = pal.accent, glow = false) {
        SectionHeader(
            "Kickoff",
            "${state.game.label} · Xbox 360 Europe",
            pal.accent,
            icon = FootballIcon.PITCH
        )
        Spacer(Modifier.height(8.dp))
        LText(
            "Ready for kickoff — import a ${state.game.label} save to unlock club finances.",
            style = MaterialTheme.typography.bodyMedium,
            color = pal.text
        )
    }
}

/**
 * The line both Master League cards show before a save is loaded. It states that nothing is
 * decoded yet, so an empty card is never mistaken for a loaded save with zero budgets.
 */
@Composable
private fun LoadHint(state: BudgetState) {
    val pal = LocalPalette.current
    val hint = state.layout.valuesHint
    if (hint.isEmpty()) return
    Spacer(Modifier.height(6.dp))
    LText(
        hint,
        style = MaterialTheme.typography.labelSmall,
        color = pal.textFaint
    )
}

/** A value in save units as the game shows it, or a clear statement that it cannot. */
private fun shownText(state: BudgetState, units: Long?): String {
    if (units == null) return "—"
    val displayed = state.currency.displayOrNull(units) ?: return "cannot be shown exactly"
    return "${state.currency.symbol}${formatMoney(displayed)}"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TransferCard(state: BudgetState, modifier: Modifier) {
    val pal = LocalPalette.current
    val current = state.original
    GlassPanel(modifier, accent = pal.accent, glow = state.canSave) {
        SectionHeader(
            "Transfer budget",
            "Your signing funds",
            pal.accent,
            icon = FootballIcon.TRANSFER
        )
        LoadHint(state)
        Spacer(Modifier.height(8.dp))
        LText(
            "Enter the transfer budget you want in the game.",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )
        Spacer(Modifier.height(8.dp))
        ValueStates(
            caption = "Game display",
            original = current?.transfer?.let { state.currency.displayOrNull(it) },
            draft = state.draftTransfer()?.let { state.currency.displayOrNull(it) },
            applied = state.applied?.transfer?.let { state.currency.displayOrNull(it) },
            accent = pal.accent
        )
        Spacer(Modifier.height(8.dp))
        CurrencyLine(state)
        Spacer(Modifier.height(8.dp))
        CurrencySelector(state)
        Spacer(Modifier.height(10.dp))
        NumberInput(
            label = "New transfer budget",
            value = state.transferDraft,
            enabled = false,
            onChange = {},
            accent = pal.accent,
            maxDigits = state.displayedMax.toString().length,
            fieldModifier = Modifier.testTag("transfer_budget_input")
        )
        Spacer(Modifier.height(6.dp))
        QuickChips(
            onChip = { state.quickFillTransfer(it) },
            accent = pal.accent,
            enabled = state.budgetsReadable
        )
        Spacer(Modifier.height(6.dp))
        LText(
            "Largest ${formatMoney(state.displayedMax)} · steps of ${formatMoney(state.displayedStep)}",
            style = MaterialTheme.typography.labelSmall,
            color = pal.textFaint
        )
        Spacer(Modifier.height(8.dp))
        ActionButton(
            "Apply Transfer Budget",
            { state.applyTransferBudget() },
            modifier = Modifier.fillMaxWidth(),
            accent = pal.accent,
            filled = true,
            compact = true,
            enabled = state.budgetsReadable && state.busy == null,
            glow = state.transferPending,
            icon = FootballIcon.SAVE
        )
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ActionButton(
                "Reset draft",
                { state.resetTransferDraft() },
                accent = pal.textMuted,
                compact = true,
                enabled = state.transferDraft.isNotEmpty() && state.busy == null,
                icon = FootballIcon.UNDO
            )
            ActionButton(
                "Undo",
                { state.undoTransferBudget() },
                accent = pal.textMuted,
                compact = true,
                enabled = state.canUndoTransfer && state.busy == null,
                icon = FootballIcon.UNDO
            )
            ActionButton(
                "Revert",
                { state.revertTransferBudget() },
                accent = pal.textMuted,
                compact = true,
                enabled = state.transferRevertable && state.busy == null,
                icon = FootballIcon.REVERT
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SalaryCard(state: BudgetState, modifier: Modifier) {
    val pal = LocalPalette.current
    val current = state.original
    GlassPanel(modifier, accent = pal.accentAlt, glow = state.canSave) {
        SectionHeader(
            "Salary budget",
            "Your wage budget",
            pal.accentAlt,
            icon = FootballIcon.WAGE
        )
        LoadHint(state)
        Spacer(Modifier.height(8.dp))
        LText(
            "Set your target salary budget. Enter the salary the game shows now and the salary " +
                "you want; Typhon works out the rest.",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )
        Spacer(Modifier.height(4.dp))
        CurrencyLine(state)
        Spacer(Modifier.height(8.dp))
        ValueStates(
            caption = "Salary cap · game display",
            original = current?.salaryCap?.let { state.currency.displayOrNull(it) },
            draft = state.draftCap()?.let { state.currency.displayOrNull(it) },
            applied = state.applied?.salaryCap?.let { state.currency.displayOrNull(it) },
            accent = pal.accentAlt
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NumberInput(
                label = "Current Salary Budget shown in Master League",
                value = state.salaryCurrentDraft,
                enabled = state.budgetsReadable && state.salaryManualInput,
                onChange = { state.salaryCurrentDraft = it },
                accent = pal.accentAlt,
                modifier = Modifier.weight(1f),
                maxDigits = state.displayedMax.toString().length,
                fieldModifier = Modifier.testTag("salary_current_input")
            )
            NumberInput(
                label = "New salary budget",
                value = state.salaryNewDraft,
                enabled = state.budgetsReadable && state.salaryManualInput,
                onChange = { state.salaryNewDraft = it },
                accent = pal.accentAlt,
                modifier = Modifier.weight(1f),
                maxDigits = state.displayedMax.toString().length,
                fieldModifier = Modifier.testTag("salary_new_input")
            )
        }
        if (!state.salaryManualInput) {
            Spacer(Modifier.height(6.dp))
            LText(
                "Manual salary editing is locked for ${state.game.label}: the game's shown-salary formula is not verified yet. Only the Transfer Budget is edited.",
                style = MaterialTheme.typography.labelSmall,
                color = pal.textFaint
            )
        }
        Spacer(Modifier.height(6.dp))
        QuickChips(
            onChip = { state.quickFillSalary(it) },
            accent = pal.accentAlt,
            enabled = state.budgetsReadable && state.salaryManualInput,
            label = "Quick-fill the new salary budget"
        )
        Spacer(Modifier.height(6.dp))
        val wages = state.wageBill()
        LText(
            if (wages != null) {
                "Wage bill implied: ${formatMoney(wages)}"
            } else {
                "Enter the current in-game value to see the wage bill."
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (wages != null) pal.textMuted else pal.textFaint
        )
        Spacer(Modifier.height(8.dp))
        ActionButton(
            "Apply Salary Budget",
            { state.applySalaryBudget() },
            modifier = Modifier.fillMaxWidth(),
            accent = pal.accentAlt,
            filled = true,
            compact = true,
            enabled = state.budgetsReadable && state.salarySupported && state.salaryManualInput && state.busy == null,
            glow = state.salaryPending,
            icon = FootballIcon.SAVE
        )
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ActionButton(
                "Reset drafts",
                { state.resetSalaryDraft() },
                accent = pal.textMuted,
                compact = true,
                enabled = (state.salaryCurrentDraft.isNotEmpty() || state.salaryNewDraft.isNotEmpty()) && state.busy == null,
                icon = FootballIcon.UNDO
            )
            ActionButton(
                "Undo",
                { state.undoSalaryBudget() },
                accent = pal.textMuted,
                compact = true,
                enabled = state.canUndoSalary && state.busy == null,
                icon = FootballIcon.UNDO
            )
            ActionButton(
                "Revert",
                { state.revertSalaryBudget() },
                accent = pal.textMuted,
                compact = true,
                enabled = state.salaryRevertable && state.busy == null,
                icon = FootballIcon.REVERT
            )
        }
    }
}

/** Shown where the salary card would be when the game's salary cap is not verified. */
@Composable
internal fun SalaryNoticeCard(state: BudgetState, modifier: Modifier) {
    val pal = LocalPalette.current
    GlassPanel(modifier, accent = pal.textMuted, glow = false) {
        SectionHeader(
            "Salary budget",
            "Not offered for ${state.game.label}",
            pal.textMuted,
            icon = FootballIcon.WAGE
        )
        Spacer(Modifier.height(8.dp))
        LText(
            "The salary budget of ${state.game.label} was not located in the supplied saves, so " +
                "the editor does not write it. A wrong salary cap would show a wrong value in the " +
                "game. Transfer budget and focus points stay editable.",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )
        Spacer(Modifier.height(6.dp))
        LText(
            "Needed: one more ${state.game.label} save from the same career with the same squad " +
                "and a salary budget the game shows, or a save where only the board's salary cap " +
                "changed.",
            style = MaterialTheme.typography.labelSmall,
            color = pal.textFaint
        )
    }
}

// ------------------------------------------------------------------ focus points

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FocusCard(state: BudgetState, modifier: Modifier) {
    val pal = LocalPalette.current
    GlassPanel(modifier, accent = pal.accentAlt, glow = state.canSave) {
        SectionHeader(
            "Become a Legend focus points",
            "Points left to spend",
            pal.accentAlt,
            icon = FootballIcon.SAVE
        )
        Spacer(Modifier.height(8.dp))
        LText(
            "Set the focus points you want to have left to spend. The training areas and the " +
                "rest of the player stay as they are.",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )
        Spacer(Modifier.height(8.dp))
        ValueStates(
            caption = "Focus points",
            original = state.balOriginal?.toLong(),
            draft = state.draftFocus()?.toLong(),
            applied = state.balApplied?.toLong(),
            accent = pal.accentAlt
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
            NumberInput(
                label = "New focus points",
                value = state.balDraft,
                enabled = state.focusReadable,
                onChange = { state.balDraft = it },
                readOnly = true,
                accent = pal.accentAlt,
                modifier = Modifier.weight(1f),
                fieldModifier = Modifier.testTag("focus_points_input")
            )
            ActionButton(
                "Max",
                { state.maxFocusDraft() },
                accent = pal.accentAlt,
                compact = true,
                enabled = state.focusReadable && state.busy == null,
                modifier = Modifier.testTag("focus_points_max")
            )
        }
        Spacer(Modifier.height(8.dp))
        ActionButton(
            "Apply Focus Points",
            { state.applyFocusPoints() },
            modifier = Modifier.fillMaxWidth().testTag("focus_points_apply"),
            accent = pal.accentAlt,
            filled = true,
            compact = true,
            enabled = state.focusReadable && state.busy == null,
            glow = state.draftFocus() != null &&
                state.draftFocus() != (state.balApplied ?: state.balOriginal),
            icon = FootballIcon.SAVE
        )
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ActionButton(
                "Reset draft",
                { state.undoFocusDraft() },
                accent = pal.textMuted,
                compact = true,
                enabled = state.focusReadable && state.busy == null,
                icon = FootballIcon.UNDO
            )
            ActionButton(
                "Undo",
                { state.undoFocusPoints() },
                accent = pal.textMuted,
                compact = true,
                enabled = state.canUndoFocus && state.busy == null,
                icon = FootballIcon.UNDO
            )
            ActionButton(
                "Revert",
                { state.revertFocusPoints() },
                accent = pal.textMuted,
                compact = true,
                enabled = state.focusRevertable && state.busy == null,
                icon = FootballIcon.REVERT
            )
        }
        Spacer(Modifier.height(6.dp))
        LText(
            when {
                state.focusReadable ->
                    "Valid range 0 to ${state.focusMax}. Spent in the seven training areas: " +
                        "${state.balAllocated ?: 0}."
                state.balPkg != null -> "The focus points block was not recognised in this save."
                else -> "Import a ${state.game.label} Become a Legend save to edit focus points."
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (state.focusReadable) pal.textMuted else pal.textFaint
        )
    }
}

// ------------------------------------------------------------------- stored files

@Composable
internal fun StorageCard(state: BudgetState, pes13: Pes13State) {
    val pal = LocalPalette.current
    GlassPanel(Modifier.fillMaxWidth(), accent = pal.textMuted, glow = false) {
        SectionHeader(
            "Stored files",
            "Private copies kept by the editor",
            pal.textMuted,
            icon = FootballIcon.FOLDER
        )
        Spacer(Modifier.height(8.dp))
        pes13.backupText?.let { backup ->
            LText(backup, style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
            Spacer(Modifier.height(6.dp))
        }
        LText(
            "The editor keeps an original copy of each imported save, and the working session. " +
                "Cleanup removes the old copies. The active save and the newest copy are always kept.",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )
        Spacer(Modifier.height(8.dp))
        LText(
            if (state.storageSnapshots == 0 && state.storageBytes == 0L) {
                "No stored files yet."
            } else {
                "${state.storageSnapshots} original(s) · ${sizeText(state.storageBytes)} used"
            },
            style = MaterialTheme.typography.labelSmall,
            color = pal.textFaint
        )
        state.storageNote?.let { note ->
            Spacer(Modifier.height(4.dp))
            LText(note, style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
        }
        Spacer(Modifier.height(8.dp))
        ActionButton(
            "Free up space",
            { state.cleanUpStorage() },
            accent = pal.accent,
            compact = true,
            enabled = !state.storageBusy
        )
    }
}

/**
 * The proof that an export finished: the exact name, folder, size and SHA-256 of the file that
 * was read back from the storage the user picked, with the two actions the user needs next.
 */
@Composable
internal fun ExportCard(state: BudgetState, onShare: () -> Unit, onOpen: () -> Unit) {
    val summary = state.lastExport ?: return
    val pal = LocalPalette.current
    GlassPanel(Modifier.fillMaxWidth(), accent = pal.accent, glow = true) {
        SectionHeader(
            "Export completed successfully",
            "ZIP file ready",
            pal.accent,
            icon = FootballIcon.EXPORT
        )
        Spacer(Modifier.height(8.dp))
        LText(
            "File: ${summary.fileName}",
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
            color = pal.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        LText(
            "Location: ${summary.folder}/",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )
        LText(
            "Size: ${sizeText(summary.size)}",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )
        LText(
            "SHA-256: ${summary.sha256}",
            style = MaterialTheme.typography.labelSmall,
            color = pal.textFaint,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ActionButton("Share", onShare, accent = pal.accent, compact = true, filled = true)
            ActionButton("Open", onOpen, accent = pal.accent, compact = true)
            ActionButton("Hide", { state.dismissExport() }, accent = pal.textMuted, compact = true)
        }
    }
}

/**
 * The currency line both Master League cards show: the selected currency with its symbol and its
 * factor, then where the choice came from. It is never presented as detected unless the save
 * proved it.
 */
@Composable
internal fun CurrencyLine(state: BudgetState) {
    val pal = LocalPalette.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(pal.accent.copy(alpha = 0.12f))
                .border(1.dp, pal.accent.copy(alpha = 0.45f), RoundedCornerShape(50))
                .padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            LText(
                currencyBadgeText(state.currency),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = pal.text,
                maxLines = 1
            )
        }
        Spacer(Modifier.width(8.dp))
        LText(
            state.currencySourceLabel,
            style = MaterialTheme.typography.labelSmall,
            color = pal.textMuted,
            maxLines = 2
        )
    }
    Spacer(Modifier.height(2.dp))
    LText(
        "Currency: ${state.currencyLabel}",
        style = MaterialTheme.typography.labelSmall,
        color = pal.textFaint
    )
}

/** The five currencies the game can display. The factor is fixed, never a live rate. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CurrencySelector(state: BudgetState) {
    val pal = LocalPalette.current
    Column {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            for (option in Currency.choices) {
                Chip(
                    text = "${option.symbol} ${option.code}",
                    onClick = { state.selectCurrency(option) },
                    accent = if (option == state.currency) pal.accent else pal.textMuted,
                    selected = option == state.currency
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        LText(
            "Your choice is saved for this game and used next time.",
            style = MaterialTheme.typography.labelSmall,
            color = pal.textFaint
        )
    }
}

private fun sizeText(bytes: Long): String = when {
    bytes >= 1_048_576L -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1_048_576.0)
    bytes >= 1_024L -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1_024.0)
    else -> "$bytes bytes"
}

// ---------------------------------------------------------------------- bottom dock

@Composable
internal fun BottomBar(state: BudgetState) {
    val pal = LocalPalette.current
    val status = state.banner ?: when {
        !state.isLoaded -> "Ready for kickoff — import a ${state.game.label} save to unlock club finances."
        state.modified -> "Changes are in memory. Export to write the file."
        state.budgetsReadable || state.focusReadable -> "Edit a value, then press SAVE CHANGES."
        else -> "The editable block was not recognised in this save."
    }
    Column(Modifier.imePadding()) {
        FrostedDock {
            LText(
                status,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.lastExport != null) pal.accent else pal.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(6.dp))
            ActionButton(
                "Save changes",
                { state.saveChanges() },
                modifier = Modifier.fillMaxWidth(),
                accent = pal.accent,
                enabled = state.canSave,
                filled = true,
                glow = state.draftsDirty || state.canSave,
                icon = FootballIcon.SAVE
            )
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton(
                    "Undo",
                    { state.undoDrafts() },
                    modifier = Modifier.weight(1f),
                    accent = pal.textMuted,
                    compact = true,
                    enabled = state.draftsDirty,
                    icon = FootballIcon.UNDO
                )
                ActionButton(
                    "Revert all",
                    { state.revert() },
                    modifier = Modifier.weight(1f),
                    accent = pal.textMuted,
                    compact = true,
                    enabled = state.isLoaded && state.hasUnsaved,
                    icon = FootballIcon.REVERT
                )
            }
        }
    }
}

// -------------------------------------------------------------------- theme panel

@Composable
private fun ThemePanel(state: BudgetState) {
    val pal = LocalPalette.current
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(pal.background.copy(alpha = 0.7f))
                .clickable { state.themePanel = false }
        )
        GlassPanel(
            Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
                .widthIn(max = 340.dp)
                .heightIn(max = 400.dp)
                .verticalScroll(rememberScrollState()),
            accent = pal.accent,
            glow = true
        ) {
            SectionHeader(
                "Colour theme",
                "Tap a theme to preview it",
                pal.accent,
                icon = FootballIcon.THEME
            )
            Spacer(Modifier.height(10.dp))
            // Two themes per row, so all six are visible without a long scroll.
            for (pair in Themes.all.chunked(2)) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for (theme in pair) {
                        ThemeSwatch(
                            theme = theme,
                            selected = theme.id == state.theme.id,
                            onClick = { state.selectTheme(theme) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(8.dp))
            LText(
                "Pitch Emerald is the default. Your choice is saved and used next time.",
                style = MaterialTheme.typography.labelSmall,
                color = pal.textFaint
            )
        }
    }
}

// ------------------------------------------------------------------ language panel

@Composable
private fun LanguagePanel(state: BudgetState) {
    val pal = LocalPalette.current
    val context = LocalContext.current
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(pal.background.copy(alpha = 0.7f))
                .clickable { state.languagePanel = false }
        )
        GlassPanel(
            Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
                .widthIn(max = 340.dp)
                .heightIn(max = 440.dp)
                .verticalScroll(rememberScrollState()),
            accent = pal.accent,
            glow = true
        ) {
            SectionHeader(
                "Language",
                "Choose the language of the app",
                pal.accent,
                icon = FootballIcon.NOTES
            )
            Spacer(Modifier.height(10.dp))
            for (language in AppLanguage.entries) {
                LanguageOption(
                    language = language,
                    selected = language == LanguageState.language,
                    onClick = {
                        LanguageState.set(language)
                        LanguageState.save(context)
                    }
                )
                Spacer(Modifier.height(6.dp))
            }
            Spacer(Modifier.height(4.dp))
            LText(
                "Your language choice is saved and used next time.",
                style = MaterialTheme.typography.labelSmall,
                color = pal.textFaint
            )
        }
    }
}

@Composable
private fun LanguageOption(
    language: AppLanguage,
    selected: Boolean,
    onClick: () -> Unit
) {
    val pal = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) pal.accent.copy(alpha = 0.18f) else pal.panelHigh)
            .border(
                1.dp,
                if (selected) pal.accent else pal.border,
                RoundedCornerShape(9.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp)
            .testTag("language_option_${language.code}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            language.nativeName,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = if (selected) pal.accent else pal.text
        )
        Spacer(Modifier.weight(1f))
        if (selected) {
            LText(
                "SELECTED",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = pal.accent
            )
        }
    }
}

// ----------------------------------------------------------------------- controls

@Composable
private fun NumberInput(
    label: String,
    value: String,
    enabled: Boolean,
    onChange: (String) -> Unit,
    accent: Color,
    modifier: Modifier = Modifier,
    maxDigits: Int = 9,
    readOnly: Boolean = false,
    fieldModifier: Modifier = Modifier
) {
    val pal = LocalPalette.current
    Column(modifier) {
        LText(
            label.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = pal.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(5.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(pal.panelHigh)
                .border(
                    1.dp,
                    if (enabled) accent.copy(alpha = 0.55f) else pal.border,
                    RoundedCornerShape(9.dp)
                )
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (value.isEmpty()) {
                LText(
                    "0",
                    style = TextStyle(color = pal.textFaint, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                )
            }
            BasicTextField(
                value = value,
                onValueChange = { text ->
                    if (enabled && !readOnly) onChange(text.filter { it.isDigit() }.take(maxDigits))
                },
                enabled = enabled && !readOnly,
                readOnly = readOnly,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                textStyle = TextStyle(color = pal.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
                cursorBrush = SolidColor(accent),
                modifier = Modifier.fillMaxWidth().then(fieldModifier)
            )
        }
    }
}

/** The quick-fill chips: they change the draft only, never the save and never APPLIED. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickChips(
    onChip: (Long?) -> Unit,
    accent: Color,
    enabled: Boolean,
    label: String = "Quick-fill the transfer draft"
) {
    val pal = LocalPalette.current
    Column {
        LText(
            label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
            color = pal.textFaint
        )
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (chip in QuickFill.chips) {
                Chip(
                    text = chip.label,
                    onClick = { onChip(chip.amount) },
                    accent = accent,
                    enabled = enabled
                )
            }
        }
    }
}

@Composable
private fun ValueStates(
    caption: String?,
    original: Long?,
    draft: Long?,
    applied: Long?,
    accent: Color
) {
    val pal = LocalPalette.current
    Column {
        if (!caption.isNullOrBlank()) {
            LText(
                caption.uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = pal.textMuted
            )
            Spacer(Modifier.height(5.dp))
        }
        // Each value gets its own full-width line so a long number is always shown in full.
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            StateValueRow("Original", original, pal.textMuted)
            StateValueRow("Draft", draft, accent)
            StateValueRow("Applied", applied, pal.text)
        }
    }
}

@Composable
private fun StateValueRow(label: String, value: Long?, color: Color) {
    val pal = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .testTag("value_row_${label.lowercase()}")
            .clip(RoundedCornerShape(9.dp))
            .background(pal.panelHigh.copy(alpha = 0.55f))
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LText(
            label.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
            color = pal.textFaint,
            maxLines = 1,
            modifier = Modifier.width(ValueMetrics.LABEL_DP.dp)
        )
        AnimatedValueText(
            text = value?.let { formatMoney(it) } ?: "—",
            color = color,
            style = NumberStyle.copy(fontSize = ValueMetrics.ROW_FONT_SP.sp),
            modifier = Modifier.weight(1f)
        )
    }
}

private fun formatMoney(value: Long): String = "%,d".format(value)
