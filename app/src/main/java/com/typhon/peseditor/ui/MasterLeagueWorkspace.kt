package com.typhon.peseditor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.typhon.peseditor.pes.GameProfile
import com.typhon.peseditor.save.CareerLists
import com.typhon.peseditor.save.CareerMode
import com.typhon.peseditor.save.CareerSlot
import com.typhon.peseditor.save.CareerSlotId
import com.typhon.peseditor.save.FieldKind
import com.typhon.peseditor.save.FieldRow
import com.typhon.peseditor.save.FieldStatus
import com.typhon.peseditor.save.NativeFormat
import com.typhon.peseditor.save.NativePlayer
import com.typhon.peseditor.save.NativeTeam
import com.typhon.peseditor.save.PlayerSort
import com.typhon.peseditor.save.SectionId

private enum class MlTab(val label: String) {
    CLUB("Club information"),
    FINANCE("Finances"),
    TEAMS("Team database"),
    PLAYERS("Club staff database")
}

/**
 * The Master League workspace.
 *
 * It reads the Master League slot only: a Become a Legend package can never leak into these
 * tables, and the Become a Legend page never reads this slot.
 */
@Composable
fun MasterLeagueWorkspace(state: EditorState, accent: Color, onExport: () -> Unit) {
    val game = state.careerGame
    var tab by remember { mutableStateOf(MlTab.CLUB) }
    val slot = state.slotML

    Column(
        Modifier.fillMaxSize().padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        GlassPanel(Modifier.fillMaxWidth(), accent = accent, glow = true) {
            SectionHeader(
                "Master League",
                "Club, manager, finances, teams and Master League players only",
                accent,
                trailing = {
                    StatusChip(
                        when {
                            slot == null -> FieldStatus.NOT_LOADED
                            slot.careerMeta == null -> FieldStatus.NOT_VERIFIED
                            else -> FieldStatus.VERIFIED
                        },
                        accent
                    )
                }
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    game?.displayName ?: GameProfile.PES2018.displayName,
                    style = MaterialTheme.typography.labelMedium,
                    color = accent
                )
                Spacer(Modifier.weight(1f))
                Text(
                    slot?.let { "${it.workspace.namedCount} players · ${it.workspace.teams.size} teams · ${it.workspace.changedCount} edited" }
                        ?: "No Master League package loaded",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                    color = if (slot != null) Cyber.TextMuted else Cyber.TextFaint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(8.dp))
            ChipRow(MlTab.entries.toList(), tab, { it.label }, accent) { tab = it }
        }

        Box(Modifier.fillMaxWidth().weight(1f)) {
            when (tab) {
                MlTab.CLUB -> ClubTab(state, slot, accent)
                MlTab.FINANCE -> FinanceTab(state, slot, accent)
                MlTab.TEAMS -> TeamsTab(state, slot, accent)
                MlTab.PLAYERS -> PlayersTab(state, slot, accent)
            }
        }
    }
}

// ------------------------------------------------------------- club information

@Composable
private fun ClubTab(state: EditorState, slot: CareerSlot?, accent: Color) {
    val managerStatus = when {
        slot == null -> FieldStatus.NOT_LOADED
        slot.workspace.managerRecords.isEmpty() -> FieldStatus.NOT_FOUND
        else -> FieldStatus.VERIFIED
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        GlassPanel(Modifier.fillMaxWidth(), accent = accent) {
            SectionHeader("Club information", "Read from this Master League package", accent)
            Spacer(Modifier.height(6.dp))
            if (slot == null) {
                EmptyWorkspaceNote(
                    "No Master League package loaded",
                    "Import a PES 2018 Master League save. Only a Master League package " +
                        "populates this workspace.",
                    accent
                )
            }
            KeyValue("Club name", slot?.club ?: "—")
            KeyValue("Game version", slot?.game?.displayName ?: (state.careerGame?.displayName ?: "—"))
            KeyValue("Career mode", "Master League")
            KeyValue("League", slot?.league ?: "—")
            KeyValue("Season date", slot?.seasonDate ?: "—")
            KeyValue("Package", slot?.pkg?.label() ?: "—")
            KeyValue("Save data", slot?.pkg?.dataPath ?: "—")
            KeyValue(
                "Payload",
                slot?.let { "${it.pkg.bytes.size} bytes · ${it.workspace.teams.size} teams · ${it.workspace.namedCount} named players" }
                    ?: "—"
            )
            KeyValue(
                "Player table",
                slot?.workspace?.save?.playerTableOffset?.takeIf { it >= 0 }
                    ?.let { "0x%X · stride 632 · %d records".format(it, slot.workspace.players.size) }
                    ?: "—"
            )
            Spacer(Modifier.height(6.dp))
            FieldRowView(
                FieldRow(
                    id = "ml.club.name",
                    section = SectionId.MASTER_LEAGUE,
                    label = "Club name",
                    status = if (slot == null) FieldStatus.NOT_LOADED else if (slot.club.isBlank()) FieldStatus.NOT_FOUND else FieldStatus.VERIFIED,
                    value = slot?.club?.takeIf { it.isNotBlank() } ?: "—",
                    kind = FieldKind.READONLY,
                    note = if (slot == null) "" else
                        "Decoded from the package description (data.inf). It is reported, not rewritten: " +
                            "export replaces data.bin only, so a change here could not be verified."
                ),
                accent
            ) { }
            Spacer(Modifier.height(4.dp))
            FieldRowView(
                FieldRow(
                    id = "ml.manager",
                    section = SectionId.MASTER_LEAGUE,
                    label = "Manager name",
                    status = managerStatus,
                    value = slot?.workspace?.managerName?.takeIf { it.isNotBlank() } ?: "—",
                    offset = slot?.workspace?.managerRecords?.firstOrNull()
                        ?.let { it.offset + NativeFormat.PLAYER_NAME } ?: -1,
                    width = 46,
                    editable = managerStatus == FieldStatus.VERIFIED,
                    kind = FieldKind.TEXT,
                    note = when {
                        slot == null -> ""
                        managerStatus == FieldStatus.NOT_FOUND -> "No Master League manager record in this package."
                        else -> "Master League only: two consecutive records at the end of the player " +
                            "table hold the same name; the same slots are unnamed in the Become a Legend " +
                            "saves of both games."
                    }
                ),
                accent = accent
            ) { text -> state.notify(state.wsSetManagerName(text) ?: "Manager name updated") }
            slot?.workspace?.managerRecords?.firstOrNull()?.let { record ->
                Text(
                    "Record #${record.index + 1} · 0x%X · field at 0x%X".format(record.offset, record.offset + NativeFormat.PLAYER_NAME),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                    color = Cyber.TextFaint
                )
            }
        }

        GlassPanel(Modifier.fillMaxWidth(), accent = accent) {
            SectionHeader("Verified club information", "What these bytes actually are", accent)
            Spacer(Modifier.height(6.dp))
            Text(
                "Team table at 0x50, stride 0x520: a 4-byte key, the 46-byte club name at +0x04 and " +
                    "the short name at +0x4A. Player table stride 632 with the name at +0x14. Every " +
                    "number above was decoded from the loaded payload, not estimated.",
                style = MaterialTheme.typography.bodySmall,
                color = Cyber.TextMuted
            )
        }
    }
}

// -------------------------------------------------------------------- finances

@Composable
private fun FinanceTab(state: EditorState, slot: CareerSlot?, accent: Color) {
    val game = slot?.game ?: state.careerGame
    val status = if (slot == null) FieldStatus.NOT_LOADED else FieldStatus.NOT_VERIFIED
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        GlassPanel(Modifier.fillMaxWidth(), accent = accent) {
            SectionHeader(
                "Financial information",
                game?.let { "PES 2018 · Transfer Budget and Salary Budget are separate" }
                    ?: "Load a package to identify the game",
                accent
            )
            Spacer(Modifier.height(6.dp))
            FieldRowView(financeRow("ml.transfer", "Transfer Budget", status), accent) { }
            FieldRowView(financeRow("ml.salary", "Salary Budget", status), accent) { }
            FieldRowView(financeRow("ml.followers", "Followers", status), accent) { }
            Spacer(Modifier.height(6.dp))
            Text(
                "No byte range behind these values has been established from the supplied backups, so " +
                    "they are listed with their real status and no control. PES 2018 never merges the two " +
                    "budgets into one value, and a club account balance row is omitted because it is not " +
                    "independently verified yet.",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                color = Cyber.TextFaint
            )
        }

        GlassPanel(Modifier.fillMaxWidth(), accent = accent) {
            SectionHeader("How to bind these values", "Paired saves bind them, guesses do not", accent)
            Spacer(Modifier.height(6.dp))
            listOf(
                "1 · Export a baseline Master League save from here and load it in the game.",
                "2 · Change only the value you want to bind (for example the transfer budget) and save again.",
                "3 · Import both saves and compare them: the changed 4-byte region is the field.",
                "4 · Followers works the same way; if the number does not appear after the change it is " +
                    "derived by the game and will be marked UNSUPPORTED instead."
            ).forEach { line ->
                Text(line, style = MaterialTheme.typography.bodySmall, color = Cyber.TextMuted)
                Spacer(Modifier.height(3.dp))
            }
        }
    }
}

private fun financeRow(id: String, label: String, status: FieldStatus) = FieldRow(
    id = id,
    section = SectionId.FINANCE,
    label = label,
    status = status,
    value = "—",
    kind = FieldKind.NUMBER,
    note = if (status == FieldStatus.NOT_LOADED) "" else
        "No verified offset in the supplied saves; read-only until a save pair establishes it."
)

// ----------------------------------------------------------------- team database

@Composable
private fun TeamsTab(state: EditorState, slot: CareerSlot?, accent: Color) {
    val query = state.mlTeamQuery
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        GlassPanel(Modifier.fillMaxWidth(), accent = accent) {
            SectionHeader(
                "Master League teams",
                slot?.let { "${it.workspace.teams.size} teams · 0x520 stride" } ?: "No package loaded",
                accent,
                trailing = { StatusChip(if (slot == null) FieldStatus.NOT_LOADED else FieldStatus.VERIFIED, accent) }
            )
            Spacer(Modifier.height(6.dp))
            if (slot == null) {
                EmptyWorkspaceNote(
                    "Team table not loaded",
                    "Import a PES 2018 Master League package: its 503 team records appear here. " +
                        "Become a Legend packages never fill this table.",
                    accent
                )
                return@GlassPanel
            }
            SearchBox(query, "Search club name or short name", state::updateTeamQuery)
            Spacer(Modifier.height(4.dp))
            val results = remember(slot, query, state.wsRevision) { CareerLists.teams(slot, query) }
            Text(
                "${CareerLists.resultLine(slot.workspace.teams.size, results.size)} teams",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                color = Cyber.TextFaint
            )
            Spacer(Modifier.height(4.dp))
            if (results.isEmpty()) {
                Text(
                    "No team matches \"$query\". The database still holds ${slot.workspace.teams.size} " +
                        "teams; clear the search to see them again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Cyber.TextMuted
                )
            } else {
                LazyColumn(
                    Modifier.fillMaxWidth().height(220.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    items(results) { team -> TeamLine(state, team, accent) }
                }
            }
        }

        val team = slot?.workspace?.teams?.firstOrNull { it.index == state.selectedTeamIndex }
        if (team != null) {
            GlassPanel(Modifier.fillMaxWidth(), accent = accent) {
                SectionHeader("Team ${team.index + 1}", "Verified name fields", accent)
                Spacer(Modifier.height(6.dp))
                FieldRowView(
                    FieldRow(
                        id = "team.${team.index}.name",
                        section = SectionId.TEAM_DB,
                        label = "Team name",
                        status = FieldStatus.EDITABLE,
                        value = team.name,
                        offset = team.offset + NativeFormat.TEAM_NAME,
                        width = 46,
                        editable = true,
                        kind = FieldKind.TEXT
                    ),
                    accent
                ) { text -> state.notify(state.wsSetTeamName(team.index, text) ?: "Team name updated") }
                FieldRowView(
                    FieldRow(
                        id = "team.${team.index}.short",
                        section = SectionId.TEAM_DB,
                        label = "Short name (max 4)",
                        status = FieldStatus.EDITABLE,
                        value = team.shortName,
                        offset = team.offset + NativeFormat.TEAM_SHORT,
                        width = 6,
                        editable = true,
                        kind = FieldKind.TEXT,
                        maxLength = 4
                    ),
                    accent
                ) { text -> state.notify(state.wsSetTeamShort(team.index, text) ?: "Short name updated") }
            }
        }
    }
}

@Composable
private fun TeamLine(state: EditorState, team: NativeTeam, accent: Color) {
    val selected = state.selectedTeamIndex == team.index
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(7.dp))
            .background(if (selected) accent.copy(alpha = 0.13f) else Cyber.Panel.copy(alpha = 0.4f))
            .clickable { state.selectedTeamIndex = team.index }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "%03d".format(team.index + 1),
            style = NumberStyle.copy(fontSize = 9.sp),
            color = Cyber.TextFaint,
            modifier = Modifier.width(34.dp)
        )
        Text(
            team.name,
            style = MaterialTheme.typography.bodySmall,
            color = if (team.isDirty) Cyber.Lime else Cyber.Text,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            team.shortName,
            style = NumberStyle.copy(fontSize = 8.sp),
            color = Cyber.TextFaint
        )
    }
}

// --------------------------------------------------------------- player database

@Composable
private fun PlayersTab(state: EditorState, slot: CareerSlot?, accent: Color) {
    if (slot == null) {
        GlassPanel(Modifier.fillMaxSize(), accent = accent) {
            SectionHeader("Master League club staff", "No package loaded", accent) {
                StatusChip(FieldStatus.NOT_LOADED, accent)
            }
            Spacer(Modifier.height(8.dp))
            EmptyWorkspaceNote(
                "Club staff database not loaded",
                "Import a Master League package. Its club staff table is decoded here and nowhere else: " +
                    "Become a Legend has its own separate player workspace.",
                accent
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "The list will show the real 632-byte records with their decoded names, record index " +
                    "and payload offset. Attributes are shown with their real status, not invented values.",
                style = MaterialTheme.typography.bodySmall,
                color = Cyber.TextMuted
            )
        }
        return
    }

    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        GlassPanel(Modifier.weight(0.42f).fillMaxHeight(), accent = accent) {
            SectionHeader("Master League players", "${slot.workspace.namedCount} named of ${slot.workspace.players.size} records", accent)
            Spacer(Modifier.height(6.dp))
            SearchBox(state.mlPlayerQuery, "Search player name", state::updatePlayerQuery)
            Spacer(Modifier.height(5.dp))
            ChipRow(
                PlayerSort.entries.toList(),
                state.mlSort,
                { it.label },
                accent
            ) { state.updateSort(it) }
            Spacer(Modifier.height(4.dp))
            val results = remember(slot, state.mlPlayerQuery, state.mlSort, state.wsRevision) {
                CareerLists.players(slot, state.mlPlayerQuery, state.mlSort)
            }
            Text(
                "${CareerLists.resultLine(slot.workspace.namedCount, results.size)} players shown",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                color = Cyber.TextFaint
            )
            Spacer(Modifier.height(4.dp))
            if (results.isEmpty()) {
                Text(
                    "No player matches \"${state.mlPlayerQuery}\". The database still holds " +
                        "${slot.workspace.namedCount} named players; clear the search to list them.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Cyber.TextMuted
                )
            } else {
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    items(results) { player -> PlayerLine(state, player, accent) }
                }
            }
        }

        val selected = slot.workspace.players.firstOrNull { it.index == state.selectedPlayerIndex }
        GlassPanel(Modifier.weight(0.58f).fillMaxHeight(), accent = accent) {
            if (selected == null) {
                SectionHeader("Player information", "Nothing selected", accent)
                Spacer(Modifier.height(8.dp))
                EmptyWorkspaceNote(
                    "Select a player",
                    "Pick a row in the list to open that player's identity, position, attributes, skills " +
                        "and playing styles. The detail panel never leaves the Master League workspace.",
                    accent
                )
            } else {
                PlayerDetail(state, slot, selected, accent)
            }
        }
    }
}

@Composable
private fun PlayerLine(state: EditorState, player: NativePlayer, accent: Color) {
    val selected = state.selectedPlayerIndex == player.index
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(7.dp))
            .background(if (selected) accent.copy(alpha = 0.15f) else Cyber.Panel.copy(alpha = 0.4f))
            .clickable { state.selectedPlayerIndex = player.index }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "%04d".format(player.index + 1),
            style = NumberStyle.copy(fontSize = 9.sp),
            color = Cyber.TextFaint,
            modifier = Modifier.width(42.dp)
        )
        Text(
            player.name.ifBlank { "(unnamed)" },
            style = MaterialTheme.typography.bodySmall,
            color = if (player.isDirty) Cyber.Lime else Cyber.Text,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            "0x%X".format(player.offset),
            style = NumberStyle.copy(fontSize = 8.sp),
            color = Cyber.TextFaint
        )
    }
}

@Composable
private fun PlayerDetail(state: EditorState, slot: CareerSlot, player: NativePlayer, accent: Color) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        SectionHeader(
            player.name.ifBlank { "(unnamed record)" },
            "Record #${player.index + 1} · 0x%X".format(player.offset),
            accent
        ) {
            StatusChip(FieldStatus.VERIFIED, accent)
        }
        Spacer(Modifier.height(6.dp))
        ExpandableGroup("Identity", accent) {
            FieldRowView(
                FieldRow(
                    id = "player.${player.index}.name",
                    section = SectionId.PLAYER_INFO,
                    label = "Player name",
                    status = FieldStatus.EDITABLE,
                    value = player.name,
                    offset = player.offset + NativeFormat.PLAYER_NAME,
                    width = 46,
                    editable = true,
                    kind = FieldKind.TEXT
                ),
                accent
            ) { text -> state.notify(state.wsSetPlayerName(player.index, text) ?: "Player name updated") }
            KeyValue("Original name", player.originalName.ifBlank { "(empty)" })
            KeyValue("Record key", "0x%X".format(player.id))
            KeyValue("Record offset", "0x%X".format(player.offset))
            KeyValue("Name field", "0x%X · record+0x14 · 46 bytes".format(player.offset + NativeFormat.PLAYER_NAME))
            KeyValue("Player ID", "—", accent)
            KeyValue("Team association", "—")
        }
        ExpandableGroup("Position", accent) {
            KeyValue("Registered position", "—")
            KeyValue("Overall rating", "—")
            FieldRowView(unverified("pos", "Position (record column not located)"), accent) { }
        }
        ExpandableGroup("Technical attributes", accent, initiallyOpen = false) {
            listOf("Shooting", "Passing", "Dribbling", "Ball control", "Place kicking").forEach { label ->
                FieldRowView(unverified("attr." + label.lowercase().replace(' ', '.'), label), accent) { }
            }
        }
        ExpandableGroup("Physical attributes", accent, initiallyOpen = false) {
            listOf("Speed", "Explosive power", "Body balance", "Physical contact", "Stamina").forEach { label ->
                FieldRowView(unverified("attr." + label.lowercase().replace(' ', '.'), label), accent) { }
            }
        }
        ExpandableGroup("Skills", accent, initiallyOpen = false) {
            listOf("Skills", "Weak foot usage", "Weak foot accuracy", "Form", "Injury resistance").forEach { label ->
                FieldRowView(unverified("skill." + label.lowercase().replace(' ', '.'), label), accent) { }
            }
        }
        ExpandableGroup("Playing styles", accent, initiallyOpen = false) {
            FieldRowView(unverified("style.registered", "Registered playing style"), accent) { }
        }
        ExpandableGroup("Other verified information", accent) {
            KeyValue("Named in this package", "yes")
            KeyValue("Edited in this session", if (player.isDirty) "yes" else "no")
            Spacer(Modifier.height(6.dp))
            Text(
                "Record bytes (decoded payload)",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                color = Cyber.TextFaint
            )
            Spacer(Modifier.height(3.dp))
            Text(
                slot.workspace.recordHex(player.index, 0x60),
                style = NumberStyle.copy(fontSize = 8.sp),
                color = Cyber.TextMuted
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "Rows showing NOT VERIFIED have no established byte column in these saves. Only the name " +
                "field above is written, and only after an edit survives export and re-import.",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
            color = Cyber.TextFaint
        )
    }
}

private fun unverified(id: String, label: String) = FieldRow(
    id = id,
    section = SectionId.ATTRIBUTES,
    label = label,
    status = FieldStatus.NOT_VERIFIED,
    value = "—",
    kind = FieldKind.NUMBER,
    note = ""
)

