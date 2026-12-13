package com.typhon.peseditor.ui

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.typhon.peseditor.BuildConfig
import com.typhon.peseditor.core.Hashing
import com.typhon.peseditor.export.ExportResult
import com.typhon.peseditor.export.MediaExport
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.NativePackage
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.SaveImporter
import com.typhon.peseditor.save.SaveStore
import com.typhon.peseditor.save.SessionStore
import com.typhon.peseditor.save.SnapshotStore
import com.typhon.peseditor.save.StoragePlan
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
    private val themeStore: ThemeStore,
    private val snapshots: SnapshotStore? = null,
    private val sessions: SessionStore? = null,
    private val exporter: MediaExport? = null,
    private val availableBytes: () -> Long = { Long.MAX_VALUE }
) {
    var theme by mutableStateOf(themeStore.load())

    var backup by mutableStateOf<NativeBackup?>(null)
    var pkg by mutableStateOf<NativePackage?>(null)
    var sourceName by mutableStateOf<String?>(null)

    /** The imported document, kept only for identity checks. Never written. */
    var sourceUri by mutableStateOf<String?>(null)
        private set

    /** SHA-256 of the immutable original snapshot. */
    var snapshotId by mutableStateOf<String?>(null)
        private set

    /** Set when the session was restored after a process death. */
    var recovered by mutableStateOf(false)
        private set

    /** Sizes used by the session record. */
    private var sourceBytesSize: Long = 0
    private var payloadSize: Long = 0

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
                open(bytes, name ?: "save.zip", uri.toString())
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

    private suspend fun open(bytes: ByteArray, name: String, uri: String? = null) {
        requireImportSpace(bytes.size.toLong())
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
        val snapshot = snapshots?.let { storeSnapshot ->
            withContext(Dispatchers.IO) { storeSnapshot.save(bytes, name) }
        }
        backup = outcome.backup
        pkg = master
        sourceName = name
        sourceUri = uri
        snapshotId = snapshot?.id
        sourceBytesSize = bytes.size.toLong()
        payloadSize = master.bytes.size.toLong()
        recovered = false
        original = values
        applied = null
        working = null
        transferDraft = values?.transfer?.toString().orEmpty()
        salaryCurrentDraft = ""
        salaryNewDraft = ""
        lastExported = null
        persistSession(isApplied = false, workingBytes = null)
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
        persistSession(isApplied = true, workingBytes = payload)
        banner = "Changes applied in memory · press EXPORT SAVE"
    }

    /** MediaStore Downloads is the only export route. */
    fun exportToDownloads() {
        val current = pkg ?: return
        val runner = exporter ?: run {
            lastError = "Export is not available on this device."
            return
        }
        val payload = working ?: run {
            lastError = "Press SAVE CHANGES before you export."
            return
        }
        val base = (sourceName ?: "PES2018-ML").substringBeforeLast('.').ifBlank { "PES2018-ML" }
        val extension = if (backup?.archive == true) "zip" else "bin"
        scope.launch {
            busy = "Rebuilding save"
            try {
                val start = original ?: run {
                    lastError = "The budget block was not recognised, so nothing can be exported."
                    return@launch
                }
                snapshots?.let { snapshotStore ->
                    val id = snapshotId ?: return@launch
                    withContext(Dispatchers.IO) {
                        snapshotStore.bytes(id, sourceBytesSize)
                    }
                }
                val source = backup ?: return@launch
                val expected = withContext(Dispatchers.Default) {
                    if (source.archive) source.rebuild(mapOf(current.dataPath to payload)) else payload
                }
                val issue = withContext(Dispatchers.Default) { verify(expected) }
                if (issue != null) {
                    lastError = issue
                    return@launch
                }
                val plan = StoragePlan.check(
                    StoragePlan.Stage.VERIFY,
                    snapshotBytes = sourceBytesSize,
                    workingBytes = payload.size.toLong(),
                    archiveBytes = expected.size.toLong(),
                    snapshots = snapshots?.list()?.size ?: 1,
                    available = availableBytes()
                )
                if (!plan.ok) {
                    lastError = plan.message
                    return@launch
                }
                val result = withContext(Dispatchers.IO) {
                    runner.export(expected, "$base-TYPHON", extension)
                }
                when (result) {
                    is ExportResult.Published -> {
                        lastExported = sourceName
                        banner = result.message
                    }
                    is ExportResult.Failed -> lastError = result.message
                    is ExportResult.Refused -> lastError = result.message
                    ExportResult.Nothing -> lastError = "The export did not start."
                }
            } catch (e: Exception) {
                lastError = "Export failed: ${e.message}"
            } finally {
                busy = null
            }
        }
    }

    /** Restores an unfinished session after a process death. */
    fun restoreSession() {
        val sessions = sessions ?: return
        val loaded = sessions.load()
        if (loaded is SessionStore.Load.Rejected) {
            banner = loaded.reason
            return
        }
        if (loaded !is SessionStore.Load.Ok) return
        val session = loaded.session
        scope.launch {
            busy = "Restoring session"
            try {
                val snapshotBytes = withContext(Dispatchers.IO) {
                    sessions.snapshotStore.bytes(session.sourceSha256, session.sourceSize)
                }
                val outcome = withContext(Dispatchers.Default) {
                    SaveImporter.import(snapshotBytes, session.sourceName)
                }
                if (outcome !is ImportOutcome.Native) {
                    banner = "The interrupted session could not be restored."
                    return@launch
                }
                val master = outcome.backup.packageFor(session.packagePath)
                    ?: outcome.backup.packages.firstOrNull {
                        it.saveType == NativeSaveType.MASTER_LEAGUE && !it.backupCopy
                    }
                if (master == null) {
                    banner = "The interrupted session has no Master League save."
                    return@launch
                }
                backup = outcome.backup
                pkg = master
                sourceName = session.sourceName
                sourceUri = session.sourceUri
                snapshotId = session.sourceSha256
                original = MlBudget.read(master.bytes)
                transferDraft = session.transfer.toString()
                salaryCurrentDraft = ""
                salaryNewDraft = ""
                sourceBytesSize = session.sourceSize
                payloadSize = session.payloadSize
                applied = if (session.applied) MlBudget.Values(session.transfer, session.salaryCap) else null
                working = if (session.applied && session.workingSha256 != null) {
                    withContext(Dispatchers.IO) { sessions.loadWorking(session.workingSha256) }
                } else null
                recovered = true
                banner = "Session restored. Press EXPORT SAVE to continue."
            } catch (e: Exception) {
                banner = "The interrupted session could not be restored: ${e.message}"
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
        val replacement = working ?: current.bytes
        backup?.verifyArchive(bytes, mapOf(current.dataPath to replacement))?.let { return it }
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
        if (base.size != again.bytes.size) {
            return "The export changed the save size (${base.size} -> ${again.bytes.size}); it was refused."
        }
        var outside = 0
        for (i in base.indices) {
            if (base[i] != again.bytes[i] && allowed.none { i in it }) outside++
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
        persistSession(isApplied = false, workingBytes = null)
        banner = "Reverted to the values in the save"
    }

    private fun requireImportSpace(sourceSize: Long) {
        val plan = StoragePlan.check(
            StoragePlan.Stage.SNAPSHOT,
            snapshotBytes = sourceSize,
            workingBytes = 0,
            archiveBytes = 0,
            snapshots = (snapshots?.list()?.size ?: 0) + 1,
            available = availableBytes()
        )
        if (!plan.ok) throw IllegalStateException(plan.message)
    }

    private fun persistSession(isApplied: Boolean, workingBytes: ByteArray?) {
        val sessions = sessions ?: return
        val id = snapshotId ?: return
        val current = pkg ?: return
        val values = original ?: return
        if (isApplied && workingBytes == null) return
        val appliedValues = if (isApplied) applied else null
        sessionJob?.cancel()
        sessionJob = scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val hash = workingBytes?.let { sessions.saveWorking(it) }
                    sessions.save(
                        SessionStore.Session(
                            sourceSha256 = id,
                            sourceSize = sourceBytesSize,
                            sourceName = sourceName ?: "save.zip",
                            sourceUri = sourceUri,
                            archive = backup?.archive == true,
                            packagePath = current.dataPath,
                            payloadSize = payloadSize,
                            transfer = appliedValues?.transfer ?: values.transfer,
                            salaryCap = appliedValues?.salaryCap ?: values.salaryCap,
                            workingSha256 = hash,
                            applied = isApplied,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
            }
        }
    }

    private var sessionJob: kotlinx.coroutines.Job? = null

    fun wageBill(): Long? {
        val values = original ?: return null
        val shown = parse(salaryCurrentDraft) ?: return null
        return MlBudget.wages(values.salaryCap, shown)
    }

    fun checkUpdates() {
        if (updateBusy) return
        scope.launch {
            updateBusy = true
            val result = withContext(Dispatchers.IO) {
                UpdateChecker.check(version, BuildConfig.VERSION_CODE)
            }
            updateResult = result
            updateDialog = true
            updateBusy = false
        }
    }

    fun reportRecovery(result: ExportResult) {
        when (result) {
            is ExportResult.Published -> banner = result.message
            is ExportResult.Failed -> banner = result.message
            is ExportResult.Refused -> banner = result.message
            ExportResult.Nothing -> Unit
        }
    }

    fun clearError() {
        lastError = null
    }
}
