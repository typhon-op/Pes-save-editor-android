package com.typhon.peseditor.ui

import com.typhon.peseditor.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The Career Manager for the PES 2017 / PES 2018 workspace.
 *
 * It lists every active career of the loaded backup with its stable slot ID, a selection
 * checkbox, the bulk controls and the review of pending changes. `.bak` packages are never
 * listed: the catalog drops them at import.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CareerManagerCard(state: BudgetState) {
    val pal = LocalPalette.current
    val careers = state.careers
    if (careers.isEmpty()) return
    val activeId = state.activeCareer?.id
    GlassPanel(Modifier.fillMaxWidth(), accent = pal.accent, glow = false) {
        SectionHeader(
            "Career manager",
            "${careers.size} active career(s) · ${state.selectedCount} selected",
            pal.accent,
            icon = FootballIcon.PITCH
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Chip(
                "ALL ML", { state.selectAllMasterLeague() }, accent = pal.accent, selected = false,
                modifier = Modifier.semantics { contentDescription = tr("Select all Master League careers") }
            )
            Chip(
                "ALL BAL", { state.selectAllBecomeALegend() }, accent = pal.accentAlt, selected = false,
                modifier = Modifier.semantics { contentDescription = tr("Select all Become a Legend careers") }
            )
            Chip(
                "ALL", { state.selectAllCareers() }, accent = pal.accent, selected = false,
                modifier = Modifier.semantics { contentDescription = tr("Select all careers") }
            )
            Chip(
                "CLEAR SELECTION", { state.clearCareerSelection() }, accent = pal.textMuted, selected = false,
                modifier = Modifier.semantics { contentDescription = tr("Clear career selection") }
            )
        }
        Spacer(Modifier.height(8.dp))

        for (cs in careers) {
            val active = cs.id == activeId
            val status = buildString {
                append(cs.modeLabel)
                append(" · ")
                append(cs.slot)
                if (cs.club.isNotBlank()) {
                    append(" · ")
                    append(cs.club)
                }
            }
            val marks = buildList {
                if (cs.applied) add("Applied")
                if (state.careerHasDraft(cs)) add("Draft pending")
                if (cs.error != null) add("Error")
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (active) pal.accent.copy(alpha = 0.08f) else pal.panelHigh.copy(alpha = 0.45f))
                    .border(
                        1.dp,
                        if (active) pal.accent.copy(alpha = 0.7f) else pal.border.copy(alpha = 0.5f),
                        RoundedCornerShape(10.dp)
                    )
                    .padding(horizontal = 9.dp, vertical = 8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val selectLabel = buildString {
                        append("Select ")
                        append(cs.displayName)
                        append(", ")
                        append(cs.modeLabel)
                        append(", slot ")
                        append(cs.slot)
                        if (cs.club.isNotBlank()) {
                            append(", club ")
                            append(cs.club)
                        }
                    }
                    Box(
                        Modifier
                            .size(48.dp)
                            .toggleable(
                                value = cs.selected,
                                role = Role.Checkbox,
                                onValueChange = { checked -> state.setSelected(cs.id, checked) }
                            )
                            .semantics {
                                contentDescription = tr(selectLabel)
                                stateDescription = if (cs.selected) "Selected" else "Not selected"
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier
                                .size(22.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (cs.selected) pal.accent.copy(alpha = 0.22f) else pal.panel)
                                .border(
                                    1.dp,
                                    if (cs.selected) pal.accent else pal.border,
                                    RoundedCornerShape(6.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (cs.selected) {
                                LText(
                                    "✓",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    color = pal.accent
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(2.dp))
                    Column(
                        Modifier
                            .weight(1f)
                            .clickable(
                                role = Role.Button,
                                onClickLabel = "Edit ${cs.displayName}"
                            ) { state.setActiveCareer(cs.id) }
                    ) {
                        LText(
                            cs.displayName,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                            color = pal.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        LText(
                            status,
                            style = MaterialTheme.typography.labelSmall,
                            color = pal.textMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (marks.isNotEmpty()) {
                            LText(
                                marks.joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                color = if (cs.error != null) pal.accentAlt else pal.accent,
                                maxLines = 1,
                                modifier = Modifier.semantics {
                                    contentDescription = tr("Career status: " + marks.joinToString(", "))
                                }
                            )
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    ActionButton(
                        if (active) "EDITING" else "EDIT",
                        { state.setActiveCareer(cs.id) },
                        accent = pal.accent,
                        compact = true,
                        enabled = !active,
                        filled = active
                    )
                }
                cs.error?.let { message ->
                    Spacer(Modifier.height(4.dp))
                    LText(
                        message,
                        style = MaterialTheme.typography.labelSmall,
                        color = pal.accentAlt
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ActionButton(
                        "UNDO DRAFT",
                        { state.undoCareerDrafts(cs.id) },
                        accent = pal.textMuted,
                        compact = true,
                        enabled = state.careerHasDraft(cs)
                    )
                    ActionButton(
                        "REVERT CAREER",
                        { state.revertCareer(cs.id) },
                        accent = pal.textMuted,
                        compact = true,
                        enabled = cs.applied || state.careerHasDraft(cs) || cs.error != null
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        LText(
            "PENDING CHANGES IN THE SELECTED CAREERS",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = pal.textMuted
        )
        Spacer(Modifier.height(4.dp))
        val review = state.reviewChanges()
        if (review.isEmpty()) {
            LText(
                if (state.selectedCount == 0) {
                    "No career is selected. Tick at least one career to apply changes."
                } else {
                    "No pending changes. Edit a value, then press SAVE CHANGES."
                },
                style = MaterialTheme.typography.bodySmall,
                color = pal.textFaint
            )
        } else {
            for (row in review) {
                LText(
                    "• ${row.displayName} (${row.slot}) · ${row.modeLabel}: ${row.summary}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (row.valid) pal.text else pal.accentAlt
                )
                Spacer(Modifier.height(2.dp))
            }
            Spacer(Modifier.height(2.dp))
            LText(
                "Review the list, then press SAVE CHANGES to apply every selected career in one " +
                    "batch. If any career fails, none of them is applied.",
                style = MaterialTheme.typography.labelSmall,
                color = pal.textFaint
            )
        }
    }
}

/**
 * The Career Manager for the PES 2013 folder workspace.
 *
 * It lists every career file of the imported folder (for example ML01.bin, ML02.bin, BL01.bin
 * and BL02.bin) with its own checkbox, active marker and per-career undo / revert actions.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Pes13CareerManagerCard(state: Pes13State) {
    val pal = LocalPalette.current
    val rows = state.careerRows()
    if (rows.isEmpty()) return
    GlassPanel(Modifier.fillMaxWidth(), accent = pal.accent, glow = false) {
        SectionHeader(
            "Career manager",
            "${rows.size} active career(s) · ${state.selectedCount} selected",
            pal.accent,
            icon = FootballIcon.FOLDER
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Chip(
                "ALL ML", { state.selectAllMasterLeague() }, accent = pal.accent, selected = false,
                modifier = Modifier.semantics { contentDescription = tr("Select all Master League careers") }
            )
            Chip(
                "ALL BAL", { state.selectAllBecomeALegend() }, accent = pal.accentAlt, selected = false,
                modifier = Modifier.semantics { contentDescription = tr("Select all Become a Legend careers") }
            )
            Chip(
                "ALL", { state.selectAllCareers() }, accent = pal.accent, selected = false,
                modifier = Modifier.semantics { contentDescription = tr("Select all careers") }
            )
            Chip(
                "CLEAR SELECTION", { state.clearCareerSelection() }, accent = pal.textMuted, selected = false,
                modifier = Modifier.semantics { contentDescription = tr("Clear career selection") }
            )
        }
        Spacer(Modifier.height(8.dp))
        for (row in rows) {
            val status = buildString {
                append(row.modeLabel)
                append(" · ")
                append(row.slot)
                if (row.club.isNotBlank()) {
                    append(" · ")
                    append(row.club)
                }
            }
            val marks = buildList {
                if (row.applied) add("Applied")
                if (row.draftPending) add("Draft pending")
                if (row.error != null) add("Error")
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (row.active) pal.accent.copy(alpha = 0.08f) else pal.panelHigh.copy(alpha = 0.45f))
                    .border(
                        1.dp,
                        if (row.active) pal.accent.copy(alpha = 0.7f) else pal.border.copy(alpha = 0.5f),
                        RoundedCornerShape(10.dp)
                    )
                    .padding(horizontal = 9.dp, vertical = 8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val selectLabel = buildString {
                        append("Select ")
                        append(row.displayName)
                        append(", ")
                        append(row.modeLabel)
                        append(", slot ")
                        append(row.slot)
                        if (row.club.isNotBlank()) {
                            append(", club ")
                            append(row.club)
                        }
                    }
                    Box(
                        Modifier
                            .size(48.dp)
                            .toggleable(
                                value = row.selected,
                                role = Role.Checkbox,
                                onValueChange = { checked -> state.setSelected(row.path, checked) }
                            )
                            .semantics {
                                contentDescription = tr(selectLabel)
                                stateDescription = if (row.selected) tr("Selected") else tr("Not selected")
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier
                                .size(22.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (row.selected) pal.accent.copy(alpha = 0.22f) else pal.panel)
                                .border(
                                    1.dp,
                                    if (row.selected) pal.accent else pal.border,
                                    RoundedCornerShape(6.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (row.selected) {
                                LText(
                                    "✓",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    color = pal.accent
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(2.dp))
                    Column(
                        Modifier
                            .weight(1f)
                            .clickable(
                                role = Role.Button,
                                onClickLabel = tr("Edit ${row.displayName}")
                            ) { state.setActive(row.path) }
                    ) {
                        LText(
                            row.displayName,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                            color = pal.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        LText(
                            status,
                            style = MaterialTheme.typography.labelSmall,
                            color = pal.textMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (marks.isNotEmpty()) {
                            LText(
                                marks.joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                color = if (row.error != null) pal.accentAlt else pal.accent,
                                maxLines = 1,
                                modifier = Modifier.semantics {
                                    contentDescription = tr("Career status: " + marks.joinToString(", "))
                                }
                            )
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    ActionButton(
                        if (row.active) "EDITING" else "EDIT",
                        { state.setActive(row.path) },
                        accent = pal.accent,
                        compact = true,
                        enabled = !row.active,
                        filled = row.active
                    )
                }
                row.pendingSummary?.let { summary ->
                    Spacer(Modifier.height(4.dp))
                    LText(
                        "Pending: $summary",
                        style = MaterialTheme.typography.labelSmall,
                        color = pal.textMuted,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                row.error?.let { message ->
                    Spacer(Modifier.height(4.dp))
                    LText(message, style = MaterialTheme.typography.labelSmall, color = pal.accentAlt)
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ActionButton(
                        "UNDO DRAFT",
                        { state.undoCareerDrafts(row.path) },
                        accent = pal.textMuted,
                        compact = true,
                        enabled = row.draftPending
                    )
                    ActionButton(
                        "UNDO LAST",
                        { state.undoCareerLast(row.path) },
                        accent = pal.textMuted,
                        compact = true,
                        enabled = row.applied
                    )
                    ActionButton(
                        "REVERT CAREER",
                        { state.revertCareer(row.path) },
                        accent = pal.textMuted,
                        compact = true,
                        enabled = row.applied || row.draftPending || row.error != null
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        LText(
            "Tick the careers to change, edit the active career, then press SAVE CHANGES. " +
                "Unselected careers stay byte-identical in the export.",
            style = MaterialTheme.typography.labelSmall,
            color = pal.textFaint
        )
    }
}
