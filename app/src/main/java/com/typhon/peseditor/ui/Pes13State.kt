package com.typhon.peseditor.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.typhon.peseditor.pes13.LocalFolder
import com.typhon.peseditor.pes13.Pes13AbilityOp
import com.typhon.peseditor.pes13.Pes13Attributes
import com.typhon.peseditor.pes13.Pes13ClubOp
import com.typhon.peseditor.pes13.Pes13Detect
import com.typhon.peseditor.pes13.Pes13Exception
import com.typhon.peseditor.pes13.Pes13ExportResult
import com.typhon.peseditor.pes13.Pes13FolderReader
import com.typhon.peseditor.pes13.Pes13FolderWriter
import com.typhon.peseditor.pes13.Pes13Format
import com.typhon.peseditor.pes13.Pes13GpOp
import com.typhon.peseditor.pes13.Pes13Kind
import com.typhon.peseditor.pes13.Pes13Layout
import com.typhon.peseditor.pes13.Pes13Save
import com.typhon.peseditor.pes13.Pes13Session
import com.typhon.peseditor.pes13.Pes13TreeFile
import com.typhon.peseditor.pes13.SafFolder
import com.typhon.peseditor.save.CareerCatalog
import com.typhon.peseditor.save.Pes13Currency
import com.typhon.peseditor.save.Pes13Record
import com.typhon.peseditor.save.Pes13SessionStore
import com.typhon.peseditor.save.Pes13UiState
import com.typhon.peseditor.saf.MemorySafLocations
import com.typhon.peseditor.saf.SafKeys
import com.typhon.peseditor.saf.SafLocations
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** One row of the PES 2013 Career Manager: a career file of the imported folder. */
data class Pes13CareerRow(
    val path: String,
    val slot: String,
    val displayName: String,
    val club: String,
    val modeLabel: String,
    val selected: Boolean,
    val active: Boolean,
    val applied: Boolean,
    val draftPending: Boolean,
    val error: String?,
    val pendingSummary: String? = null
)

/**
 * The PES 2013 workspace: one imported KONAMI folder, its drafts, its applied edits and the
 * export proof. Kept apart from [BudgetState] so neither game's save data or offsets mix.
 *
 * Every career file of the folder (for example ML01.bin, ML02.bin, BL01.bin and BL02.bin) is
 * its own career with its own selection, drafts, applied edits and undo stack. The imported
 * folder is copied once to the app's private storage before the first change, and every applied
 * change is committed through [Pes13SessionStore] before it is shown as applied.
 */
class Pes13State(
    private val scope: CoroutineScope,
    private val backupRoot: File,
    private val currencyStorage: CurrencyStorage = MemoryCurrencyStorage(),
    private val sessions: Pes13SessionStore? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val safLocations: SafLocations = MemorySafLocations()
) {
    private val currencies = Pes13CurrencyBook(currencyStorage)

    /** Serializes commits and the small UI state writes. */
    private val persistLock = Mutex()
    private var committedGeneration: Long? = null
    private var currentFolderHash: String? = null
    private var stateVersion = 0L
    private var stateWrittenVersion = -1L

    /** Monotonic import token: an older import can never overwrite a newer one. */
    private var importAttempt = 0L

    var currency by mutableStateOf(Pes13Currency.UNKNOWN)
        private set

    var currencySource by mutableStateOf(CurrencySource.DEFAULT)
        private set

    init {
        adopt(currencies.choice())
    }

    private fun adopt(choice: Pes13Choice) {
        currency = choice.currency
        currencySource = choice.source
    }

    /** "British Pound (£)", or "Unknown currency". */
    val currencyLabel: String get() = currency.displayName

    val currencySourceLabel: String get() = Pes13Choice(currency, currencySource).sourceLabel

    /** True when a currency with a known factor is in effect. */
    val currencyKnown: Boolean get() = currency != Pes13Currency.UNKNOWN

    /** The stored choice for PES 2013, so a restart shows the same currency. */
    fun selectCurrency(next: Pes13Currency) {
        if (!next.selectable || next == currency) return
        currency = next
        currencySource = CurrencySource.SELECTED
        currencies.choose(next)
        // The club drafts were typed in the old currency, so they are dropped rather than misread.
        clubDraftsByPath = emptyMap()
        banner = "Currency set to ${next.displayName}. The stored values are unchanged."
        scheduleStateSave()
    }

    /** What the game shows for a Euro-reference value, or null when it cannot show it exactly. */
    fun shown(reference: Long): Long? = currency.displayOrNull(reference)

    /** The Euro-reference value for a value the user typed as the game shows it. */
    fun referenceOf(displayed: Long): Long? =
        if (currency == Pes13Currency.UNKNOWN) displayed.takeIf { it >= 0L }
        else currency.referenceOrNull(displayed)
    var layout by mutableStateOf<Pes13Layout?>(null)
        private set

    var session by mutableStateOf<Pes13Session?>(null)
        private set

    /** Name of the folder the user picked. */
    var sourceLabel by mutableStateOf<String?>(null)
        private set

    /** Name of the destination folder of the last export, when one ran. */
    var exportDestination by mutableStateOf<String?>(null)
        private set

    var busy by mutableStateOf<String?>(null)
        private set

    var lastError by mutableStateOf<String?>(null)
    var banner by mutableStateOf<String?>(null)

    var exportResult by mutableStateOf<Pes13ExportResult?>(null)
        private set
    var exportNote by mutableStateOf<String?>(null)
        private set
    var reimportIssues by mutableStateOf<List<String>>(emptyList())
        private set

    var backupText by mutableStateOf<String?>(null)
        private set

    /** Selected career files. Only selected careers are changed by SAVE CHANGES. */
    var selectedPaths by mutableStateOf<Set<String>>(emptySet())
        private set

    /** The career file the editing cards show. */
    var activePath by mutableStateOf<String?>(null)
        private set

    /** Ability drafts per career file, keyed by path then ability index. */
    private var abilityDraftsByPath by mutableStateOf<Map<String, Map<Int, String>>>(emptyMap())

    /** Club value drafts per career file. */
    private var clubDraftsByPath by mutableStateOf<Map<String, String>>(emptyMap())

    /** GP Points drafts per career file. */
    private var gpDraftsByPath by mutableStateOf<Map<String, String>>(emptyMap())

    /** Validation error per career file from the last SAVE CHANGES. */
    private var careerErrors by mutableStateOf<Map<String, String>>(emptyMap())

    /** Drafts of the active career, kept for the editing cards. */
    val abilityDrafts: Map<Int, String>
        get() = activePath?.let { abilityDraftsByPath[it] } ?: emptyMap()

    val clubDraft: String
        get() = activePath?.let { clubDraftsByPath[it] } ?: ""

    val gpDraft: String
        get() = activePath?.let { gpDraftsByPath[it] } ?: ""

    /** The GP value currently stored in the working copy of the active career. */
    val activeGp: Long?
        get() = activePath?.let { path ->
            val save = layout?.saves?.get(path) ?: return@let null
            session?.editsFor(path)?.gp ?: save.gp
        }

    val activeGpOriginal: Long?
        get() = activePath?.let { layout?.saves?.get(it)?.gp }

    /** True when the active career's GP differs from the imported value in the working copy. */
    val activeGpApplied: Boolean
        get() = activePath?.let { session?.isGpEdited(it) } == true

    val activeClubApplied: Boolean
        get() = activePath?.let { session?.isClubEdited(it) } == true

    val activeAbilitiesApplied: Boolean
        get() = activePath?.let { path -> session?.editsFor(path)?.abilities?.isNotEmpty() == true } == true

    val isLoaded: Boolean get() = session != null
    val hasChanges: Boolean get() = session?.hasChanges == true

    val draftsPending: Boolean
        get() = abilityDraftsByPath.values.any { it.isNotEmpty() } ||
            clubDraftsByPath.values.any { it.isNotBlank() } ||
            gpDraftsByPath.values.any { it.isNotBlank() }

    val hasUnsaved: Boolean get() = hasChanges || draftsPending

    val canExport: Boolean get() = session != null && busy == null

    /** True only when the active career itself has an undo step. */
    val canUndo: Boolean get() = activePath?.let { session?.canUndoFor(it) } == true

    /** The save the editing cards show: the active career file. */
    val activeSave: Pes13Save? get() = activePath?.let { layout?.saves?.get(it) }

    val activeModeLabel: String?
        get() = activeSave?.let { if (it.kind == Pes13Kind.MASTER_LEAGUE) "Master League" else "Become a Legend" }

    val activeDraftPending: Boolean
        get() = activePath?.let { path ->
            abilityDraftsByPath[path]?.isNotEmpty() == true ||
                !clubDraftsByPath[path].isNullOrBlank() ||
                !gpDraftsByPath[path].isNullOrBlank()
        } == true

    val activeError: String? get() = activePath?.let { careerErrors[it] }

    /** The first Become a Legend save of the imported folder. */
    val balSave get() = layout?.becomeALegend()
    val mlSave get() = layout?.masterLeague()

    val balPath: String? get() = layout?.saves?.entries?.firstOrNull {
        it.value.kind == Pes13Kind.BECOME_A_LEGEND
    }?.key

    val mlPath: String? get() = layout?.saves?.entries?.firstOrNull {
        it.value.kind == Pes13Kind.MASTER_LEAGUE
    }?.key

    val selectedCount: Int get() = careerRows().count { it.selected }

    /** Every active career of the folder, in catalog order. */
    fun careerRows(): List<Pes13CareerRow> {
        val current = layout ?: return emptyList()
        val session = session
        return CareerCatalog.forPes13(current).map { ref ->
            val path = ref.dataPath
            val applied = session?.editsFor(path)?.isEmpty == false
            val draft = abilityDraftsByPath[path]?.isNotEmpty() == true ||
                !clubDraftsByPath[path].isNullOrBlank() ||
                !gpDraftsByPath[path].isNullOrBlank()
            Pes13CareerRow(
                path = path,
                slot = ref.slot,
                displayName = ref.displayName,
                club = ref.club,
                modeLabel = ref.modeLabel,
                selected = path in selectedPaths,
                active = path == activePath,
                applied = applied,
                draftPending = draft,
                error = careerErrors[path],
                pendingSummary = pendingSummaryFor(path)
            )
        }
    }

    fun setActive(path: String) {
        if (layout?.saves?.containsKey(path) == true && path != activePath) {
            activePath = path
            scheduleStateSave()
        }
    }

    fun setSelected(path: String, selected: Boolean) {
        if (layout?.saves?.containsKey(path) != true) return
        val next = if (selected) selectedPaths + path else selectedPaths - path
        if (next == selectedPaths) return
        selectedPaths = next
        scheduleStateSave()
    }

    fun selectAllMasterLeague() {
        updateSelection(selectedPaths + mlPaths())
    }

    fun selectAllBecomeALegend() {
        updateSelection(selectedPaths + balPaths())
    }

    fun selectAllCareers() {
        updateSelection(careerPaths().toSet())
    }

    fun clearCareerSelection() {
        updateSelection(emptySet())
    }

    private fun updateSelection(next: Set<String>) {
        if (next == selectedPaths) return
        selectedPaths = next
        scheduleStateSave()
    }

    private fun careerPaths(): List<String> =
        layout?.let { CareerCatalog.forPes13(it).map { ref -> ref.dataPath } } ?: emptyList()

    private fun mlPaths(): Set<String> = layout?.saves?.entries
        ?.filter { it.value.kind == Pes13Kind.MASTER_LEAGUE }?.map { it.key }?.toSet()
        ?: emptySet()

    private fun balPaths(): Set<String> = layout?.saves?.entries
        ?.filter { it.value.kind == Pes13Kind.BECOME_A_LEGEND }?.map { it.key }?.toSet()
        ?: emptySet()

    fun clearError() {
        lastError = null
    }

    /** Human-readable summary of the pending drafts of one career, including GP. */
    fun pendingSummaryFor(path: String): String? {
        val save = layout?.saves?.get(path) ?: return null
        val parts = ArrayList<String>()
        val gp = gpDraftsByPath[path]?.trim().orEmpty()
        if (gp.isNotEmpty()) {
            parts.add("GP: ${save.gp ?: "?"} → $gp")
        }
        val club = clubDraftsByPath[path]?.trim().orEmpty()
        if (club.isNotEmpty()) {
            parts.add("Club value: $club")
        }
        val abilities = abilityDraftsByPath[path].orEmpty()
        if (abilities.isNotEmpty()) {
            parts.add("${abilities.size} ability draft(s)")
        }
        return parts.joinToString(" · ").ifEmpty { null }
    }

    /** Called when the system folder picker is cancelled. */
    fun cancelFolderPick() {
        banner = "Folder selection was cancelled. Nothing was changed."
    }

    /** A start folder URI saved from an earlier successful pick, when still granted. */
    fun importFolderStartUri(): android.net.Uri? =
        safLocations.uri(SafKeys.PES13_IMPORT_FOLDER)?.let { runCatching { android.net.Uri.parse(it) }.getOrNull() }

    fun exportFolderStartUri(): android.net.Uri? =
        safLocations.uri(SafKeys.PES13_EXPORT_FOLDER)?.let { runCatching { android.net.Uri.parse(it) }.getOrNull() }

    /** Records the folder a successful import came from. */
    fun rememberImportLocation(uri: String, label: String) {
        safLocations.remember(SafKeys.PES13_IMPORT_FOLDER, uri, label)
    }

    /** Records the folder a successful export went to. */
    fun rememberExportLocation(uri: String, label: String) {
        exportDestination = label
        safLocations.remember(SafKeys.PES13_EXPORT_FOLDER, uri, label)
    }

    fun cancelExport() {
        banner = "The export was cancelled. No file was written."
    }

    /** Called when the system picker cannot give access to the requested folder. */
    fun rejectFolderSelection(message: String) {
        lastError = message
    }

    // ------------------------------------------------------------------ import

    fun importFolder(reader: Pes13FolderReader) {
        if (busy != null) {
            lastError = "Another action is running. Nothing was imported."
            return
        }
        val attempt = ++importAttempt
        run("Importing save...") {
            val files = reader.readAll()
            if (attempt != importAttempt) return@run
            val layout = Pes13Detect.detect(files, reader.label)
            if (attempt != importAttempt) return@run
            val store = sessions
                ?: throw Pes13Exception("Session storage is not available. Nothing was imported.")
            val id = store.ensureBackup(layout)
            val rows = CareerCatalog.forPes13(layout)
            val selection = rows.map { it.dataPath }
            val active = rows.firstOrNull()?.dataPath
            val generation = store.nextGeneration()
            val outcome = store.commit(
                generation = generation,
                folderHash = id,
                sourceLabel = reader.label,
                selection = selection,
                activePath = active,
                edits = emptyMap(),
                undo = emptyList()
            )
            if (attempt != importAttempt) return@run
            apply(layout, reader.label, generation, id)
            persistStateNow(store)
            val total = layout.originals.values.sumOf { it.size.toLong() }
            backupText = "Backup: ${layout.originals.size} file(s), ${total / (1024 * 1024.0)} MB, id ${id.take(12)}…"
            banner = if (outcome is Pes13SessionStore.Outcome.Unconfirmed) {
                "Loaded ${layout.summary()} from ${reader.label}. The storage did not confirm the session record. It will be checked at the next start."
            } else {
                "Loaded ${layout.summary()} from ${reader.label}."
            }
        }
    }

    private fun apply(layout: Pes13Layout, label: String, generation: Long, folderHash: String) {
        this.layout = layout
        this.session = Pes13Session(layout)
        this.sourceLabel = label
        committedGeneration = generation
        currentFolderHash = folderHash
        val rows = CareerCatalog.forPes13(layout)
        this.selectedPaths = rows.map { it.dataPath }.toSet()
        this.activePath = rows.firstOrNull()?.dataPath
        this.abilityDraftsByPath = emptyMap()
        this.clubDraftsByPath = emptyMap()
        this.gpDraftsByPath = emptyMap()
        this.careerErrors = emptyMap()
        this.exportResult = null
        this.exportNote = null
        this.exportDestination = null
        this.reimportIssues = emptyList()
    }

    // ------------------------------------------------------------------ restore

    /** Restores the last committed session after a process death, without re-importing. */
    fun restoreSession() {
        val store = sessions ?: return
        if (busy != null) return
        busy = "Restoring session"
        scope.launch {
            try {
                val outcome = withContext(ioDispatcher) {
                    when (val loaded = store.load()) {
                        Pes13SessionStore.Load.Empty -> RestoreOutcome.Empty
                        is Pes13SessionStore.Load.Rejected -> RestoreOutcome.Rejected(loaded.reason)
                        is Pes13SessionStore.Load.Ok -> prepareRestore(store, loaded)
                    }
                }
                when (outcome) {
                    RestoreOutcome.Empty -> Unit
                    is RestoreOutcome.Rejected -> {
                        lastError = "The PES 2013 session could not be restored: ${outcome.reason} " +
                            "The recovery files were kept."
                    }
                    is RestoreOutcome.Ok -> publishRestore(outcome)
                }
            } catch (e: Exception) {
                lastError = "The PES 2013 session could not be restored: " +
                    "${e.message ?: "The stored files could not be read."} The recovery files were kept."
            } finally {
                busy = null
            }
        }
    }

    private sealed interface RestoreOutcome {
        data object Empty : RestoreOutcome
        data class Rejected(val reason: String) : RestoreOutcome
        class Ok(
            val layout: Pes13Layout,
            val session: Pes13Session,
            val record: Pes13Record,
            val state: Pes13UiState?,
            val previousGeneration: Boolean,
            val undoReset: Boolean,
            val undoResetReason: String?
        ) : RestoreOutcome
    }

    private fun prepareRestore(
        store: Pes13SessionStore,
        loaded: Pes13SessionStore.Load.Ok
    ): RestoreOutcome {
        val record = loaded.record
        val originals = store.readBackupFiles(record.folderHash)
            ?: return RestoreOutcome.Rejected("The stored original folder is missing or damaged.")
        val layout = try {
            Pes13Detect.detect(
                originals.map { (path, bytes) -> Pes13TreeFile(path, bytes) },
                record.sourceLabel
            )
        } catch (e: Pes13Exception) {
            return RestoreOutcome.Rejected(
                "The stored original folder is no longer a PES 2013 folder (${e.message})."
            )
        }
        val session = Pes13Session(layout)
        session.restoreState(record.edits, record.undo)
        val uiState = store.loadState(record)?.let { sanitizeState(layout, it) }
        return RestoreOutcome.Ok(
            layout = layout,
            session = session,
            record = record,
            state = uiState,
            previousGeneration = loaded.previousGeneration,
            undoReset = loaded.undoReset,
            undoResetReason = loaded.undoResetReason
        )
    }

    private fun sanitizeState(layout: Pes13Layout, state: Pes13UiState): Pes13UiState {
        val validPaths = layout.saves.keys
        val selection = state.selection.filter { it in validPaths }.distinct()
        val active = state.activePath?.takeIf { it in validPaths }
        val abilities = LinkedHashMap<String, Map<Int, String>>()
        for ((path, drafts) in state.abilityDrafts) {
            val save = layout.saves[path]?.takeIf {
                it.kind == Pes13Kind.BECOME_A_LEGEND && it.abilityBlock != null
            } ?: continue
            val kept = drafts.filterKeys { it in Pes13Attributes.all.indices && save.abilityValue(it) != null }
            if (kept.isNotEmpty()) abilities[path] = kept
        }
        val clubs = state.clubDrafts.filter { (path, text) ->
            val save = layout.saves[path]
            text.isNotBlank() && save?.kind == Pes13Kind.MASTER_LEAGUE && save.clubValue != null
        }
        val gps = state.gpDrafts.filter { (path, text) ->
            val save = layout.saves[path]
            text.isNotBlank() &&
                (save?.kind == Pes13Kind.MASTER_LEAGUE || save?.kind == Pes13Kind.BECOME_A_LEGEND) &&
                save?.gp != null
        }
        return Pes13UiState(
            generation = state.generation,
            folderHash = state.folderHash,
            selection = selection,
            activePath = active,
            abilityDrafts = abilities,
            clubDrafts = clubs,
            gpDrafts = gps
        )
    }

    private fun publishRestore(outcome: RestoreOutcome.Ok) {
        val record = outcome.record
        val layout = outcome.layout
        this.layout = layout
        this.session = outcome.session
        this.sourceLabel = record.sourceLabel
        this.committedGeneration = record.generation
        this.currentFolderHash = record.folderHash
        val state = outcome.state
        val validPaths = layout.saves.keys
        this.selectedPaths = when {
            state != null -> state.selection.toSet()
            else -> record.selection.filter { it in validPaths }.toSet()
        }
        this.activePath = state?.activePath
            ?: record.activePath?.takeIf { it in validPaths }
            ?: CareerCatalog.forPes13(layout).firstOrNull()?.dataPath
        this.abilityDraftsByPath = state?.abilityDrafts ?: emptyMap()
        this.clubDraftsByPath = state?.clubDrafts ?: emptyMap()
        this.gpDraftsByPath = state?.gpDrafts ?: emptyMap()
        this.careerErrors = emptyMap()
        this.exportResult = null
        this.exportNote = null
        this.reimportIssues = emptyList()
        val total = layout.originals.values.sumOf { it.size.toLong() }
        backupText = "Backup: ${layout.originals.size} file(s), ${total / (1024 * 1024.0)} MB, id ${record.folderHash.take(12)}…"
        banner = when {
            outcome.previousGeneration ->
                "The last session was damaged. The previous committed session was restored for ${layout.saves.size} career(s)."
            outcome.undoReset ->
                "Session restored for ${layout.saves.size} career(s). ${outcome.undoResetReason ?: Pes13SessionStore.UNDO_RESET_REASON}"
            else ->
                "Session restored for ${layout.saves.size} career(s). Drafts are kept apart from applied changes."
        }
    }

    // --------------------------------------------------------------- persistence

    private fun currentUiState(): Pes13UiState? {
        val generation = committedGeneration ?: return null
        val hash = currentFolderHash ?: return null
        return Pes13UiState(
            generation = generation,
            folderHash = hash,
            selection = selectedPaths.toList(),
            activePath = activePath,
            abilityDrafts = abilityDraftsByPath,
            clubDrafts = clubDraftsByPath,
            gpDrafts = gpDraftsByPath
        )
    }

    /** Writes drafts, selection and active career without touching applied edits. */
    private fun scheduleStateSave(store: Pes13SessionStore? = null) {
        val target = store ?: sessions ?: return
        val state = currentUiState() ?: return
        val version = ++stateVersion
        scope.launch {
            persistLock.withLock {
                withContext(ioDispatcher) {
                    if (version < stateWrittenVersion) return@withContext
                    if (committedGeneration != state.generation || currentFolderHash != state.folderHash) {
                        return@withContext
                    }
                    val ok = target.saveState(state)
                    stateWrittenVersion = version
                    if (!ok) {
                        lastError = "The drafts could not be stored on this device. They are kept in memory."
                    }
                }
            }
        }
    }

    /** Used inside an IO block that already holds [persistLock]. */
    private fun persistStateNow(store: Pes13SessionStore) {
        val state = currentUiState() ?: return
        val version = ++stateVersion
        if (version < stateWrittenVersion) return
        val ok = store.saveState(state)
        stateWrittenVersion = version
        if (!ok) {
            lastError = "The drafts could not be stored on this device. They are kept in memory."
        }
    }

    // ------------------------------------------------------------------- edits

    /** Drafts one ability of the active career. The draft only; SAVE CHANGES applies it. */
    fun draftAbility(index: Int, text: String) {
        val path = activePath ?: return
        val current = abilityDraftsByPath[path].orEmpty()
        val next = if (text.isBlank()) current - index else current + (index to text)
        abilityDraftsByPath = if (next.isEmpty()) {
            abilityDraftsByPath - path
        } else {
            abilityDraftsByPath + (path to next)
        }
        if (careerErrors.containsKey(path)) careerErrors = careerErrors - path
        scheduleStateSave()
    }

    /** Drafts the GP value of the active career. The draft only; SAVE CHANGES applies it. */
    fun draftGp(text: String) {
        val path = activePath ?: return
        val kept = text.trim().take(32)
        gpDraftsByPath = if (kept.isBlank()) {
            gpDraftsByPath - path
        } else {
            gpDraftsByPath + (path to kept)
        }
        if (careerErrors.containsKey(path)) careerErrors = careerErrors - path
        scheduleStateSave()
    }

    /** Drafts the club value of the active Master League career. */
    fun draftClub(text: String) {
        val path = activePath ?: return
        val digits = text.filter { it.isDigit() }.take(18)
        clubDraftsByPath = if (digits.isBlank()) {
            clubDraftsByPath - path
        } else {
            clubDraftsByPath + (path to digits)
        }
        if (careerErrors.containsKey(path)) careerErrors = careerErrors - path
        scheduleStateSave()
    }

    /** The highest club value the game shows in the current currency. */
    val maxClubDisplayed: Long
        get() {
            val maxReference = Pes13Save.MAX_CLUB_VALUE / Pes13Format.MONEY_SCALE
            return if (currencyKnown) currency.displayOrNull(maxReference) ?: maxReference
            else maxReference
        }

    /** Adds [delta] to the active GP draft, clamped to the verified maximum. Null means MAX. */
    fun addToGp(delta: Long?) {
        val path = activePath ?: return
        val save = layout?.saves?.get(path) ?: return
        if (save.gp == null) return
        val current = gpDraft.trim().toLongOrNull() ?: 0L
        val next = when {
            delta == null -> Pes13Format.MAX_GP
            delta < 0L -> current
            current > Pes13Format.MAX_GP - delta -> Pes13Format.MAX_GP
            else -> (current + delta).coerceAtMost(Pes13Format.MAX_GP)
        }
        draftGp(next.toString())
    }

    /** Adds [delta] to the active club value draft, clamped to the verified maximum. Null means MAX. */
    fun addToClub(delta: Long?) {
        val path = activePath ?: return
        val save = layout?.saves?.get(path) ?: return
        if (save.clubValue == null) return
        val max = maxClubDisplayed
        val current = clubDraft.trim().toLongOrNull() ?: 0L
        val next = when {
            delta == null -> max
            delta < 0L -> current
            current > max - delta -> max
            else -> (current + delta).coerceAtMost(max)
        }
        draftClub(next.toString())
    }

    /** Sets one player value draft of the active career to the maximum, 99. */
    fun maxAbility(index: Int) {
        val path = activePath ?: return
        val save = layout?.saves?.get(path) ?: return
        if (save.kind != Pes13Kind.BECOME_A_LEGEND || save.abilityBlock == null) return
        if (save.abilityValue(index) == null) return
        draftAbility(index, Pes13Attributes.MAX_VALUE.toString())
    }

    /** Adds 10 to one player value of the active Become a Legend career, capped at 99. */
    fun addTenToAbility(index: Int) {
        val path = activePath ?: return
        val save = layout?.saves?.get(path) ?: return
        if (save.kind != Pes13Kind.BECOME_A_LEGEND || save.abilityBlock == null) return
        if (save.abilityValue(index) == null) return
        val current = abilityDraftsByPath[path]?.get(index)?.trim()?.toIntOrNull()
            ?: session?.editsFor(path)?.abilities?.get(index)
            ?: save.abilityValue(index)
            ?: return
        val next = (current + 10).coerceIn(Pes13Attributes.MIN_VALUE, Pes13Attributes.MAX_VALUE)
        draftAbility(index, next.toString())
    }

    private class SaveResult(
        val outcome: Pes13SessionStore.Outcome?,
        val error: String?
    )

    /** Applies every draft of every selected career in one committed, all-or-nothing step. */
    fun saveChanges() {
        if (busy != null) return
        val session = session ?: run {
            lastError = "Import a PES 2013 folder first."
            return
        }
        val layout = layout ?: return
        val store = sessions ?: run {
            lastError = "Session storage is not available. Nothing was saved."
            return
        }
        val hash = currentFolderHash ?: run {
            lastError = "The stored original folder is not available. Nothing was saved."
            return
        }
        val rows = CareerCatalog.forPes13(layout)
        val selectedRows = rows.filter { it.dataPath in selectedPaths }
        if (selectedRows.isEmpty()) {
            lastError = "Select at least one career before you save."
            return
        }
        careerErrors = emptyMap()
        lastError = null

        busy = "Preparing the save..."
        var launched = false
        try {
        val abilityOps = ArrayList<Pes13AbilityOp>()
        val clubOps = ArrayList<Pes13ClubOp>()
        val gpOps = ArrayList<Pes13GpOp>()
        var anyDraft = false

        fun fail(path: String, displayName: String, reason: String) {
            careerErrors = careerErrors + (path to reason)
            lastError = "$displayName ($path): $reason"
        }

        // Validate every selected career and every ability index before anything is changed.
        for (ref in selectedRows) {
            val path = ref.dataPath
            val save = layout.saves[path] ?: continue
            val abilities = abilityDraftsByPath[path].orEmpty()
            if (abilities.isNotEmpty()) {
                anyDraft = true
                if (save.kind != Pes13Kind.BECOME_A_LEGEND || save.abilityBlock == null) {
                    fail(path, ref.displayName, "This save has no verified player ability block.")
                    return
                }
                for ((index, text) in abilities) {
                    val name = Pes13Attributes.all.getOrNull(index)?.name
                    if (name == null || save.abilityValue(index) == null) {
                        fail(path, ref.displayName, "Unknown ability index $index.")
                        return
                    }
                    val value = text.trim().toIntOrNull()
                    if (value == null || value !in Pes13Attributes.MIN_VALUE..Pes13Attributes.MAX_VALUE) {
                        fail(path, ref.displayName, "$name must be 1 to 99.")
                        return
                    }
                    abilityOps.add(Pes13AbilityOp(path, index, value))
                }
            }
            val clubText = clubDraftsByPath[path].orEmpty().trim()
            if (clubText.isNotBlank()) {
                anyDraft = true
                if (save.kind != Pes13Kind.MASTER_LEAGUE || save.clubValue == null) {
                    fail(path, ref.displayName, "This save has no recognised Master League club value.")
                    return
                }
                val displayed = clubText.toLongOrNull()
                val reference = displayed?.let { referenceOf(it) }
                val stored = reference?.let {
                    try {
                        Math.multiplyExact(it, Pes13Format.MONEY_SCALE)
                    } catch (e: ArithmeticException) {
                        null
                    }
                }
                if (stored == null) {
                    fail(
                        path,
                        ref.displayName,
                        if (displayed == null) {
                            "The club value is not a number this save can hold."
                        } else {
                            "Enter the club value in ${currency.displayName} that the game shows, " +
                                "within the range this save can hold."
                        }
                    )
                    return
                }
                if (stored < 0 || stored > Pes13Save.MAX_CLUB_VALUE) {
                    fail(path, ref.displayName, "The club value is larger than this save can hold.")
                    return
                }
                clubOps.add(Pes13ClubOp(path, stored))
            }
            val gpText = gpDraftsByPath[path].orEmpty().trim()
            if (gpText.isNotBlank()) {
                anyDraft = true
                if ((save.kind != Pes13Kind.MASTER_LEAGUE && save.kind != Pes13Kind.BECOME_A_LEGEND) || save.gp == null) {
                    fail(path, ref.displayName, "This save has no recognised GP value word.")
                    return
                }
                val value = gpText.toLongOrNull()
                if (value == null || value < 0 || value > Pes13Format.MAX_GP) {
                    fail(path, ref.displayName, "GP must be a whole number from 0 to ${Pes13Format.MAX_GP}.")
                    return
                }
                if (value != (save.gp ?: -1L)) gpOps.add(Pes13GpOp(path, value))
            }
        }
        if (!anyDraft) {
            lastError = "Enter a different value in at least one selected career before you save."
            return
        }

        val before = session.snapshot()
        val label = sourceLabel ?: layout.rootLabel
        scope.launch {
            try {
                val result = withContext(ioDispatcher) {
                    persistLock.withLock {
                        val issue = session.applyBatch(abilityOps, clubOps, gpOps)
                        if (issue != null) {
                            session.restore(before)
                            return@withLock SaveResult(
                                null,
                                "the batch was refused ($issue)"
                            )
                        }
                        val generation = store.nextGeneration()
                        val outcome = try {
                            store.commit(
                                generation = generation,
                                folderHash = hash,
                                sourceLabel = label,
                                selection = selectedPaths.toList(),
                                activePath = activePath,
                                edits = LinkedHashMap(session.applied),
                                undo = session.undoSteps()
                            )
                        } catch (e: Exception) {
                            session.restore(before)
                            return@withLock SaveResult(
                                null,
                                e.message ?: "The session could not be stored."
                            )
                        }
                        committedGeneration = generation
                        SaveResult(outcome, null)
                    }
                }
                if (result.error != null) {
                    lastError = "The save was not applied: ${result.error} No career in the batch was changed."
                } else {
                    // Drafts of the selected careers are now applied; unselected drafts stay.
                    for (ref in selectedRows) {
                        abilityDraftsByPath = abilityDraftsByPath - ref.dataPath
                        clubDraftsByPath = clubDraftsByPath - ref.dataPath
                        gpDraftsByPath = gpDraftsByPath - ref.dataPath
                    }
                    val changedCareers = selectedRows.count { ref ->
                        session.editsFor(ref.dataPath).isEmpty.not()
                    }
                    banner = when {
                        result.outcome is Pes13SessionStore.Outcome.Unconfirmed ->
                            "Changes saved, but the storage did not confirm the commit. " +
                                "It will be checked at the next start."
                        session.hasChanges ->
                            "${session.changedValueCount} value(s) are in the working copy for $changedCareers " +
                                "career(s). Export the folder to write them."
                        else -> "No value changed."
                    }
                    scheduleStateSave(store)
                }
            } catch (e: Exception) {
                session.restore(before)
                lastError = "The save was not applied: " +
                    "${e.message ?: "The session could not be stored."} No career in the batch was changed."
            } finally {
                busy = null
            }
        }
        launched = true
        } finally {
            if (!launched) busy = null
        }
    }

    // ------------------------------------------------------------------- undo

    private sealed interface MutationResult {
        data class Noop(val message: String) : MutationResult
        data class Failed(val error: String) : MutationResult
        data class Done(val outcome: Pes13SessionStore.Outcome, val message: String) : MutationResult
    }

    /**
     * Runs [mutate] on the session, commits the result as a new generation, and publishes
     * [onSuccess] only after the commit was written. On failure the session is rolled back.
     */
    private fun launchMutation(
        busyLabel: String,
        failPrefix: String,
        mutate: () -> String?,
        onSuccess: (String) -> Unit = {},
        noopMessage: String? = null
    ) {
        if (busy != null) return
        val session = session ?: return
        val store = sessions ?: run {
            lastError = "$failPrefix: session storage is not available. Nothing was changed."
            return
        }
        val hash = currentFolderHash ?: run {
            lastError = "$failPrefix: the stored original folder is not available. Nothing was changed."
            return
        }
        val label = sourceLabel ?: layout?.rootLabel ?: "KONAMI"
        val before = session.snapshot()
        busy = busyLabel
        scope.launch {
            try {
                val result = withContext(ioDispatcher) {
                    persistLock.withLock {
                        val message = try {
                            mutate()
                        } catch (e: Exception) {
                            session.restore(before)
                            return@withLock MutationResult.Failed(e.message ?: "The operation failed.")
                        }
                        if (message == null) {
                            return@withLock MutationResult.Noop(noopMessage ?: "Nothing to undo.")
                        }
                        val generation = store.nextGeneration()
                        val outcome = try {
                            store.commit(
                                generation = generation,
                                folderHash = hash,
                                sourceLabel = label,
                                selection = selectedPaths.toList(),
                                activePath = activePath,
                                edits = LinkedHashMap(session.applied),
                                undo = session.undoSteps()
                            )
                        } catch (e: Exception) {
                            session.restore(before)
                            return@withLock MutationResult.Failed(
                                e.message ?: "The session could not be stored."
                            )
                        }
                        committedGeneration = generation
                        MutationResult.Done(outcome, message)
                    }
                }
                when (result) {
                    is MutationResult.Noop -> banner = result.message
                    is MutationResult.Failed ->
                        lastError = "$failPrefix: ${result.error} Nothing was changed."
                    is MutationResult.Done -> {
                        if (result.outcome is Pes13SessionStore.Outcome.Unconfirmed) {
                            banner = "Changes saved, but the storage did not confirm the commit. " +
                                "It will be checked at the next start."
                        } else {
                            onSuccess(result.message)
                            banner = result.message
                        }
                        scheduleStateSave(store)
                    }
                }
            } catch (e: Exception) {
                session.restore(before)
                lastError = "$failPrefix: ${e.message ?: "The operation failed."} Nothing was changed."
            } finally {
                busy = null
            }
        }
    }

    /** Undoes the last applied change of the active career only. Never touches another file. */
    fun undoLast() {
        val session = session ?: return
        val path = activePath
        if (path == null || !session.canUndoFor(path)) {
            banner = "Nothing to undo."
            return
        }
        launchMutation(
            busyLabel = "Undoing",
            failPrefix = "The undo was not applied",
            mutate = { session.undoLastFor(path)?.let { "Undid $it." } },
            noopMessage = "Nothing to undo."
        )
    }

    /** Undoes the last applied change of one career only. */
    fun undoCareerLast(path: String) {
        val session = session ?: return
        if (!session.canUndoFor(path)) {
            banner = "Nothing to undo for that career."
            return
        }
        launchMutation(
            busyLabel = "Undoing",
            failPrefix = "The undo was not applied",
            mutate = { session.undoLastFor(path)?.let { "Undid $it." } },
            noopMessage = "Nothing to undo for that career."
        )
    }

    /** Drops the drafts of one career only. Applied changes stay in the working copy. */
    fun undoCareerDrafts(path: String) {
        abilityDraftsByPath = abilityDraftsByPath - path
        clubDraftsByPath = clubDraftsByPath - path
        gpDraftsByPath = gpDraftsByPath - path
        if (careerErrors.containsKey(path)) careerErrors = careerErrors - path
        banner = "Drafts dropped for that career. Applied changes stay in memory."
        scheduleStateSave()
    }

    /** Reverts one career to the imported values. Other careers are kept. */
    fun revertCareer(path: String) {
        val session = session ?: return
        if (busy != null) return
        launchMutation(
            busyLabel = "Reverting",
            failPrefix = "The revert was not applied",
            mutate = {
                session.revert(path)
                "Reverted that career to the values in the save."
            },
            onSuccess = {
                abilityDraftsByPath = abilityDraftsByPath - path
                clubDraftsByPath = clubDraftsByPath - path
                gpDraftsByPath = gpDraftsByPath - path
                if (careerErrors.containsKey(path)) careerErrors = careerErrors - path
            }
        )
    }

    /** Reverts every career and drops every draft. */
    fun revertAll() {
        val session = session ?: return
        if (busy != null) return
        launchMutation(
            busyLabel = "Reverting",
            failPrefix = "The revert was not applied",
            mutate = {
                session.revertAll()
                "Every edit was dropped. The imported folder is unchanged."
            },
            onSuccess = {
                abilityDraftsByPath = emptyMap()
                clubDraftsByPath = emptyMap()
                gpDraftsByPath = emptyMap()
                careerErrors = emptyMap()
                exportResult = null
                exportNote = null
                reimportIssues = emptyList()
            }
        )
    }

    // ------------------------------------------------------------------ export

    /**
     * Writes the complete folder below [writer] under a folder named after the imported one,
     * reads every written file back, compares the folder against the working copy and imports
     * the written folder again to read the edited values.
     *
     * Careers that were not changed stay byte-identical to the imported folder.
     */
    fun exportFolder(writer: Pes13FolderWriter, reader: Pes13FolderReader) {
        val session = session ?: run {
            lastError = "Import a PES 2013 folder first."
            return
        }
        if (draftsPending) {
            lastError = "Press SAVE CHANGES before exporting, so every draft is applied."
            return
        }
        val label = SafFolder.safeFolderName(sourceLabel ?: layout?.rootLabel ?: "KONAMI")
        run("Writing ${session.workingFiles().size} files") {
            exportResult = null
            reimportIssues = emptyList()
            val prefixed = session.workingFiles().mapKeys { "$label/${it.key}" }
            writer.writeAll(prefixed)

            val written = reader.readAll(label).associate { entry ->
                entry.path.removePrefix("$label/") to entry.bytes
            }
            val result = session.verifyExport(written)
            exportResult = result

            val reimported = runCatching {
                val again = reader.readAll(label).map { entry ->
                    Pes13TreeFile(entry.path.removePrefix("$label/"), entry.bytes)
                }
                Pes13Detect.detect(again, label)
            }.getOrElse { error ->
                reimportIssues = listOf(error.message ?: "The exported folder could not be imported again.")
                null
            }
            if (reimported != null) {
                reimportIssues = session.verifyReimport(reimported)
            }
            exportDestination = writer.label
            exportNote = buildString {
                append(result.detail)
                append(". Written to \"${writer.label}\", inside \"$label\".")
                if (reimportIssues.isEmpty()) append(" Re-import check passed.")
            }
            banner = if (result.ok && reimportIssues.isEmpty()) {
                "Export verified: ${result.files} file(s), ${result.bytes} bytes."
            } else {
                "The export was written but the check found a problem. See the export card."
            }
        }
    }

    // -------------------------------------------------------------------- helpers

    private fun run(label: String, block: suspend () -> Unit) {
        busy = label
        lastError = null
        scope.launch {
            try {
                withContext(ioDispatcher) { block() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                banner = "The action was cancelled. Nothing was changed."
                throw e
            } catch (e: Pes13Exception) {
                lastError = e.message
            } catch (e: Exception) {
                lastError = e.message ?: "The action failed."
            } finally {
                busy = null
            }
        }
    }

    /** Reads a folder on this device without the picker, for the automated check. */
    fun importLocalFolder(folder: File) = importFolder(LocalFolder(folder, folder.name))

    internal fun committedGenerationForTest(): Long? = committedGeneration

    internal fun draftsPendingCountForTest(): Int =
        abilityDraftsByPath.values.count { it.isNotEmpty() } +
            clubDraftsByPath.values.count { it.isNotBlank() } +
            gpDraftsByPath.values.count { it.isNotBlank() }
}
