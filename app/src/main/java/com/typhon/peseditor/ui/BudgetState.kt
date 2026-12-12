package com.typhon.peseditor.ui

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.NativePackage
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.SaveImporter
import com.typhon.peseditor.save.SaveStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** The two screens this editor has. */
enum class Screen(val label: String, val glyph: String) {
    SAVE("Save file", "SV"),
    BUDGETS("Budgets", "EUR")
}

/**
 * One imported PES 2018 Master League package and the two budget edits.
 *
 * The transfer budget is stored directly. The salary budget is not: the game shows the salary
 * cap minus the squad's wages, so the app asks for the value the game shows now and writes the
 * cap that makes the new value appear.
 */
class BudgetState(
    private val store: SaveStore,
    private val scope: CoroutineScope
) {
    var screen by mutableStateOf(Screen.SAVE)
    var accent by mutableStateOf(Accent.CYAN)

    var backup by mutableStateOf<NativeBackup?>(null)
    var pkg by mutableStateOf<NativePackage?>(null)
    var sourceName by mutableStateOf<String?>(null)

    /** Values read from the loaded save. */
    var original by mutableStateOf<MlBudget.Values?>(null)

    var transferDraft by mutableStateOf("")
    var salaryCurrentDraft by mutableStateOf("")
    var salaryNewDraft by mutableStateOf("")

    var busy by mutableStateOf<String?>(null)
    var banner by mutableStateOf<String?>(null)
    var lastError by mutableStateOf<String?>(null)
    var lastExported by mutableStateOf<String?>(null)

    val isLoaded: Boolean get() = pkg != null
    val budgetsReadable: Boolean get() = original != null
    val canExport: Boolean get() = pkg != null && budgetsReadable

    /** The cap implied by the drafts. Null when a salary draft is unusable. */
    fun plannedCap(): Long? {
        val start = original ?: return null
        val current = parse(salaryCurrentDraft) ?: return null
        val wanted = parse(salaryNewDraft) ?: return null
        return MlBudget.capFor(start.salaryCap, current, wanted)
    }

    val changed: Boolean
        get() {
            val start = original ?: return false
            val transfer = parse(transferDraft) ?: return false
            val cap = plannedCap() ?: return transfer != start.transfer
            return transfer != start.transfer || cap != start.salaryCap
        }

    fun importFromUri(uri: Uri, name: String?) {
        scope.launch {
            busy = "Reading save"
            try {
                val bytes = withContext(Dispatchers.IO) { store.readUri(uri) }
                open(bytes, name ?: "save.zip")
            } catch (e: Exception) {
                lastError = e.message ?: "Import failed"
            } finally {
                busy = null
            }
        }
    }

    fun openFile(file: File) {
        scope.launch {
            busy = "Reading save"
            try {
                open(withContext(Dispatchers.IO) { file.readBytes() }, file.name)
            } catch (e: Exception) {
                lastError = "Could not read ${file.name}: ${e.message}"
            } finally {
                busy = null
            }
        }
    }

    private suspend fun open(bytes: ByteArray, name: String) {
        val outcome = withContext(Dispatchers.Default) { SaveImporter.import(bytes, name) }
        if (outcome !is ImportOutcome.Native) {
            lastError = "This is not a native-port PES 2018 save. Pick a backup ZIP or a data.bin."
            return
        }
        val master = outcome.backup.packages.firstOrNull {
            it.saveType == NativeSaveType.MASTER_LEAGUE && !it.backupCopy
        }
        if (master == null) {
            lastError = "${name} holds no PES 2018 Master League save."
            return
        }
        val values = withContext(Dispatchers.Default) { MlBudget.read(master.bytes) }
        backup = outcome.backup
        pkg = master
        sourceName = name
        original = values
        transferDraft = values?.transfer?.toString().orEmpty()
        salaryCurrentDraft = ""
        salaryNewDraft = ""
        lastExported = null
        banner = if (values != null) {
            "${master.save.header.gameLabel} Master League loaded"
        } else {
            "The budget block was not recognised at 0x%X".format(MlBudget.TRANSFER_OFFSET)
        }
        screen = if (values != null) Screen.BUDGETS else Screen.SAVE
    }

    /** The payload with both words written, or null when a value cannot be used. */
    private fun editedPayload(): ByteArray? {
        val current = pkg ?: return null
        val start = original ?: run {
            lastError = "The budget block in this save was not recognised, so nothing can be written."
            return null
        }
        val transfer = parse(transferDraft)
        if (transfer == null || transfer > MlBudget.MAX) {
            lastError = "Enter a valid transfer budget."
            return null
        }
        val cap = when {
            salaryNewDraft.isBlank() && salaryCurrentDraft.isBlank() -> start.salaryCap
            else -> plannedCap() ?: run {
                lastError = "Enter the salary the game shows now and the new salary budget. " +
                    "The current value must be between 0 and ${start.salaryCap}."
                return null
            }
        }
        val payload = current.bytes.copyOf()
        if (!MlBudget.write(payload, transfer, cap)) {
            lastError = "The budget block was not recognised, so nothing was written."
            return null
        }
        val source = backup ?: return null
        return if (source.archive) source.rebuild(mapOf(current.dataPath to payload)) else payload
    }

    fun exportToUri(uri: Uri) {
        scope.launch {
            busy = "Rebuilding save"
            try {
                val expected = withContext(Dispatchers.Default) { editedPayload() } ?: return@launch
                val issue = withContext(Dispatchers.Default) { verify(expected) }
                if (issue != null) {
                    lastError = issue
                    return@launch
                }
                withContext(Dispatchers.IO) { store.exportToUri(uri, expected) }
                lastExported = sourceName
                banner = "Exported and re-read · ${expected.size} bytes"
            } catch (e: Exception) {
                lastError = "Export failed: ${e.message}"
            } finally {
                busy = null
            }
        }
    }

    /** Re-imports the export and checks both words and every other byte. */
    private fun verify(bytes: ByteArray): String? {
        val current = pkg ?: return "No save loaded"
        val start = original ?: return "No budget block"
        val transfer = parse(transferDraft) ?: return "Bad transfer value"
        val cap = plannedCap() ?: start.salaryCap
        val outcome = try {
            SaveImporter.import(bytes, "export.zip")
        } catch (e: Exception) {
            return "The export could not be re-imported: ${e.message}"
        }
        if (outcome !is ImportOutcome.Native) return "The export is not a native backup any more"
        val again = outcome.backup.packageFor(current.dataPath)
            ?: return "The export lost ${current.dataPath}"
        val values = MlBudget.read(again.bytes)
            ?: return "The exported budget block was not recognised"
        if (values.transfer != (transfer / MlBudget.UNIT) * MlBudget.UNIT) {
            return "The exported transfer budget does not read back as written"
        }
        if (values.salaryCap != (cap / MlBudget.UNIT) * MlBudget.UNIT) {
            return "The exported salary word does not read back as written"
        }
        val allowed = listOf(
            MlBudget.TRANSFER_OFFSET until MlBudget.TRANSFER_OFFSET + 4,
            MlBudget.SALARY_OFFSET until MlBudget.SALARY_OFFSET + 4
        )
        val base = current.bytes
        var outside = 0
        for (i in base.indices) {
            if (i < again.bytes.size && base[i] != again.bytes[i] && allowed.none { i in it }) outside++
        }
        if (outside > 0) return "$outside byte(s) changed outside the two budget words"
        return null
    }

    fun revertDrafts() {
        val values = original ?: return
        transferDraft = values.transfer.toString()
        salaryCurrentDraft = ""
        salaryNewDraft = ""
        banner = "Drafts reset to the values read from the save"
    }

    fun clearError() {
        lastError = null
    }

    fun wageBill(): Long? {
        val values = original ?: return null
        val shown = parse(salaryCurrentDraft) ?: return null
        return MlBudget.wages(values.salaryCap, shown)
    }

    private fun parse(text: String): Long? = text.trim().replace(",", "").toLongOrNull()
}
