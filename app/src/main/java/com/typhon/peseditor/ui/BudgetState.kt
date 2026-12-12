package com.typhon.peseditor.ui

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.typhon.peseditor.BuildConfig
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

/**
 * One imported PES 2018 Master League package, the two budget drafts and the theme.
 *
 * The transfer budget is stored directly. The salary budget is not: the game shows the salary
 * cap minus the squad's wages, so the app asks for the value the game shows now and writes the
 * cap that makes the new value appear. Applying edits only changes an in-memory working copy;
 * export is a separate action.
 */
class BudgetState(
    private val store: SaveStore,
    private val scope: CoroutineScope,
    private val themeStore: ThemeStore
) {
    var theme by mutableStateOf(themeStore.load())

    var backup by mutableStateOf<NativeBackup?>(null)
    var pkg by mutableStateOf<NativePackage?>(null)
    var sourceName by mutableStateOf<String?>(null)

    /** Values read from the loaded save. */
    var original by mutableStateOf<MlBudget.Values?>(null)

    /** Values applied to the in-memory working copy. */
    var applied by mutableStateOf<MlBudget.Values?>(null)

    /** The working payload; null until SAVE CHANGES writes a change. */
    private var working by mutableStateOf<ByteArray?>(null)

    var transferDraft by mutableStateOf("")
    var salaryCurrentDraft by mutableStateOf("")
    var salaryNewDraft by mutableStateOf("")

    var busy by mutableStateOf<String?>(null)
    var banner by mutableStateOf<String?>(null)
    var lastError by mutableStateOf<String?>(null)
    var lastExported by mutableStateOf<String?>(null)

    var themePanel by mutableStateOf(false)
    var confirmImport by mutableStateOf(false)

    var updateBusy by mutableStateOf(false)
    var updateResult by mutableStateOf<UpdateChecker.Result?>(null)
    var updateDialog by mutableStateOf(false)

    val version: String get() = BuildConfig.VERSION_NAME

    val isLoaded: Boolean get() = pkg != null
    val budgetsReadable: Boolean get() = original != null
    val modified: Boolean get() = working != null

    val draftsDirty: Boolean
        get() {
            val start = original ?: return false
            if (transferDraft.trim() != start.transfer.toString()) return true
            return salaryCurrentDraft.isNotBlank() || salaryNewDraft.isNotBlank()
        }

    val hasUnsaved: Boolean get() = modified || draftsDirty

    private fun quantise(value: Long): Long = value / MlBudget.UNIT * MlBudget.UNIT

    private fun parse(text: String): Long? = text.trim().replace(",", "").toLongOrNull()

    private fun draftTransfer(): Long? =
        parse(transferDraft)?.takeIf { it in 0..MlBudget.MAX }

    /** The cap the drafts ask for, or the current cap when the salary fields are empty. */
    private fun draftCap(): Long? {
        val start = original ?: return null
        return when {
            salaryCurrentDraft.isBlank() && salaryNewDraft.isBlank() -> start.salaryCap
            else -> plannedCap()
        }
    }

    /** The cap implied by the salary drafts. Null when a salary draft is unusable. */
    fun plannedCap(): Long? {
        val start = original ?: return null
        val current = parse(salaryCurrentDraft) ?: return null
        val wanted = parse(salaryNewDraft) ?: return null
        return MlBudget.capFor(start.salaryCap, current, wanted)
    }

    val canSave: Boolean
        get() {
            if (!isLoaded || !budgetsReadable || busy != null) return false
            val transfer = draftTransfer() ?: return false
            val cap = draftCap() ?: return false
            val now = applied ?: original ?: return false
            return quantise(transfer) != now.transfer || quantise(cap) != now.salaryCap
        }

    val canExport: Boolean get() = isLoaded && budgetsReadable && modified && busy == null

    fun selectTheme(next: AppTheme) {
        if (theme.id == next.id) return
        theme = next
        themeStore.save(next)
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
            lastError = "$name holds no PES 2018 Master League save."
            return
        }
        val values = withContext(Dispatchers.Default) { MlBudget.read(master.bytes) }
        backup = outcome.backup
        pkg = master
        sourceName = name
        original = values
        applied = null
        working = null
        transferDraft = values?.transfer?.toString().orEmpty()
        salaryCurrentDraft = ""
        salaryNewDraft = ""
        lastExported = null
        banner = if (values != null) {
            "${master.save.header.gameLabel} Master League loaded"
        } else {
            "The budget block was not recognised in this save."
        }
    }

    /** Applies the drafts to the in-memory working copy. Nothing is written to disk. */
    fun saveChanges() {
        val current = pkg ?: return
        val start = original ?: run {
            lastError = "The budget block in this save was not recognised, so nothing can be written."
            return
        }
        val transfer = draftTransfer()
        if (transfer == null) {
            lastError = "Enter a transfer budget between 0 and ${MlBudget.MAX}."
            return
        }
        val cap = when {
            salaryCurrentDraft.isBlank() && salaryNewDraft.isBlank() -> start.salaryCap
            salaryCurrentDraft.isBlank() || salaryNewDraft.isBlank() -> {
                lastError = "Enter both salary values: what the game shows now and the new value."
                return
            }
            else -> plannedCap() ?: run {
                lastError = "Enter the salary the game shows now (0 to ${start.salaryCap}) " +
                    "and a new salary budget up to ${MlBudget.MAX}."
                return
            }
        }
        val payload = current.bytes.copyOf()
        if (!MlBudget.write(payload, transfer, cap)) {
            lastError = "The budget block was not recognised, so nothing was written."
            return
        }
        val check = MlBudget.read(payload)
        if (check == null || check.transfer != quantise(transfer) || check.salaryCap != quantise(cap)) {
            lastError = "The edited values did not read back. Nothing was changed."
            return
        }
        working = payload
        applied = check
        banner = "Changes applied in memory · press EXPORT SAVE"
    }

    fun exportToUri(uri: Uri) {
        val current = pkg ?: return
        val payload = working ?: run {
            lastError = "Press SAVE CHANGES before you export."
            return
        }
        scope.launch {
            busy = "Rebuilding save"
            try {
                val source = backup ?: return@launch
                val expected = withContext(Dispatchers.Default) {
                    if (source.archive) source.rebuild(mapOf(current.dataPath to payload)) else payload
                }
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
        val expected = applied ?: return "No applied values"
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
        if (values.transfer != expected.transfer) {
            return "The exported transfer budget does not read back as written"
        }
        if (values.salaryCap != expected.salaryCap) {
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

    /** Puts the save back to the values it was imported with. */
    fun revert() {
        val start = original ?: return
        transferDraft = start.transfer.toString()
        salaryCurrentDraft = ""
        salaryNewDraft = ""
        working = null
        applied = null
        banner = "Reverted to the values in the save"
    }

    fun wageBill(): Long? {
        val values = original ?: return null
        val shown = parse(salaryCurrentDraft) ?: return null
        return MlBudget.wages(values.salaryCap, shown)
    }

    fun checkUpdates() {
        if (updateBusy) return
        scope.launch {
            updateBusy = true
            val result = withContext(Dispatchers.IO) { UpdateChecker.check(version) }
            updateResult = result
            updateDialog = true
            updateBusy = false
        }
    }

    fun clearError() {
        lastError = null
    }
}
