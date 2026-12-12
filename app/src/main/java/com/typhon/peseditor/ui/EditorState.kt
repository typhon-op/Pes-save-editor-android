package com.typhon.peseditor.ui

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.typhon.peseditor.pes.F
import com.typhon.peseditor.pes.GameProfile
import com.typhon.peseditor.pes.PlayerRecord
import com.typhon.peseditor.pes.TeamRecord
import com.typhon.peseditor.save.BackupEntry
import com.typhon.peseditor.save.CareerCalibration
import com.typhon.peseditor.save.CareerDiscovery
import com.typhon.peseditor.save.CareerEditor
import com.typhon.peseditor.save.CareerFieldState
import com.typhon.peseditor.save.CareerMetadata
import com.typhon.peseditor.save.CareerMode
import com.typhon.peseditor.save.CareerProfile
import com.typhon.peseditor.save.CareerVerification
import com.typhon.peseditor.save.EditSession
import com.typhon.peseditor.save.ExportVerification
import com.typhon.peseditor.save.ImportDiagnostic
import com.typhon.peseditor.save.ImportFailure
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.NativeEditSession
import com.typhon.peseditor.save.NativePackage
import com.typhon.peseditor.save.NativeVerification
import com.typhon.peseditor.save.PesDatabase
import com.typhon.peseditor.save.SaveComparator
import com.typhon.peseditor.save.SaveEntry
import com.typhon.peseditor.save.SaveException
import com.typhon.peseditor.save.SaveImporter
import com.typhon.peseditor.save.SaveStore
import com.typhon.peseditor.save.CareerSlot
import com.typhon.peseditor.save.CareerSlotId
import com.typhon.peseditor.save.CareerWorkspaces
import com.typhon.peseditor.save.PlayerSort
import com.typhon.peseditor.save.WorkspaceSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class Screen(val label: String, val glyph: String) {
    HOME("Home", "H"),
    MASTER_LEAGUE("Master League", "ML"),
    SAVE_MANAGER("Save Manager", "SV"),
    COMPARE("Comparison", "CMP"),
    EXPORT("Export / Validation", "EX"),
    SETTINGS("Settings", "SET"),
    ABOUT("About", "i"),

    /** Legacy Xbox 360 (non native-port) screens: routable but hidden from the rail. */
    PLAYER_DB("Player Database", "DB"),
    CAREER("Career data", "CR"),
    EDITOR("Editing tables", "ED")
}

enum class SortOrder(val label: String) {
    OVERALL("OVR"), NAME("Name"), POSITION("Pos"), AGE("Age"), SPEED("Speed"), POTENTIAL("ATK")
}

class EditorState(
    val store: SaveStore,
    private val scope: CoroutineScope
) {
    var screen by mutableStateOf(Screen.MASTER_LEAGUE)
    var accent by mutableStateOf(Accent.CYAN)

    /** The permanent editing workspace; every table in it exists before a save is loaded. */
    var workspace by mutableStateOf<WorkspaceSession?>(null)
    var wsRevision by mutableStateOf(0)
    var selectedPlayerIndex by mutableStateOf(-1)
    var selectedTeamIndex by mutableStateOf(-1)

    // ------------------------------------------------------- career workspace
    //
    // One slot: PES 2018 Master League. Only a Master League package fills it.

    private val workspaces = CareerWorkspaces()
    var activeSlot by mutableStateOf<CareerSlot?>(null)
    var careerGame by mutableStateOf<GameProfile?>(null)
    var mlPlayerQuery by mutableStateOf("")
    var mlTeamQuery by mutableStateOf("")
    var mlSort by mutableStateOf(PlayerSort.RECORD)

    val slotML: CareerSlot?
        get() = workspaces.slot(CareerSlotId.forGame(careerGame, CareerMode.MASTER_LEAGUE))

    val loadedSlots: List<CareerSlot> get() = workspaces.contents

    fun slotFor(id: CareerSlotId?): CareerSlot? = workspaces.slot(id)

    /** Opens the Master League workspace and restores its own data and selection. */
    fun openCareer(target: Screen) {
        screen = target
        activateCareer(CareerSlotId.forGame(careerGame, CareerMode.MASTER_LEAGUE))
    }

    private fun saveActiveSlotState() {
        val slot = activeSlot ?: return
        slot.selectedPlayer = selectedPlayerIndex
        slot.selectedTeam = selectedTeamIndex
        slot.playerQuery = mlPlayerQuery
        slot.teamQuery = mlTeamQuery
        slot.sort = mlSort
        slot.careerEditor = careerEditor
        slot.careerProfile = careerProfile
        slot.careerMeta = careerMeta
        slot.exportVerification = nativeVerification
        slot.careerVerification = careerVerification
    }

    /** Binds the shared fields to one slot. No data is copied between slots. */
    fun activateCareer(id: CareerSlotId?) {
        if (workspaces.active != null && workspaces.active != id) saveActiveSlotState()
        val slot = workspaces.activate(id)
        activeSlot = slot
        workspace = slot?.workspace
        nativeSession = slot?.edits
        nativePackage = slot?.pkg
        careerEditor = slot?.careerEditor
        careerProfile = slot?.careerProfile
        careerMeta = slot?.careerMeta
        nativeVerification = slot?.exportVerification
        careerVerification = slot?.careerVerification
        selectedPlayerIndex = slot?.selectedPlayer ?: -1
        selectedTeamIndex = slot?.selectedTeam ?: -1
        mlPlayerQuery = slot?.playerQuery ?: ""
        mlTeamQuery = slot?.teamQuery ?: ""
        mlSort = slot?.sort ?: PlayerSort.RECORD
        slot?.let { nativeSourceName = it.sourceName }
        id?.let { careerGame = it.game }
        wsRevision++
    }

    fun updatePlayerQuery(value: String) {
        mlPlayerQuery = value
        activeSlot?.playerQuery = value
    }

    fun updateTeamQuery(value: String) {
        mlTeamQuery = value
        activeSlot?.teamQuery = value
    }

    fun updateSort(value: PlayerSort) {
        mlSort = value
        activeSlot?.sort = value
    }
    var session by mutableStateOf<EditSession?>(null)
    var native by mutableStateOf<NativeBackup?>(null)
    var nativePackage by mutableStateOf<NativePackage?>(null)
    var nativeSession by mutableStateOf<NativeEditSession?>(null)
    var nativeVerification by mutableStateOf<NativeVerification?>(null)
    var nativeSourceName by mutableStateOf<String?>(null)
    var nativeOriginal by mutableStateOf<ByteArray?>(null)

    // Career editing state (Master League / Become a Legend inside a native-port package).
    var careerMeta by mutableStateOf<CareerMetadata?>(null)
    var careerProfile by mutableStateOf<CareerProfile?>(null)
    var careerEditor by mutableStateOf<CareerEditor?>(null)
    var careerVerification by mutableStateOf<CareerVerification?>(null)
    var calibrationProposals by mutableStateOf<List<CareerCalibration.Proposal>>(emptyList())
    var calibrationNote by mutableStateOf<String?>(null)
    var calibrationBaseline by mutableStateOf<String?>(null)
    var calibrationChanged by mutableStateOf<String?>(null)
    var experimentalEnabled by mutableStateOf(false)
    var careerBackedUp by mutableStateOf(false)
    var careerUndoLabel by mutableStateOf<String?>(null)
    var diagnostics by mutableStateOf<List<ImportDiagnostic>>(emptyList())
    var diagnosticsOpen by mutableStateOf(false)
    var reportTitle by mutableStateOf("Import report")
    var busy by mutableStateOf<String?>(null)
    var banner by mutableStateOf<String?>(null)
    var lastError by mutableStateOf<String?>(null)
    var saves by mutableStateOf(store.listSaves())
    var backups by mutableStateOf(store.listBackups())
    var history by mutableStateOf(store.history())
    var selectedPlayer by mutableStateOf<PlayerRecord?>(null)
    var comparison by mutableStateOf<SaveComparator.Report?>(null)
    var verification by mutableStateOf<ExportVerification?>(null)
    var lastExported by mutableStateOf<String?>(null)
    var search by mutableStateOf("")
    var sort by mutableStateOf(SortOrder.OVERALL)
    var positionFilter by mutableStateOf<String?>(null)
    var teamFilter by mutableStateOf<TeamRecord?>(null)
    var profileFilter by mutableStateOf<GameProfile?>(null)
    var quickEdit by mutableStateOf(true)

    val database: PesDatabase? get() = session?.database
    val players: List<PlayerRecord> get() = database?.players ?: emptyList()
    val teams: List<TeamRecord> get() = database?.teams ?: emptyList()
    val isOpen: Boolean get() = session != null
    val canExport: Boolean get() = session != null || nativeSession != null
    val careerChangedCount: Int get() = careerEditor?.changedCount ?: 0
    val hasCareer: Boolean get() = careerEditor != null && careerProfile != null
    val editedCount: Int get() = session?.database?.changesCount() ?: nativeSession?.changedCount ?: 0

    fun notify(message: String) {
        banner = message
    }

    fun refreshLists() {
        saves = store.listSaves()
        backups = store.listBackups()
        history = store.history()
    }

    fun importFromUri(uri: Uri, name: String?) {
        scope.launch {
            busy = "Reading document"
            try {
                val data = withContext(Dispatchers.IO) { store.readUri(uri) }
                val stored = withContext(Dispatchers.IO) {
                    store.importBytes(data, name ?: "backup-${System.currentTimeMillis()}.zip")
                }
                openBytes(stored, data)
            } catch (e: Exception) {
                lastError = e.message ?: "Import failed"
                busy = null
            }
        }
    }

    fun openFile(file: File) {
        scope.launch {
            val bytes = try {
                withContext(Dispatchers.IO) { file.readBytes() }
            } catch (e: Exception) {
                lastError = "Could not read ${file.name}: ${e.message}"
                return@launch
            }
            openBytes(file, bytes)
        }
    }

    /**
     * Routes the document through the multi-format importer: native-port backup,
     * Xbox 360 package, extracted tree or a lone payload.
     */
    private suspend fun openBytes(file: File, bytes: ByteArray) {
        busy = "Inspecting save data"
        try {
            val outcome = withContext(Dispatchers.Default) { SaveImporter.import(bytes, file.name) }
            when (outcome) {
                is ImportOutcome.Native -> {
                    session = null
                    selectedPlayer = null
                    comparison = null
                    verification = null
                    native = outcome.backup
                    nativeSourceName = file.name
                    nativeOriginal = bytes
                    diagnostics = outcome.backup.diagnostics
                    // Every career package lands in its own slot: the Master League package can
                    // fill only the Master League workspace, the BAL package only the BAL one.
                    workspaces.clear()
                    activeSlot = null
                    val loaded = workspaces.load(outcome.backup)
                    loaded.forEach { attachCareer(it) }
                    val primary = outcome.backup.primary()
                    val primaryId = CareerSlotId.of(primary.game, CareerMode.forSaveType(primary.saveType))
                    primaryId?.let { careerGame = it.game }
                    activateCareer(primaryId)
                    screen = if (primaryId != null) Screen.MASTER_LEAGUE else Screen.EXPORT
                    refreshLists()
                    store.log(
                        "Imported ${file.name}: " + loaded.joinToString { "${it.label} " +
                            "(${it.workspace.teams.size} teams, ${it.workspace.players.size} players)" }
                    )
                    banner = "${primary.save.header.gameLabel} backup · " +
                        "${loaded.size} career workspace(s) loaded"
                }
                is ImportOutcome.Xbox -> {
                    busy = "Indexing 21,000 player records"
                    val created = withContext(Dispatchers.Default) { EditSession(outcome.loaded) }
                    native = null
                    nativePackage = null
                    nativeSession = null
                    nativeOriginal = null
                    session = created
                    selectedPlayer = null
                    comparison = null
                    verification = null
                    diagnostics = outcome.diagnostics
                    store.log("Opened ${file.name} as ${created.profile.displayName} (${created.database.playerCount} players)")
                    refreshLists()
                    banner = "${created.profile.displayName} loaded - ${created.loaded.decoded.confidence}% format confidence"
                    screen = Screen.PLAYER_DB
                }
            }
        } catch (e: ImportFailure) {
            diagnostics = e.report
            reportTitle = "Import rejected: ${file.name}"
            lastError = e.headline
        } catch (e: SaveException) {
            lastError = e.message
        } catch (e: Exception) {
            lastError = "Could not open save: ${e.message}"
        } finally {
            busy = null
        }
    }

    /** Switches the editor to another package inside the imported backup. */
    fun selectNativePackage(pkg: NativePackage) {
        val id = CareerSlotId.of(pkg.game, CareerMode.forSaveType(pkg.saveType))
        if (id == null || !workspaces.has(id)) {
            banner = "${pkg.label()} is not a career package"
            return
        }
        careerGame = id.game
        activateCareer(id)
        screen = Screen.MASTER_LEAGUE
        banner = "Opened ${pkg.label()}"
    }

    // ------------------------------------------------------ permanent editor tables

    /** Bumps the revision so the diff and list panels recompute after an edit. */
    fun wsTouch() {
        wsRevision++
        nativeVerification = null
    }

    fun wsSetPlayerName(index: Int, value: String): String? {
        val session = workspace ?: return "No save loaded"
        val error = session.setPlayerName(index, value)
        if (error == null) {
            ensureCareerBackup()
            wsTouch()
        }
        return error
    }

    fun wsSetTeamName(index: Int, value: String): String? {
        val session = workspace ?: return "No save loaded"
        val error = session.setTeamName(index, value)
        if (error == null) {
            ensureCareerBackup()
            wsTouch()
        }
        return error
    }

    fun wsSetTeamShort(index: Int, value: String): String? {
        val session = workspace ?: return "No save loaded"
        val error = session.setTeamShort(index, value)
        if (error == null) {
            ensureCareerBackup()
            wsTouch()
        }
        return error
    }

    fun wsSetManagerName(value: String): String? {
        val session = workspace ?: return "No save loaded"
        val error = session.setManagerName(value)
        if (error == null) {
            ensureCareerBackup()
            wsTouch()
        }
        return error
    }

    fun wsUndo() {
        val label = workspace?.undoLast() ?: return
        wsTouch()
        banner = "Undid the last change to $label"
    }

    fun wsRevertAll() {
        workspace?.revertAll()
        wsTouch()
        banner = "All unsaved edits reverted"
    }

    fun showDiagnostics() {
        if (diagnostics.isEmpty()) return
        diagnosticsOpen = true
    }

    /** Rebuilds and verifies; returns the bytes ready to write. */
    suspend fun buildVerified(): ByteArray? {
        val current = session ?: return null
        return withContext(Dispatchers.Default) {
            val bytes = current.buildExport()
            val check = current.verify(bytes)
            verification = check
            if (!check.ok) {
                lastError = "Export verification failed: " + check.issues.joinToString("; ")
                null
            } else {
                bytes
            }
        }
    }

    fun exportToUri(uri: Uri) {
        scope.launch {
            if (nativeSession != null) {
                exportNative(uri)
                return@launch
            }
            busy = "Rebuilding save"
            try {
                val bytes = buildVerified()
                if (bytes == null) {
                    busy = null
                    return@launch
                }
                withContext(Dispatchers.IO) { store.exportToUri(uri, bytes) }
                val name = session?.loaded?.displayName ?: "save"
                lastExported = name
                store.log(
                    "Exported $name (${bytes.size} bytes, ${session?.database?.changesCount() ?: 0} edited players) - verification passed"
                )
                refreshLists()
                banner = "Exported and verified - ${bytes.size} bytes"
            } catch (e: Exception) {
                lastError = "Export failed: ${e.message}"
            } finally {
                busy = null
            }
        }
    }

    /** Rebuilds the backup, re-imports it, writes it and reports the verification result. */
    private suspend fun exportNative(uri: Uri) {
        val current = nativeSession ?: return
        busy = "Rebuilding backup"
        try {
            val career = careerEditor
            val pkg = current.pkg
            // 1. Apply name edits, then career fields, on top of the untouched payload.
            val payload = withContext(Dispatchers.Default) {
                val renamed = current.save.applyChanges()
                career?.apply(renamed) ?: renamed
            }
            // 2. Rebuild the archive with only this package swapped.
            val bytes = withContext(Dispatchers.Default) {
                if (current.backup.archive) {
                    current.backup.rebuild(mapOf(pkg.dataPath to payload))
                } else {
                    payload
                }
            }
            // 3. Re-import, re-read and compare everything that was edited.
            val ranges = career?.changedStates()?.map { it.field.range } ?: emptyList()
            val check = withContext(Dispatchers.Default) { current.verify(bytes, ranges) }
            val careerCheck = career?.verify(payload)
            nativeVerification = check
            careerVerification = careerCheck
            activeSlot?.let {
                it.exportVerification = check
                it.careerVerification = careerCheck
            }
            if (!check.ok || (careerCheck != null && !careerCheck.ok)) {
                val issues = check.issues + (careerCheck?.issues ?: emptyList())
                lastError = "Export verification failed: " + issues.joinToString("; ")
                return
            }
            withContext(Dispatchers.IO) { store.exportToUri(uri, bytes) }
            val name = nativeSourceName ?: "backup.zip"
            lastExported = name
            store.log("Exported $name - ${check.detail}")
            refreshLists()
            banner = "Exported and verified · ${check.changedFields} field(s) · ${check.changedBytes} byte(s) rewritten"
        } catch (e: Exception) {
            lastError = "Export failed: ${e.message}"
        } finally {
            busy = null
        }
    }

    fun revertAll() {
        database?.players?.forEach { it.revertAll() }
        nativeSession?.save?.revertAll()
        careerEditor?.revertAll()
        nativeVerification = null
        careerVerification = null
        careerUndoLabel = null
        banner = "All unsaved edits reverted"
    }

    // ---------------------------------------------------------------- career editing

    /** Loads the career profile and binds it to the selected package's payload. */
    private fun attachCareer(slot: CareerSlot) {
        val pkg = slot.pkg
        val meta = CareerMetadata.parse(pkg.infBytes)
        slot.careerMeta = meta
        slot.careerVerification = null
        careerProposalsReset()
        val mode = CareerMode.forSaveType(pkg.saveType)
        val game = pkg.game
        if (mode == null || game == null) {
            slot.careerProfile = null
            slot.careerEditor = null
            return
        }
        var profile = store.careerProfiles.load(game, mode)
        val discovered = CareerDiscovery.discoveredFields(pkg.save, meta)
        if (discovered.isNotEmpty()) {
            val merged = profile.fields.filterNot { field -> discovered.any { it.id == field.id } } + discovered
            profile = CareerProfile(
                profile.game, profile.mode, merged.sortedBy { it.offset },
                profile.source, profile.calibratedAt
            )
        }
        slot.careerProfile = profile
        slot.careerEditor = CareerEditor(pkg.bytes, profile, pkg.save)
        if (activeSlot === slot) {
            careerMeta = slot.careerMeta
            careerProfile = slot.careerProfile
            careerEditor = slot.careerEditor
        }
        careerBackedUp = false
    }

    fun careerState(fieldId: String): CareerFieldState? = careerEditor?.state(fieldId)

    /** Writes the untouched original once, before the first career modification. */
    fun ensureCareerBackup() {
        if (careerBackedUp) return
        val bytes = activeSlot?.originalBytes() ?: nativeOriginal ?: nativePackage?.bytes ?: return
        val name = activeSlot?.sourceName ?: nativeSourceName ?: "backup.zip"
        careerBackedUp = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { store.backup(File(name), bytes) }
            }.onSuccess {
                store.log("Automatic backup before first career edit: ${it.name}")
                refreshLists()
            }
        }
    }

    fun setCareerText(fieldId: String, value: String): String? {
        val editor = careerEditor ?: return "No career loaded"
        val state = editor.state(fieldId) ?: return "Unknown field"
        val previous = state.textValue()
        val error = state.setText(value)
        if (error == null && state.textValue() != previous) {
            ensureCareerBackup()
            editor.recordUndo(state)
            store.log("Career: ${state.field.label} -> $value")
            careerVerification = null
        }
        return error
    }

    fun setCareerNumber(fieldId: String, index: Int, value: Long): String? {
        val editor = careerEditor ?: return "No career loaded"
        val state = editor.state(fieldId) ?: return "Unknown field"
        val previous = state.value(index)
        val error = state.setNumber(index, value)
        if (error == null && state.value(index) != previous) {
            ensureCareerBackup()
            editor.recordUndo(state)
            careerVerification = null
        }
        return error
    }

    fun adjustCareerNumber(fieldId: String, index: Int, delta: Long) {
        val editor = careerEditor ?: return
        val state = editor.state(fieldId) ?: return
        val next = (state.value(index) + delta).coerceIn(state.field.min, state.maxValue)
        setCareerNumber(fieldId, index, next)
    }

    fun toggleCareerBit(fieldId: String, bit: Int) {
        val editor = careerEditor ?: return
        val state = editor.state(fieldId) ?: return
        ensureCareerBackup()
        editor.recordUndo(state)
        state.toggleBit(bit)
        careerVerification = null
    }

    fun revertCareerField(fieldId: String) {
        val state = careerEditor?.state(fieldId) ?: return
        state.revert()
        careerVerification = null
    }

    fun undoCareer() {
        val label = careerEditor?.undoLast() ?: return
        careerUndoLabel = label
        careerVerification = null
        banner = "Undid the last change to $label"
    }

    fun careerProposalsReset() {
        calibrationProposals = emptyList()
        calibrationNote = null
        calibrationBaseline = null
        calibrationChanged = null
    }

    fun markCalibrationBaseline(entry: SaveEntry) {
        calibrationBaseline = entry.file.name
    }

    fun markCalibrationChanged(entry: SaveEntry) {
        calibrationChanged = entry.file.name
    }

    /** Diffs the chosen baseline and changed saves and lists candidate fields. */
    fun runCalibration() {
        val baseline = saves.firstOrNull { it.file.name == calibrationBaseline }
        val changed = saves.firstOrNull { it.file.name == calibrationChanged }
        if (baseline == null || changed == null) {
            calibrationNote = "Pick a baseline save and a save taken after changing one value in the game."
            calibrationProposals = emptyList()
            return
        }
        if (baseline.file.name == changed.file.name) {
            calibrationNote = "The baseline and the changed save are the same file."
            calibrationProposals = emptyList()
            return
        }
        scope.launch {
            busy = "Comparing the two saves"
            try {
                val first = withContext(Dispatchers.Default) {
                    SaveImporter.import(baseline.file.readBytes(), baseline.file.name)
                }
                val second = withContext(Dispatchers.Default) {
                    SaveImporter.import(changed.file.readBytes(), changed.file.name)
                }
                if (first !is ImportOutcome.Native || second !is ImportOutcome.Native) {
                    calibrationNote = "Both files must be native-port saves (data.bin or a backup ZIP)."
                    calibrationProposals = emptyList()
                    return@launch
                }
                val a = first.backup.packages.firstOrNull()
                val b = second.backup.packages.firstOrNull()
                if (a == null || b == null) {
                    calibrationNote = "Neither save contains a career package."
                    calibrationProposals = emptyList()
                    return@launch
                }
                when (val result = CareerCalibration.analyse(a.save, b.save, a.game)) {
                    is CareerCalibration.Result.Rejected -> {
                        calibrationNote = result.reason
                        calibrationProposals = emptyList()
                    }
                    is CareerCalibration.Result.Ready -> {
                        calibrationProposals = result.proposals
                        calibrationNote = "${result.proposals.size} changed region(s) found between the two saves. " +
                            "Bind the one that belongs to the value you changed."
                    }
                }
            } catch (e: Exception) {
                calibrationNote = "Comparison failed: ${e.message}"
                calibrationProposals = emptyList()
            } finally {
                busy = null
            }
        }
    }

    /** Binds a calibrated region to a named career role and persists the profile. */
    fun bindCalibration(proposal: CareerCalibration.Proposal, role: CareerCalibration.Role) {
        val profile = careerProfile ?: run {
            lastError = "Open a career package first."
            return
        }
        if (role.mode != profile.mode) {
            lastError = "${role.label} belongs to ${role.mode.label}, but ${profile.mode.label} is open."
            return
        }
        val updated = CareerCalibration.withField(profile, CareerCalibration.bind(role, proposal))
        store.careerProfiles.save(updated)
        careerProfile = updated
        val pkg = nativePackage ?: return
        careerEditor = CareerEditor(pkg.bytes, updated, pkg.save)
        careerVerification = null
        careerBackedUp = false
        careerProposalsReset()
        activeSlot?.let {
            it.careerEditor = careerEditor
            it.careerProfile = updated
            it.exportVerification = null
        }
        banner = "${role.label} bound at 0x%X - verified on this save pair".format(proposal.offset)
        store.log("Calibrated ${role.label} at 0x%X".format(proposal.offset))
    }

    fun clearCareerProfile() {
        val profile = careerProfile ?: return
        store.careerProfiles.delete(profile.game, profile.mode)
        val slot = activeSlot ?: return
        attachCareer(slot)
        careerMeta = slot.careerMeta
        careerProfile = slot.careerProfile
        careerEditor = slot.careerEditor
        banner = "Calibration cleared for ${profile.mode.label}"
    }

    fun makeBackup() {
        val nativeBytes = activeSlot?.originalBytes() ?: nativeOriginal
        val nativeName = activeSlot?.sourceName ?: nativeSourceName
        if (nativeBytes != null && nativeName != null) {
            scope.launch {
                busy = "Creating backup"
                try {
                    val file = withContext(Dispatchers.IO) {
                        store.backup(File(nativeName), nativeBytes)
                    }
                    store.log("Backup created: ${file.name}")
                    refreshLists()
                    banner = "Backup created: ${file.name}"
                } catch (e: Exception) {
                    lastError = "Backup failed: ${e.message}"
                } finally {
                    busy = null
                }
            }
            return
        }
        val current = session ?: return
        scope.launch {
            busy = "Creating backup"
            try {
                val file = withContext(Dispatchers.IO) {
                    store.backup(File(current.loaded.displayName), current.loaded.originalBytes)
                }
                store.log("Backup created: ${file.name}")
                refreshLists()
                banner = "Backup created: ${file.name}"
            } catch (e: Exception) {
                lastError = "Backup failed: ${e.message}"
            } finally {
                busy = null
            }
        }
    }

    fun restore(entry: BackupEntry) {
        scope.launch {
            busy = "Restoring backup"
            try {
                val file = withContext(Dispatchers.IO) {
                    store.restoreBackup(entry.file, entry.originalName + ".pes")
                }
                refreshLists()
                openFile(file)
                banner = "Original restored into a new save slot"
            } catch (e: Exception) {
                lastError = "Restore failed: ${e.message}"
                busy = null
            }
        }
    }

    fun delete(entry: SaveEntry) {
        store.deleteSave(entry)
        if (session?.loaded?.displayName?.endsWith(entry.file.name) == true) {
            session = null
        }
        refreshLists()
        banner = "${entry.name} removed"
    }

    fun runComparison() {
        val current = session ?: return
        scope.launch {
            busy = "Comparing bytes"
            try {
                val working = withContext(Dispatchers.Default) {
                    current.buildExport()
                }
                comparison = withContext(Dispatchers.Default) {
                    SaveComparator.compare(current.loaded.originalBytes, working, current.database)
                }
                screen = Screen.COMPARE
            } catch (e: Exception) {
                lastError = "Comparison failed: ${e.message}"
            } finally {
                busy = null
            }
        }
    }

    fun filteredPlayers(): List<PlayerRecord> {
        val query = search.trim().lowercase()
        var list = players.asSequence()
        if (query.isNotEmpty()) {
            list = list.filter {
                it.name.lowercase().contains(query) || it.shirtName.lowercase().contains(query)
            }
        }
        positionFilter?.let { pos ->
            list = list.filter { PosFilter.label(it).contains(pos) }
        }
        teamFilter?.let { team ->
            val ids = team.playerIds.filter { it != 0L }.toSet()
            list = list.filter { it.get(F.ID).toLong() in ids }
        }
        val sorted = when (sort) {
            SortOrder.OVERALL -> list.sortedByDescending { it.overall() }
            SortOrder.NAME -> list.sortedBy { it.name.lowercase() }
            SortOrder.POSITION -> list.sortedBy { it.get(F.REG_POS) }
            SortOrder.AGE -> list.sortedBy { it.get(F.AGE) }
            SortOrder.SPEED -> list.sortedByDescending { it.get(F.SPEED) }
            SortOrder.POTENTIAL -> list.sortedByDescending { it.get(F.ATK) }
        }
        return sorted.take(4000).toList()
    }

    fun squadOf(team: TeamRecord): List<PlayerRecord> {
        val ids = team.playerIds.filter { it != 0L }.toSet()
        return players.filter { it.get(F.ID).toLong() in ids }.sortedByDescending { it.overall() }
    }

    fun clearError() {
        lastError = null
    }
}

object PosFilter {
    fun label(player: PlayerRecord): String =
        com.typhon.peseditor.pes.Positions.registeredLabel(player.get(F.REG_POS))
}
