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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.typhon.peseditor.pes13.Pes13Attributes
import com.typhon.peseditor.pes13.Pes13Format
import com.typhon.peseditor.pes13.Pes13Layout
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
    FolderCard(state, onImportFolder, onExportFolder, portrait)
    Spacer(Modifier.height(10.dp))
    CurrencyCard13(state)
    if (state.lastError == null && state.layout == null) {
        Spacer(Modifier.height(10.dp))
        TechnicalNotesCard(NOTES_13, accent = LocalPalette.current.accentAlt)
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
    TechnicalNotesCard(NOTES_13, accent = LocalPalette.current.accentAlt)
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
            pal.accent,
            icon = FootballIcon.FOLDER
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Select your KONAMI save folder. Typhon works on a copy and never overwrites your " +
                "original files.",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ActionButton(
                "Import folder", onImport, accent = pal.accent, filled = true,
                compact = portrait, icon = FootballIcon.IMPORT
            )
            ActionButton(
                "Export folder", onExport, accent = pal.accent,
                enabled = state.canExport, compact = portrait, icon = FootballIcon.EXPORT
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "The exported folder must be copied back to Documents/KONAMI so the game finds it.",
            style = MaterialTheme.typography.labelSmall,
            color = pal.textFaint
        )
        Spacer(Modifier.height(8.dp))
        Text(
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
            Text(it, style = MaterialTheme.typography.labelSmall, color = pal.textFaint)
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
        Text(
            "Currency: ${state.currencyLabel}",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = pal.text
        )
        Spacer(Modifier.height(2.dp))
        Text(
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
        Text(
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
                        Text(
                            row.path,
                            style = MaterialTheme.typography.labelSmall,
                            color = pal.text,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "${row.size} bytes",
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

/** How one Euro-reference value reads in the current PES 2013 currency. */
private fun shownText(state: Pes13State, reference: Long?): String {
    if (reference == null) return "—"
    if (!state.currencyKnown) return number(reference) + " (Euro value)"
    val displayed = state.shown(reference) ?: return "cannot be shown exactly"
    return "${state.currency.symbol}${number(displayed)}"
}

@Composable
private fun MasterLeagueCard(state: Pes13State) {
    val pal = LocalPalette.current
    val save = state.mlSave
    if (save == null) {
        GlassPanel(Modifier.fillMaxWidth(), accent = pal.textMuted, glow = false) {
            SectionHeader("Master League", "No Master League save in this folder", pal.textMuted, icon = FootballIcon.PITCH)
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
        SectionHeader("Master League", save.header.summary(), pal.accent, icon = FootballIcon.PITCH)
        Spacer(Modifier.height(8.dp))

        val club = save.clubValue
        // The word is a stored unit value; one game value is 100 stored units.
        val clubReference = club?.takeIf { it % Pes13Format.MONEY_SCALE == 0L }
            ?.div(Pes13Format.MONEY_SCALE)
        Text(
            "CLUB VALUE",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = pal.textMuted
        )
        Spacer(Modifier.height(4.dp))
        if (club == null) {
            Text(
                "The club value is not readable in this save, so it is not offered.",
                style = MaterialTheme.typography.bodySmall,
                color = pal.textMuted
            )
        } else {
            Text(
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
                        "New club value"
                    },
                    value = state.clubDraft,
                    enabled = state.isLoaded && state.currencyKnown,
                    accent = pal.accent,
                    modifier = Modifier.weight(1f),
                    onChange = state::draftClub
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                if (state.currencyKnown) {
                    "Enter the club value you want in the game."
                } else {
                    "Select a currency above to enter the value the game shows."
                },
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
            SectionHeader(
                "Become a Legend", "No Become a Legend save in this folder",
                pal.textMuted, icon = FootballIcon.TRANSFER
            )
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
        SectionHeader(
            "Become a Legend", save.header.summary(),
            pal.accentAlt, icon = FootballIcon.TRANSFER
        )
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
            "Set the player's values. Range 1 to 99.",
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

/** Every verification detail of the PES 2013 workspace, kept in one collapsed accordion. */
private const val NOTES_13 =
    "Save layout: magic 00 00 73 F5, type byte at 0x308, declared body size at 0x30C, body " +
        "CRC-16/CCITT at 0x304 and header CRC at 0x306. The body and the header are XORed with " +
        "an LCG keystream seeded from those CRCs. On the supplied ML01.bin, BL01.bin, EDIT.bin " +
        "and OPTION.bin, decrypt then encrypt returns the exact original bytes, and an edited " +
        "save differs from the original only in the edited field and the two CRC words.\n\n" +
        "Become a Legend abilities: 23 values in a 26-byte record at 0x3402, kept in sync across " +
        "every exact copy (0x3402, 0x342E, 0x56E2, 0x570E and 0x88193A in the supplied BL01.bin). " +
        "Bit 7 of each byte is a position flag and is never changed. The same 26-byte layout " +
        "appears in EDIT.bin player records at +0x7A with stride 0xE4.\n\n" +
        "Master League club value: one signed 64-bit word at 0x1B7904, in stored units of 1/100. " +
        "The Master League player money table (1500 records of 72 bytes at 0x7207C4, stored = " +
        "game value x 100) is still parsed and verified, but it is no longer offered for editing.\n\n" +
        "Currency: a display rule chosen in this workspace, not a field of the save. PES 2013 " +
        "uses EUR 1.0x, USD 1.0x, GBP 1.0x and JPY 100.0x.\n\n" +
        "Export: the complete folder is written, read back and imported again. Every file that " +
        "was not edited must keep its exact bytes. No edited save was loaded in the PES 2013 " +
        "Android port for this build, so in-game acceptance is not claimed. The focus points, " +
        "contracts, wages and growth type are not offered: the supplied files do not prove their " +
        "offsets, and a guessed offset would damage the career."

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
                    filled = true,
                    glow = state.draftsPending,
                    icon = FootballIcon.SAVE
                )
                ActionButton(
                    "Undo",
                    { state.undoLast() },
                    accent = pal.textMuted,
                    enabled = state.canUndo,
                    icon = FootballIcon.UNDO
                )
                ActionButton(
                    "Revert",
                    { state.revertAll() },
                    accent = pal.textMuted,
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
                .height(48.dp)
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
