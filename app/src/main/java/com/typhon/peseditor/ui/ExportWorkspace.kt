package com.typhon.peseditor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.typhon.peseditor.save.CareerSlot

/**
 * Export and validation page.
 *
 * Shows the active career workspace only: its rebuild → re-import → re-read verification, its
 * byte diff, its backup and its undo stack. Nothing from the other career mode is shown.
 */
@Composable
fun ExportWorkspace(state: EditorState, accent: Color, onExport: () -> Unit) {
    val slot = state.activeSlot
    Row(
        Modifier.fillMaxSize().padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(
            Modifier.weight(0.46f).fillMaxHeight().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GlassPanel(Modifier.fillMaxWidth(), accent = accent, glow = true) {
                SectionHeader(
                    "Export / validation",
                    slot?.label ?: "No career workspace active",
                    accent
                ) {
                    StatusChip(
                        when {
                            slot == null -> com.typhon.peseditor.save.FieldStatus.NOT_LOADED
                            slot.workspace.changedCount == 0 -> com.typhon.peseditor.save.FieldStatus.VERIFIED
                            else -> com.typhon.peseditor.save.FieldStatus.EDITABLE
                        },
                        accent
                    )
                }
                Spacer(Modifier.height(8.dp))
                KeyValue("Career workspace", slot?.label ?: "—")
                KeyValue("Package", slot?.pkg?.label() ?: "—")
                KeyValue("Save data", slot?.pkg?.dataPath ?: "—")
                KeyValue("Edited fields", "${slot?.workspace?.changedCount ?: 0}")
                KeyValue("Undo stack", "${slot?.workspace?.undoStack?.size ?: 0}")
                KeyValue("Last export", state.lastExported ?: "—")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NeonButton("Backup original", { state.makeBackup() }, accent = Cyber.Lime, enabled = slot != null)
                    NeonButton("Undo", { state.wsUndo() }, accent = Cyber.Magenta, enabled = slot?.workspace?.canUndo == true)
                    NeonButton("Revert all", { state.wsRevertAll() }, accent = Cyber.Magenta, enabled = (slot?.workspace?.changedCount ?: 0) > 0)
                }
                Spacer(Modifier.height(8.dp))
                NeonButton(
                    "Export and verify",
                    onExport,
                    accent = accent,
                    filled = true,
                    enabled = state.canExport
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "The file is written only after the rebuilt package has been re-imported and every " +
                        "edited field re-read from it.",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                    color = Cyber.TextFaint
                )
            }

            GlassPanel(Modifier.fillMaxWidth(), accent = accent) {
                SectionHeader("Verification result", "Re-imported and re-read", accent)
                Spacer(Modifier.height(6.dp))
                val check = slot?.exportVerification ?: state.nativeVerification
                if (check == null) {
                    Text(
                        "No export has been verified for this workspace yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Cyber.TextMuted
                    )
                } else {
                    StatusChip(
                        if (check.ok) com.typhon.peseditor.save.FieldStatus.VERIFIED
                        else com.typhon.peseditor.save.FieldStatus.UNSUPPORTED,
                        accent
                    )
                    Spacer(Modifier.height(4.dp))
                    KeyValue("Fields rewritten", "${check.changedFields}")
                    KeyValue("Bytes rewritten", "${check.changedBytes}")
                    Text(check.detail, style = MaterialTheme.typography.bodySmall, color = Cyber.TextMuted)
                    check.issues.forEach {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = Cyber.Magenta)
                    }
                }
            }

            GlassPanel(Modifier.fillMaxWidth(), accent = accent) {
                SectionHeader("Loaded workspaces", "Each career mode keeps its own state", accent)
                Spacer(Modifier.height(6.dp))
                if (state.loadedSlots.isEmpty()) {
                    Text(
                        "Import a save to fill the matching workspace. Master League and Become a Legend " +
                            "never share a table.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Cyber.TextMuted
                    )
                }
                state.loadedSlots.forEach { loaded ->
                    WorkspaceLine(state, loaded, accent)
                }
            }
        }

        Column(
            Modifier.weight(0.54f).fillMaxHeight().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GlassPanel(Modifier.fillMaxWidth(), accent = accent) {
                SectionHeader("Original vs modified", "Byte-level diff of this workspace", accent)
                Spacer(Modifier.height(6.dp))
                if (slot == null) {
                    Text(
                        "Nothing to compare: no career package is active.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Cyber.TextMuted
                    )
                    return@GlassPanel
                }
                val hunks = slot.workspace.diff()
                if (hunks.isEmpty()) {
                    Text(
                        "No differences: the working copy is byte-identical to the imported payload.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Cyber.TextMuted
                    )
                    return@GlassPanel
                }
                KeyValue("Changed field(s)", "${slot.workspace.changedCount}")
                KeyValue("Changed byte(s)", "${hunks.sumOf { it.length }}")
                Spacer(Modifier.height(4.dp))
                hunks.take(30).forEach { hunk ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Cyber.PanelHigh.copy(alpha = 0.5f))
                            .padding(6.dp)
                    ) {
                        Text(
                            hunk.label + " · 0x%X · %d B".format(hunk.offset, hunk.length),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                            color = accent
                        )
                        Text(
                            "original: ${hunk.original}",
                            style = NumberStyle.copy(fontSize = 9.sp),
                            color = Cyber.TextMuted
                        )
                        Text(
                            "modified: ${hunk.modified}",
                            style = NumberStyle.copy(fontSize = 9.sp),
                            color = Cyber.Lime
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspaceLine(state: EditorState, slot: CareerSlot, accent: Color) {
    val active = state.activeSlot === slot
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) accent.copy(alpha = 0.12f) else Cyber.Panel.copy(alpha = 0.4f))
            .clickable {
                state.careerGame = slot.game
                state.activateCareer(slot.id)
                state.screen = Screen.MASTER_LEAGUE
            }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            slot.label,
            style = MaterialTheme.typography.bodySmall,
            color = if (active) accent else Cyber.Text,
            modifier = Modifier.weight(1f)
        )
        Text(
            "${slot.workspace.changedCount} edited",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
            color = Cyber.TextFaint
        )
    }
}
