package com.typhon.peseditor.ui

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.typhon.peseditor.R
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.PesGame

/**
 * The whole app on one screen. The layout follows the phone: cards stack in portrait and sit
 * side by side in landscape. All values live in [BudgetState], so a rotation keeps the loaded
 * save and every draft.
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
    val pal = LocalPalette.current
    TyphonTheme(state.theme) {
        Box(Modifier.fillMaxSize().background(pal.background)) {
            StadiumBackdrop(pal.accent)
            BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp)) {
                val portrait = maxWidth < 620.dp
                Column(Modifier.fillMaxSize()) {
                    Toolbar(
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
                    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
                        if (appGame.isFolderWorkspace) {
                            Pes13Content(
                                state = pes13,
                                onImportFolder = onImportFolder,
                                onExportFolder = onExportFolder,
                                portrait = portrait
                            )
                            Spacer(Modifier.height(10.dp))
                            StorageCard(state, pes13)
                            return@Column
                        }
                        // The Master League cards are part of the screen for both games, before
                        // and after a save is loaded. Their values stay empty until a real save
                        // was read, and every input and action stays disabled until then.
                        val layout = state.layout
                        if (portrait) {
                            TransferCard(state, Modifier.fillMaxWidth())
                            Spacer(Modifier.height(10.dp))
                            if (layout.showSalary) {
                                SalaryCard(state, Modifier.fillMaxWidth())
                            } else {
                                SalaryNoticeCard(state, Modifier.fillMaxWidth())
                            }
                            Spacer(Modifier.height(10.dp))
                            FocusCard(state, Modifier.fillMaxWidth())
                            if (state.lastExport != null) {
                                Spacer(Modifier.height(10.dp))
                                ExportCard(state, onShareExport, onOpenExport)
                            }
                            Spacer(Modifier.height(10.dp))
                            StorageCard(state, pes13)
                        } else {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                TransferCard(state, Modifier.weight(1f))
                                if (layout.showSalary) {
                                    SalaryCard(state, Modifier.weight(1f))
                                } else {
                                    SalaryNoticeCard(state, Modifier.weight(1f))
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            FocusCard(state, Modifier.fillMaxWidth())
                            if (state.lastExport != null) {
                                Spacer(Modifier.height(10.dp))
                                ExportCard(state, onShareExport, onOpenExport)
                            }
                            Spacer(Modifier.height(10.dp))
                            StorageCard(state, pes13)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    if (appGame.isFolderWorkspace) Pes13BottomBar(pes13) else BottomBar(state)
                }
            }

            if (state.themePanel) ThemePanel(state)

            state.busy?.let { label ->
                Box(
                    Modifier.fillMaxSize().background(pal.background.copy(alpha = 0.82f)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = pal.accent, strokeWidth = 2.dp)
                        Spacer(Modifier.height(12.dp))
                        Text(label.uppercase(), style = MaterialTheme.typography.labelLarge, color = pal.text)
                    }
                }
            }

            state.lastError?.let { error ->
                AlertDialog(
                    onDismissRequest = { state.clearError() },
                    title = { Text("Could not complete that action", color = pal.text) },
                    text = { Text(error, color = pal.textMuted) },
                    confirmButton = {
                        TextButton(onClick = { state.clearError() }) {
                            Text("OK", color = pal.accent)
                        }
                    },
                    containerColor = pal.panel
                )
            }

            if (state.confirmImport) {
                AlertDialog(
                    onDismissRequest = { state.confirmImport = false },
                    title = { Text("Replace the loaded save?", color = pal.text) },
                    text = {
                        Text(
                            "The loaded save has changes that are not exported. Importing another " +
                                "save discards them.",
                            color = pal.textMuted
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            state.confirmImport = false
                            onImport()
                        }) { Text("IMPORT", color = pal.accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = { state.confirmImport = false }) {
                            Text("CANCEL", color = pal.textMuted)
                        }
                    },
                    containerColor = pal.panel
                )
            }

            if (state.updateDialog) {
                val result = state.updateResult
                AlertDialog(
                    onDismissRequest = { state.updateDialog = false },
                    title = { Text("Check for updates", color = pal.text) },
                    text = { Text(updateMessage(result), color = pal.textMuted) },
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
                                }) { Text("GET APK", color = pal.accent) }
                            }
                            if (release != null) {
                                TextButton(onClick = {
                                    state.updateDialog = false
                                    onOpenUrl(release.pageUrl)
                                }) { Text("RELEASE PAGE", color = pal.accent) }
                            }
                            TextButton(onClick = { state.updateDialog = false }) {
                                Text("CLOSE", color = pal.textMuted)
                            }
                        }
                    },
                    containerColor = pal.panel
                )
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

// ------------------------------------------------------------------------ toolbar

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Toolbar(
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
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "TYPHON",
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Black),
                color = pal.accent
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "${appGame.label} · ${appGame.subtitle.uppercase()}",
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = if (portrait) 9.sp else 11.sp),
                    color = pal.textMuted,
                    maxLines = 1
                )
                val source = if (appGame.isFolderWorkspace) pes13.sourceLabel else state.sourceName
                val loaded = if (appGame.isFolderWorkspace) pes13.isLoaded else state.isLoaded
                Text(
                    source ?: if (appGame.isFolderWorkspace) "No folder imported" else "No save imported",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (loaded) pal.text else pal.textFaint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (if (appGame.isFolderWorkspace) pes13.hasUnsaved else state.modified) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(pal.accent.copy(alpha = 0.16f))
                        .border(1.dp, pal.accent.copy(alpha = 0.7f), RoundedCornerShape(50))
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                ) {
                    Text(
                        "MODIFIED",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = pal.accent
                    )
                }
                Spacer(Modifier.width(6.dp))
            }
            Box(
                Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .border(1.dp, pal.border, CircleShape)
                    .clickable(onClick = onGithub),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_github),
                    contentDescription = "Open the project on GitHub",
                    tint = pal.text,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // The game switch is the editing context: a save of the other game is refused.
            // PES 2013 is its own folder workspace, with its own detection and offsets.
            for (option in AppGame.entries) {
                ActionButton(
                    if (option == appGame) "${option.label} ✓" else option.label,
                    { onSelectGame(option) },
                    accent = if (option == appGame) pal.accent else pal.textMuted,
                    compact = portrait,
                    filled = option == appGame
                )
            }
            if (appGame.isFolderWorkspace) {
                ActionButton("Import folder", onImportFolder, accent = pal.accent, compact = portrait, filled = true)
                ActionButton(
                    "Export folder",
                    onExportFolder,
                    accent = pal.accent,
                    compact = portrait,
                    enabled = pes13.canExport
                )
            } else {
                ActionButton("Import save", onImport, accent = pal.accent, compact = portrait, filled = true)
                ActionButton(
                    "Export save",
                    onExport,
                    accent = pal.accent,
                    compact = portrait,
                    enabled = state.canExport
                )
            }
            ActionButton(
                "Theme: ${state.theme.name}",
                { state.themePanel = true },
                accent = pal.accentAlt,
                compact = portrait
            )
            ActionButton(
                if (state.updateBusy) "Checking…" else "Check for updates",
                { state.checkUpdates() },
                accent = pal.textMuted,
                compact = portrait,
                enabled = !state.updateBusy
            )
        }
    }
}

// -------------------------------------------------------------------------- cards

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
    Text(
        hint,
        style = MaterialTheme.typography.labelSmall,
        color = pal.textFaint
    )
}

@Composable
private fun TransferCard(state: BudgetState, modifier: Modifier) {
    val pal = LocalPalette.current
    val current = state.original
            GlassPanel(modifier, accent = pal.accent, glow = state.canSave) {
        SectionHeader("Transfer budget", "Stored directly in the save", pal.accent)
        LoadHint(state)
        Spacer(Modifier.height(10.dp))
        ValueStates(
            caption = null,
            original = current?.transfer,
            draft = state.draftTransfer(),
            applied = state.applied?.transfer,
            accent = pal.accent
        )
        Spacer(Modifier.height(10.dp))
        NumberInput(
            label = "New transfer budget",
            value = state.transferDraft,
            enabled = state.budgetsReadable,
            onChange = { state.transferDraft = it },
            accent = pal.accent
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Largest ${formatMoney(MlBudget.MAX)}",
            style = MaterialTheme.typography.labelSmall,
            color = pal.textFaint
        )
    }
}

@Composable
private fun SalaryCard(state: BudgetState, modifier: Modifier) {
    val pal = LocalPalette.current
    val current = state.original
            GlassPanel(modifier, accent = pal.accentAlt, glow = state.canSave) {
        SectionHeader("Salary budget", "Calculated from the salary cap", pal.accentAlt)
        LoadHint(state)
        Spacer(Modifier.height(8.dp))
        Text(
            "The game shows the salary cap minus the squad's wages. Enter the value the game " +
                "shows now, and the value you want. The editor writes the cap.",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "Currency: unknown. The save stores no reliable currency field.",
            style = MaterialTheme.typography.labelSmall,
            color = pal.textMuted
        )
        Spacer(Modifier.height(8.dp))
        ValueStates(
            caption = "Salary cap",
            original = current?.salaryCap,
            draft = state.draftCap(),
            applied = state.applied?.salaryCap,
            accent = pal.accentAlt
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NumberInput(
                label = "Current Salary Budget shown in Master League",
                value = state.salaryCurrentDraft,
                enabled = state.budgetsReadable,
                onChange = { state.salaryCurrentDraft = it },
                accent = pal.accentAlt,
                modifier = Modifier.weight(1f)
            )
            NumberInput(
                label = "New salary budget",
                value = state.salaryNewDraft,
                enabled = state.budgetsReadable,
                onChange = { state.salaryNewDraft = it },
                accent = pal.accentAlt,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(6.dp))
        val wages = state.wageBill()
        Text(
            if (wages != null) {
                "Wage bill implied: ${formatMoney(wages)}"
            } else {
                "Enter the current in-game value to see the wage bill."
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (wages != null) pal.textMuted else pal.textFaint
        )
    }
}

/** Shown where the salary card would be when the game's salary cap is not verified. */
@Composable
private fun SalaryNoticeCard(state: BudgetState, modifier: Modifier) {
    val pal = LocalPalette.current
    GlassPanel(modifier, accent = pal.textMuted, glow = false) {
        SectionHeader("Salary budget", "Not offered for ${state.game.label}", pal.textMuted)
        Spacer(Modifier.height(8.dp))
        Text(
            "The salary budget of ${state.game.label} was not located in the supplied saves, so " +
                "the editor does not write it. A wrong salary cap would show a wrong value in the " +
                "game. Transfer budget and focus points stay editable.",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Needed: one more ${state.game.label} save from the same career with the same squad " +
                "and a salary budget the game shows, or a save where only the board's salary cap " +
                "changed.",
            style = MaterialTheme.typography.labelSmall,
            color = pal.textFaint
        )
    }
}

// ------------------------------------------------------------------ focus points

@Composable
private fun FocusCard(state: BudgetState, modifier: Modifier) {
    val pal = LocalPalette.current
    GlassPanel(modifier, accent = pal.accentAlt, glow = state.canSave) {
        SectionHeader("Become Legend Focus Points", "Become a Legend · one byte in the career save", pal.accentAlt)
        Spacer(Modifier.height(8.dp))
        Text(
            "The focus points the game shows as left to spend. The editor writes this value only. " +
                "The seven training areas and the rest of the player data stay as they are.",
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
                accent = pal.accentAlt,
                modifier = Modifier.weight(1f)
            )
            ActionButton(
                "Undo",
                { state.undoFocusDraft() },
                accent = pal.textMuted,
                compact = true,
                enabled = state.focusReadable
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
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
private fun StorageCard(state: BudgetState, pes13: Pes13State) {
    val pal = LocalPalette.current
    GlassPanel(Modifier.fillMaxWidth(), accent = pal.textMuted, glow = false) {
        SectionHeader("Stored files", "Private copies kept by the editor", pal.textMuted)
        Spacer(Modifier.height(8.dp))
        pes13.backupText?.let { backup ->
            Text(backup, style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
            Spacer(Modifier.height(6.dp))
        }
        Text(
            "The editor keeps an original copy of each imported save, and the working session. " +
                "Cleanup removes the old copies. The active save and the newest copy are always kept.",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )
        Spacer(Modifier.height(8.dp))
        Text(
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
            Text(note, style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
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
 * was read back from Downloads, with the two actions the user needs next.
 */
@Composable
private fun ExportCard(state: BudgetState, onShare: () -> Unit, onOpen: () -> Unit) {
    val summary = state.lastExport ?: return
    val pal = LocalPalette.current
    GlassPanel(Modifier.fillMaxWidth(), accent = pal.accent, glow = true) {
        SectionHeader(
            "Export completed successfully",
            "The ZIP file is ready to transfer to your console",
            pal.accent
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "File: ${summary.fileName}",
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
            color = pal.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            "Location: ${summary.folder}/",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )
        Text(
            "Size: ${sizeText(summary.size)}",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )
        Text(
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

private fun sizeText(bytes: Long): String = when {
    bytes >= 1_048_576L -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1_048_576.0)
    bytes >= 1_024L -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1_024.0)
    else -> "$bytes bytes"
}

// ---------------------------------------------------------------------- bottom bar

@Composable
private fun BottomBar(state: BudgetState) {
    val pal = LocalPalette.current
    val status = state.banner ?: when {
        !state.isLoaded -> "Import a ${state.game.label} save to start."
        state.modified -> "Changes are in memory. Export to write the file."
        state.budgetsReadable || state.focusReadable -> "Edit a value, then press SAVE CHANGES."
        else -> "The editable block was not recognised in this save."
    }
    Column(Modifier.fillMaxWidth()) {
        Text(
            status,
            style = MaterialTheme.typography.bodySmall,
            color = if (state.lastExport != null) {
                pal.accent
            } else pal.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton(
                "Save changes",
                { state.saveChanges() },
                modifier = Modifier.weight(1f),
                accent = pal.accent,
                enabled = state.canSave,
                filled = true
            )
            ActionButton(
                "Revert",
                { state.revert() },
                accent = pal.textMuted,
                enabled = state.isLoaded && state.hasUnsaved
            )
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
            SectionHeader("Colour theme", "Tap a theme to preview it", pal.accent)
            Spacer(Modifier.height(10.dp))
            Themes.all.chunked(2).forEach { row ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    row.forEach { theme ->
                        ThemeSwatch(
                            theme = theme,
                            selected = theme.id == state.theme.id,
                            onClick = { state.selectTheme(theme) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Your choice is saved and used next time.",
                style = MaterialTheme.typography.labelSmall,
                color = pal.textFaint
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
    modifier: Modifier = Modifier
) {
    val pal = LocalPalette.current
    Column(modifier) {
        Text(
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
                .border(1.dp, if (enabled) accent.copy(alpha = 0.55f) else pal.border, RoundedCornerShape(9.dp))
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (value.isEmpty()) {
                Text(
                    "0",
                    style = TextStyle(color = pal.textFaint, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                )
            }
            BasicTextField(
                value = value,
                onValueChange = { text ->
                    if (enabled) onChange(text.filter { it.isDigit() }.take(9))
                },
                enabled = enabled,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                textStyle = TextStyle(color = pal.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
                cursorBrush = SolidColor(accent),
                modifier = Modifier.fillMaxWidth()
            )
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
            Text(
                caption.uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = pal.textMuted
            )
            Spacer(Modifier.height(5.dp))
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Three narrow columns cut the largest value off on a small phone, so those cards
            // show one row per value instead. Nothing is ever truncated.
            if (ValueMetrics.layoutFor(maxWidth.value) == ValueLayout.COLUMNS) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StateValue("Original", original, pal.textMuted, Modifier.weight(1f))
                    StateValue("Draft", draft, accent, Modifier.weight(1f))
                    StateValue("Applied", applied, pal.text, Modifier.weight(1f))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    StateValueRow("Original", original, pal.textMuted)
                    StateValueRow("Draft", draft, accent)
                    StateValueRow("Applied", applied, pal.text)
                }
            }
        }
    }
}

@Composable
private fun StateValue(label: String, value: Long?, color: Color, modifier: Modifier) {
    val pal = LocalPalette.current
    Column(
        modifier
            .clip(RoundedCornerShape(9.dp))
            .background(pal.panelHigh.copy(alpha = 0.55f))
            .padding(horizontal = 7.dp, vertical = 6.dp)
    ) {
        Text(
            label.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
            color = pal.textFaint,
            maxLines = 1
        )
        Text(
            value?.let { formatMoney(it) } ?: "—",
            style = NumberStyle.copy(fontSize = ValueMetrics.COLUMN_FONT_SP.sp),
            color = color,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun StateValueRow(label: String, value: Long?, color: Color) {
    val pal = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(pal.panelHigh.copy(alpha = 0.55f))
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
            color = pal.textFaint,
            maxLines = 1,
            modifier = Modifier.width(ValueMetrics.LABEL_DP.dp)
        )
        Text(
            value?.let { formatMoney(it) } ?: "—",
            style = NumberStyle.copy(fontSize = ValueMetrics.ROW_FONT_SP.sp),
            color = color,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )
    }
}

private fun formatMoney(value: Long): String = "%,d".format(value)
