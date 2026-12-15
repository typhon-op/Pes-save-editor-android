package com.typhon.peseditor.ui

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.typhon.peseditor.BuildConfig
import com.typhon.peseditor.core.Hashing
import com.typhon.peseditor.export.ExportArchiveBuilder
import com.typhon.peseditor.export.ExportFile
import com.typhon.peseditor.export.ExportResult
import com.typhon.peseditor.export.DeliveryResult
import com.typhon.peseditor.export.ExportSummary
import com.typhon.peseditor.export.MediaExport
import com.typhon.peseditor.export.SafExport
import com.typhon.peseditor.save.BalFocus
import com.typhon.peseditor.save.BalSession
import com.typhon.peseditor.save.BudgetFormat
import com.typhon.peseditor.save.Currency
import com.typhon.peseditor.save.ExportCheck
import com.typhon.peseditor.save.ExportExpectation
import com.typhon.peseditor.save.FocusFormat
import com.typhon.peseditor.save.PesGame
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
 * One imported PES 2018 save: the Master League budgets, the Become a Legend focus points and
 * the theme.
 *
 * The transfer budget is stored directly. The salary budget is not: the game shows the salary
 * cap minus the squad's wages, so the app asks for the value the game shows now and writes the
 * cap that makes the new value appear. Applying edits only changes an in-memory working copy;
 * export is a separate action.
 *
 * A backup can hold a Master League package, a Become a Legend package or both. Each edited
 * package becomes its own working copy and export replaces them all in one archive.
 */
class BudgetState(
    private val store: SaveStore,
    private val scope: CoroutineScope,
    private val themeStorage: ThemeStorage,
    private val currencyStorage: CurrencyStorage = MemoryCurrencyStorage(),
    private val snapshots: SnapshotStore? = null,
    private val sessions: SessionStore? = null,
    private val exporter: MediaExport? = null,
    private val availableBytes: () -> Long = { Long.MAX_VALUE }
) {
    /** Serializes import, save, revert, restore and export. */
    private val coordinator = SessionCoordinator(sessions)

    /** The game the editor is set to. Every offset and trust rule depends on it. */
    var game by mutableStateOf(PesGame.PES2018)
        private set

    /** Each game has its own stored theme; PES 2017 opens in Midnight Blue, PES 2018 in Royal Purple. */
    private val themes = GameThemeBook(themeStorage)

    var theme by mutableStateOf(themes.themeFor(game))

    private val budget: BudgetFormat get() = MlBudget.forGame(game)
    private val focusFormat: FocusFormat get() = BalFocus.forGame(game)

    /** True when this game's salary cap word was measured on real saves. */
    val salarySupported: Boolean get() = budget.salarySupported

    /** Largest focus-points value the selected game's verified pool allows. */
    val focusMax: Int get() = focusFormat.max

    /**
     * The per-game memory of the user's currency choice. Each game has its own key, so the two
     * workspaces keep separate choices across app restarts.
     */
    private val currencies = GameCurrencyBook(currencyStorage)

    /**
     * The currency the game shows this save in. The stored words never change meaning: the raw
     * save units stay as they are, and the currency only converts between them and what the game
     * displays. The reference is the Euro, so `displayed = Euro value × multiplier`.
     *
     * EUR (1.0x) was verified on PES 2017, where the game showed exactly the word × 100, and GBP
     * (0.7x) on the supplied PES 2018 save, where a stored word of 8,000,000 (800,000,000 units)
     * is shown as 560,000,000. USD, BRL and JPY use the specified fixed factors; no supplied save
     * has shown them in a game yet.
     */
    var currency by mutableStateOf(Currency.EUR)
        private set

    /** How [currency] was chosen. The screen always says which of the three it is. */
    var currencySource by mutableStateOf(CurrencySource.DEFAULT)
        private set

    /** "British Pound (£)"; "Unknown currency" when no factor is known. */
    val currencyLabel: String
        get() = if (currency == Currency.UNKNOWN) "Unknown currency"
        else "${currency.label} (${currency.symbol})"

    /** Plain words for where the selection came from, shown next to the currency. */
    val currencySourceLabel: String
        get() = CurrencyChoice(currency, currencySource).sourceLabel

    /** One line with the currency and its source, used by both Master League cards. */
    val currencySummary: String get() = "Currency: $currencyLabel · $currencySourceLabel"

    /** What the game displays for a value in save units. Exact; an inexact value is an error. */
    fun shown(units: Long): Long = currency.display(units)

    /**
     * What the game displays, or null when this currency cannot show the value exactly. The screen
     * uses this so an inexact value is stated, never rounded and never a crash.
     */
    fun shownOrNull(units: Long): Long? = currency.displayOrNull(units)

    /** Largest value the game can display, in displayed currency. */
    val displayedMax: Long get() = currency.display(budget.max)

    /** The smallest step the game can display, in displayed currency. */
    val displayedStep: Long get() = MlBudget.UNIT * currency.numerator / currency.denominator

    /**
     * Puts [choice] in effect. A detection is not stored: it belongs to the loaded save, so the
     * next save is judged on its own evidence. A user choice is already stored by [selectCurrency].
     */
    private fun adopt(choice: CurrencyChoice) {
        currency = choice.currency
        currencySource = choice.source
    }

    fun selectCurrency(next: Currency) {
        if (!next.selectable) return
        if (next == currency && currencySource == CurrencySource.SELECTED) return
        adopt(CurrencyChoice(next, CurrencySource.SELECTED))
        currencies.choose(game, next)
        // The drafts are in the old currency; drop them so nothing is written by accident.
        val shownTransfer = original?.transfer?.let { currency.displayOrNull(it) }
        transferDraft = shownTransfer?.toString().orEmpty()
        salaryCurrentDraft = ""
        salaryNewDraft = ""
        banner = if (original != null && shownTransfer == null) {
            "Currency set to $currencyLabel. This save value cannot be shown exactly in that " +
                "currency; enter a value the game can show. The stored value is unchanged."
        } else {
            "Currency set to $currencyLabel. The stored value is unchanged."
        }
    }

    /**
     * Applies a quick-fill chip to the transfer draft. The draft only: nothing is written to the
     * save and APPLIED does not change until SAVE CHANGES is pressed. The value is clamped to the
     * verified maximum and aligned to the step the game can show in this currency.
     */
    fun quickFillTransfer(amount: Long?) {
        if (!budgetsReadable) return
        val next = QuickFill.apply(parse(transferDraft), amount, displayedMax, displayedStep)
        if (next == null) {
            lastError = "That quick-fill value is outside the verified range of the transfer budget."
            return
        }
        transferDraft = next.toString()
    }

    /**
     * Applies a quick-fill chip to the new salary draft. It starts from the draft that is there,
     * else from the current salary draft, else from the salary cap the game shows. The draft
     * only; SAVE CHANGES still writes the cap.
     */
    fun quickFillSalary(amount: Long?) {
        val start = original ?: return
        val base = parse(salaryNewDraft) ?: parse(salaryCurrentDraft)
            ?: currency.displayOrNull(start.salaryCap) ?: return
        val next = QuickFill.apply(base, amount, displayedMax, displayedStep)
        if (next == null) {
            lastError = "That quick-fill value is outside the verified range of the salary budget."
            return
        }
        salaryNewDraft = next.toString()
    }

    /**
     * Drops every draft and puts the fields back to the imported values. The edits that SAVE
     * CHANGES already applied stay in memory; REVERT drops those too.
     */
    fun undoDrafts() {
        original?.let { start ->
            transferDraft = currency.displayOrNull(start.transfer)?.toString().orEmpty()
            salaryCurrentDraft = ""
            salaryNewDraft = ""
        }
        balOriginal?.let { balDraft = (balApplied ?: it).toString() }
        banner = "Drafts dropped. Applied changes stay in memory."
    }

    /**
     * The currency the save itself proves, or null.
     *
     * The real saves were searched for every ASCII and UTF-16 spelling of the five codes, the
     * symbols and the names "Euro", "Pound", "Dollar" and "Yen". The only matches are a player
     * named SEIGNEUR, the competition "UEFA Europa League" and random bytes; no field holds a
     * currency. The game takes the currency from the console's settings, which the save does not
     * record in either game. So no save gives reliable evidence, and this returns null. The
     * workspace then uses the user's stored choice for this game, or Euro as a stated default.
     */
    private fun detectCurrency(payload: ByteArray?): Currency? {
        if (payload == null) return null
        return null
    }

    var backup by mutableStateOf<NativeBackup?>(null)

    /** The Master League package, or null when the save holds none. */
    var pkg by mutableStateOf<NativePackage?>(null)

    /** The Become a Legend package, or null when the save holds none. */
    var balPkg by mutableStateOf<NativePackage?>(null)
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

    /** Focus points read from the Become a Legend package. */
    var balOriginal by mutableStateOf<Int?>(null)

    /** Points already spent in the seven training areas, when the block was read. */
    var balAllocated by mutableStateOf<Int?>(null)

    /** Focus points applied to the working copy. */
    var balApplied by mutableStateOf<Int?>(null)

    /** The working payload; null until SAVE CHANGES writes a change. */
    private var working by mutableStateOf<ByteArray?>(null)

    /** The edited Become a Legend payload; null until SAVE CHANGES writes a change. */
    private var balWorking by mutableStateOf<ByteArray?>(null)

    var transferDraft by mutableStateOf("")
    var salaryCurrentDraft by mutableStateOf("")
    var salaryNewDraft by mutableStateOf("")
    var balDraft by mutableStateOf("")

    /** Bytes and counts of the private files the editor keeps. */
    var storageSnapshotBytes by mutableStateOf(0L)
        private set
    var storageSessionBytes by mutableStateOf(0L)
        private set
    var storageSnapshots by mutableStateOf(0)
        private set
    var storageBusy by mutableStateOf(false)
    var storageNote by mutableStateOf<String?>(null)

    val storageBytes: Long get() = storageSnapshotBytes + storageSessionBytes

    var busy by mutableStateOf<String?>(null)
    var banner by mutableStateOf<String?>(null)
    var lastError by mutableStateOf<String?>(null)
    var lastExported by mutableStateOf<String?>(null)

    /** The last file that was actually published, or null when none was written yet. */
    var lastExport by mutableStateOf<ExportSummary?>(null)
        private set

    var themePanel by mutableStateOf(false)
    var confirmImport by mutableStateOf(false)

    var updateBusy by mutableStateOf(false)
    var updateResult by mutableStateOf<UpdateChecker.Result?>(null)
    var updateDialog by mutableStateOf(false)

    val version: String get() = BuildConfig.VERSION_NAME

    val isLoaded: Boolean get() = pkg != null || balPkg != null
    val mlLoaded: Boolean get() = pkg != null
    val budgetsReadable: Boolean get() = original != null
    val focusReadable: Boolean get() = balOriginal != null
    val modified: Boolean get() = working != null || balWorking != null

    val draftsDirty: Boolean
        get() {
            original?.let { start ->
                if (transferDraft.trim() != currency.displayOrNull(start.transfer)?.toString().orEmpty()) {
                    return true
                }
                if (salaryCurrentDraft.isNotBlank() || salaryNewDraft.isNotBlank()) return true
            }
            balOriginal?.let { start ->
                if (balDraft.trim() != start.toString()) return true
            }
            return false
        }

    val hasUnsaved: Boolean get() = modified || draftsDirty

    private fun quantise(value: Long): Long = value / MlBudget.UNIT * MlBudget.UNIT

    private fun parse(text: String): Long? = text.trim().replace(",", "").toLongOrNull()

    /** The transfer draft as a value, or null when the field is empty or unusable. */
    fun draftTransfer(): Long? {
        val shown = parse(transferDraft) ?: return null
        val units = currency.units(shown) ?: return null
        // The save stores the value in hundreds, so a value between two words cannot be written.
        return units.takeIf { budget.storesExactly(it) }
    }

    /** The focus-points draft as a value, or null when it is empty or out of range. */
    fun draftFocus(): Int? =
        balDraft.trim().toIntOrNull()?.takeIf { it in 0..focusFormat.max }

    /** True when the focus draft would change the applied or imported value. */
    private fun focusChangesPending(): Boolean {
        val start = balOriginal ?: return false
        val draft = draftFocus() ?: return false
        return draft != (balApplied ?: start)
    }

    /** The cap the drafts ask for, or the current cap when the salary fields are empty. */
    fun draftCap(): Long? {
        val start = original ?: return null
        return when {
            salaryCurrentDraft.isBlank() && salaryNewDraft.isBlank() -> start.salaryCap
            else -> plannedCap()
        }
    }

    /** The cap implied by the salary drafts. Null when a salary draft is unusable. */
    private fun plannedCap(): Long? {
        val start = original ?: return null
        val currentShown = parse(salaryCurrentDraft) ?: return null
        val wantedShown = parse(salaryNewDraft) ?: return null
        val current = currency.units(currentShown) ?: return null
        val wanted = currency.units(wantedShown) ?: return null
        if (!budget.storesExactly(current) || !budget.storesExactly(wanted)) return null
        return budget.capFor(start.salaryCap, current, wanted)
    }

    /** True when the budget drafts would change the applied or imported words. */
    private fun budgetChangesPending(): Boolean {
        if (!budgetsReadable) return false
        val transfer = draftTransfer() ?: return false
        val cap = draftCap() ?: return false
        val now = applied ?: original ?: return false
        return quantise(transfer) != now.transfer || quantise(cap) != now.salaryCap
    }

    val canSave: Boolean
        get() = layout.canSave

    val canExport: Boolean get() = layout.canExport

    /** What the screen shows: the Master League cards exist before a save is loaded. */
    val layout: EditorLayout
        get() = EditorLayout.of(
            game = game,
            salarySupported = salarySupported,
            isLoaded = isLoaded,
            budgetsReadable = budgetsReadable,
            focusReadable = focusReadable,
            modified = modified,
            hasUnsaved = hasUnsaved,
            busy = busy != null,
            budgetChangesPending = budgetChangesPending(),
            focusChangesPending = focusChangesPending()
        )

    /** Puts the focus draft back to the last applied value, or to the imported value. */
    fun undoFocusDraft() {
        val value = balApplied ?: balOriginal ?: return
        balDraft = value.toString()
    }

    /**
     * Switches the editing context to [next]. The loaded save and every draft belong to the
     * other game, so they are dropped, and the stored session is cleared so a restart cannot
     * restore the other game's edit. Nothing is exported or written by this action.
     */
    fun switchGame(next: PesGame) {
        if (next == game || busy != null) return
        game = next
        // The selected game's own default (or its own earlier choice) shows immediately.
        theme = themes.themeFor(next)
        backup = null
        pkg = null
        balPkg = null
        sourceName = null
        snapshotId = null
        sourceBytesSize = 0
        payloadSize = 0
        original = null
        applied = null
        working = null
        balOriginal = null
        balAllocated = null
        balApplied = null
        balWorking = null
        transferDraft = ""
        salaryCurrentDraft = ""
        salaryNewDraft = ""
        balDraft = ""
        recovered = false
        lastExported = null
        lastExport = null
        // The other game's choice is not this game's; each game keeps its own stored code.
        adopt(currencies.choice(next))
        sessions?.clear()
        banner = "${next.label} editor selected. Import a ${next.label} save."
    }

    fun selectTheme(next: AppTheme) {
        if (theme.id == next.id) return
        theme = next
        // Stored for this game only: the other game keeps its default or its own choice.
        themes.choose(game, next)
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
            lastError =
                "This is not a native-port ${game.label} save. Pick a backup ZIP or a data.bin."
            return
        }
        // A save of the other game is refused before any offset of this game is used.
        val first = outcome.backup.packages.firstOrNull { !it.backupCopy }
        if (first != null) {
            PesGame.rejection(game, first)?.let { message ->
                lastError = message
                return
            }
        }
        val master = outcome.backup.packages.firstOrNull {
            it.saveType == NativeSaveType.MASTER_LEAGUE && !it.backupCopy
        }
        val legend = outcome.backup.packages.firstOrNull {
            it.saveType == NativeSaveType.BECOME_A_LEGEND && !it.backupCopy
        }
        if (master == null && legend == null) {
            lastError = "$name holds no ${game.label} Master League or Become a Legend save."
            return
        }
        val values = master?.let { withContext(Dispatchers.Default) { budget.read(it.bytes) } }
        val focus = legend?.let { withContext(Dispatchers.Default) { focusFormat.read(it.bytes) } }
        val snapshot = snapshots?.let { storeSnapshot ->
            withContext(Dispatchers.IO) { storeSnapshot.save(bytes, name) }
        }
        // Cancelling before this line leaves the stored session exactly as it was.
        ticket.throwIfCancelled()

        fun publish() {
            backup = outcome.backup
            pkg = master
            balPkg = legend
            sourceName = name
            sourceUri = uri
            snapshotId = snapshot?.id
            sourceBytesSize = bytes.size.toLong()
            payloadSize = (master ?: legend)?.bytes?.size?.toLong() ?: 0L
            recovered = false
            original = values
            applied = null
            working = null
            balOriginal = focus?.focusPoints
            balAllocated = focus?.allocated
            balApplied = null
            balWorking = null
            // A detected currency is this save's own; otherwise the user's stored choice for
            // this game; otherwise the Euro default, labelled as a default.
            val detected = detectCurrency(master?.bytes)
            adopt(
                if (detected != null) CurrencyChoice(detected, CurrencySource.DETECTED)
                else currencies.choice(game)
            )
            transferDraft = values?.transfer?.let { currency.displayOrNull(it)?.toString() }.orEmpty()
            salaryCurrentDraft = ""
            salaryNewDraft = ""
            balDraft = focus?.focusPoints?.toString().orEmpty()
            lastExported = null
            lastExport = null
            banner = when {
                values != null -> "${master!!.save.header.gameLabel} Master League loaded"
                focus != null -> "${legend!!.save.header.gameLabel} Become a Legend loaded"
                else -> "The budget block was not recognised in this save."
            }
        }

        val store = sessions
        if (store == null || snapshot == null) {
            // No persistent session is available, so the edit lives in memory for this process.
            publish()
            refreshStorage()
            return
        }
        // The new record replaces any earlier one, so a stale Master League session is never
        // restored after a Become a Legend import. This record names whichever package the save
        // holds, and the focus points of a Become a Legend package.
        val record = SessionStore.Session(
            sourceSha256 = snapshot.id,
            sourceSize = bytes.size.toLong(),
            sourceName = name,
            sourceUri = uri,
            archive = outcome.backup.archive,
            packagePath = master?.dataPath ?: "",
            payloadSize = master?.bytes?.size?.toLong() ?: 0L,
            transfer = values?.transfer ?: 0L,
            salaryCap = values?.salaryCap ?: 0L,
            workingSha256 = null,
            applied = false,
            updatedAt = System.currentTimeMillis(),
            focusPackagePath = legend?.dataPath,
            focusOriginal = focus?.focusPoints,
            focusApplied = null,
            focusPayloadSize = legend?.bytes?.size?.toLong() ?: 0L,
            focusWorkingSha256 = null
        )
        coordinator.commitSection {
            val result = withContext(Dispatchers.IO) { store.commit(generation, record, null) }
            publish()
            if (result is SessionStore.Outcome.Unconfirmed) {
                banner = "Save loaded, but the storage did not confirm the session record. " +
                    "It will be checked at the next start."
            }
        }
        refreshStorage()
    }

    /**
     * Applies the drafts to a new working copy and commits it.
     *
     * In-memory state changes only after the session record was replaced. A cancelled or stale
     * save therefore never looks committed.
     */
    /** One edited payload, with the values that must read back from it. */
    private class Edit(val payload: ByteArray, val ml: MlBudget.Values?, val focus: Int?)

    /** The budget edit asked for by the drafts, or null when there is nothing to write. */
    private fun buildBudgetEdit(): Edit? {
        val current = pkg ?: return null
        val start = original ?: run {
            if (balPkg == null || draftChangesBudget()) {
                lastError = "The budget block in this save was not recognised, so nothing can be written."
            }
            return null
        }
        val transfer = draftTransfer()
        if (transfer == null) {
            lastError = "Enter a transfer budget the game can show: a multiple of " +
                "$displayedStep, up to $displayedMax ($currencyLabel)."
            return null
        }
        val cap = when {
            salaryCurrentDraft.isBlank() && salaryNewDraft.isBlank() -> start.salaryCap
            salaryCurrentDraft.isBlank() || salaryNewDraft.isBlank() -> {
                lastError = "Enter both salary values what the game shows now and the new value."
                return null
            }
            else -> plannedCap() ?: run {
                lastError = "Enter the salary the game shows now (0 to " +
                    "${currency.displayOrNull(start.salaryCap) ?: "—"}) " +
                    "and a new salary budget up to $displayedMax ($currencyLabel), in steps of " +
                    "$displayedStep."
                return null
            }
        }
        val now = applied ?: start
        if (quantise(transfer) == now.transfer && quantise(cap) == now.salaryCap) return null
        val payload = current.bytes.copyOf()
        if (!budget.write(payload, transfer, cap)) {
            lastError = "The budget block was not recognised, so nothing was written."
            return null
        }
        val check = budget.read(payload)
        if (check == null || check.transfer != quantise(transfer) || check.salaryCap != quantise(cap)) {
            lastError = "The edited values did not read back. Nothing was changed."
            return null
        }
        return Edit(payload, check, null)
    }

    /** The focus-points edit asked for by the draft, or null when there is nothing to write. */
    private fun buildFocusEdit(): Edit? {
        val current = balPkg ?: return null
        val start = balOriginal
        if (start == null) {
            if (balDraft.isNotBlank()) {
                lastError = "The focus points block was not recognised in this save, so nothing can be written."
            }
            return null
        }
        val draft = draftFocus()
        if (draft == null) {
            lastError = "Enter focus points between 0 and ${focusFormat.max}."
            return null
        }
        if (draft == (balApplied ?: start)) return null
        val payload = current.bytes.copyOf()
        if (!focusFormat.write(payload, draft)) {
            lastError = "The focus points block was not recognised, so nothing was written."
            return null
        }
        val check = focusFormat.read(payload)
        if (check == null || check.focusPoints != draft) {
            lastError = "The edited focus points did not read back. Nothing was changed."
            return null
        }
        return Edit(payload, null, draft)
    }

    /** True when a budget draft differs from the imported value, used only for the message. */
    private fun draftChangesBudget(): Boolean {
        val start = original ?: return false
        if (transferDraft.isNotBlank() &&
            transferDraft.trim() != currency.displayOrNull(start.transfer)?.toString()
        ) return true
        return salaryCurrentDraft.isNotBlank() || salaryNewDraft.isNotBlank()
    }

    fun saveChanges() {
        if (busy != null) return
        if (pkg == null && balPkg == null) return
        val edits = ArrayList<Edit>(2)
        buildBudgetEdit()?.let { edits.add(it) }
        if (lastError != null) return
        buildFocusEdit()?.let { edits.add(it) }
        if (lastError != null) return
        if (edits.isEmpty()) {
            lastError = if (balPkg != null && pkg == null) {
                "Enter a different focus points value before you save."
            } else {
                "Enter a different budget or focus points value before you save."
            }
            return
        }
        val budget = edits.firstOrNull { it.ml != null }
        val focusEdit = edits.firstOrNull { it.focus != null }
        val current = pkg
        val legend = balPkg
        val snapshot = snapshotId
        // The working copies and values in effect after this save. A package that was not edited
        // keeps the working copy it already had, so one record always describes both packages.
        val mlWorking = budget?.payload ?: working
        val mlValues = budget?.ml ?: applied
        val focusWorking = focusEdit?.payload ?: balWorking
        // A value is stored only together with the copy that holds it.
        val focusValue = (focusEdit?.focus ?: balApplied).takeIf { focusWorking != null }
        val ticket = coordinator.ticket("save")
        // Set the flag before the coroutine starts so a second tap cannot issue a newer ticket
        // that rejects this save as stale.
        busy = "Saving changes"
        scope.launch {
            try {
                coordinator.execute(ticket) { generation ->
                    val store = sessions
                    if (store != null && snapshot != null && (current != null || legend != null)) {
                        val record = SessionStore.Session(
                            sourceSha256 = snapshot,
                            sourceSize = sourceBytesSize,
                            sourceName = sourceName ?: "save.zip",
                            sourceUri = sourceUri,
                            archive = backup?.archive == true,
                            packagePath = current?.dataPath ?: "",
                            payloadSize = mlWorking?.size?.toLong() ?: 0L,
                            transfer = mlValues?.transfer ?: original?.transfer ?: 0L,
                            salaryCap = mlValues?.salaryCap ?: original?.salaryCap ?: 0L,
                            workingSha256 = mlWorking?.let { Hashing.sha256(it) },
                            applied = mlWorking != null,
                            updatedAt = System.currentTimeMillis(),
                            focusPackagePath = legend?.dataPath,
                            focusOriginal = balOriginal,
                            focusApplied = focusValue,
                            focusPayloadSize = focusWorking?.size?.toLong() ?: 0L,
                            focusWorkingSha256 = focusWorking?.let { Hashing.sha256(it) }
                        )
                        coordinator.commitSection {
                            val outcome = withContext(Dispatchers.IO) {
                                store.commit(generation, record, mlWorking, focusWorking)
                            }
                            working = mlWorking
                            applied = mlValues
                            balWorking = focusWorking
                            balApplied = focusValue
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
                            working = mlWorking
                            applied = mlValues
                            balWorking = focusWorking
                            balApplied = focusValue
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

    /**
     * Builds the edited save, verifies it, puts it in a ZIP and writes that ZIP to the game's
     * Downloads folder. Every stage is shown only after the stage before it passed, and every
     * failure names its stage. Nothing is reported as exported unless the file was read back from
     * storage, byte for byte, and the archive inside it opened again.
     */
    fun exportToDownloads() {
        if (busy != null) return
        val current = pkg
        val legend = balPkg
        if (current == null && legend == null) {
            lastError = "Import a save before you export."
            return
        }
        val replacements = LinkedHashMap<String, ByteArray>()
        working?.let { if (current != null) replacements[current.dataPath] = it }
        balWorking?.let { if (legend != null) replacements[legend.dataPath] = it }
        if (replacements.isEmpty()) {
            lastError = "Export stage 'building save' failed: press SAVE CHANGES before you export."
            return
        }
        val source = backup
        if (source == null) {
            lastError = "Export stage 'building save' failed: the imported save is no longer in " +
                "memory. Import it again."
            return
        }
        val snapshotStore = snapshots
        val id = snapshotId
        if (snapshotStore != null && id == null) {
            lastError = "Export stage 'building save' failed: the stored original is missing. " +
                "Import the save again."
            return
        }
        val masterLeague = current != null
        val zipName = ExportArchiveBuilder.fileName(game, masterLeague)
        val edited = current ?: legend ?: return
        val entryName = edited.dataPath.substringAfterLast('/')
            .ifBlank { zipName.removeSuffix(".zip") + ".bin" }
        val ticket = coordinator.ticket("export")
        // Set before the coroutine starts, so the screen shows the first stage immediately.
        busy = "Building save..."
        scope.launch {
            try {
                coordinator.execute(ticket) {
                    if (snapshotStore != null && id != null) {
                        withContext(Dispatchers.IO) { snapshotStore.bytes(id, sourceBytesSize) }
                    }
                    val rebuilt = withContext(Dispatchers.Default) {
                        if (source.archive) source.rebuild(replacements) else replacements.values.first()
                    }
                    if (rebuilt.isEmpty()) {
                        lastError = "Export stage 'building save' failed: the rebuilt save is " +
                            "empty. Nothing was written."
                        return@execute
                    }

                    busy = "Verifying save..."
                    val issue = withContext(Dispatchers.Default) { verify(rebuilt, replacements) }
                    if (issue != null) {
                        lastError = issue
                        return@execute
                    }

                    val plan = StoragePlan.check(
                        StoragePlan.Stage.VERIFY,
                        snapshotBytes = sourceBytesSize,
                        workingBytes = replacements.values.sumOf { it.size.toLong() },
                        archiveBytes = rebuilt.size.toLong(),
                        snapshots = snapshots?.list()?.size ?: 1,
                        available = availableBytes()
                    )
                    if (!plan.ok) {
                        lastError = "Export stage 'creating ZIP archive' failed: ${plan.message}"
                        return@execute
                    }

                    busy = "Creating ZIP archive..."
                    val archive = withContext(Dispatchers.Default) {
                        // The folder is chosen with the picker after this archive is verified.
                        ExportFile(zipName, "", ExportArchiveBuilder.wrap(rebuilt, entryName))
                    }
                    // An archive save keeps its own entries; a bare save is one wrapped entry.
                    val expected = if (ExportArchiveBuilder.isZip(rebuilt)) {
                        replacements.toMap()
                    } else {
                        mapOf(entryName to rebuilt)
                    }
                    val zipIssue = withContext(Dispatchers.Default) {
                        ExportArchiveBuilder.verify(archive.bytes, expected)
                    }
                    if (zipIssue != null) {
                        lastError = "Export stage 'creating ZIP archive' failed: $zipIssue " +
                            "Nothing was written."
                        return@execute
                    }

                    // The bytes are built and verified. The user now picks the destination with
                    // Android's folder picker; nothing is written until that folder is known.
                    pendingExport = PendingDelivery(archive, expected)
                    exportPickerRequest += 1
                    banner = "ZIP file ready. Choose the destination folder to save it."
                }
            } catch (e: StaleOperationException) {
                lastError = "A newer action replaced this export. Nothing was exported."
            } catch (e: CancellationException) {
                banner = "The export was cancelled before the file was published."
            } catch (e: Exception) {
                lastError = "Export stage 'saving to Downloads' failed: " +
                    "${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = null
            }
        }
    }

    /** Hides the export result card. The file stays where it was written. */
    fun dismissExport() {
        lastExport = null
    }

    // ------------------------------------------------------- export destination

    /** A verified ZIP waiting for the folder the user picks. */
    class PendingDelivery(val file: ExportFile, val expected: Map<String, ByteArray>)

    /** The verified ZIP that waits for a destination, or null. */
    var pendingExport by mutableStateOf<PendingDelivery?>(null)
        private set

    /** Incremented when the destination picker must open. */
    var exportPickerRequest by mutableStateOf(0)
        private set

    /** The destination file name that already exists, when the user must choose. */
    var collisionName by mutableStateOf<String?>(null)
        private set

    /** The free name offered for a rename. */
    var collisionRename by mutableStateOf<String?>(null)
        private set

    /** The last folder the user chose, shown by the next picker. */
    var lastDestinationUri by mutableStateOf<Uri?>(null)
        private set

    var lastDestination by mutableStateOf<String?>(null)
        private set

    private var delivery: SafExport? = null
    private var collisionTree: Uri? = null

    /** The destination folder the user picked. A duplicate name asks before anything is written. */
    fun deliverTo(tree: Uri, saf: SafExport) {
        val pending = pendingExport ?: return
        delivery = saf
        lastDestinationUri = tree
        val name = pending.file.fileName
        val existing = saf.freeName(tree, name)
        if (existing != null && existing != name) {
            collisionName = name
            collisionRename = existing
            collisionTree = tree
            return
        }
        writeDelivery(tree, name, overwrite = false)
    }

    /** Replaces the file that already exists in the chosen folder. */
    fun confirmOverwrite() {
        val tree = collisionTree ?: return
        val name = collisionName ?: return
        writeDelivery(tree, name, overwrite = true)
    }

    /** Writes the new file under the first free name, keeping ".zip" last. */
    fun confirmRename() {
        val tree = collisionTree ?: return
        val name = collisionRename ?: return
        writeDelivery(tree, name, overwrite = false)
    }

    /** The picker was closed without a folder, or the collision was dismissed. */
    fun cancelDelivery() {
        pendingExport = null
        collisionName = null
        collisionRename = null
        collisionTree = null
        delivery = null
        banner = "The export was cancelled. No file was written."
    }

    private fun writeDelivery(tree: Uri, name: String, overwrite: Boolean) {
        val pending = pendingExport
        val saf = delivery
        if (pending == null || saf == null) {
            lastError = "The export was lost. Press EXPORT SAVE again."
            return
        }
        collisionName = null
        collisionRename = null
        collisionTree = null
        busy = if (overwrite) "Replacing $name..." else "Saving $name..."
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    saf.write(tree, name, pending.file.bytes, overwrite) { stored ->
                        ExportArchiveBuilder.verify(stored, pending.expected)
                    }
                }
                when (result) {
                    is DeliveryResult.Written -> {
                        lastExport = ExportSummary(
                            fileName = result.name,
                            folder = result.folder,
                            size = result.size,
                            sha256 = result.sha256,
                            uri = result.uri
                        )
                        lastExported = result.name
                        pendingExport = null
                        banner = "ZIP file ready"
                        refreshStorage()
                    }
                    is DeliveryResult.Collision -> {
                        collisionName = result.name
                        collisionRename = result.alternative
                        collisionTree = tree
                    }
                    is DeliveryResult.Failed -> {
                        pendingExport = null
                        lastError = result.message
                    }
                }
            } catch (e: CancellationException) {
                banner = "The export was cancelled. No file was written."
            } catch (e: Exception) {
                lastError = "The export could not be written: ${e.message ?: e.javaClass.simpleName}"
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
                            val master = if (session.packagePath.isNotBlank()) {
                                outcome.backup.packageFor(session.packagePath)
                            } else null
                            val focusPath = session.focusPackagePath
                            val legend = if (!focusPath.isNullOrBlank()) {
                                outcome.backup.packageFor(focusPath)
                            } else {
                                outcome.backup.packages.firstOrNull {
                                    it.saveType == NativeSaveType.BECOME_A_LEGEND && !it.backupCopy
                                }
                            }
                            if (master == null && legend == null) {
                                banner = "The interrupted session holds neither save any more."
                                return@execute
                            }
                            // The stored session names its own game, so the offsets follow it,
                            // and so does the game's own theme.
                            (master ?: legend)?.save?.header?.pesGame?.let { restored ->
                                game = restored
                                theme = themes.themeFor(restored)
                            }
                            backup = outcome.backup
                            pkg = master
                            val focus = legend?.let { focusFormat.read(it.bytes) }
                            balPkg = legend
                            balOriginal = session.focusOriginal ?: focus?.focusPoints
                            balAllocated = focus?.allocated
                            sourceName = session.sourceName
                            sourceUri = session.sourceUri
                            snapshotId = session.sourceSha256
                            original = master?.let { budget.read(it.bytes) }
                            val detected = detectCurrency(master?.bytes ?: legend?.bytes)
                            adopt(
                                if (detected != null) CurrencyChoice(detected, CurrencySource.DETECTED)
                                else currencies.choice(game)
                            )
                            transferDraft = if (master != null) {
                                currency.displayOrNull(session.transfer)?.toString().orEmpty()
                            } else ""
                            salaryCurrentDraft = ""
                            salaryNewDraft = ""
                            sourceBytesSize = session.sourceSize
                            payloadSize = session.payloadSize
                            working = if (session.applied && session.workingSha256 != null) {
                                withContext(Dispatchers.IO) {
                                    store.loadWorking(loaded.generation, session.workingSha256)
                                }
                            } else null
                            applied = if (session.applied) {
                                MlBudget.Values(session.transfer, session.salaryCap)
                            } else null
                            // The stored focus copy must still read the value the record names.
                            val storedFocus = session.focusWorkingSha256?.let { hash ->
                                withContext(Dispatchers.IO) {
                                    store.loadFocusWorking(loaded.generation, hash)
                                }
                            }
                            val bal = BalSession.restore(
                                original = balOriginal,
                                applied = session.focusApplied,
                                workingSha256 = session.focusWorkingSha256,
                                storedWorking = storedFocus
                            )
                            balWorking = bal.working
                            balApplied = bal.applied
                            balDraft = (bal.applied ?: bal.original)?.toString().orEmpty()
                            recovered = true
                            banner = when {
                                loaded.previousGeneration ->
                                    "The last session was damaged. The previous committed session was restored."
                                bal.warning != null ->
                                    "Session restored, but the focus points copy did not verify. " +
                                        "The imported value is shown."
                                else -> "Session restored. Press EXPORT SAVE to continue."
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

    /**
     * Re-imports the export and checks every written value and every other byte.
     *
     * This is the gate in front of publication: the archive is compared entry by entry, then the
     * produced file is re-imported and checked by [ExportCheck] for its game, save type, package,
     * payload size, edited values and untouched bytes. Every failure names its stage.
     */
    private fun verify(bytes: ByteArray, replacements: Map<String, ByteArray>): String? {
        val current = pkg
        val legend = balPkg
        if (current == null && legend == null) {
            return "Export stage 'verify' failed: no save is loaded. Nothing was published."
        }
        backup?.verifyArchive(bytes, replacements)?.let {
            return "Export stage 'archive' failed: $it Nothing was published."
        }

        val expectations = ArrayList<ExportExpectation>(2)
        if (current != null && (original != null || working != null)) {
            val expected = applied ?: original
                ?: return "Export stage 'verify' failed: no budget value was tracked. " +
                    "Nothing was published."
            val allowed = buildList {
                add(budget.transferOffset until budget.transferOffset + 4)
                budget.salaryOffset?.let { add(it until it + 4) }
            }
            expectations.add(
                ExportExpectation(
                    game = game,
                    saveType = current.saveType,
                    dataPath = current.dataPath,
                    original = current.bytes,
                    allowed = allowed,
                    budget = budget,
                    expectedBudget = expected
                )
            )
        }

        if (legend != null && (balOriginal != null || balWorking != null)) {
            val expected = balApplied ?: balOriginal
                ?: return "Export stage 'verify' failed: no focus points value was tracked. " +
                    "Nothing was published."
            expectations.add(
                ExportExpectation(
                    game = game,
                    saveType = legend.saveType,
                    dataPath = legend.dataPath,
                    original = legend.bytes,
                    // The pool byte may be raised with the value, so both bytes are allowed.
                    allowed = listOf(
                        focusFormat.focusOffset until focusFormat.focusOffset + 1,
                        focusFormat.totalOffset until focusFormat.totalOffset + 1
                    ),
                    focus = focusFormat,
                    expectedFocus = expected
                )
            )
        }

        return ExportCheck.verify(bytes, expectations)
    }

    /** Puts the save back to the values it was imported with. */
    fun revert() {
        val start = original
        val focusStart = balOriginal
        if (start == null && focusStart == null) return
        val current = pkg
        val legend = balPkg
        val ticket = coordinator.ticket("revert")
        busy = "Reverting"
        scope.launch {
            try {
                coordinator.execute(ticket) { generation ->
                    val store = sessions

                    fun publish() {
                        transferDraft = start?.transfer?.let { currency.displayOrNull(it)?.toString() }.orEmpty()
                        salaryCurrentDraft = ""
                        salaryNewDraft = ""
                        balDraft = focusStart?.toString().orEmpty()
                        working = null
                        applied = null
                        balWorking = null
                        balApplied = null
                        banner = "Reverted to the values in the save"
                    }

                    if (store != null && snapshotId != null && (current != null || legend != null)) {
                        val record = SessionStore.Session(
                            sourceSha256 = snapshotId ?: "",
                            sourceSize = sourceBytesSize,
                            sourceName = sourceName ?: "save.zip",
                            sourceUri = sourceUri,
                            archive = backup?.archive == true,
                            packagePath = current?.dataPath ?: "",
                            payloadSize = payloadSize,
                            transfer = start?.transfer ?: 0L,
                            salaryCap = start?.salaryCap ?: 0L,
                            workingSha256 = null,
                            applied = false,
                            updatedAt = System.currentTimeMillis(),
                            focusPackagePath = legend?.dataPath,
                            focusOriginal = focusStart,
                            focusApplied = null,
                            focusPayloadSize = legend?.bytes?.size?.toLong() ?: 0L,
                            focusWorkingSha256 = null
                        )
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
        val shownNow = parse(salaryCurrentDraft) ?: return null
        val shownUnits = currency.units(shownNow) ?: return null
        val wages = budget.wages(values.salaryCap, shownUnits) ?: return null
        return currency.displayOrNull(wages)
    }

    /** Reads the size of the private originals and session files. */
    fun refreshStorage() {
        scope.launch {
            val snapshotBytes = withContext(Dispatchers.IO) { snapshots?.totalBytes() ?: 0L }
            val snapshotCount = withContext(Dispatchers.IO) { snapshots?.list()?.size ?: 0 }
            val sessionBytes = withContext(Dispatchers.IO) { sessions?.sessionBytes() ?: 0L }
            storageSnapshotBytes = snapshotBytes
            storageSnapshots = snapshotCount
            storageSessionBytes = sessionBytes
        }
    }

    /**
     * Removes old originals and orphan session files. The active snapshot and the newest one are
     * kept, so an export can always still be re-checked.
     */
    fun cleanUpStorage() {
        if (storageBusy) return
        scope.launch {
            storageBusy = true
            try {
                val active = snapshotId
                val freed = withContext(Dispatchers.IO) {
                    val snapshotsFreed = snapshots?.removeUnused(active, keepNewest = 1) ?: 0L
                    val sessionsFreed = sessions?.pruneOrphans() ?: 0L
                    snapshotsFreed + sessionsFreed
                }
                storageNote = if (freed > 0) {
                    "Cleaned up ${formatBytes(freed)} of stored files."
                } else {
                    "Nothing to clean up. The active save and the newest copy are kept."
                }
                refreshStorage()
            } catch (e: Exception) {
                lastError = "The stored files could not be cleaned up: ${e.message}"
            } finally {
                storageBusy = false
            }
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1_048_576L -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1_048_576.0)
        bytes >= 1_024L -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1_024.0)
        else -> "$bytes bytes"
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
