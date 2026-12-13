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
import com.typhon.peseditor.save.SessionCoordinator
import com.typhon.peseditor.save.SessionStore
import com.typhon.peseditor.save.SnapshotStore
import com.typhon.peseditor.save.StaleOperationException
import com.typhon.peseditor.save.StoragePlan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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
    /** Serializes import, save, revert, restore and export. */
    private val coordinator = SessionCoordinator(sessions)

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

    /** The transfer draft as a value, or null when the field is empty or unusable. */
    fun draftTransferValue(): Long? = draftTransfer()

    /** The salary cap the drafts ask for, or null when the salary drafts are unusable. */
    fun draftCapValue(): Long? = draftCap()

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
        val ticket = coordinator.ticket("import")
        scope.launch {
            busy = "Reading save"
            try {
                val bytes = withContext(Dispatchers.IO) { store.readUri(uri) }
                coordinator.execute(ticket) { generation ->
                    open(bytes, name ?: "save.zip", uri.toString(), generation, ticket)
                }
            } catch (e: StaleOperationException) {
                lastError = "A newer action replaced this import. Nothing was changed."
            } catch (e: CancellationException) {
                banner = "The import was cancelled. Nothing was changed."
            } catch (e: Exception) {
                lastError = e.message ?: "Import failed"
            } finally {
                busy = null
            }
        }
    }

    fun openFile(file: File) {
        val ticket = coordinator.ticket("open")
        scope.launch {
            busy = "Reading save"
            try {
                val bytes = withContext(Dispatchers.IO) { file.readBytes() }
                coordinator.execute(ticket) { generation ->
                    open(bytes, file.name, null, generation, ticket)
                }
            } catch (e: StaleOperationException) {
                lastError = "A newer action replaced this import. Nothing was changed."
            } catch (e: CancellationException) {
                banner = "The import was cancelled. Nothing was changed."
            } catch (e: Exception) {
                lastError = "Could not read ${file.name}: ${e.message}"
            } finally {
                busy = null
            }
        }
    }

    /** Reads, snapshots and commits a new session under the coordinator ticket. */
    private suspend fun open(
        bytes: ByteArray,
        name: String,
        uri: String?,
        generation: Long,
        ticket: SessionCoordinator.Ticket
    ) {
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
        // Cancelling before this line leaves the stored session exactly as it was.
        ticket.throwIfCancelled()

        fun publish() {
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
            banner = if (values != null) {
                "${master.save.header.gameLabel} Master League loaded"
            } else {
                "The budget block was not recognised in this save."
            }
        }

        val store = sessions
        if (store == null || snapshot == null) {
            publish()
            return
        }
        val record = SessionStore.Session(
            sourceSha256 = snapshot.id,
            sourceSize = bytes.size.toLong(),
            sourceName = name,
            sourceUri = uri,
            archive = outcome.backup.archive,
            packagePath = master.dataPath,
            payloadSize = master.bytes.size.toLong(),
            transfer = values?.transfer ?: 0L,
            salaryCap = values?.salaryCap ?: 0L,
            workingSha256 = null,
            applied = false,
            updatedAt = System.currentTimeMillis()
        )
        coordinator.commitSection {
            val result = withContext(Dispatchers.IO) { store.commit(generation, record, null) }
            publish()
            if (result is SessionStore.Outcome.Unconfirmed) {
                banner = "Save loaded, but the storage did not confirm the session record. " +
                    "It will be checked at the next start."
            }
        }
    }

    /**
     * Applies the drafts to a new working copy and commits it.
     *
     * In-memory state changes only after the session record was replaced. A cancelled or stale
     * save therefore never looks committed.
     */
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
        val hash = Hashing.sha256(payload)
        val ticket = coordinator.ticket("save")
        // Set the flag before the coroutine starts so a second tap cannot issue a newer ticket
        // that rejects this save as stale.
        busy = "Saving changes"
        scope.launch {
            try {
                coordinator.execute(ticket) { generation ->
                    val record = SessionStore.Session(
                        sourceSha256 = snapshotId ?: "",
                        sourceSize = sourceBytesSize,
                        sourceName = sourceName ?: "save.zip",
                        sourceUri = sourceUri,
                        archive = backup?.archive == true,
                        packagePath = current.dataPath,
                        payloadSize = payload.size.toLong(),
                        transfer = check.transfer,
                        salaryCap = check.salaryCap,
                        workingSha256 = hash,
                        applied = true,
                        updatedAt = System.currentTimeMillis()
                    )
                    val store = sessions
                    if (store != null && snapshotId != null) {
                        coordinator.commitSection {
                            val outcome = withContext(Dispatchers.IO) {
                                store.commit(generation, record, payload)
                            }
                            working = payload
                            applied = check
                            banner = when (outcome) {
                                is SessionStore.Outcome.Committed ->
                                    "Changes applied in memory · press EXPORT SAVE"
                                is SessionStore.Outcome.Unconfirmed ->
                                    "Changes saved, but the storage did not confirm the commit. " +
                                        "It will be checked at the next start."
                            }
                        }
                    } else {
                        withContext(NonCancellable) {
                            working = payload
                            applied = check
                            banner = "Changes applied in memory · press EXPORT SAVE"
                        }
                    }
                }
            } catch (e: StaleOperationException) {
                lastError = "A newer action replaced this save. Nothing was saved."
            } catch (e: CancellationException) {
                banner = "The save was cancelled before it was committed."
            } catch (e: Exception) {
                lastError = e.message ?: "The save could not be stored. Nothing was changed."
            } finally {
                busy = null
            }
        }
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
        val ticket = coordinator.ticket("export")
        scope.launch {
            busy = "Rebuilding save"
            try {
                coordinator.execute(ticket) {
                    if (original == null) {
                        lastError = "The budget block was not recognised, so nothing can be exported."
                        return@execute
                    }
                    snapshots?.let { snapshotStore ->
                        val id = snapshotId ?: return@execute
                        withContext(Dispatchers.IO) {
                            snapshotStore.bytes(id, sourceBytesSize)
                        }
                    }
                    val source = backup ?: return@execute
                    val expected = withContext(Dispatchers.Default) {
                        if (source.archive) source.rebuild(mapOf(current.dataPath to payload)) else payload
                    }
                    val issue = withContext(Dispatchers.Default) { verify(expected) }
                    if (issue != null) {
                        lastError = issue
                        return@execute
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
                        return@execute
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
                }
            } catch (e: StaleOperationException) {
                lastError = "A newer action replaced this export. Nothing was exported."
            } catch (e: CancellationException) {
                banner = "The export was cancelled."
            } catch (e: Exception) {
                lastError = "Export failed: ${e.message}"
            } finally {
                busy = null
            }
        }
    }

    /** Restores an unfinished session after a process death. */
    fun restoreSession() {
        val store = sessions ?: return
        val ticket = coordinator.ticket("restore")
        scope.launch {
            busy = "Restoring session"
            try {
                coordinator.execute(ticket) {
                    when (val loaded = withContext(Dispatchers.IO) { store.load() }) {
                        is SessionStore.Load.Rejected -> banner = loaded.reason
                        SessionStore.Load.Empty -> Unit
                        is SessionStore.Load.Ok -> {
                            val session = loaded.session
                            val snapshotBytes = withContext(Dispatchers.IO) {
                                store.snapshotStore.bytes(session.sourceSha256, session.sourceSize)
                            }
                            val outcome = withContext(Dispatchers.Default) {
                                SaveImporter.import(snapshotBytes, session.sourceName)
                            }
                            if (outcome !is ImportOutcome.Native) {
                                banner = "The interrupted session could not be restored."
                                return@execute
                            }
                            val master = outcome.backup.packageFor(session.packagePath)
                                ?: outcome.backup.packages.firstOrNull {
                                    it.saveType == NativeSaveType.MASTER_LEAGUE && !it.backupCopy
                                }
                            if (master == null) {
                                banner = "The interrupted session has no Master League save."
                                return@execute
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
                            applied = if (session.applied) {
                                MlBudget.Values(session.transfer, session.salaryCap)
                            } else null
                            working = if (session.applied && session.workingSha256 != null) {
                                withContext(Dispatchers.IO) {
                                    store.loadWorking(loaded.generation, session.workingSha256)
                                }
                            } else null
                            recovered = true
                            banner = if (loaded.previousGeneration) {
                                "The last session was damaged. The previous committed session was restored."
                            } else {
                                "Session restored. Press EXPORT SAVE to continue."
                            }
                        }
                    }
                }
            } catch (e: StaleOperationException) {
                banner = "A newer action replaced the session restore."
            } catch (e: CancellationException) {
                banner = "The session restore was cancelled."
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
        if (original == null) return "No budget block"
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
        val ticket = coordinator.ticket("revert")
        busy = "Reverting"
        scope.launch {
            try {
                coordinator.execute(ticket) { generation ->
                    val record = SessionStore.Session(
                        sourceSha256 = snapshotId ?: "",
                        sourceSize = sourceBytesSize,
                        sourceName = sourceName ?: "save.zip",
                        sourceUri = sourceUri,
                        archive = backup?.archive == true,
                        packagePath = pkg?.dataPath ?: "",
                        payloadSize = payloadSize,
                        transfer = start.transfer,
                        salaryCap = start.salaryCap,
                        workingSha256 = null,
                        applied = false,
                        updatedAt = System.currentTimeMillis()
                    )
                    val store = sessions

                    fun publish() {
                        transferDraft = start.transfer.toString()
                        salaryCurrentDraft = ""
                        salaryNewDraft = ""
                        working = null
                        applied = null
                        banner = "Reverted to the values in the save"
                    }

                    if (store != null && snapshotId != null) {
                        coordinator.commitSection {
                            val outcome = withContext(Dispatchers.IO) {
                                store.commit(generation, record, null)
                            }
                            publish()
                            if (outcome is SessionStore.Outcome.Unconfirmed) {
                                banner = "Reverted, but the storage did not confirm the commit. " +
                                    "It will be checked at the next start."
                            }
                        }
                    } else {
                        withContext(NonCancellable) { publish() }
                    }
                }
            } catch (e: StaleOperationException) {
                lastError = "A newer action replaced the revert. Nothing was changed."
            } catch (e: CancellationException) {
                banner = "The revert was cancelled."
            } catch (e: Exception) {
                lastError = e.message ?: "The revert could not be stored. Nothing was changed."
            } finally {
                busy = null
            }
        }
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
