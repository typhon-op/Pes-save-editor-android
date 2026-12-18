package com.typhon.peseditor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.typhon.peseditor.pes13.Pes13Attributes
import com.typhon.peseditor.pes13.Pes13Format
import com.typhon.peseditor.pes13.Pes13Kind
import com.typhon.peseditor.pes13.Pes13Layout
import com.typhon.peseditor.pes13.Pes13Save
import com.typhon.peseditor.save.Pes13Currency

/**
 * The PES 2013 workspace.
 *
 * It edits a folder, not a ZIP: the file table shows every file of the imported KONAMI folder,
 * including the ones the editor keeps unchanged, and the export writes the complete structure
 * back. The cards use the same theme and the same panel style as the 2017 and 2018 workspaces.
 *
 * PES 2013 has its own currency rules: EUR, USD and GBP show the same number, and JPY shows the
 * Euro-reference value × 100. The save holds no currency field, so the state starts as
 * "Unknown currency" until the user picks one.
 */
@Composable
fun Pes13Content(
    state: Pes13State,
    onImportFolder: () -> Unit,
    onExportFolder: () -> Unit,
    portrait: Boolean
) {
    FolderCard(state)
    Spacer(Modifier.height(10.dp))
    CurrencyCard13(state)
    if (state.lastError == null && state.layout == null) {
        return
    }
    Spacer(Modifier.height(10.dp))
    Pes13CareerManagerCard(state)
    Spacer(Modifier.height(10.dp))
    FilesCard(state.layout)
    val active = state.activeSave
    if (active != null) {
        Spacer(Modifier.height(10.dp))
        if (active.kind == Pes13Kind.MASTER_LEAGUE) MasterLeagueCard(state) else LegendCard(state)
    }
    if (state.exportResult != null || state.exportNote != null) {
        Spacer(Modifier.height(10.dp))
        ExportCard13(state)
    }
}

@Composable
private fun FolderCard(state: Pes13State) {
    val pal = LocalPalette.current
    GlassPanel(Modifier.fillMaxWidth(), accent = pal.accent, glow = state.isLoaded) {
        SectionHeader(
            "PES 2013 Android folder",
            "Documents/KONAMI · Pro Evolution Soccer 2013/save",
            pal.accent,
            icon = FootballIcon.FOLDER
        )
        Spacer(Modifier.height(8.dp))
        LText(
            "Use Import folder and Export folder above. Typhon works on a copy and never " +
                "overwrites your original files. The exported folder must be copied back to " +
                "Documents/KONAMI so the game finds it.",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )
        state.exportDestination?.let { destination ->
            Spacer(Modifier.height(4.dp))
            LText(
                "Last export destination: $destination",
                style = MaterialTheme.typography.labelSmall,
                color = pal.textMuted
            )
        }
        Spacer(Modifier.height(8.dp))
        LText(
            if (state.sourceLabel != null) {
                "Loaded: ${state.sourceLabel}" + (state.layout?.let { " · " + it.summary() } ?: "")
            } else {
                "Ready for kickoff — import your KONAMI save folder to start."
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (state.isLoaded) pal.text else pal.textFaint,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        state.backupText?.let {
            LText(it, style = MaterialTheme.typography.labelSmall, color = pal.textFaint)
        }
    }
}

/**
 * The PES 2013 currency card. It shows the currency in effect and its source, and offers the four
 * PES 2013 currencies. The factors are PES 2013's own and are not the 2017/2018 factors.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CurrencyCard13(state: Pes13State) {
    val pal = LocalPalette.current
    GlassPanel(Modifier.fillMaxWidth(), accent = pal.accentAlt, glow = false) {
        SectionHeader(
            "PES 2013 currency",
            "Euro reference · PES 2013 rules only",
            pal.accentAlt,
            icon = FootballIcon.WAGE
        )
        Spacer(Modifier.height(8.dp))
        LText(
            "Currency: ${state.currencyLabel}",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = pal.text
        )
        Spacer(Modifier.height(2.dp))
        LText(
            if (state.currencyKnown) {
                "${state.currency.multiplierLabel} of the Euro value · ${state.currencySourceLabel}"
            } else {
                "Unknown currency · ${state.currencySourceLabel}"
            },
            style = MaterialTheme.typography.labelSmall,
            color = pal.textMuted
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (option in Pes13Currency.choices) {
                Chip(
                    text = "${option.symbol} ${option.code}",
                    onClick = { state.selectCurrency(option) },
                    accent = if (option == state.currency) pal.accent else pal.textMuted,
                    selected = option == state.currency
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        LText(
            "Your choice is saved for PES 2013 and used next time.",
            style = MaterialTheme.typography.labelSmall,
            color = pal.textFaint
        )
    }
}

@Composable
private fun FilesCard(layout: Pes13Layout?) {
    val pal = LocalPalette.current
    val rows = layout?.rows ?: return
    GlassPanel(Modifier.fillMaxWidth(), accent = pal.accentAlt, glow = false) {
        SectionHeader("Files", "${rows.size} file(s), structure kept", pal.accentAlt, icon = FootballIcon.NOTES)
        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxWidth().heightIn(max = 230.dp).verticalScroll(rememberScrollState())) {
            for (row in rows) {
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        LText(
                            row.path,
                            style = MaterialTheme.typography.labelSmall,
                            color = pal.text,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        LText(
                            "${row.size} bytes",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                            color = pal.textFaint,
                            maxLines = 1
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    LText(
                        (row.kind?.label ?: "Kept") + " · " + row.status,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                        color = if (row.kind != null) pal.accent else pal.textMuted
                    )
                }
            }
        }
    }
}

/** How one Euro-reference value reads in the current PES 2013 currency. */
private fun shownText(state: Pes13State, reference: Long?): String {
    if (reference == null) return "—"
    if (!state.currencyKnown) return number(reference) + " (Euro value)"
    val displayed = state.shown(reference) ?: return "cannot be shown exactly"
    return "${state.currency.symbol}${number(displayed)}"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MasterLeagueCard(state: Pes13State) {
    val pal = LocalPalette.current
    val save = state.activeSave?.takeIf { it.kind == Pes13Kind.MASTER_LEAGUE }
    if (save == null) {
        GlassPanel(Modifier.fillMaxWidth(), accent = pal.textMuted, glow = false) {
            SectionHeader("Master League", "Select a Master League career", pal.textMuted, icon = FootballIcon.PITCH)
            Spacer(Modifier.height(6.dp))
            LText(
                "Import a KONAMI folder that holds ML01.bin or ML02.bin, then select the career " +
                    "in the Career Manager.",
                style = MaterialTheme.typography.bodySmall,
                color = pal.textMuted
            )
        }
        return
    }
    GlassPanel(Modifier.fillMaxWidth(), accent = pal.accent, glow = state.hasChanges) {
        SectionHeader("Master League", save.header.summary(), pal.accent, icon = FootballIcon.PITCH)
        Spacer(Modifier.height(8.dp))
        GpSection(state, save, pal.accent)
        Spacer(Modifier.height(10.dp))

        val club = save.clubValue
        // The word is a stored unit value; one game value is 100 stored units.
        val clubReference = club?.takeIf { it % Pes13Format.MONEY_SCALE == 0L }
            ?.div(Pes13Format.MONEY_SCALE)
        LText(
            "CLUB VALUE",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = pal.textMuted
        )
        Spacer(Modifier.height(4.dp))
        if (club == null) {
            LText(
                "The club value is not readable in this save, so it is not offered.",
                style = MaterialTheme.typography.bodySmall,
                color = pal.textMuted
            )
        } else {
            LText(
                "In the game: ${shownText(state, clubReference)}",
                style = MaterialTheme.typography.bodySmall,
                color = pal.text
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                P13Input(
                    label = if (state.currencyKnown) {
                        "New club value (${state.currency.code})"
                    } else {
                        "New club value (Euro value)"
                    },
                    value = state.clubDraft,
                    enabled = false,
                    accent = pal.accent,
                    modifier = Modifier.weight(1f),
                    fieldModifier = Modifier.testTag("p13_club_value_input"),
                    onChange = {}
                )
            }
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ActionButton("+1K", { state.addToClub(1_000L) }, accent = pal.accent, compact = true, enabled = state.isLoaded && state.busy == null, modifier = Modifier.testTag("p13_club_1k"))
                ActionButton("+1M", { state.addToClub(1_000_000L) }, accent = pal.accent, compact = true, enabled = state.isLoaded && state.busy == null, modifier = Modifier.testTag("p13_club_1m"))
                ActionButton("+10M", { state.addToClub(10_000_000L) }, accent = pal.accent, compact = true, enabled = state.isLoaded && state.busy == null, modifier = Modifier.testTag("p13_club_10m"))
                ActionButton("+100M", { state.addToClub(100_000_000L) }, accent = pal.accent, compact = true, enabled = state.isLoaded && state.busy == null, modifier = Modifier.testTag("p13_club_100m"))
                ActionButton("MAX", { state.addToClub(null) }, accent = pal.accent, compact = true, enabled = state.isLoaded && state.busy == null, modifier = Modifier.testTag("p13_club_max"))
            }
            Spacer(Modifier.height(4.dp))
            LText(
                if (state.currencyKnown) {
                    "Use the buttons to change the club value."
                } else {
                    "Unknown currency: the club value is the Euro value."
                },
                style = MaterialTheme.typography.labelSmall,
                color = pal.textFaint
            )
            Spacer(Modifier.height(8.dp))
            val path = state.activePath
            if (path != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ActionButton(
                        "APPLY CLUB VALUE",
                        { state.saveChanges() },
                        accent = pal.accent,
                        compact = true,
                        filled = true,
                        enabled = state.isLoaded && state.busy == null,
                        icon = FootballIcon.SAVE
                    )
                    ActionButton(
                        "UNDO CLUB",
                        {
                            if (state.activeDraftPending) state.undoCareerDrafts(path)
                            else state.undoCareerLast(path)
                        },
                        accent = pal.textMuted,
                        compact = true,
                        enabled = state.activeDraftPending || state.canUndo
                    )
                    ActionButton(
                        "REVERT CLUB",
                        { state.revertCareer(path) },
                        accent = pal.textMuted,
                        compact = true,
                        enabled = state.activeClubApplied || state.activeDraftPending
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LegendCard(state: Pes13State) {
    val pal = LocalPalette.current
    val save = state.activeSave?.takeIf { it.kind == Pes13Kind.BECOME_A_LEGEND }
    if (save == null) {
        GlassPanel(Modifier.fillMaxWidth(), accent = pal.textMuted, glow = false) {
            SectionHeader(
                "Become a Legend", "Select a Become a Legend career",
                pal.textMuted, icon = FootballIcon.TRANSFER
            )
            Spacer(Modifier.height(6.dp))
            LText(
                "Import a KONAMI folder that holds BL01.bin or BL02.bin, then select the career " +
                    "in the Career Manager.",
                style = MaterialTheme.typography.bodySmall,
                color = pal.textMuted
            )
        }
        return
    }
    GlassPanel(Modifier.fillMaxWidth(), accent = pal.accentAlt, glow = state.hasChanges) {
        SectionHeader(
            "Become a Legend", save.header.summary(),
            pal.accentAlt, icon = FootballIcon.TRANSFER
        )
        Spacer(Modifier.height(6.dp))
        GpSection(state, save, pal.accentAlt)
        Spacer(Modifier.height(10.dp))
        val block = save.abilityBlock
        if (block == null) {
            LText(
                "The player block at 0x%X does not have the verified shape in this save, " +
                    "so no ability is offered.".format(Pes13Format.ABILITY_BASE),
                style = MaterialTheme.typography.bodySmall,
                color = pal.textMuted
            )
            return@GlassPanel
        }
        LText(
            "Set the player's values. Range 1 to 99.",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )
        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
            for ((ability, value) in save.abilities()) {
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    LText(
                        ability.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.text,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    LText(
                        number(value.toLong()),
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.textMuted,
                        modifier = Modifier.width(34.dp)
                    )
                    P13Input(
                        label = "",
                        value = state.abilityDrafts[ability.index] ?: "",
                        enabled = false,
                        accent = pal.accentAlt,
                        modifier = Modifier.width(72.dp),
                        placeholder = value.toString(),
                        fieldModifier = Modifier.testTag("p13_ability_${ability.index}"),
                        onChange = {}
                    )
                    Spacer(Modifier.width(4.dp))
                    ActionButton(
                        "+10",
                        { state.addTenToAbility(ability.index) },
                        accent = pal.accentAlt,
                        compact = true,
                        enabled = state.isLoaded && state.busy == null
                    )
                    Spacer(Modifier.width(4.dp))
                    ActionButton(
                        "MAX",
                        { state.maxAbility(ability.index) },
                        accent = pal.accentAlt,
                        compact = true,
                        enabled = state.isLoaded && state.busy == null,
                        modifier = Modifier.testTag("p13_ability_max_${ability.index}")
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        val path = state.activePath
        if (path != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ActionButton(
                    "APPLY PLAYER VALUES",
                    { state.saveChanges() },
                    accent = pal.accentAlt,
                    compact = true,
                    filled = true,
                    enabled = state.isLoaded && state.busy == null,
                    icon = FootballIcon.SAVE
                )
                ActionButton(
                    "UNDO PLAYER",
                    {
                        if (state.activeDraftPending) state.undoCareerDrafts(path)
                        else state.undoCareerLast(path)
                    },
                    accent = pal.textMuted,
                    compact = true,
                    enabled = state.activeDraftPending || state.canUndo
                )
                ActionButton(
                    "REVERT PLAYER",
                    { state.revertCareer(path) },
                    accent = pal.textMuted,
                    compact = true,
                    enabled = state.activeAbilitiesApplied || state.activeDraftPending
                )
            }
        }
    }
}

/**
 * GP Points editor for one active career. Master League and Became a Legend use their own save
 * files and their own drafts, so a change in one mode never touches the other mode.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GpSection(state: Pes13State, save: Pes13Save, accent: Color) {
    val pal = LocalPalette.current
    val path = state.activePath ?: return
    val original = save.gp
    val current = state.activeGp
    LText(
        "GP POINTS",
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
        color = pal.textMuted
    )
    Spacer(Modifier.height(4.dp))
    if (original == null || current == null) {
        LText(
            "The GP field at 0x%X is not valid in this save, so it is not offered."
                .format(Pes13Format.GP_OFFSET),
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )
        return
    }
    val draft = state.gpDraft.trim()
    val parsed = draft.toLongOrNull()
    val validDraft = draft.isEmpty() || (parsed != null && parsed in 0..Pes13Format.MAX_GP)
    LText(
        "Original GP: ${number(original)} · Current GP: ${number(current)}",
        style = MaterialTheme.typography.bodySmall,
        color = pal.text
    )
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
        P13Input(
            label = "New GP (0 to ${number(Pes13Format.MAX_GP)})",
            value = state.gpDraft,
            enabled = false,
            accent = accent,
            modifier = Modifier.weight(1f),
            fieldModifier = Modifier.testTag("p13_gp_input"),
            onChange = {}
        )
    }
    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ActionButton("+1K", { state.addToGp(1_000L) }, accent = accent, compact = true, enabled = state.isLoaded && state.busy == null, modifier = Modifier.testTag("p13_gp_1k"))
        ActionButton("+1M", { state.addToGp(1_000_000L) }, accent = accent, compact = true, enabled = state.isLoaded && state.busy == null, modifier = Modifier.testTag("p13_gp_1m"))
        ActionButton("+10M", { state.addToGp(10_000_000L) }, accent = accent, compact = true, enabled = state.isLoaded && state.busy == null, modifier = Modifier.testTag("p13_gp_10m"))
        ActionButton("MAX", { state.addToGp(null) }, accent = accent, compact = true, enabled = state.isLoaded && state.busy == null, modifier = Modifier.testTag("p13_gp_max"))
    }
    Spacer(Modifier.height(4.dp))
    LText(
        when {
            draft.isEmpty() && current != original -> "Modified in the working copy: ${number(current)} (original ${number(original)})."
            draft.isEmpty() -> "Unchanged."
            !validDraft -> "Invalid GP: enter a whole number from 0 to ${number(Pes13Format.MAX_GP)}."
            parsed == current -> "Draft matches the working copy. Not modified."
            else -> "Modified: ${number(current)} → ${number(parsed!!)} (not applied yet)."
        },
        style = MaterialTheme.typography.labelSmall,
        color = if (!validDraft) pal.accentAlt else pal.textMuted
    )
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ActionButton(
            "APPLY GP",
            { state.saveChanges() },
            accent = accent,
            compact = true,
            filled = true,
            enabled = state.isLoaded && state.busy == null,
            icon = FootballIcon.SAVE
        )
        ActionButton(
            "UNDO GP",
            {
                if (state.activeDraftPending) state.undoCareerDrafts(path) else state.undoCareerLast(path)
            },
            accent = pal.textMuted,
            compact = true,
            enabled = state.activeDraftPending || state.canUndo
        )
        ActionButton(
            "REVERT GP",
            { state.revertCareer(path) },
            accent = pal.textMuted,
            compact = true,
            enabled = state.activeGpApplied || state.activeDraftPending
        )
    }
}

@Composable
private fun ExportCard13(state: Pes13State) {
    val pal = LocalPalette.current
    val result = state.exportResult
    GlassPanel(Modifier.fillMaxWidth(), accent = pal.accent, glow = result?.ok == true) {
        SectionHeader(
            if (result?.ok == true && state.reimportIssues.isEmpty()) "Export verified" else "Export result",
            state.exportNote,
            if (result?.ok == true) pal.accent else pal.textMuted,
            icon = FootballIcon.EXPORT
        )
        Spacer(Modifier.height(8.dp))
        LText(
            "Files: ${result?.files ?: 0} · changed: ${result?.changedFiles ?: 0} · " +
                "bytes: ${result?.bytes ?: 0}",
            style = MaterialTheme.typography.bodySmall,
            color = pal.text
        )
        state.exportDestination?.let { destination ->
            LText(
                "Destination: $destination",
                style = MaterialTheme.typography.bodySmall,
                color = pal.textMuted
            )
        }
        LText(
            "Folder SHA-256: ${result?.folderSha256 ?: "—"}",
            style = MaterialTheme.typography.labelSmall,
            color = pal.textFaint,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        LText(
            "Re-import check: " + if (state.reimportIssues.isEmpty()) "passed" else "${state.reimportIssues.size} problem(s)",
            style = MaterialTheme.typography.bodySmall,
            color = if (state.reimportIssues.isEmpty()) pal.accent else pal.textMuted
        )
        for (issue in (result?.issues ?: emptyList()) + state.reimportIssues) {
            LText("• $issue", style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
        }
    }
}

/** The bottom action dock of the PES 2013 workspace. */
@Composable
fun Pes13BottomBar(state: Pes13State) {
    val pal = LocalPalette.current
    val status = state.banner ?: when {
        !state.isLoaded -> "Ready for kickoff — import your KONAMI save folder to start."
        state.draftsPending -> "Drafts are not applied. Press SAVE CHANGES."
        state.hasChanges -> "Changes are in the working copy. Export the folder to write them."
        else -> "Edit a value, then press SAVE CHANGES."
    }
    Column(Modifier.imePadding()) {
        FrostedDock {
            LText(
                status,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.exportResult?.ok == true) pal.accent else pal.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(6.dp))
            ActionButton(
                "Save changes",
                { state.saveChanges() },
                modifier = Modifier.fillMaxWidth(),
                accent = pal.accent,
                enabled = state.isLoaded,
                filled = true,
                glow = state.draftsPending,
                icon = FootballIcon.SAVE
            )
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton(
                    "Undo",
                    { state.undoLast() },
                    modifier = Modifier.weight(1f),
                    accent = pal.textMuted,
                    compact = true,
                    enabled = state.canUndo,
                    icon = FootballIcon.UNDO
                )
                ActionButton(
                    "Revert all",
                    { state.revertAll() },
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

/** A small numeric field with the same look as the 2017/2018 inputs. */
@Composable
private fun P13Input(
    label: String,
    value: String,
    enabled: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    placeholder: String = "0",
    fieldModifier: Modifier = Modifier,
    onChange: (String) -> Unit
) {
    val pal = LocalPalette.current
    Column(modifier) {
        if (label.isNotEmpty()) {
            LText(
                label.uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = pal.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(pal.panelHigh)
                .border(1.dp, if (enabled) accent.copy(alpha = 0.55f) else pal.border, RoundedCornerShape(9.dp))
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (value.isEmpty()) {
                LText(
                    placeholder,
                    style = TextStyle(color = pal.textFaint, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                )
            }
            BasicTextField(
                value = value,
                onValueChange = { text -> if (enabled) onChange(text.filter { it.isDigit() }.take(18)) },
                enabled = enabled,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                textStyle = TextStyle(color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                cursorBrush = SolidColor(accent),
                modifier = Modifier.fillMaxWidth().then(fieldModifier)
            )
        }
    }
}

private fun number(value: Long): String = "%,d".format(value)
