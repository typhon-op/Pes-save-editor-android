package com.typhon.peseditor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.typhon.peseditor.save.MlBudget

/**
 * The whole app: one screen to import and export the save, one screen to set the two Master
 * League budgets.
 */
@Composable
fun TyphonRoot(
    state: BudgetState,
    onImport: () -> Unit,
    onExport: () -> Unit
) {
    TyphonTheme {
        Box(Modifier.fillMaxSize().background(Cyber.Background)) {
            StadiumBackdrop(state.accent.color)
            Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Header(state, onImport, onExport)
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    when (state.screen) {
                        Screen.SAVE -> SaveScreen(state, onImport, onExport)
                        Screen.BUDGETS -> BudgetScreen(state, onExport)
                    }
                }
            }

            state.busy?.let { label ->
                Box(
                    Modifier.fillMaxSize().background(Cyber.Background.copy(alpha = 0.8f)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = state.accent.color, strokeWidth = 2.dp)
                        Spacer(Modifier.height(12.dp))
                        Text(label.uppercase(), style = MaterialTheme.typography.labelLarge, color = Cyber.Text)
                    }
                }
            }

            state.banner?.let { message ->
                Box(Modifier.align(Alignment.BottomCenter).padding(18.dp)) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Cyber.PanelHigh)
                            .border(1.dp, state.accent.color.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(message, style = MaterialTheme.typography.bodyMedium, color = Cyber.Text)
                        Spacer(Modifier.width(14.dp))
                        Text(
                            "DISMISS",
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 10.sp),
                            color = state.accent.color,
                            modifier = Modifier.clickable { state.banner = null }
                        )
                    }
                }
            }

            state.lastError?.let { error ->
                AlertDialog(
                    onDismissRequest = { state.clearError() },
                    title = { Text("Could not complete that action", color = Cyber.Text) },
                    text = { Text(error, color = Cyber.TextMuted) },
                    confirmButton = {
                        TextButton(onClick = { state.clearError() }) {
                            Text("OK", color = state.accent.color)
                        }
                    },
                    containerColor = Cyber.Panel
                )
            }
        }
    }
}

@Composable
private fun Header(state: BudgetState, onImport: () -> Unit, onExport: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "TYPHON",
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Black),
            color = state.accent.color
        )
        Spacer(Modifier.width(10.dp))
        Text(
            "PES 2018 · MASTER LEAGUE BUDGETS",
            style = MaterialTheme.typography.labelLarge,
            color = Cyber.TextMuted
        )
        Spacer(Modifier.weight(1f))
        Tab(state, Screen.SAVE)
        Spacer(Modifier.width(6.dp))
        Tab(state, Screen.BUDGETS)
        Spacer(Modifier.width(14.dp))
        NeonButton("Import", onImport, accent = state.accent.color)
        Spacer(Modifier.width(8.dp))
        NeonButton(
            "Export",
            onExport,
            accent = state.accent.color,
            filled = true,
            enabled = state.canExport
        )
    }
}

@Composable
private fun Tab(state: BudgetState, target: Screen) {
    val selected = state.screen == target
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) state.accent.color.copy(alpha = 0.16f) else Cyber.Panel)
            .border(
                1.dp,
                if (selected) state.accent.color.copy(alpha = 0.7f) else Cyber.Border,
                RoundedCornerShape(50)
            )
            .clickable { state.screen = target }
            .padding(horizontal = 13.dp, vertical = 7.dp)
    ) {
        Text(
            target.label.uppercase(),
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) state.accent.color else Cyber.TextMuted
        )
    }
}

// ------------------------------------------------------------------- save file

@Composable
private fun SaveScreen(state: BudgetState, onImport: () -> Unit, onExport: () -> Unit) {
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        GlassPanel(Modifier.weight(1f).fillMaxSize(), accent = state.accent.color, glow = true) {
            SectionHeader(
                "Save file",
                "Import a PES 2018 Master League backup or data.bin",
                state.accent.color
            )
            Spacer(Modifier.height(10.dp))
            if (!state.isLoaded) {
                Text(
                    "Nothing loaded. Import a backup ZIP from the PES 2018 Android port, or a single " +
                        "data.bin from a Master League slot.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Cyber.TextMuted
                )
                Spacer(Modifier.height(12.dp))
                NeonButton("Import save", onImport, accent = state.accent.color, filled = true)
            } else {
                InfoRow("File", state.sourceName ?: "—")
                InfoRow("Package", state.pkg?.dataPath ?: "—")
                InfoRow("Game", state.pkg?.save?.header?.gameLabel ?: "—")
                InfoRow("Save type", state.pkg?.saveType?.label ?: "—")
                InfoRow("Payload", "${state.pkg?.bytes?.size ?: 0} bytes")
                Spacer(Modifier.height(10.dp))
                Divider()
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NeonButton("Import another", onImport, accent = state.accent.color)
                    NeonButton(
                        "Export save",
                        onExport,
                        accent = state.accent.color,
                        filled = true,
                        enabled = state.canExport
                    )
                    NeonButton("Set budgets", { state.screen = Screen.BUDGETS }, accent = Cyber.Purple)
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    caseInfo(state),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.budgetsReadable) Cyber.TextMuted else Cyber.Magenta
                )
            }
            state.lastExported?.let {
                Spacer(Modifier.height(10.dp))
                Text(
                    "Exported: $it",
                    style = MaterialTheme.typography.bodySmall,
                    color = Cyber.Lime
                )
            }
        }
    }
}

private fun caseInfo(state: BudgetState): String =
    if (state.budgetsReadable) {
        "The budget block was recognised in this save. Open Budgets to change it."
    } else {
        "The budget block was not recognised at 0x%X. This save may use a different layout."
            .format(MlBudget.TRANSFER_OFFSET)
    }

// --------------------------------------------------------------------- budgets

@Composable
private fun BudgetScreen(state: BudgetState, onExport: () -> Unit) {
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        GlassPanel(Modifier.weight(1f).fillMaxSize(), accent = state.accent.color, glow = true) {
            SectionHeader(
                "Master League budgets",
                if (state.budgetsReadable) "Read from this save" else "Load a save whose budget block is recognised",
                state.accent.color
            )
            Spacer(Modifier.height(12.dp))
            if (!state.isLoaded) {
                Text(
                    "Import a PES 2018 Master League save first.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Cyber.TextMuted
                )
                return@GlassPanel
            }

            NumberField("Transfer budget", state.transferDraft, state.accent.color) {
                state.transferDraft = it
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Stored at 0x%X as a u32 big-endian count of %d. The three supplied saves read " +
                    "67,600,200 / 47,335,800 / 47,335,800, exactly the game's Transfer Budget."
                    .format(MlBudget.TRANSFER_OFFSET, MlBudget.UNIT),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                color = Cyber.TextFaint
            )

            Spacer(Modifier.height(14.dp))
            Divider()
            Spacer(Modifier.height(10.dp))

            Text(
                "SALARY BUDGET",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                color = Cyber.TextFaint
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "The game shows the salary cap minus the squad's wages. That cap is 0x%X and it is " +
                    "the same in all three saves, so the displayed value cannot be read from the file " +
                    "alone. Tell the app what the game shows now and what you want, and it writes the cap."
                    .format(MlBudget.SALARY_OFFSET),
                style = MaterialTheme.typography.bodySmall,
                color = Cyber.TextMuted
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                NumberField("Salary the game shows now", state.salaryCurrentDraft, state.accent.color) {
                    state.salaryCurrentDraft = it
                }
                NumberField("New salary budget", state.salaryNewDraft, state.accent.color) {
                    state.salaryNewDraft = it
                }
            }
            state.original?.let { values ->
                Spacer(Modifier.height(6.dp))
                Text(
                    "Cap in this save: %s".format("%,d".format(values.salaryCap)),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                    color = Cyber.TextFaint
                )
            }
            state.wageBill()?.let { wages ->
                Text(
                    "Wage bill implied: %s".format("%,d".format(wages)),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                    color = Cyber.TextFaint
                )
            }

            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NeonButton("Revert", { state.revertDrafts() }, accent = Cyber.TextMuted)
                NeonButton(
                    "Save and export",
                    onExport,
                    accent = state.accent.color,
                    filled = true,
                    enabled = state.canExport
                )
            }
            Spacer(Modifier.height(14.dp))
            Divider()
            Spacer(Modifier.height(10.dp))
            state.original?.let { values ->
                InfoRow("Transfer budget in file", values.transfer.toString())
                InfoRow("Salary cap in file", values.salaryCap.toString())
            }
            InfoRow("Transfer word", "0x%X · u32 big-endian".format(MlBudget.TRANSFER_OFFSET))
            InfoRow("Salary cap word", "0x%X · u32 big-endian".format(MlBudget.SALARY_OFFSET))
        }
    }
}

@Composable
private fun NumberField(
    label: String,
    value: String,
    accent: androidx.compose.ui.graphics.Color,
    onChange: (String) -> Unit
) {
    Column {
        Text(
            label.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
            color = Cyber.TextFaint
        )
        Spacer(Modifier.height(5.dp))
        Box(
            Modifier
                .width(250.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Cyber.PanelHigh)
                .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(9.dp))
                .padding(horizontal = 12.dp, vertical = 11.dp)
        ) {
            BasicTextField(
                value = value,
                onValueChange = { text -> onChange(text.filter { it.isDigit() }.take(9)) },
                singleLine = true,
                textStyle = TextStyle(color = Cyber.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
                cursorBrush = SolidColor(accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
        Text(
            "Largest: %s".format("%,d".format(MlBudget.MAX)),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
            color = Cyber.TextFaint
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = Cyber.TextMuted,
            modifier = Modifier.width(190.dp)
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            color = Cyber.Text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}
