package com.typhon.peseditor.ui

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.typhon.peseditor.save.ImportFailure
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.NativePackage
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.SaveException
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
 * Everything the two screens need: one imported PES 2018 Master League package, its two budget
 * values, and the export path.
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

    /** Budgets read from the loaded save, in the save's currency units. */
    var original by mutableStateOf<MlBudget.Values?>(null)

    /** Drafts, held as text so the user can type freely. */
    var transferDraft by mutableStateOf("")
    var salaryDraft by mutableStateOf("")

    var busy by mutableStateOf<String?>(null)
    var banner by mutableStateOf<String?>(null)
    var lastError by mutableStateOf<String?>(null)
    var lastExported by mutableStateOf<String?>(null)

    val isLoaded: Boolean get() = pkg != null
    val budgetsReadable: Boolean get() = original != null
    val canExport: Boolean get() = pkg != null

    val changed: Boolean
        get() {
            val start = original ?: return false
            return parse(transferDraft)?.let { it != start.transfer } == true ||
                parse(salaryDraft)?.let { it != start.salaryCap } == true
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
        salaryDraft = values?.salaryCap?.toString().orEmpty()
        lastExported = null
        banner = if (values != null) {
            "${master.save.header.gameLabel} Master League loaded"
        } else {
            "${master.save.header.gameLabel} Master League loaded, but the budget block was not recognised"
        }
        screen = if (values != null) Screen.BUDGETS else Screen.SAVE
    }

    /** Writes the drafts into the save and returns the bytes to export. */
    private fun editedBytes(): ByteArray? {
        val current = pkg ?: return null
        val transfer = parse(transferDraft)
        val salary = parse(salaryDraft)
        if (transfer == null || salary == null) {
            lastError = "Enter a whole number for both budgets."
            return null
        }
        if (transfer > MlBudget.MAX || salary > MlBudget.MAX) {
            lastError = "The largest budget is ${"%,d".format(MlBudget.MAX)}."
            return null
        }
        val payload = current.bytes.copyOf()
        if (!MlBudget.write(payload, transfer, salary)) {
            lastError = "The budget block in this save was not recognised, so nothing was written."
            return null
        }
        val source = backup ?: return null
        return if (source.archive) source.rebuild(mapOf(current.dataPath to payload)) else payload
    }

    fun exportToUri(uri: Uri) {
        scope.launch {
            busy = "Rebuilding save"
            try {
                val bytes = withContext(Dispatchers.Default) { editedBytes() } ?: return@launch
                val check = withContext(Dispatchers.Default) { verify(bytes) }
                if (check != null) {
                    lastError = check
                    return@launch
                }
                withContext(Dispatchers.IO) { store.exportToUri(uri, bytes) }
                lastExported = sourceName
                banner = "Exported and re-read · ${bytes.size} bytes"
            } catch (e: Exception) {
                lastError = "Export failed: ${e.message}"
            } finally {
                busy = null
            }
        }
    }

    /** Re-imports the produced bytes and re-reads both budgets. Returns an issue, or null. */
    private fun verify(bytes: ByteArray): String? {
        val current = pkg ?: return "No save loaded"
        val transfer = parse(transferDraft) ?: return "Bad transfer value"
        val salary = parse(salaryDraft) ?: return "Bad salary value"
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
        if (values.transfer != (transfer / MlBudget.UNIT) * MlBudget.UNIT ||
            values.salaryCap != (salary / MlBudget.UNIT) * MlBudget.UNIT
        ) {
            return "The exported budgets do not read back as written"
        }
        return null
    }

    /** Resets the drafts to the values in the loaded save. */
    fun revertDrafts() {
        val values = original ?: return
        transferDraft = values.transfer.toString()
        salaryDraft = values.salaryCap.toString()
        banner = "Drafts reset to the values read from the save"
    }

    fun saveWorkingCopy() {
        val file = store.savesDir.listFiles()?.firstOrNull { it.name == sourceName } ?: return
        val bytes = editedBytes() ?: return
        scope.launch {
            withContext(Dispatchers.IO) { store.saveWorkingCopy(file, bytes) }
            banner = "Saved into ${file.name}"
        }
    }

    fun clearError() {
        lastError = null
    }

    private fun parse(text: String): Long? = text.trim().replace(",", "").toLongOrNull()

    /** Human text for the import report and any failure. */
    fun describeFailure(error: ImportFailure): String = error.headline

    @Suppress("unused")
    private fun unusedSaveException(e: SaveException): String = e.message ?: ""
}
