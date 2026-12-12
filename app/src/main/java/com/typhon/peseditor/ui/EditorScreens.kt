package com.typhon.peseditor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.typhon.peseditor.pes.F
import com.typhon.peseditor.pes.PlayerRecord
import com.typhon.peseditor.pes.PlayingStyles
import com.typhon.peseditor.pes.Positions
import com.typhon.peseditor.pes.Skills
import com.typhon.peseditor.pes.TeamRecord

@Composable
fun PlayerDatabaseScreen(state: EditorState, accent: Color) {
    Row(Modifier.fillMaxSize().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1.05f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassPanel(Modifier.fillMaxWidth(), accent = accent) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionHeader(
                        "Player database",
                        "${state.players.size} records · ${state.teams.size} teams",
                        accent
                    )
                }
                Spacer(Modifier.height(8.dp))
                SearchField(state.search, "Search player name", accent) { state.search = it }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SortOrder.entries.take(4).forEach { order ->
                        Chip(order.label, state.sort == order, accent) { state.sort = order }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("ALL", state.positionFilter == null, accent) { state.positionFilter = null }
                    listOf("GK", "CB", "LB", "RB", "DMF", "CMF", "AMF", "CF").forEach { pos ->
                        Chip(pos, state.positionFilter == pos, accent) {
                            state.positionFilter = if (state.positionFilter == pos) null else pos
                        }
                    }
                }
            }

            GlassPanel(Modifier.fillMaxWidth().weight(1f), accent = accent) {
                val list = state.filteredPlayers()
                Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                    Text("PLAYER", style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                    Text("POS", style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(38.dp))
                    Text("AGE", style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(32.dp))
                    Text("OVR", style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(34.dp))
                }
                if (list.isEmpty()) {
                    Text("No player matches this filter.", style = MaterialTheme.typography.bodyMedium, color = Cyber.TextFaint)
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        items(list) { player ->
                            PlayerRow(
                                player = player,
                                selected = state.selectedPlayer === player,
                                accent = accent
                            ) { state.selectedPlayer = player }
                        }
                    }
                }
            }
        }

        Box(Modifier.weight(1.35f).fillMaxHeight()) {
            val player = state.selectedPlayer
            if (player == null) {
                GlassPanel(Modifier.fillMaxSize(), accent = accent) {
                    EmptyState(
                        "Select a player",
                        "Attributes, positions, skills and identity are decoded from the save. Edits are written back only for fields you change."
                    )
                }
            } else {
                PlayerEditor(player, accent, onRevert = { player.revertAll() })
            }
        }
    }
}

@Composable
private fun SearchField(value: String, placeholder: String, accent: Color, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        placeholder = { Text(placeholder, style = MaterialTheme.typography.bodyMedium, color = Cyber.TextFaint) },
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = Cyber.Text),
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp)
    )
}

@Composable
fun PlayerRow(player: PlayerRecord, selected: Boolean, accent: Color, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) accent.copy(alpha = 0.12f) else Cyber.Panel.copy(alpha = 0.5f))
            .border(1.dp, if (selected) accent.copy(alpha = 0.6f) else Color.Transparent, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                player.displayName(),
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 13.sp),
                color = Cyber.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                player.club?.name ?: "Free agent",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                color = Cyber.TextFaint,
                maxLines = 1
            )
        }
        Text(player.positionLabel(), style = MaterialTheme.typography.labelMedium, color = accent, modifier = Modifier.width(38.dp))
        Text("${player.get(F.AGE)}", style = MaterialTheme.typography.labelMedium, color = Cyber.TextMuted, modifier = Modifier.width(32.dp))
        Text(
            "${player.overall()}",
            style = NumberStyle.copy(fontSize = 12.sp),
            color = if (player.overall() >= 80) Cyber.Lime else Cyber.Text,
            modifier = Modifier.width(34.dp)
        )
    }
}

private enum class EditorTab(val label: String) { ATTRIBUTES("Attributes"), POSITIONS("Positions"), SKILLS("Skills"), IDENTITY("Identity"), APPEARANCE("Look") }

@Composable
fun PlayerEditor(player: PlayerRecord, accent: Color, onRevert: () -> Unit) {
    var tab by remember(player) { mutableStateOf(EditorTab.ATTRIBUTES) }
    GlassPanel(Modifier.fillMaxSize(), accent = accent, glow = player.isDirty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PlayerBadge(player.displayName().take(2), player.overall(), accent, 52)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(player.displayName(), style = MaterialTheme.typography.headlineMedium, color = Cyber.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${player.positionLabel()} · ${player.club?.name ?: "Free agent"} · #${player.get(F.ID)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Cyber.TextMuted
                )
            }
            if (player.isDirty()) {
                Text("UNSAVED", style = MaterialTheme.typography.labelSmall, color = Cyber.Amber)
                Spacer(Modifier.width(8.dp))
            }
            NeonButton("Revert", onRevert, accent = Cyber.Magenta)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            EditorTab.entries.forEach { entry ->
                Chip(entry.label, tab == entry, accent) { tab = entry }
            }
        }
        Spacer(Modifier.height(10.dp))
        Divider()
        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            when (tab) {
                EditorTab.ATTRIBUTES -> AttributesTab(player, accent)
                EditorTab.POSITIONS -> PositionsTab(player, accent)
                EditorTab.SKILLS -> SkillsTab(player, accent)
                EditorTab.IDENTITY -> IdentityTab(player, accent)
                EditorTab.APPEARANCE -> AppearanceTab(player, accent)
            }
        }
    }
}

@Composable
private fun AttributesTab(player: PlayerRecord, accent: Color) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f)) {
            RadarChart(
                F.abilityKeys.take(12).map { key -> (F.shortLabels[key] ?: key) to player.get(key) },
                Modifier.fillMaxWidth().height(210.dp),
                accent
            )
        }
        Column(Modifier.weight(1f)) {
            Text("CORE", style = MaterialTheme.typography.labelSmall, color = Cyber.TextFaint)
            Spacer(Modifier.height(4.dp))
            F.abilityKeys.forEach { key ->
                StepperRow(
                    label = F.labels[key] ?: key,
                    value = player.get(key),
                    accent = accent,
                    onChange = { player.set(key, it) }
                )
            }
        }
    }
}

@Composable
private fun StepperRow(label: String, value: Int, accent: Color, step: Int = 1, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = Cyber.TextMuted, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        StepButton("−", accent) { onChange(value - step) }
        Text(
            "$value",
            style = NumberStyle.copy(fontSize = 12.sp),
            color = Cyber.Text,
            modifier = Modifier.width(38.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        StepButton("+", accent) { onChange(value + step) }
    }
}

@Composable
private fun StepButton(symbol: String, accent: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .size(24.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Cyber.PanelHigh)
            .border(1.dp, Cyber.Border, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(symbol, style = MaterialTheme.typography.labelLarge, color = accent)
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, enabled: Boolean, accent: Color, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, onClick = onToggle)
            .padding(vertical = 4.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(16.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(if (checked) accent.copy(alpha = 0.25f) else Cyber.PanelHigh)
                .border(1.dp, if (checked) accent else Cyber.Border, RoundedCornerShape(4.dp))
        )
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = when {
                !enabled -> Cyber.TextFaint
                checked -> Cyber.Text
                else -> Cyber.TextMuted
            },
            modifier = Modifier.weight(1f)
        )
        if (!enabled) {
            Text("not in this edition", style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp), color = Cyber.TextFaint)
        }
    }
}

@Composable
private fun PositionsTab(player: PlayerRecord, accent: Color) {
    Text(
        "Playable positions are stored as 2-bit codes per role. Registered position drives the player card and overall rating.",
        style = MaterialTheme.typography.bodySmall,
        color = Cyber.TextMuted
    )
    Spacer(Modifier.height(8.dp))
    Text("REGISTERED", style = MaterialTheme.typography.labelSmall, color = Cyber.TextFaint)
    Spacer(Modifier.height(4.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Positions.registered.forEachIndexed { index, label ->
            Chip(label, player.get(F.REG_POS) == index, accent) { player.set(F.REG_POS, index) }
        }
    }
    Spacer(Modifier.height(12.dp))
    Text("PLAYABLE ROLES", style = MaterialTheme.typography.labelSmall, color = Cyber.TextFaint)
    Spacer(Modifier.height(4.dp))
    Column {
        player.playable.indices.forEach { index ->
            ToggleRow(
                Positions.playableLabel(index),
                player.playable[index],
                player.playableRefs.getOrNull(index) != null,
                accent
            ) { player.playable[index] = !player.playable[index] }
        }
    }
    Spacer(Modifier.height(10.dp))
    Text("PLAYING STYLE", style = MaterialTheme.typography.labelSmall, color = Cyber.TextFaint)
    Spacer(Modifier.height(4.dp))
    Column {
        PlayingStyles.pes2018.forEachIndexed { index, label ->
            ToggleRow(label, player.get(F.PLAY_STYLE) == index, true, accent) {
                player.set(F.PLAY_STYLE, if (player.get(F.PLAY_STYLE) == index) 0 else index)
            }
        }
    }
}

@Composable
private fun SkillsTab(player: PlayerRecord, accent: Color) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        Column(Modifier.weight(1.6f)) {
            Text("PLAYER SKILLS", style = MaterialTheme.typography.labelSmall, color = Cyber.TextFaint)
            Spacer(Modifier.height(4.dp))
            player.skills.indices.forEach { index ->
                val supported = player.skillRefs.getOrNull(index) != null
                ToggleRow(Skills.name(index), player.skills[index], supported, accent) {
                    player.skills[index] = !player.skills[index]
                }
            }
        }
        Column(Modifier.weight(1f)) {
            Text("COM STYLES", style = MaterialTheme.typography.labelSmall, color = Cyber.TextFaint)
            Spacer(Modifier.height(4.dp))
            player.comStyles.indices.forEach { index ->
                val supported = player.comStyleRefs.getOrNull(index) != null
                ToggleRow(Skills.comName(index), player.comStyles[index], supported, accent) {
                    player.comStyles[index] = !player.comStyles[index]
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                "PES 2018 encodes 27 skill bits and 7 COM bits per player. Skills outside that set are shown disabled instead of being silently dropped.",
                style = MaterialTheme.typography.bodySmall,
                color = Cyber.TextMuted
            )
        }
    }
}

@Composable
private fun IdentityTab(player: PlayerRecord, accent: Color) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        Column(Modifier.weight(1f)) {
            Text("NAME", style = MaterialTheme.typography.labelSmall, color = Cyber.TextFaint)
            TextFieldValue(player.name, accent) { player.name = it.take(20) }
            Spacer(Modifier.height(8.dp))
            Text("SHIRT NAME", style = MaterialTheme.typography.labelSmall, color = Cyber.TextFaint)
            TextFieldValue(player.shirtName, accent) { player.shirtName = it.take(10) }
            Spacer(Modifier.height(10.dp))
            StepperRow("Age", player.get(F.AGE), accent) { player.set(F.AGE, it) }
            StepperRow("Height (cm)", player.get(F.HEIGHT), accent) { player.set(F.HEIGHT, it) }
            StepperRow("Weight (kg)", player.get(F.WEIGHT), accent) { player.set(F.WEIGHT, it) }
            StepperRow("Weak foot accuracy", player.get(F.WEAK_ACC), accent) { player.set(F.WEAK_ACC, it) }
            StepperRow("Weak foot usage", player.get(F.WEAK_USE), accent) { player.set(F.WEAK_USE, it) }
            StepperRow("Form", player.get(F.FORM), accent) { player.set(F.FORM, it) }
            StepperRow("Injury resistance", player.get(F.INJURY), accent) { player.set(F.INJURY, it) }
        }
        Column(Modifier.weight(1f)) {
            Text("STRONG FOOT", style = MaterialTheme.typography.labelSmall, color = Cyber.TextFaint)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip("Right", player.get(F.STRONG_FOOT) == 1, accent) { player.set(F.STRONG_FOOT, 1) }
                Chip("Left", player.get(F.STRONG_FOOT) == 0, accent) { player.set(F.STRONG_FOOT, 0) }
            }
            Spacer(Modifier.height(10.dp))
            Text("CURRENT CLUB", style = MaterialTheme.typography.labelSmall, color = Cyber.TextFaint)
            Spacer(Modifier.height(2.dp))
            Text(player.club?.name ?: "Free agent", style = MaterialTheme.typography.titleMedium, color = Cyber.Text)
            Spacer(Modifier.height(10.dp))
            Text(
                "Club membership lives in the team table (32 references per club). Moving a player between clubs is not exposed in this release because squad numbers and contracts are stored in blocks that are not yet decoded.",
                style = MaterialTheme.typography.bodySmall,
                color = Cyber.TextMuted
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "Names are re-encoded into the original fixed-size field; the last byte of each string field is preserved.",
                style = MaterialTheme.typography.bodySmall,
                color = Cyber.TextFaint
            )
        }
    }
}

@Composable
private fun AppearanceTab(player: PlayerRecord, accent: Color) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        Column(Modifier.weight(1f)) {
            StepperRow("Skin tone", player.get(F.SKIN), accent) { player.set(F.SKIN, it) }
            StepperRow("Iris colour", player.get(F.IRIS), accent) { player.set(F.IRIS, it) }
            StepperRow("Boot id", player.get(F.BOOT), accent) { player.set(F.BOOT, it) }
            StepperRow("Glove id", player.get(F.GLOVE), accent) { player.set(F.GLOVE, it) }
        }
        Column(Modifier.weight(1f)) {
            StepperRow("Sleeves", player.get(F.SLEEVE), accent) { player.set(F.SLEEVE, it) }
            StepperRow("Socks", player.get(F.SOCKS), accent) { player.set(F.SOCKS, it) }
            StepperRow("Undershorts", player.get(F.UNDERSHORTS), accent) { player.set(F.UNDERSHORTS, it) }
            StepperRow("Ankle tape", player.get(F.ANKLE_TAPE), accent) { player.set(F.ANKLE_TAPE, it) }
            StepperRow("Wrist tape", player.get(F.WRIST_TAPE), accent) { player.set(F.WRIST_TAPE, it) }
            Spacer(Modifier.height(10.dp))
            Text(
                "Boot and glove ids index the game's equipment table; the editor shows the raw verified id rather than guessing a brand name.",
                style = MaterialTheme.typography.bodySmall,
                color = Cyber.TextMuted
            )
        }
    }
}

@Composable
private fun TextFieldValue(value: String, accent: Color, onChange: (String) -> Unit) {
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.titleMedium.copy(color = Cyber.Text),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Cyber.PanelHigh)
            .border(1.dp, accent.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 9.dp)
    )
}

@Composable
fun MasterLeagueScreen(state: EditorState, accent: Color) {
    var clubQuery by remember { mutableStateOf("") }
    var selectedClub by remember(state.session) { mutableStateOf<TeamRecord?>(state.teams.firstOrNull()) }
    val teams = remember(clubQuery, state.session) {
        val q = clubQuery.trim().lowercase()
        state.teams.filter { q.isEmpty() || it.name.lowercase().contains(q) }
            .sortedBy { it.name }
    }
    Row(Modifier.fillMaxSize().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(0.8f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassPanel(Modifier.fillMaxWidth(), accent = accent) {
                SectionHeader("Master League", "Squad editing on the verified database", accent)
                Spacer(Modifier.height(8.dp))
                SearchField(clubQuery, "Search club", accent) { clubQuery = it }
            }
            GlassPanel(Modifier.fillMaxWidth().weight(1f), accent = accent) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    items(teams) { team ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (selectedClub === team) accent.copy(alpha = 0.14f) else Color.Transparent)
                                .clickable { selectedClub = team }
                                .padding(horizontal = 6.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(team.name, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp), color = Cyber.Text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${team.playersOnTeam()}", style = MaterialTheme.typography.labelSmall, color = accent)
                        }
                    }
                }
            }
        }

        GlassPanel(Modifier.weight(0.95f).fillMaxHeight(), accent = accent) {
            val club = selectedClub
            if (club == null) {
                EmptyState("No club selected", "Pick a club to inspect its squad.")
            } else {
                Text(club.name, style = MaterialTheme.typography.headlineMedium, color = Cyber.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${club.shortName} · ${club.playersOnTeam()} players · ${state.squadOf(club).sumOf { it.overall() } / club.playersOnTeam().coerceAtLeast(1)} average OVR",
                    style = MaterialTheme.typography.bodySmall,
                    color = Cyber.TextMuted
                )
                Spacer(Modifier.height(8.dp))
                Divider()
                Spacer(Modifier.height(6.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    items(state.squadOf(club)) { player ->
                        PlayerRow(player, state.selectedPlayer === player, accent) {
                            state.selectedPlayer = player
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Career budget, salary and contract values are not part of the decoded edit payload, so they are deliberately not editable.",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                    color = Cyber.TextFaint
                )
            }
        }

        Box(Modifier.weight(1.25f).fillMaxHeight()) {
            val player = state.selectedPlayer
            if (player == null) {
                GlassPanel(Modifier.fillMaxSize(), accent = accent) {
                    EmptyState("Select a squad player", "Every attribute change is verified on export by decrypting the rebuilt save again.")
                }
            } else {
                PlayerEditor(player, accent, onRevert = { player.revertAll() })
            }
        }
    }
}

@Composable
fun LegendScreen(state: EditorState, accent: Color) {
    var query by remember { mutableStateOf("") }
    val results = remember(query, state.session) {
        if (state.players.isEmpty()) emptyList()
        else state.players
            .asSequence()
            .filter { query.isBlank() || it.name.contains(query, true) || it.shirtName.contains(query, true) }
            .sortedByDescending { it.overall() }
            .take(120)
            .toList()
    }
    Row(Modifier.fillMaxSize().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(0.85f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassPanel(Modifier.fillMaxWidth(), accent = accent) {
                SectionHeader("Become a Legend", "Edit your created player", accent)
                Spacer(Modifier.height(8.dp))
                SearchField(query, "Search your legend", accent) { query = it }
                Spacer(Modifier.height(8.dp))
                Text(
                    "BAL saves carry the same player table as the edit payload. Open your BAL/EDIT container, find your player and tune every decoded field.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Cyber.TextMuted
                )
            }
            GlassPanel(Modifier.fillMaxWidth().weight(1f), accent = accent) {
                if (results.isEmpty()) {
                    Text(
                        if (state.isOpen) "No player matches." else "Open a save first.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Cyber.TextFaint
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        items(results) { player ->
                            PlayerRow(player, state.selectedPlayer === player, accent) {
                                state.selectedPlayer = player
                            }
                        }
                    }
                }
            }
        }
        Box(Modifier.weight(1.35f).fillMaxHeight()) {
            val player = state.selectedPlayer
            if (player == null) {
                GlassPanel(Modifier.fillMaxSize(), accent = accent) {
                    EmptyState("Pick your legend", "Search by name and edit identity, attributes, positions and skills.")
                }
            } else {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlayerEditor(player, accent, onRevert = { player.revertAll() })
                }
            }
        }
    }
}
