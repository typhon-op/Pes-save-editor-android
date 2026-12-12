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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.typhon.peseditor.BuildConfig
import com.typhon.peseditor.pes.F
import com.typhon.peseditor.pes.GameProfile
import com.typhon.peseditor.save.SaveEntry
import com.typhon.peseditor.stfs.StfsPackage
import java.io.File

private fun formatBytes(bytes: Long): String = when {
    bytes > 1024 * 1024 -> "%.1f MB".format(bytes / 1048576.0)
    bytes > 1024 -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

@Composable
fun HomeScreen(
    state: EditorState,
    accent: Color,
    onImport: () -> Unit,
    onOpen: (SaveEntry) -> Unit
) {
    Row(Modifier.fillMaxSize().padding(18.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1.25f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
            ) {
                androidx.compose.foundation.Image(
                    painter = androidx.compose.ui.res.painterResource(com.typhon.peseditor.R.drawable.stadium),
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    alpha = 0.55f,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    Cyber.Background.copy(alpha = 0.95f),
                                    Cyber.Background.copy(alpha = 0.55f),
                                    Color.Transparent
                                )
                            )
                        )
                )
                Column(Modifier.padding(16.dp)) {
                Text("TYPHON", style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 6.sp), color = accent)
                Spacer(Modifier.height(6.dp))
                Text(
                    "PES 2018\nSAVE EDITOR",
                    style = MaterialTheme.typography.displayLarge.copy(fontSize = 34.sp, lineHeight = 36.sp),
                    color = Cyber.Text
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Xbox 360 Europe · Master League · Club staff tables",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Cyber.TextMuted
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NeonButton("Import save", onImport, accent = accent, filled = true)
                    NeonButton(
                        "Save manager",
                        { state.screen = Screen.SAVE_MANAGER },
                        accent = accent
                    )
                }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth()) {
                GameCard(
                    profile = GameProfile.PES2018,
                    accent = accent,
                    count = state.saves.count { it.profile?.contains("2018") == true },
                    modifier = Modifier.weight(1f)
                )
            }

            GlassPanel(Modifier.fillMaxWidth().weight(1f), accent = accent) {
                SectionHeader("Recent saves", "Imported containers stay in private storage", accent)
                Spacer(Modifier.height(10.dp))
                if (state.saves.isEmpty()) {
                    EmptyState(
                        "No saves yet",
                        "Import an Xbox 360 CON package, a ZIP, or a raw EDIT payload. 4ccEditor, Horizon and USB exports are supported."
                    ) { NeonButton("Import first save", onImport, accent = accent, filled = true) }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.saves.take(20)) { entry ->
                            SaveRow(entry, accent) { onOpen(entry) }
                        }
                    }
                }
            }
        }

        Column(Modifier.weight(0.75f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            GlassPanel(Modifier.fillMaxWidth(), accent = accent) {
                SectionHeader("Session", "Detected format and integrity", accent)
                Spacer(Modifier.height(10.dp))
                val session = state.session
                if (session == null) {
                    Text(
                        "Nothing loaded. The editor never modifies a file on import - a backup of the original bytes is kept before any export.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Cyber.TextMuted
                    )
                } else {
                    InfoRow("Game", session.profile.displayName)
                    InfoRow("Edition", session.profile.edition)
                    InfoRow("Format confidence", "${session.loaded.decoded.confidence}%")
                    InfoRow("Players", "${session.database.playerCount}")
                    InfoRow("Teams", "${session.database.teamCount}")
                    InfoRow("Container", if (session.isStfs) "Xbox 360 STFS (${session.loaded.stfs?.magic?.trim()})" else "Raw payload")
                    InfoRow("Edited players", "${session.database.changesCount()}")
                    Spacer(Modifier.height(8.dp))
                    NeonButton("Open player database", {
                        state.screen = Screen.PLAYER_DB
                    }, accent = accent, filled = true)
                }
            }

            GlassPanel(Modifier.fillMaxWidth().weight(1f), accent = accent) {
                SectionHeader("Verified capabilities", "Only enabled where the format was decoded", accent)
                Spacer(Modifier.height(8.dp))
                CapabilityRow("Edit payload decrypt / encrypt", true, accent)
                CapabilityRow("Player attributes, positions, skills", true, accent)
                CapabilityRow("Master League squad editing", true, accent)
                CapabilityRow("STFS extract + hash chain rebuild", true, accent)
                CapabilityRow("Career budget / salary offsets", false, accent)
                CapabilityRow("RSA re-signing of the package", false, accent)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Fields that are not decoded are never shown as editable. See About for the full matrix.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Cyber.TextFaint
                )
            }
        }
    }
}

@Composable
private fun GameCard(profile: GameProfile, accent: Color, count: Int, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Brush.linearGradient(listOf(Cyber.Panel, Cyber.Surface)))
            .border(1.dp, if (count > 0) accent.copy(alpha = 0.6f) else Cyber.Border, RoundedCornerShape(14.dp))
            .padding(16.dp)
    ) {
        Text(profile.displayName.uppercase(), style = MaterialTheme.typography.headlineMedium, color = Cyber.Text)
        Text(profile.edition, style = MaterialTheme.typography.bodySmall, color = Cyber.TextMuted)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(8.dp).clip(RoundedCornerShape(50))
                    .background(if (count > 0) Cyber.Lime else Cyber.TextFaint)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (count > 0) "$count save${if (count == 1) "" else "s"} ready" else "No save imported",
                style = MaterialTheme.typography.labelMedium,
                color = if (count > 0) Cyber.Lime else Cyber.TextFaint
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "Club staff records · 632-byte stride · name field at +0x14",
            style = MaterialTheme.typography.bodySmall,
            color = Cyber.TextFaint
        )
    }
}

@Composable
fun SaveRow(entry: SaveEntry, accent: Color, onOpen: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Cyber.Panel.copy(alpha = 0.6f))
            .border(1.dp, Cyber.Border, RoundedCornerShape(10.dp))
            .clickable(onClick = onOpen)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(entry.name, style = MaterialTheme.typography.titleMedium, color = Cyber.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${formatBytes(entry.bytes)} · ${entry.profile ?: "unknown format"}",
                style = MaterialTheme.typography.bodySmall,
                color = Cyber.TextMuted
            )
        }
        Text("OPEN", style = MaterialTheme.typography.labelLarge.copy(fontSize = 10.sp), color = accent)
    }
}

@Composable
fun InfoRow(label: String, value: String, accent: Color = Cyber.Cyan) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = Cyber.TextMuted, modifier = Modifier.weight(1f))
        Text(value, style = NumberStyle.copy(fontSize = 11.sp), color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun CapabilityRow(label: String, supported: Boolean, accent: Color) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(14.dp).clip(RoundedCornerShape(4.dp))
                .background(if (supported) accent.copy(alpha = 0.2f) else Cyber.PanelHigh)
                .border(1.dp, if (supported) accent.copy(alpha = 0.7f) else Cyber.Border, RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                if (supported) "✓" else "—",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                color = if (supported) accent else Cyber.TextFaint
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = if (supported) Cyber.Text else Cyber.TextFaint
        )
    }
}

@Composable
fun SaveManagerScreen(state: EditorState, accent: Color, onImport: () -> Unit, onExport: () -> Unit) {
    Row(Modifier.fillMaxSize().padding(18.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassPanel(Modifier.fillMaxWidth(), accent = accent, glow = true) {
                SectionHeader("Save manager", "Import · export · backup · restore", accent) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NeonButton("Import", onImport, accent = accent)
                        NeonButton("Export + verify", onExport, accent = accent, enabled = state.canExport, filled = true)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Metric("Saves", "${state.saves.size}", accent)
                    Metric("Backups", "${state.backups.size}", accent)
                    Metric("Edited", "${state.editedCount}", accent)
                    Metric(
                        "Verification",
                        state.nativeVerification?.let { if (it.ok) "PASS" else "FAIL" }
                            ?: state.verification?.let { if (it.ok) "PASS" else "FAIL" }
                            ?: "—",
                        accent
                    )
                }
            }

            state.native?.let { backup ->
                GlassPanel(Modifier.fillMaxWidth(), accent = accent) {
                    SectionHeader(
                        "Backup contents",
                        "${backup.sourceName} · ${backup.packages.size} save package(s)",
                        accent
                    ) {
                        NeonButton("Report", { state.showDiagnostics() }, accent = Cyber.TextMuted)
                    }
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(backup.packages) { pkg ->
                            val selected = state.nativePackage?.dataPath == pkg.dataPath
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (selected) accent.copy(alpha = 0.12f) else Cyber.Panel.copy(alpha = 0.5f))
                                    .border(
                                        1.dp,
                                        if (selected) accent.copy(alpha = 0.55f) else Cyber.Border,
                                        RoundedCornerShape(9.dp)
                                    )
                                    .clickable { state.selectNativePackage(pkg) }
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        pkg.label(),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = Cyber.Text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "${pkg.dataPath} · ${formatBytes(pkg.bytes.size.toLong())} · " +
                                            "${pkg.save.teams.size} teams · ${pkg.save.players.size} players",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Cyber.TextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    if (selected) "OPEN" else "LOAD",
                                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 10.sp),
                                    color = accent
                                )
                            }
                        }
                    }
                }
            }

            GlassPanel(Modifier.fillMaxWidth().weight(1f), accent = accent) {
                SectionHeader("Library", "Tap a save to open it", accent)
                Spacer(Modifier.height(8.dp))
                if (state.saves.isEmpty()) {
                    EmptyState("Library empty", "Import a save to begin. Original bytes are preserved untouched.")
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.saves) { entry ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) {
                                    SaveRow(entry, accent) { state.openFile(entry.file) }
                                }
                                Spacer(Modifier.width(8.dp))
                                NeonButton("Delete", { state.delete(entry) }, accent = Cyber.Magenta)
                            }
                        }
                    }
                }
            }
        }

        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassPanel(Modifier.fillMaxWidth(), accent = accent) {
                SectionHeader("Integrity", "Round-trip verification of the last export", accent)
                Spacer(Modifier.height(8.dp))
                val session = state.session
                val native = state.nativeSession
                if (session == null && native != null) {
                    InfoRow("Detected game", native.pkg.save.header.gameLabel)
                    InfoRow("Source", "Android native port")
                    InfoRow("Save type", native.saveType.label)
                    InfoRow("Package", native.pkg.dataPath.substringAfterLast('/'))
                    InfoRow("Payload", formatBytes(native.save.bytes.size.toLong()))
                    InfoRow("Edited fields", "${native.changedCount}")
                    state.nativeVerification?.let { v ->
                        InfoRow(
                            "Last verification",
                            if (v.ok) "PASSED · ${v.changedBytes} bytes rewritten" else "FAILED",
                            if (v.ok) Cyber.Lime else Cyber.Magenta
                        )
                    }
                    InfoRow("Container", "None - plain directory, no STFS")
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Career tables are parsed structurally from the payload; export re-imports " +
                            "the rebuilt archive and compares every edited field before writing.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Cyber.TextFaint
                    )
                } else if (session == null) {
                    Text("Open a save to inspect its container.", style = MaterialTheme.typography.bodyMedium, color = Cyber.TextMuted)
                } else {
                    InfoRow("Detected game", session.profile.displayName)
                    InfoRow("Save type", session.loaded.source.name)
                    InfoRow("Encryption", "PES key (${session.profile.headerSize}-byte header)")
                    InfoRow("STFS hashes", if (session.isStfs) "Rebuilt on export" else "n/a")
                    state.verification?.let { v ->
                        InfoRow("Last verification", if (v.ok) "PASSED" else "FAILED", if (v.ok) Cyber.Lime else Cyber.Magenta)
                        v.issues.forEach {
                            Text("• $it", style = MaterialTheme.typography.bodySmall, color = Cyber.Magenta)
                        }
                        if (v.stfsHashesValid) Text("• STFS hash chain valid", style = MaterialTheme.typography.bodySmall, color = Cyber.Lime)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NeonButton("Backup original", { state.makeBackup() }, accent = accent, enabled = session != null)
                        NeonButton("Compare", { state.runComparison() }, accent = accent, enabled = session != null)
                    }
                }
            }

            GlassPanel(Modifier.fillMaxWidth().weight(1f), accent = accent) {
                SectionHeader("Backups", "Restore never overwrites the modified file", accent)
                Spacer(Modifier.height(8.dp))
                if (state.backups.isEmpty()) {
                    Text("No backups yet. Create one before exporting.", style = MaterialTheme.typography.bodySmall, color = Cyber.TextFaint)
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.backups) { backup ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.weight(1f)) {
                                    Text(backup.originalName, style = MaterialTheme.typography.titleMedium, color = Cyber.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(formatBytes(backup.size), style = MaterialTheme.typography.bodySmall, color = Cyber.TextMuted)
                                }
                                NeonButton("Restore", { state.restore(backup) }, accent = accent)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CompareScreen(state: EditorState, accent: Color) {
    val report = state.comparison
    Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassPanel(Modifier.fillMaxWidth(), accent = accent) {
            SectionHeader("Original vs modified", "Byte-level and field-level comparison", accent) {
                NeonButton("Re-run", { state.runComparison() }, accent = accent, enabled = state.isOpen)
            }
            Spacer(Modifier.height(10.dp))
            if (report == null) {
                Text("Run a comparison from the save manager.", style = MaterialTheme.typography.bodyMedium, color = Cyber.TextMuted)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Metric("Result", if (report.identical) "IDENTICAL" else "CHANGED", accent)
                    Metric("Diff bytes", "${report.diffBytes}", accent)
                    Metric("Regions", "${report.regions.size}", accent)
                    Metric("Field edits", "${report.fieldChanges.size}", accent)
                }
            }
        }
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassPanel(Modifier.weight(1f).fillMaxHeight(), accent = accent) {
                SectionHeader("Changed regions", "Offsets are relative to the payload", accent)
                Spacer(Modifier.height(8.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(report?.regions?.take(400) ?: emptyList()) { region ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "0x%08X".format(region.offset),
                                style = NumberStyle.copy(fontSize = 11.sp),
                                color = accent
                            )
                            Spacer(Modifier.width(12.dp))
                            Text("${region.length} bytes", style = MaterialTheme.typography.bodySmall, color = Cyber.TextMuted)
                        }
                    }
                }
            }
            GlassPanel(Modifier.weight(1f).fillMaxHeight(), accent = accent) {
                SectionHeader("Field changes", "Decoded from the player table", accent)
                Spacer(Modifier.height(8.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(report?.fieldChanges ?: emptyList()) { change ->
                        Text(change, style = MaterialTheme.typography.bodySmall, color = Cyber.Text)
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(state: EditorState, accent: Color, onReload: () -> Unit) {
    Row(Modifier.fillMaxSize().padding(18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        GlassPanel(Modifier.weight(1f).fillMaxHeight(), accent = accent) {
            SectionHeader("Appearance", "Accent lighting", accent)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Accent.entries.forEach { option ->
                    Chip(option.label, state.accent == option, option.color) { state.accent = option }
                }
            }
            Spacer(Modifier.height(16.dp))
            Divider()
            Spacer(Modifier.height(16.dp))
            SectionHeader("Editing", "Safety preferences", accent)
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Chip("Confirm destructive actions", true, accent) {}
                Spacer(Modifier.width(8.dp))
                Chip("Auto backup on export", true, accent) {}
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Originals are never overwritten: every export is verified by decrypting it again and re-reading the edited records.",
                style = MaterialTheme.typography.bodySmall,
                color = Cyber.TextMuted
            )
            Spacer(Modifier.height(16.dp))
            Divider()
            Spacer(Modifier.height(16.dp))
            SectionHeader("Storage", "Private app storage", accent)
            Spacer(Modifier.height(8.dp))
            InfoRow("Saves", "${state.saves.size}")
            InfoRow("Backups", "${state.backups.size}")
            InfoRow("History entries", "${state.history.size}")
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NeonButton("Clear history", { state.store.clearHistory(); state.refreshLists() }, accent = Cyber.Magenta)
                NeonButton("Refresh", onReload, accent = accent)
            }
        }
        GlassPanel(Modifier.weight(1f).fillMaxHeight(), accent = accent) {
            SectionHeader("Compatibility", "What this build can do", accent)
            Spacer(Modifier.height(10.dp))
            InfoRow("Architecture", "ARMv8.0-A safe (no native code)")
            InfoRow("Minimum Android", "7.0 (API 24)")
            InfoRow("Orientation", "Landscape")
            InfoRow("Internet", "Not required")
            InfoRow("Permissions", "None")
            InfoRow("Accounts", "None")
            Spacer(Modifier.height(14.dp))
            Text(
                "This release was compiled without NDK components, so it cannot require ARMv8.2 or LSE atomics. All crypto and parsing is pure Kotlin.",
                style = MaterialTheme.typography.bodySmall,
                color = Cyber.TextMuted
            )
            Spacer(Modifier.height(14.dp))
            SectionHeader("Change history", "Most recent first", accent)
            Spacer(Modifier.height(8.dp))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                items(state.history.take(60)) { line ->
                    Text(line, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp), color = Cyber.TextMuted)
                }
            }
        }
    }
}

@Composable
fun AboutScreen(accent: Color) {
    Row(Modifier.fillMaxSize().padding(18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        GlassPanel(Modifier.weight(1f).fillMaxHeight(), accent = accent, glow = true) {
            Text("TYPHON", style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 8.sp), color = accent)
            Spacer(Modifier.height(4.dp))
            Text("Lhoucine", style = MaterialTheme.typography.displayLarge.copy(fontSize = 30.sp), color = Cyber.Text)
            Spacer(Modifier.height(10.dp))
            Text(
                "Master League save editor for PES 2018 on Xbox 360 (Europe). " +
                    "Built as a native Android application with a pure-Kotlin save engine.",
                style = MaterialTheme.typography.bodyMedium,
                color = Cyber.TextMuted
            )
            Spacer(Modifier.height(16.dp))
            Divider()
            Spacer(Modifier.height(14.dp))
            InfoRow("Version", BuildConfig.VERSION_NAME)
            InfoRow("Package", BuildConfig.APPLICATION_ID)
            InfoRow("Engine", "PES bit-field + STFS")
            InfoRow("Build type", BuildConfig.BUILD_TYPE.uppercase())
            Spacer(Modifier.height(14.dp))
            Text(
                "Credits",
                style = MaterialTheme.typography.labelLarge,
                color = Cyber.Text
            )
            Text(
                "Save layout knowledge derived from 4ccEditor (c) 2020 The 4chan Cup, zlib licence. " +
                    "Container crypto ported from pesXdecrypter (public domain / Unlicense). " +
                    "STFS structure per the Free60 specification.",
                style = MaterialTheme.typography.bodySmall,
                color = Cyber.TextMuted
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "No game files, no copyrighted artwork and no account data are bundled. " +
                    "This tool edits saves you already own.",
                style = MaterialTheme.typography.bodySmall,
                color = Cyber.TextFaint
            )
        }
        GlassPanel(Modifier.weight(1f).fillMaxHeight(), accent = accent) {
            SectionHeader("Feature matrix", "Verified against the decoder", accent)
            Spacer(Modifier.height(8.dp))
            MatrixLine("PES 2018 edit payload", "Supported", accent)
            MatrixLine("Player attributes (23)", "Supported", accent)
            MatrixLine("Positions / playable roles", "Supported", accent)
            MatrixLine("41 skills, 7 COM styles", "Supported (27 in 2018)", accent)
            MatrixLine("Names, shirt names, age", "Supported", accent)
            MatrixLine("Appearance fields", "Supported (verified subset)", accent)
            MatrixLine("Team / club names and squads", "Read + squad editing", accent)
            MatrixLine("Career budget & contracts", "Unavailable - not decoded", accent, false)
            MatrixLine("Career statistics", "Unavailable - not decoded", accent, false)
            MatrixLine("RSA package signature", "Unavailable - needs keyvault", accent, false)
            Spacer(Modifier.height(10.dp))
            Text(
                "Unavailable rows are intentionally not editable anywhere in the app.",
                style = MaterialTheme.typography.bodySmall,
                color = Cyber.TextFaint
            )
        }
    }
}

@Composable
private fun MatrixLine(label: String, value: String, accent: Color, supported: Boolean = true) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = if (supported) Cyber.Text else Cyber.TextFaint, modifier = Modifier.weight(1f))
        Text(
            value,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
            color = if (supported) accent else Cyber.Magenta
        )
    }
}

@Composable
fun DiagnosisPanel(loadedName: String, stfs: StfsPackage?) {
    GlassPanel(Modifier.fillMaxWidth(), accent = Cyber.Cyan) {
        SectionHeader("Container report", loadedName, Cyber.Cyan)
        stfs?.let {
            it.describe().lines().forEach { line ->
                Text(line, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp), color = Cyber.TextMuted)
            }
        }
    }
}
