package com.typhon.peseditor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.typhon.peseditor.pes13.Pes13Attributes
import com.typhon.peseditor.pes13.Pes13Format
import com.typhon.peseditor.pes13.Pes13Layout

/**
 * The PES 2013 workspace.
 *
 * It edits a folder, not a ZIP: the file table shows every file of the imported KONAMI folder,
 * including the ones the editor keeps unchanged, and the export writes the complete structure
 * back. The cards use the same theme and the same panel style as the 2017 and 2018 workspaces.
 */
@Composable
fun Pes13Content(
    state: Pes13State,
    onImportFolder: () -> Unit,
    onExportFolder: () -> Unit,
    portrait: Boolean
) {
    val pal = LocalPalette.current
    FolderCard(state, onImportFolder, onExportFolder, portrait)
    if (state.lastError == null && state.layout == null) {
        Spacer(Modifier.height(10.dp))
        NotesCard()
        return
    }
    Spacer(Modifier.height(10.dp))
    FilesCard(state.layout)
    Spacer(Modifier.height(10.dp))
    MasterLeagueCard(state)
    Spacer(Modifier.height(10.dp))
    LegendCard(state)
    if (state.exportResult != null || state.exportNote != null) {
        Spacer(Modifier.height(10.dp))
        ExportCard13(state)
    }
    Spacer(Modifier.height(10.dp))
    NotesCard()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FolderCard(
    state: Pes13State,
    onImport: () -> Unit,
    onExport: () -> Unit,
    portrait: Boolean
) {
    val pal = LocalPalette.current
    GlassPanel(Modifier.fillMaxWidth(), accent = pal.accent, glow = state.isLoaded) {
        SectionHeader(
            "PES 2013 Android folder",
            "Documents/KONAMI · Pro Evolution Soccer 2013/save",
            pal.accent
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "PES 2013 on Android is the PC version. Its save is a folder, not a ZIP package. " +
                "Pick the KONAMI folder with IMPORT FOLDER; the editor keeps every file and every " +
                "subfolder, works on a copy, and never writes to the folder you picked.",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ActionButton("Import folder", onImport, accent = pal.accent, filled = true, compact = portrait)
            ActionButton("Export folder", onExport, accent = pal.accent, enabled = state.canExport, compact = portrait)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            if (state.sourceLabel != null) {
                "Loaded: ${state.sourceLabel}" + (state.layout?.let { " · " + it.summary() } ?: "")
            } else {
                "No folder loaded."
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (state.isLoaded) pal.text else pal.textFaint,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        state.backupText?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = pal.textFaint)
        }
    }
}

@Composable
private fun FilesCard(layout: Pes13Layout?) {
    val pal = LocalPalette.current
    val rows = layout?.rows ?: return
    GlassPanel(Modifier.fillMaxWidth(), accent = pal.accentAlt, glow = false) {
        SectionHeader("Files", "${rows.size} file(s), structure kept", pal.accentAlt)
        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxWidth().heightIn(max = 230.dp).verticalScroll(rememberScrollState())) {
            for (row in rows) {
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            row.path,
                            style = MaterialTheme.typography.labelSmall,
                            color = pal.text,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "${row.size} bytes · ${row.sha256.take(12)}…",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                            color = pal.textFaint,
                            maxLines = 1
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        (row.kind?.label ?: "Kept") + " · " + row.status,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                        color = if (row.kind != null) pal.accent else pal.textMuted
                    )
                }
            }
        }
    }
}

@Composable
private fun MasterLeagueCard(state: Pes13State) {
    val pal = LocalPalette.current
    val save = state.mlSave
    if (save == null) {
        GlassPanel(Modifier.fillMaxWidth(), accent = pal.textMuted, glow = false) {
            SectionHeader("Master League", "No Master League save in this folder", pal.textMuted)
            Spacer(Modifier.height(6.dp))
            Text(
                "Import a KONAMI folder that holds ML01.bin to edit the Master League values.",
                style = MaterialTheme.typography.bodySmall,
                color = pal.textMuted
            )
        }
        return
    }
    GlassPanel(Modifier.fillMaxWidth(), accent = pal.accent, glow = state.hasChanges) {
        SectionHeader("Master League", save.header.summary(), pal.accent)
        Spacer(Modifier.height(8.dp))

        val club = save.clubValue
        Text(
            "CLUB VALUE · 64-bit word at 0x%X".format(Pes13Format.CLUB_VALUE_ML),
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = pal.textMuted
        )
        Spacer(Modifier.height(4.dp))
        if (club == null) {
            Text(
                "The club value word is not readable in this save, so it is not offered.",
                style = MaterialTheme.typography.bodySmall,
                color = pal.textMuted
            )
        } else {
            Text(
                "Stored ${number(club)} · shown ${number(club / Pes13Format.MONEY_SCALE)}",
                style = MaterialTheme.typography.bodySmall,
                color = pal.text
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                P13Input(
                    label = "New club value (stored)",
                    value = state.clubDraft,
                    enabled = state.isLoaded,
                    accent = pal.accent,
                    modifier = Modifier.weight(1f),
                    onChange = state::draftClub
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "The PC editor reads and writes this word as one signed 64-bit value. Its in-game " +
                    "label is not confirmed, so change it only on a folder you can restore.",
                style = MaterialTheme.typography.labelSmall,
                color = pal.textFaint
            )
        }

        Spacer(Modifier.height(10.dp))
        val table = save.moneyTable
        Text(
            "PLAYER MONEY · 1500 records, u64 at 0x%X, stored = game value x %d".format(
                Pes13Format.MONEY_BASE, Pes13Format.MONEY_SCALE
            ),
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = pal.textMuted
        )
        Spacer(Modifier.height(4.dp))
        if (table == null) {
            Text(
                "The money table at 0x%X does not have the verified shape in this save.".format(Pes13Format.MONEY_BASE),
                style = MaterialTheme.typography.bodySmall,
                color = pal.textMuted
            )
        } else {
            Text(
                "Game values in the imported file: record 1 = ${number(table.gameValue(1))}, " +
                    "record 2 = ${number(table.gameValue(2))}.",
                style = MaterialTheme.typography.bodySmall,
                color = pal.text
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                P13Input(
                    label = "Record",
                    value = state.moneyIndexDraft,
                    enabled = state.isLoaded,
                    accent = pal.accentAlt,
                    modifier = Modifier.weight(0.5f),
                    onChange = { state.moneyIndexDraft = it.filter { c -> c.isDigit() }.take(4) }
                )
                P13Input(
                    label = "New game value",
                    value = state.moneyValueDraft,
                    enabled = state.isLoaded,
                    accent = pal.accentAlt,
                    modifier = Modifier.weight(1f),
                    onChange = { state.moneyValueDraft = it.filter { c -> c.isDigit() }.take(9) }
                )
                ActionButton("Add", state::addMoneyDraft, accent = pal.accentAlt, compact = true, enabled = state.isLoaded)
            }
            for ((record, text) in state.moneyDrafts) {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Record $record → ${number(text.toLongOrNull() ?: 0)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = pal.accentAlt,
                        modifier = Modifier.weight(1f)
                    )
                    ActionButton("Remove", { state.removeMoneyDraft(record) }, accent = pal.textMuted, compact = true)
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Evidence: on the supplied ML01.bin 1499 of 1500 records are non-zero and all 1499 " +
                    "divide by 100 with no remainder; the same bytes in BL01.bin do not divide by 100. " +
                    "The PC editor divides by 100 to show the value and multiplies by 100 to store it.",
                style = MaterialTheme.typography.labelSmall,
                color = pal.textFaint
            )
        }
    }
}

@Composable
private fun LegendCard(state: Pes13State) {
    val pal = LocalPalette.current
    val save = state.balSave
    if (save == null) {
        GlassPanel(Modifier.fillMaxWidth(), accent = pal.textMuted, glow = false) {
            SectionHeader("Become a Legend", "No Become a Legend save in this folder", pal.textMuted)
            Spacer(Modifier.height(6.dp))
            Text(
                "Import a KONAMI folder that holds BL01.bin to edit the player values.",
                style = MaterialTheme.typography.bodySmall,
                color = pal.textMuted
            )
        }
        return
    }
    GlassPanel(Modifier.fillMaxWidth(), accent = pal.accentAlt, glow = state.hasChanges) {
        SectionHeader("Become a Legend", save.header.summary(), pal.accentAlt)
        Spacer(Modifier.height(6.dp))
        val block = save.abilityBlock
        if (block == null) {
            Text(
                "The player block at 0x%X does not have the verified shape in this save, " +
                    "so no ability is offered.".format(Pes13Format.ABILITY_BASE),
                style = MaterialTheme.typography.bodySmall,
                color = pal.textMuted
            )
            return@GlassPanel
        }
        Text(
            "${Pes13Attributes.all.size} values at 0x%X, kept in sync across %d copies. " .format(
                Pes13Format.ABILITY_BASE, block.count
            ) + "Range 1 to 99. Bit 7 of each byte is a position flag and is never changed.",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )
        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
            for ((ability, value) in save.abilities()) {
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        ability.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.text,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        number(value.toLong()),
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.textMuted,
                        modifier = Modifier.width(34.dp)
                    )
                    P13Input(
                        label = "",
                        value = state.abilityDrafts[ability.index] ?: "",
                        enabled = state.isLoaded,
                        accent = pal.accentAlt,
                        modifier = Modifier.width(96.dp),
                        placeholder = value.toString(),
                        onChange = { state.draftAbility(ability.index, it) }
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "Evidence: the same 26-byte layout appears in EDIT.bin player records at +0x7A " +
                "(stride 0xE4) and at 0x3402 here, with both flag bytes and the gap byte at the same " +
                "relative positions. The supplied BL01.bin reads 85 46 76 82 81 / 77 86 86 83 / " +
                "77 81 … at 0x3402.",
            style = MaterialTheme.typography.labelSmall,
            color = pal.textFaint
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
            if (result?.ok == true) pal.accent else pal.textMuted
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Files: ${result?.files ?: 0} · changed: ${result?.changedFiles ?: 0} · " +
                "bytes: ${result?.bytes ?: 0}",
            style = MaterialTheme.typography.bodySmall,
            color = pal.text
        )
        Text(
            "Folder SHA-256: ${result?.folderSha256 ?: "—"}",
            style = MaterialTheme.typography.labelSmall,
            color = pal.textFaint,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            "Re-import check: " + if (state.reimportIssues.isEmpty()) "passed" else "${state.reimportIssues.size} problem(s)",
            style = MaterialTheme.typography.bodySmall,
            color = if (state.reimportIssues.isEmpty()) pal.accent else pal.textMuted
        )
        for (issue in (result?.issues ?: emptyList()) + state.reimportIssues) {
            Text("• $issue", style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
        }
    }
}

@Composable
private fun NotesCard() {
    val pal = LocalPalette.current
    GlassPanel(Modifier.fillMaxWidth(), accent = pal.textMuted, glow = false) {
        SectionHeader("What this workspace can and cannot prove", accent = pal.textMuted)
        Spacer(Modifier.height(8.dp))
        Text(
            "The encryption, the CRCs, the header, the ability values, the Master League money " +
                "table and the club value word were measured on the supplied KONAMI folder. " +
                "No edited save was loaded in the PES 2013 Android port, so in-game acceptance is " +
                "not claimed. The focus points, contracts, wages and growth type are not offered: " +
                "the supplied files do not prove their offsets, and a guessed offset would damage " +
                "the career.",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )
    }
}

/** The bottom actions of the PES 2013 workspace. */
@Composable
fun Pes13BottomBar(state: Pes13State) {
    val pal = LocalPalette.current
    val status = state.banner ?: when {
        !state.isLoaded -> "Import the KONAMI folder to start."
        state.draftsPending -> "Drafts are not applied. Press SAVE CHANGES."
        state.hasChanges -> "Changes are in the working copy. Export the folder to write them."
        else -> "Edit a value, then press SAVE CHANGES."
    }
    Column(Modifier.fillMaxWidth()) {
        Text(
            status,
            style = MaterialTheme.typography.bodySmall,
            color = if (state.exportResult?.ok == true) pal.accent else pal.textMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton(
                "Save changes",
                { state.saveChanges() },
                modifier = Modifier.weight(1f),
                accent = pal.accent,
                enabled = state.isLoaded,
                filled = true
            )
            ActionButton(
                "Undo",
                { state.undoLast() },
                accent = pal.textMuted,
                enabled = state.canUndo
            )
            ActionButton(
                "Revert",
                { state.revertAll() },
                accent = pal.textMuted,
                enabled = state.isLoaded && state.hasUnsaved
            )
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
    onChange: (String) -> Unit
) {
    val pal = LocalPalette.current
    Column(modifier) {
        if (label.isNotEmpty()) {
            Text(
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
                .height(44.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(pal.panelHigh)
                .border(1.dp, if (enabled) accent.copy(alpha = 0.55f) else pal.border, RoundedCornerShape(9.dp))
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (value.isEmpty()) {
                Text(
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
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

private fun number(value: Long): String = "%,d".format(value)
