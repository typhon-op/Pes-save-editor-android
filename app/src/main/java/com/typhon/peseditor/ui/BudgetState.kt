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
import com.typhon.peseditor.save.CareerCatalog
import com.typhon.peseditor.save.CareerRef
import com.typhon.peseditor.save.CareerSession
import com.typhon.peseditor.save.Currency
import com.typhon.peseditor.save.ExportCheck
import com.typhon.peseditor.save.ExportExpectation
import com.typhon.peseditor.save.FocusFormat
import com.typhon.peseditor.save.ImportFailure
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.NativePackage
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.PesGame
import com.typhon.peseditor.save.SaveImporter
import com.typhon.peseditor.save.SaveStore
import com.typhon.peseditor.save.SessionCoordinator
import com.typhon.peseditor.save.SessionStore
import com.typhon.peseditor.save.SnapshotStore
import com.typhon.peseditor.save.StaleOperationException
import com.typhon.peseditor.save.StoragePlan
import com.typhon.peseditor.save.modeLabelOf
import com.typhon.peseditor.saf.MemorySafLocations
import com.typhon.peseditor.saf.SafKeys
import com.typhon.peseditor.saf.SafLocations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * One active career inside the loaded backup with its own selection, drafts and applied copy.
 *
 * Selection and identity never use [displayName]: two slots can carry the same name. [id] is
 * the stable slot ID (`PES2018:MASTER_LEAGUE:ML00000000`).
 */
class CareerState internal constructor(
    val id: String,
    val game: PesGame,
    val mode: NativeSaveType,
    val slot: String,
    val displayName: String,
    val club: String,
    val pkg: NativePackage,
    val backup: NativeBackup,
    val originalValues: MlBudget.Values?,
    val originalFocus: Int?,
    val allocatedFocus: Int?
) {
    val isMasterLeague: Boolean get() = mode == NativeSaveType.MASTER_LEAGUE
    val modeLabel: String get() = modeLabelOf(mode)

    /** Checkbox state: only selected careers are changed by SAVE CHANGES. */
    var selected by mutableStateOf(true)

    /** Drafts of this career only. */
    var transferDraft by mutableStateOf("")
    var salaryCurrentDraft by mutableStateOf("")
    var salaryNewDraft by mutableStateOf("")
    var focusDraft by mutableStateOf("")

    /** Applied working copy of this career, or null until SAVE CHANGES writes one. */
    var working by mutableStateOf<ByteArray?>(null)
        private set
    var appliedValues by mutableStateOf<MlBudget.Values?>(null)
        private set
    var appliedFocus by mutableStateOf<Int?>(null)
        private set

    /** Validation error of this career from the last SAVE CHANGES attempt. */
    var error by mutableStateOf<String?>(null)

    /** Validation error of one budget field from its own APPLY action. */
    var transferError by mutableStateOf<String?>(null)
    var salaryError by mutableStateOf<String?>(null)

    /** Previous applied words of each budget field, newest last, for independent Undo. */
    internal val transferUndo = ArrayDeque<Long>()
    internal val salaryUndo = ArrayDeque<Long>()

    /** Previous applied focus-points values, newest last, for independent Undo. */
    internal val focusUndo = ArrayDeque<Int>()

    val applied: Boolean get() = working != null

    internal fun publishApplied(payload: ByteArray?, values: MlBudget.Values?, focus: Int?) {
        working = payload
        appliedValues = values
        appliedFocus = focus
        error = null
    }

    /** Publishes one budget field without clearing the validation state of the other field. */
    internal fun publishBudgetField(payload: ByteArray, values: MlBudget.Values, transfer: Boolean) {
        working = payload
        appliedValues = values
        if (transfer) transferError = null else salaryError = null
    }

    /** Publishes a focus-points value without touching any budget state. */
    internal fun publishFocusField(payload: ByteArray, focus: Int) {
        working = payload
        appliedFocus = focus
        error = null
    }

}

/** One row of the pending-changes review: what will change in a selected career. */
data class CareerReview(
    val id: String,
    val displayName: String,
    val slot: String,
    val modeLabel: String,
    val summary: String,
    val valid: Boolean
)

/**
 * The native-port workspace for PES 2017 and PES 2018: every active Master League and Become a
 * Legend career of the imported backup, each with its own drafts and applied working copy.
 *
 * Budget offsets and focus offsets come from [MlBudget] and [BalFocus] unchanged. The state only
 * adds per-career discovery, selection, drafts, batch save and combined export.
 */
class BudgetState(
    private val store: SaveStore? = null,
    private val scope: CoroutineScope,
    private val themeStorage: ThemeStorage,
    private val currencyStorage: CurrencyStorage = MemoryCurrencyStorage(),
    private val snapshots: SnapshotStore? = null,
    private val sessions: SessionStore? = null,
    private val exporter: MediaExport? = null,
    private val availableBytes: () -> Long = { Long.MAX_VALUE },
    private val safLocations: SafLocations = MemorySafLocations()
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

    /** True when manual salary input is safe: the game's shown-salary formula is verified. */
    val salaryManualInput: Boolean get() = budget.salaryFormulaVerified

    /** Largest focus-points value the selected game's verified pool allows. */
    val focusMax: Int get() = focusFormat.max

    private val currencies = GameCurrencyBook(currencyStorage)

    var currency by mutableStateOf(Currency.EUR)
        private set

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

    /** What the game displays, or null when this currency cannot show the value exactly. */
    fun shownOrNull(units: Long): Long? = currency.displayOrNull(units)

    /** Largest value the game can display, in displayed currency. */
    val displayedMax: Long get() = currency.display(budget.max)

    /** The smallest step the game can display, in displayed currency. */
    val displayedStep: Long get() = MlBudget.UNIT * currency.numerator / currency.denominator

    private fun adopt(choice: CurrencyChoice) {
        currency = choice.currency
        currencySource = choice.source
    }

    fun selectCurrency(next: Currency) {
        if (!next.selectable) return
        if (next == currency && currencySource == CurrencySource.SELECTED) return
        adopt(CurrencyChoice(next, CurrencySource.SELECTED))
        currencies.choose(game, next)
        // The budget drafts are in the old currency; drop them so nothing is written by accident.
        var inexact = false
        for (cs in careers) {
            if (!cs.isMasterLeague) continue
            val base = cs.appliedValues ?: cs.originalValues
            val shownTransfer = base?.transfer?.let { currency.displayOrNull(it) }
            if (base != null && shownTransfer == null) inexact = true
            cs.transferDraft = shownTransfer?.toString().orEmpty()
            cs.salaryCurrentDraft = ""
            cs.salaryNewDraft = ""
        }
        banner = if (inexact) {
            "Currency set to $currencyLabel. A save value cannot be shown exactly in that " +
                "currency; enter a value the game can show. The stored value is unchanged."
        } else {
            "Currency set to $currencyLabel. The stored value is unchanged."
        }
    }

    /**
     * Applies a quick-fill chip to the active Master League transfer draft. The draft only:
     * nothing is written to the save and APPLIED does not change until SAVE CHANGES is pressed.
     */
    fun quickFillTransfer(amount: Long?) {
        val cs = activeMl ?: return
        if (cs.originalValues == null) return
        val next = QuickFill.apply(parse(cs.transferDraft), amount, displayedMax, displayedStep)
        if (next == null) {
            lastError = "${careerName(cs)}: That quick-fill value is outside the verified range " +
                "of the transfer budget."
            return
        }
        cs.transferDraft = next.toString()
    }

    /** Applies a quick-fill chip to the active Master League new salary draft. */
    fun quickFillSalary(amount: Long?) {
        val cs = activeMl ?: return
        val start = cs.appliedValues ?: cs.originalValues ?: return
        val base = parse(cs.salaryNewDraft) ?: parse(cs.salaryCurrentDraft)
            ?: currency.displayOrNull(start.salaryCap) ?: return
        val next = QuickFill.apply(base, amount, displayedMax, displayedStep)
        if (next == null) {
            lastError = "${careerName(cs)}: That quick-fill value is outside the verified range " +
                "of the salary budget."
            return
        }
        cs.salaryNewDraft = next.toString()
    }

    /** Drops every draft of every career that has one and puts the fields back to applied values. */
    fun undoDrafts() {
        for (cs in careers) syncDraftsToApplied(cs)
        banner = "Drafts dropped. Applied changes stay in memory."
    }

    /** Drops the drafts of one career only. Applied changes stay in memory. */
    fun undoCareerDrafts(id: String) {
        val cs = careers.firstOrNull { it.id == id } ?: return
        syncDraftsToApplied(cs)
        cs.error = null
        banner = "Drafts dropped for ${cs.displayName}. Applied changes stay in memory."
    }

    /** True when the active transfer draft differs from its applied word. */
    val transferPending: Boolean
        get() = activeMl?.let { cs ->
            val base = cs.appliedValues ?: cs.originalValues ?: return@let false
            cs.transferDraft.trim() != currency.displayOrNull(base.transfer)?.toString().orEmpty()
        } == true

    /** True when the active salary drafts hold a change. */
    val salaryPending: Boolean
        get() = activeMl?.let { cs ->
            cs.salaryCurrentDraft.isNotBlank() || cs.salaryNewDraft.isNotBlank()
        } == true

    val canUndoTransfer: Boolean get() = activeMl?.let { it.transferUndo.isNotEmpty() } == true
    val canUndoSalary: Boolean get() = activeMl?.let { it.salaryUndo.isNotEmpty() } == true

    /** True when the applied transfer word differs from the imported one. */
    val transferRevertable: Boolean
        get() = activeMl?.let { cs ->
            val original = cs.originalValues ?: return@let false
            (cs.appliedValues ?: original).transfer != original.transfer
        } == true

    /** True when the applied salary cap differs from the imported one. */
    val salaryRevertable: Boolean
        get() = activeMl?.let { cs ->
            val original = cs.originalValues ?: return@let false
            (cs.appliedValues ?: original).salaryCap != original.salaryCap
        } == true

    /** Puts the transfer draft back to its applied value. The salary draft is not touched. */
    fun resetTransferDraft() {
        val cs = activeMl ?: return
        val base = cs.appliedValues ?: cs.originalValues ?: return
        cs.transferDraft = currency.displayOrNull(base.transfer)?.toString().orEmpty()
        cs.transferError = null
    }

    /** Puts the salary drafts back to empty. The transfer draft is not touched. */
    fun resetSalaryDraft() {
        val cs = activeMl ?: return
        cs.salaryCurrentDraft = ""
        cs.salaryNewDraft = ""
        cs.salaryError = null
    }

    /**
     * Validates and applies only the Transfer Budget draft. The Salary Budget draft, its
     * validation error, its applied word and its binary bytes are not touched.
     */
    fun applyTransferBudget() {
        if (busy != null) return
        val cs = activeMl ?: run {
            lastError = "Select a Master League career first."
            return
        }
        val fmt = budgetFor(cs)
        val start = cs.originalValues ?: run {
            cs.transferError = "The budget block in this save was not recognised, so nothing can be written."
            lastError = "${careerName(cs)}: ${cs.transferError}"
            return
        }
        val base = cs.appliedValues ?: start
        cs.transferError = null
        val draft = draftTransferOf(cs)
        if (draft == null) {
            val message = transferInvalidMessage(cs)
            cs.transferError = message
            lastError = message
            return
        }
        val wanted = draft
        if (wanted == base.transfer) {
            cs.transferError = "Enter a different Transfer Budget before you apply."
            lastError = "${careerName(cs)}: ${cs.transferError}"
            return
        }
        val source = cs.working ?: cs.pkg.bytes
        val payload = source.copyOf()
        if (!fmt.writeTransfer(payload, wanted)) {
            cs.transferError = "The budget block was not recognised, so nothing was written."
            lastError = "${careerName(cs)}: ${cs.transferError}"
            return
        }
        val check = fmt.read(payload)
        if (check == null || check.transfer != wanted || check.salaryCap != base.salaryCap) {
            cs.transferError = "The edited Transfer Budget did not read back. Nothing was changed."
            lastError = "${careerName(cs)}: ${cs.transferError}"
            return
        }
        val stray = strayBytes(payload, source, listOf(fmt.transferOffset until fmt.transferOffset + 4))
        if (stray > 0) {
            cs.transferError = "$stray byte(s) outside the Transfer Budget field changed. Nothing was changed."
            lastError = "${careerName(cs)}: ${cs.transferError}"
            return
        }
        commitBudgetField(
            cs = cs,
            payload = payload,
            values = check,
            transfer = true,
            previous = base.transfer,
            undoAdd = base.transfer,
            undoPop = false,
            success = "Transfer Budget applied for ${careerName(cs)} · press EXPORT SAVE"
        )
    }

    /**
     * Validates and applies only the Salary Budget drafts. The Transfer Budget draft, its
     * validation error, its applied word and its binary bytes are not touched.
     */
    fun applySalaryBudget() {
        if (busy != null) return
        val cs = activeMl ?: run {
            lastError = "Select a Master League career first."
            return
        }
        val fmt = budgetFor(cs)
        val start = cs.originalValues ?: run {
            cs.salaryError = "The budget block in this save was not recognised, so nothing can be written."
            lastError = "${careerName(cs)}: ${cs.salaryError}"
            return
        }
        val base = cs.appliedValues ?: start
        cs.salaryError = null
        val plannedCap = plannedCapOf(cs)
        if (plannedCap == null) {
            val message = salaryInvalidMessage(cs, base)
            cs.salaryError = message
            lastError = message
            return
        }
        val wantedCap = plannedCap
        if (wantedCap == base.salaryCap) {
            cs.salaryError = "Enter a different Salary Budget before you apply."
            lastError = "${careerName(cs)}: ${cs.salaryError}"
            return
        }
        val source = cs.working ?: cs.pkg.bytes
        val payload = source.copyOf()
        if (!fmt.writeSalary(payload, wantedCap)) {
            cs.salaryError = "The budget block was not recognised, so nothing was written."
            lastError = "${careerName(cs)}: ${cs.salaryError}"
            return
        }
        val check = fmt.read(payload)
        if (check == null || check.transfer != base.transfer || check.salaryCap != wantedCap) {
            cs.salaryError = "The edited Salary Budget did not read back. Nothing was changed."
            lastError = "${careerName(cs)}: ${cs.salaryError}"
            return
        }
        val salaryOffset = fmt.salaryOffset
        if (salaryOffset == null ||
            strayBytes(payload, source, listOf(salaryOffset until salaryOffset + 4)) > 0
        ) {
            cs.salaryError = "Bytes outside the Salary Budget field changed. Nothing was changed."
            lastError = "${careerName(cs)}: ${cs.salaryError}"
            return
        }
        commitBudgetField(
            cs = cs,
            payload = payload,
            values = check,
            transfer = false,
            previous = base.salaryCap,
            undoAdd = base.salaryCap,
            undoPop = false,
            success = "Salary Budget applied for ${careerName(cs)} · press EXPORT SAVE"
        )
    }

    /** Restores the previous applied Transfer Budget. The Salary Budget is not touched. */
    fun undoTransferBudget() {
        if (busy != null) return
        val cs = activeMl ?: return
        val previous = cs.transferUndo.lastOrNull() ?: run {
            banner = "Nothing to undo for the Transfer Budget."
            return
        }
        val fmt = budgetFor(cs)
        val base = cs.appliedValues ?: cs.originalValues ?: return
        val source = cs.working ?: cs.pkg.bytes
        val payload = source.copyOf()
        if (!fmt.writeTransfer(payload, previous)) return
        val check = fmt.read(payload) ?: return
        if (check.transfer != previous || check.salaryCap != base.salaryCap) return
        commitBudgetField(
            cs = cs,
            payload = payload,
            values = check,
            transfer = true,
            previous = base.transfer,
            undoAdd = null,
            undoPop = true,
            success = "Transfer Budget undone for ${careerName(cs)}"
        )
    }

    /** Restores the previous applied Salary Budget. The Transfer Budget is not touched. */
    fun undoSalaryBudget() {
        if (busy != null) return
        val cs = activeMl ?: return
        val previous = cs.salaryUndo.lastOrNull() ?: run {
            banner = "Nothing to undo for the Salary Budget."
            return
        }
        val fmt = budgetFor(cs)
        val base = cs.appliedValues ?: cs.originalValues ?: return
        val source = cs.working ?: cs.pkg.bytes
        val payload = source.copyOf()
        if (!fmt.writeSalary(payload, previous)) return
        val check = fmt.read(payload) ?: return
        if (check.transfer != base.transfer || check.salaryCap != previous) return
        commitBudgetField(
            cs = cs,
            payload = payload,
            values = check,
            transfer = false,
            previous = base.salaryCap,
            undoAdd = null,
            undoPop = true,
            success = "Salary Budget undone for ${careerName(cs)}"
        )
    }

    /** Restores the imported Transfer Budget. The Salary Budget stays as applied. */
    fun revertTransferBudget() {
        if (busy != null) return
        val cs = activeMl ?: return
        val original = cs.originalValues ?: return
        val base = cs.appliedValues ?: original
        if (base.transfer == original.transfer) {
            banner = "The Transfer Budget already holds its imported value."
            return
        }
        val fmt = budgetFor(cs)
        val source = cs.working ?: cs.pkg.bytes
        val payload = source.copyOf()
        if (!fmt.writeTransfer(payload, original.transfer)) return
        val check = fmt.read(payload) ?: return
        if (check.transfer != original.transfer || check.salaryCap != base.salaryCap) return
        commitBudgetField(
            cs = cs,
            payload = payload,
            values = check,
            transfer = true,
            previous = base.transfer,
            undoAdd = base.transfer,
            undoPop = false,
            success = "Transfer Budget restored to its imported value for ${careerName(cs)}"
        )
    }

    /** Restores the imported Salary Budget cap. The Transfer Budget stays as applied. */
    fun revertSalaryBudget() {
        if (busy != null) return
        val cs = activeMl ?: return
        val original = cs.originalValues ?: return
        val base = cs.appliedValues ?: original
        if (base.salaryCap == original.salaryCap) {
            banner = "The Salary Budget already holds its imported value."
            return
        }
        val fmt = budgetFor(cs)
        val source = cs.working ?: cs.pkg.bytes
        val payload = source.copyOf()
        if (!fmt.writeSalary(payload, original.salaryCap)) return
        val check = fmt.read(payload) ?: return
        if (check.transfer != base.transfer || check.salaryCap != original.salaryCap) return
        commitBudgetField(
            cs = cs,
            payload = payload,
            values = check,
            transfer = false,
            previous = base.salaryCap,
            undoAdd = base.salaryCap,
            undoPop = false,
            success = "Salary Budget restored to its imported value for ${careerName(cs)}"
        )
    }

    /** Commits one budget field change through the generation transaction. */
    private fun commitBudgetField(
        cs: CareerState,
        payload: ByteArray,
        values: MlBudget.Values,
        transfer: Boolean,
        previous: Long,
        undoAdd: Long?,
        undoPop: Boolean,
        success: String
    ) {
        val store = sessions
        val snapshot = snapshotId
        if (store == null || snapshot == null) {
            val message = "Session storage is not available. Nothing was applied."
            if (transfer) cs.transferError = message else cs.salaryError = message
            lastError = message
            return
        }
        val ticket = coordinator.ticket(if (transfer) "apply-transfer" else "apply-salary")
        busy = "Applying budget"
        val working = HashMap<String, ByteArray>()
        for (career in careers) {
            val bytes = if (career.id == cs.id) payload else career.working
            if (bytes != null) working[career.id] = bytes
        }
        val records = sessionCareers(careers, mapOf(cs.id to Edit(payload, values, cs.appliedFocus)))
        scope.launch {
            try {
                coordinator.execute(ticket) { generation ->
                    fun publish() {
                        if (transfer) {
                            if (undoAdd != null) cs.transferUndo.addLast(undoAdd)
                            if (undoPop) cs.transferUndo.removeLastOrNull()
                            cs.transferDraft = currency.displayOrNull(values.transfer)?.toString().orEmpty()
                        } else {
                            if (undoAdd != null) cs.salaryUndo.addLast(undoAdd)
                            if (undoPop) cs.salaryUndo.removeLastOrNull()
                            cs.salaryCurrentDraft = ""
                            cs.salaryNewDraft = ""
                        }
                        cs.publishBudgetField(payload, values, transfer)
                        cs.error = null
                    }
                    val record = SessionStore.Session(
                        sourceSha256 = snapshot,
                        sourceSize = sourceBytesSize,
                        sourceName = sourceName ?: "save.zip",
                        sourceUri = sourceUri,
                        archive = backup?.archive == true,
                        packagePath = "",
                        payloadSize = 0L,
                        transfer = 0L,
                        salaryCap = 0L,
                        workingSha256 = null,
                        applied = false,
                        updatedAt = System.currentTimeMillis(),
                        careers = records
                    )
                    coordinator.commitSection {
                        val outcome = withContext(Dispatchers.IO) {
                            store.commitBatch(generation, record, working)
                        }
                        publish()
                        banner = when (outcome) {
                            is SessionStore.Outcome.Committed -> success
                            is SessionStore.Outcome.Unconfirmed ->
                                "$success, but the storage did not confirm the commit. " +
                                    "It will be checked at the next start."
                        }
                    }
                }
            } catch (e: StaleOperationException) {
                lastError = "A newer action replaced this change. Nothing was applied."
            } catch (e: CancellationException) {
                banner = "The change was cancelled before it was committed. Nothing was applied."
            } catch (e: Exception) {
                lastError = "The budget was not applied: " +
                    "${e.message ?: "The session could not be stored."} Nothing was changed."
            } finally {
                busy = null
            }
        }
    }

    private fun detectCurrency(payload: ByteArray?): Currency? {
        if (payload == null) return null
        return null
    }

    var backup by mutableStateOf<NativeBackup?>(null)
        private set

    /** Every active career of the loaded backup, in catalog order. */
    var careers by mutableStateOf<List<CareerState>>(emptyList())
        private set

    /** The career the editing cards show. */
    var activeCareerId by mutableStateOf<String?>(null)
        private set

    var sourceName by mutableStateOf<String?>(null)
        private set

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

    val activeCareer: CareerState?
        get() = careers.firstOrNull { it.id == activeCareerId } ?: careers.firstOrNull()

    private val activeMl: CareerState?
        get() = activeCareer?.takeIf { it.isMasterLeague }

    private val activeBal: CareerState?
        get() = activeCareer?.takeIf { it.isMasterLeague.not() }

    /** The active Master League package, or null when the active career is not Master League. */
    val pkg: NativePackage? get() = activeMl?.pkg

    /** The active Become a Legend package, or null when the active career is not that mode. */
    val balPkg: NativePackage? get() = activeBal?.pkg

    /** Values read from the active Master League save. */
    val original: MlBudget.Values? get() = activeMl?.originalValues

    /** Values applied to the active Master League working copy. */
    val applied: MlBudget.Values? get() = activeMl?.appliedValues

    /** Focus points read from the active Become a Legend package. */
    val balOriginal: Int? get() = activeBal?.originalFocus

    /** Points already spent in the seven training areas of the active BAL career. */
    val balAllocated: Int? get() = activeBal?.allocatedFocus

    /** Focus points applied to the active Become a Legend working copy. */
    val balApplied: Int? get() = activeBal?.appliedFocus

    var transferDraft: String
        get() = activeMl?.transferDraft ?: ""
        set(value) {
            activeMl?.transferDraft = value
        }

    var salaryCurrentDraft: String
        get() = activeMl?.salaryCurrentDraft ?: ""
        set(value) {
            activeMl?.salaryCurrentDraft = value
        }

    var salaryNewDraft: String
        get() = activeMl?.salaryNewDraft ?: ""
        set(value) {
            activeMl?.salaryNewDraft = value
        }

    var balDraft: String
        get() = activeBal?.focusDraft ?: ""
        set(value) {
            activeBal?.focusDraft = value
        }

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

    /** Name and location of the last file read with the system picker. */
    var lastImportName by mutableStateOf<String?>(null)
        private set
    var lastImportLocation by mutableStateOf<String?>(null)
        private set

    /** The last file that was actually published, or null when none was written yet. */
    var lastExport by mutableStateOf<ExportSummary?>(null)
        private set

    var themePanel by mutableStateOf(false)
    var languagePanel by mutableStateOf(false)
    var confirmImport by mutableStateOf(false)

    var updateBusy by mutableStateOf(false)
    var updateResult by mutableStateOf<UpdateChecker.Result?>(null)
    var updateDialog by mutableStateOf(false)

    val version: String get() = BuildConfig.VERSION_NAME

    val isLoaded: Boolean get() = careers.isNotEmpty()
    val mlLoaded: Boolean get() = careers.any { it.isMasterLeague }
    val budgetsReadable: Boolean get() = original != null
    val focusReadable: Boolean get() = balOriginal != null
    val modified: Boolean get() = careers.any { it.working != null }

    /** True when any career has a draft that differs from its applied or imported value. */
    val draftsDirty: Boolean get() = careers.any { pendingSummary(it) != null }

    val hasUnsaved: Boolean get() = modified || draftsDirty

    val selectedCount: Int get() = careers.count { it.selected }

    /** The pending draft summary of one career, or null when its drafts match its applied values. */
    fun careerDraftSummary(cs: CareerState): String? = pendingSummary(cs)

    /** True when one career has a draft that differs from its applied or imported value. */
    fun careerHasDraft(cs: CareerState): Boolean = pendingSummary(cs) != null

    /** Selected careers with a pending draft, for the review before applying. */
    fun reviewChanges(): List<CareerReview> = careers.filter { it.selected }.mapNotNull { cs ->
        val summary = cs.error ?: pendingSummary(cs) ?: return@mapNotNull null
        CareerReview(
            id = cs.id,
            displayName = cs.displayName,
            slot = cs.slot,
            modeLabel = cs.modeLabel,
            summary = summary,
            valid = cs.error == null && pendingSummary(cs) != null && !isInvalidDraft(cs)
        )
    }

    private fun isInvalidDraft(cs: CareerState): Boolean {
        val text = pendingSummary(cs) ?: return false
        return text.contains("not valid")
    }

    private fun parse(text: String): Long? = text.trim().replace(",", "").toLongOrNull()

    private fun budgetFor(cs: CareerState): BudgetFormat = MlBudget.forGame(cs.game)

    private fun focusFor(cs: CareerState): FocusFormat = BalFocus.forGame(cs.game)

    private fun careerName(cs: CareerState): String = "${cs.displayName} (${cs.slot})"

    /** The transfer draft of one career as a value, or null when empty or unusable. */
    private fun draftTransferOf(cs: CareerState): Long? {
        val shown = parse(cs.transferDraft) ?: return null
        val units = currency.units(shown) ?: return null
        return units.takeIf { budgetFor(cs).storesExactly(it) }
    }

    /** The transfer draft of the active career as a value, or null when unusable. */
    fun draftTransfer(): Long? = activeMl?.let { draftTransferOf(it) }

    /** The focus-points draft of the active career, or null when empty or out of range. */
    fun draftFocus(): Int? = activeBal?.let { draftFocusOf(it) }

    private fun draftFocusOf(cs: CareerState): Int? =
        cs.focusDraft.trim().toIntOrNull()?.takeIf { it in 0..focusFor(cs).max }

    /** The cap the drafts of one career ask for, or null when unusable. */
    private fun plannedCapOf(cs: CareerState): Long? {
        // The wage arithmetic starts from the latest applied cap, not the imported one, so a
        // second salary edit and a repeated Save Changes both use the current state.
        val base = cs.appliedValues ?: cs.originalValues ?: return null
        val currentShown = parse(cs.salaryCurrentDraft) ?: return null
        val wantedShown = parse(cs.salaryNewDraft) ?: return null
        val current = currency.units(currentShown) ?: return null
        val wanted = currency.units(wantedShown) ?: return null
        val fmt = budgetFor(cs)
        if (!fmt.storesExactly(current) || !fmt.storesExactly(wanted)) return null
        return fmt.capFor(base.salaryCap, current, wanted)
    }

    /** The cap the active career's drafts ask for, or the applied/imported cap when empty. */
    fun draftCap(): Long? {
        val cs = activeMl ?: return null
        val start = cs.originalValues ?: return null
        val base = cs.appliedValues ?: start
        return when {
            cs.salaryCurrentDraft.isBlank() && cs.salaryNewDraft.isBlank() -> base.salaryCap
            else -> plannedCapOf(cs)
        }
    }

    private fun draftChangesBudget(cs: CareerState): Boolean {
        val start = cs.originalValues ?: return false
        if (cs.transferDraft.isNotBlank() &&
            cs.transferDraft.trim() != currency.displayOrNull(start.transfer)?.toString()
        ) return true
        return cs.salaryCurrentDraft.isNotBlank() || cs.salaryNewDraft.isNotBlank()
    }

    /** One line of what a draft would change in [cs], or null when there is no pending change. */
    private fun pendingSummary(cs: CareerState): String? {
        if (cs.isMasterLeague) {
            val start = cs.originalValues
            val parts = ArrayList<String>()
            if (start != null) {
                val base = cs.appliedValues ?: start
                val shownBaseTransfer = currency.displayOrNull(base.transfer)
                val transferText = cs.transferDraft.trim()
                val canonicalTransfer = shownBaseTransfer?.toString().orEmpty()
                if (transferText != canonicalTransfer) {
                    val draftTransfer = draftTransferOf(cs)
                    if (draftTransfer != null && draftTransfer != base.transfer) {
                        val shown = currency.displayOrNull(draftTransfer)
                        parts.add(
                            "Transfer budget: ${moneyText(shownBaseTransfer)} → ${moneyText(shown)}"
                        )
                    } else if (draftTransfer == null) {
                        parts.add("Transfer budget: draft is not valid")
                    }
                }

                val salaryDrafts = cs.salaryCurrentDraft.isNotBlank() || cs.salaryNewDraft.isNotBlank()
                if (salaryDrafts) {
                    val cap = plannedCapOf(cs)
                    if (cap != null && cap != base.salaryCap) {
                        parts.add(
                            "Salary cap: ${moneyText(currency.displayOrNull(base.salaryCap))} → " +
                                moneyText(currency.displayOrNull(cap))
                        )
                    } else if (cap == null) {
                        parts.add("Salary cap: draft is not valid")
                    }
                }
            } else if (draftChangesBudget(cs)) {
                parts.add("The budget block was not recognised in this save")
            }
            return parts.takeIf { it.isNotEmpty() }?.joinToString("; ")
        }

        val start = cs.originalFocus ?: return null
        val base = cs.appliedFocus ?: start
        val draft = draftFocusOf(cs)
        return when {
            draft != null && draft != base -> "Focus points: $base → $draft"
            draft == null && cs.focusDraft.trim() != base.toString() ->
                "Focus points: draft is not valid"
            else -> null
        }
    }

    private fun moneyText(value: Long?): String =
        if (value == null) "—" else "${currency.symbol}%,d".format(value)

    private fun syncDraftsToApplied(cs: CareerState) {
        if (cs.isMasterLeague) {
            val base = cs.appliedValues ?: cs.originalValues
            cs.transferDraft = base?.transfer?.let { currency.displayOrNull(it)?.toString() }.orEmpty()
            cs.salaryCurrentDraft = ""
            cs.salaryNewDraft = ""
            cs.error = null
        } else {
            cs.focusDraft = (cs.appliedFocus ?: cs.originalFocus)?.toString().orEmpty()
            cs.error = null
        }
    }

    /** Puts the focus draft of the active career back to its applied or imported value. */
    fun undoFocusDraft() {
        val cs = activeBal ?: return
        val value = cs.appliedFocus ?: cs.originalFocus ?: return
        cs.focusDraft = value.toString()
    }

    /** Maximum focus points value of the active game. */
    val canUndoFocus: Boolean get() = activeBal?.let { it.focusUndo.isNotEmpty() } == true

    /** True when the applied focus points differ from the imported value. */
    val focusRevertable: Boolean
        get() = activeBal?.let { cs ->
            val original = cs.originalFocus ?: return@let false
            (cs.appliedFocus ?: original) != original
        } == true

    /** Sets the focus draft to the verified maximum. The draft is not applied yet. */
    fun maxFocusDraft() {
        val cs = activeBal ?: return
        cs.focusDraft = focusMax.toString()
        cs.error = null
    }

    /** Validates and applies only the focus points draft of the active Become a Legend career. */
    fun applyFocusPoints() {
        if (busy != null) return
        val cs = activeBal ?: run {
            lastError = "Select a Become a Legend career first."
            return
        }
        val fmt = focusFor(cs)
        val start = cs.originalFocus ?: run {
            cs.error = "The focus points block was not recognised in this save, so nothing can be written."
            lastError = "${careerName(cs)}: ${cs.error}"
            return
        }
        val base = cs.appliedFocus ?: start
        cs.error = null
        val draft = draftFocusOf(cs)
        if (draft == null) {
            cs.error = "Enter focus points between 0 and ${fmt.max}."
            lastError = "${careerName(cs)}: ${cs.error}"
            return
        }
        if (draft == base) {
            cs.error = "Enter a different focus points value before you apply."
            lastError = "${careerName(cs)}: ${cs.error}"
            return
        }
        val source = cs.working ?: cs.pkg.bytes
        val payload = source.copyOf()
        if (!fmt.write(payload, draft)) {
            cs.error = "The focus points block was not recognised, so nothing was written."
            lastError = "${careerName(cs)}: ${cs.error}"
            return
        }
        val check = fmt.read(payload)
        if (check == null || check.focusPoints != draft) {
            cs.error = "The edited focus points did not read back. Nothing was changed."
            lastError = "${careerName(cs)}: ${cs.error}"
            return
        }
        val stray = strayBytes(payload, source, allowedFocusRanges(fmt))
        if (stray > 0) {
            cs.error = "$stray byte(s) outside the focus points fields changed. Nothing was changed."
            lastError = "${careerName(cs)}: ${cs.error}"
            return
        }
        commitFocusField(
            cs = cs,
            payload = payload,
            focus = draft,
            previous = base,
            undoAdd = base,
            undoPop = false,
            success = "Focus points applied for ${careerName(cs)} · press EXPORT SAVE"
        )
    }

    /** Restores the previous applied focus points value. */
    fun undoFocusPoints() {
        if (busy != null) return
        val cs = activeBal ?: return
        val previous = cs.focusUndo.lastOrNull() ?: run {
            banner = "Nothing to undo for the focus points."
            return
        }
        val start = cs.originalFocus ?: return
        val fmt = focusFor(cs)
        val base = cs.appliedFocus ?: start
        val source = cs.working ?: cs.pkg.bytes
        val payload = source.copyOf()
        if (!fmt.write(payload, previous)) return
        val check = fmt.read(payload) ?: return
        if (check.focusPoints != previous) return
        commitFocusField(
            cs = cs,
            payload = payload,
            focus = previous,
            previous = base,
            undoAdd = null,
            undoPop = true,
            success = "Focus points undone for ${careerName(cs)}"
        )
    }

    /** Restores the imported focus points value. */
    fun revertFocusPoints() {
        if (busy != null) return
        val cs = activeBal ?: return
        val original = cs.originalFocus ?: return
        val base = cs.appliedFocus ?: original
        if (base == original) {
            banner = "The focus points already hold their imported value."
            return
        }
        val fmt = focusFor(cs)
        val source = cs.working ?: cs.pkg.bytes
        val payload = source.copyOf()
        if (!fmt.write(payload, original)) return
        val check = fmt.read(payload) ?: return
        if (check.focusPoints != original) return
        commitFocusField(
            cs = cs,
            payload = payload,
            focus = original,
            previous = base,
            undoAdd = base,
            undoPop = false,
            success = "Focus points restored to their imported value for ${careerName(cs)}"
        )
    }

    /** Commits one focus-points change through the generation transaction. */
    private fun commitFocusField(
        cs: CareerState,
        payload: ByteArray,
        focus: Int,
        previous: Int,
        undoAdd: Int?,
        undoPop: Boolean,
        success: String
    ) {
        val store = sessions
        val snapshot = snapshotId
        if (store == null || snapshot == null) {
            cs.error = "Session storage is not available. Nothing was applied."
            lastError = cs.error
            return
        }
        val ticket = coordinator.ticket("apply-focus")
        busy = "Applying focus points"
        val working = HashMap<String, ByteArray>()
        for (career in careers) {
            val bytes = if (career.id == cs.id) payload else career.working
            if (bytes != null) working[career.id] = bytes
        }
        val records = sessionCareers(careers, mapOf(cs.id to Edit(payload, null, focus)))
        scope.launch {
            try {
                coordinator.execute(ticket) { generation ->
                    fun publish() {
                        if (undoAdd != null) cs.focusUndo.addLast(undoAdd)
                        if (undoPop) cs.focusUndo.removeLastOrNull()
                        cs.publishFocusField(payload, focus)
                        cs.focusDraft = focus.toString()
                    }
                    val record = SessionStore.Session(
                        sourceSha256 = snapshot,
                        sourceSize = sourceBytesSize,
                        sourceName = sourceName ?: "save.zip",
                        sourceUri = sourceUri,
                        archive = backup?.archive == true,
                        packagePath = "",
                        payloadSize = 0L,
                        transfer = 0L,
                        salaryCap = 0L,
                        workingSha256 = null,
                        applied = false,
                        updatedAt = System.currentTimeMillis(),
                        careers = records
                    )
                    coordinator.commitSection {
                        val outcome = withContext(Dispatchers.IO) {
                            store.commitBatch(generation, record, working)
                        }
                        publish()
                        banner = when (outcome) {
                            is SessionStore.Outcome.Committed -> success
                            is SessionStore.Outcome.Unconfirmed ->
                                "$success, but the storage did not confirm the commit. " +
                                    "It will be checked at the next start."
                        }
                    }
                }
            } catch (e: StaleOperationException) {
                lastError = "A newer action replaced this change. Nothing was applied."
            } catch (e: CancellationException) {
                banner = "The change was cancelled before it was committed. Nothing was applied."
            } catch (e: Exception) {
                lastError = "The focus points were not applied: " +
                    "${e.message ?: "The session could not be stored."} Nothing was changed."
            } finally {
                busy = null
            }
        }
    }

    private fun selectedDraftsDirty(): Boolean =
        careers.any { it.selected && pendingSummary(it) != null }

    val canSave: Boolean get() = layout.canSave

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
            budgetChangesPending = selectedDraftsDirty(),
            focusChangesPending = false
        )

    // ------------------------------------------------------------ selection

    fun setActiveCareer(id: String) {
        if (careers.any { it.id == id }) activeCareerId = id
    }

    fun setSelected(id: String, selected: Boolean) {
        careers.firstOrNull { it.id == id }?.selected = selected
    }

    fun selectAllCareers() {
        for (cs in careers) cs.selected = true
    }

    fun selectAllMasterLeague() {
        for (cs in careers) if (cs.isMasterLeague) cs.selected = true
    }

    fun selectAllBecomeALegend() {
        for (cs in careers) if (!cs.isMasterLeague) cs.selected = true
    }

    fun clearCareerSelection() {
        for (cs in careers) cs.selected = false
    }

    /**
     * Switches the editing context to [next]. The loaded save and every draft belong to the
     * other game, so they are dropped, and the stored session is cleared so a restart cannot
     * restore the other game's edit. Nothing is exported or written by this action.
     */
    fun switchGame(next: PesGame) {
        if (next == game || busy != null) return
        game = next
        theme = themes.themeFor(next)
        backup = null
        careers = emptyList()
        activeCareerId = null
        sourceName = null
        snapshotId = null
        sourceBytesSize = 0
        recovered = false
        lastExported = null
        lastExport = null
        adopt(currencies.choice(next))
        sessions?.clear()
        banner = "${next.label} editor selected. Import a ${next.label} save."
    }

    fun selectTheme(next: AppTheme) {
        if (theme.id == next.id) return
        theme = next
        themes.choose(game, next)
    }

    // --------------------------------------------------------------- import

    /** Called when the file picker is closed without a file. */
    fun cancelImport() {
        banner = "The import was cancelled. Nothing was changed."
    }

    fun importFromUri(uri: Uri, name: String?, locationLabel: String? = null) {
        val fileStore = store ?: run {
            lastError = "Session storage is not available. Nothing was imported."
            return
        }
        val ticket = coordinator.ticket("import")
        scope.launch {
            busy = "Importing save..."
            try {
                val bytes = withContext(Dispatchers.IO) { fileStore.readUri(uri) }
                coordinator.execute(ticket) { generation ->
                    open(bytes, name ?: "save.zip", uri.toString(), generation, ticket)
                }
                lastImportName = name ?: "save.zip"
                lastImportLocation = locationLabel
                safLocations.remember(SafKeys.IMPORT_FILE, uri.toString(), locationLabel ?: name)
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
            busy = "Importing save..."
            try {
                val bytes = withContext(Dispatchers.IO) { store?.readFileBytes(file) ?: file.readBytes() }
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

    private fun makeCareer(ref: CareerRef, pkg: NativePackage, backup: NativeBackup): CareerState {
        val g = pkg.header.pesGame ?: game
        val ml = if (ref.mode == NativeSaveType.MASTER_LEAGUE) MlBudget.forGame(g).read(pkg.bytes) else null
        val fixed = if (ref.mode == NativeSaveType.BECOME_A_LEGEND) BalFocus.forGame(g).read(pkg.bytes) else null
        return CareerState(
            id = ref.stableId,
            game = g,
            mode = ref.mode,
            slot = ref.slot,
            displayName = ref.displayName,
            club = ref.club,
            pkg = pkg,
            backup = backup,
            originalValues = ml,
            originalFocus = fixed?.focusPoints,
            allocatedFocus = fixed?.allocated
        )
    }

    /** Reads, snapshots and commits a new batch session under the coordinator ticket. */
    private suspend fun open(
        bytes: ByteArray,
        name: String,
        uri: String?,
        generation: Long,
        ticket: SessionCoordinator.Ticket
    ) {
        requireImportSpace(bytes.size.toLong())
        val outcome = try {
            withContext(Dispatchers.Default) { SaveImporter.import(bytes, name) }
        } catch (failure: ImportFailure) {
            lastError = failure.message ?: "Import failed"
            return
        }
        if (outcome !is ImportOutcome.Native) {
            lastError =
                "This is not a native-port ${game.label} save. Pick a backup ZIP or a data.bin."
            return
        }
        // Every active career must belong to the selected game. A mixed-game archive is
        // refused clearly instead of silently hiding the other game's careers.
        val careerPackages = outcome.backup.packages.filter {
            !it.backupCopy && (it.saveType == NativeSaveType.MASTER_LEAGUE ||
                it.saveType == NativeSaveType.BECOME_A_LEGEND)
        }
        val wrongGame = careerPackages.firstOrNull { it.header.pesGame != game }
        if (wrongGame != null) {
            val actual = wrongGame.header.pesGame
            val other = careerPackages.any { it.header.pesGame == game }
            lastError = if (actual != null && other) {
                "This archive holds careers of more than one game (${game.label} and ${actual.label}). " +
                    "Import one game's backup at a time. Nothing was loaded."
            } else {
                PesGame.rejection(game, wrongGame)
                    ?: "The save header does not name a supported PES game."
            }
            return
        }
        val refs = CareerCatalog.forNative(outcome.backup)
        if (refs.isEmpty()) {
            lastError = "$name holds no ${game.label} Master League or Become a Legend save."
            return
        }
        val prepared = withContext(Dispatchers.Default) {
            refs.mapNotNull { ref ->
                outcome.backup.packageFor(ref.dataPath)?.let { pkg -> makeCareer(ref, pkg, outcome.backup) }
            }
        }
        if (prepared.isEmpty()) {
            lastError = "$name holds no readable ${game.label} career save."
            return
        }
        val snapshot = snapshots?.let { storeSnapshot ->
            withContext(Dispatchers.IO) { storeSnapshot.save(bytes, name) }
        }
        // Cancelling before this line leaves the stored session exactly as it was.
        ticket.throwIfCancelled()

        fun publish() {
            backup = outcome.backup
            careers = prepared
            for (cs in prepared) cs.selected = true
            activeCareerId = prepared.first().id
            sourceName = name
            sourceUri = uri
            snapshotId = snapshot?.id
            sourceBytesSize = bytes.size.toLong()
            recovered = false
            // A detected currency is this save's own; otherwise the user's stored choice for
            // this game; otherwise the Euro default, labelled as a default.
            val detected = detectCurrency(
                prepared.firstOrNull { it.isMasterLeague }?.pkg?.bytes ?: prepared.first().pkg.bytes
            )
            adopt(
                if (detected != null) CurrencyChoice(detected, CurrencySource.DETECTED)
                else currencies.choice(game)
            )
            for (cs in prepared) syncDraftsToApplied(cs)
            lastExported = null
            lastExport = null
            banner = "${prepared.first().game.label} loaded: ${prepared.size} career(s) · " +
                "${prepared.count { it.isMasterLeague }} Master League, " +
                "${prepared.count { !it.isMasterLeague }} Become a Legend"
        }

        val store = sessions
        if (store == null || snapshot == null) {
            lastError = "Session storage is not available. Nothing was loaded."
            return
        }
        val record = SessionStore.Session(
            sourceSha256 = snapshot.id,
            sourceSize = bytes.size.toLong(),
            sourceName = name,
            sourceUri = uri,
            archive = outcome.backup.archive,
            packagePath = "",
            payloadSize = 0L,
            transfer = 0L,
            salaryCap = 0L,
            workingSha256 = null,
            applied = false,
            updatedAt = System.currentTimeMillis(),
            careers = sessionCareers(prepared)
        )
        coordinator.commitSection {
            val result = withContext(Dispatchers.IO) {
                store.commitBatch(generation, record, emptyMap())
            }
            publish()
            if (result is SessionStore.Outcome.Unconfirmed) {
                banner = "Save loaded, but the storage did not confirm the session record. " +
                    "It will be checked at the next start."
            }
        }
        refreshStorage()
    }

    // -------------------------------------------------------------- editing

    /** One edited payload, with the values that must read back from it. */
    private class Edit(
        val payload: ByteArray,
        val ml: MlBudget.Values?,
        val focus: Int?,
        val skipped: List<String> = emptyList()
    )

    private fun fail(cs: CareerState, reason: String): Edit? {
        cs.error = reason
        lastError = if (reason.contains(careerName(cs))) reason else "${careerName(cs)}: $reason"
        return null
    }

    private fun transferInvalidMessage(cs: CareerState): String =
        "Transfer Budget is invalid for ${careerName(cs)}. Enter a transfer budget the game can show: " +
            "a multiple of $displayedStep, up to $displayedMax ($currencyLabel). " +
            "The save stores the budget in whole steps of $displayedStep, so a value between two steps cannot be stored."

    private fun salaryInvalidMessage(cs: CareerState, base: MlBudget.Values): String {
        val capShown = currency.displayOrNull(base.salaryCap)?.let { moneyText(it) } ?: "—"
        val detail = when {
            cs.salaryCurrentDraft.isBlank() ->
                "Enter the current Salary Budget the game shows now (0 to $capShown) and a new " +
                    "Salary Budget up to $displayedMax, in steps of $displayedStep."
            cs.salaryNewDraft.isBlank() ->
                "Enter the new Salary Budget up to $displayedMax, in steps of $displayedStep."
            else ->
                "Enter the current Salary Budget the game shows now (0 to $capShown) and a new " +
                    "Salary Budget up to $displayedMax, in steps of $displayedStep."
        }
        return "Salary Budget is invalid for ${careerName(cs)}. $detail ($currencyLabel). " +
            "The save stores the budget in whole steps of $displayedStep, so a value between two steps cannot be stored."
    }

    private fun allowedBudgetRanges(fmt: BudgetFormat): List<IntRange> = buildList {
        add(fmt.transferOffset until fmt.transferOffset + 4)
        fmt.salaryOffset?.let { add(it until it + 4) }
    }

    private fun allowedFocusRanges(fmt: FocusFormat): List<IntRange> = listOf(
        fmt.focusOffset until fmt.focusOffset + 1,
        fmt.totalOffset until fmt.totalOffset + 1
    )

    private fun strayBytes(payload: ByteArray, original: ByteArray, allowed: List<IntRange>): Int {
        if (payload.size != original.size) return maxOf(payload.size, original.size)
        var count = 0
        for (i in original.indices) {
            if (original[i] != payload[i] && allowed.none { i in it }) count++
        }
        return count
    }

    /** The budget edit asked for by one career's drafts, or null when there is nothing to write. */
    private fun buildBudgetEdit(cs: CareerState): Edit? {
        val fmt = budgetFor(cs)
        val start = cs.originalValues
        if (start == null) {
            if (draftChangesBudget(cs)) {
                fail(cs, "The budget block in this save was not recognised, so nothing can be written.")
            }
            return null
        }
        val base = cs.appliedValues ?: start
        val source = cs.working ?: cs.pkg.bytes

        // Each field is validated only when its draft asks for a change. An untouched draft is
        // never treated as an edit, even when the field text is empty or the other field changes.
        val canonicalTransfer = currency.displayOrNull(base.transfer)?.toString().orEmpty()
        val transferEdited = cs.transferDraft.trim() != canonicalTransfer
        val transferDraft = if (transferEdited) draftTransferOf(cs) else base.transfer
        val transferProblem = if (transferEdited && transferDraft == null) {
            transferInvalidMessage(cs)
        } else null

        val salaryEdited = cs.salaryCurrentDraft.isNotBlank() || cs.salaryNewDraft.isNotBlank()
        val plannedCap = if (salaryEdited) plannedCapOf(cs) else base.salaryCap
        val salaryProblem = if (salaryEdited && plannedCap == null) {
            salaryInvalidMessage(cs, base)
        } else null

        val newTransfer = if (transferEdited && transferDraft != null) transferDraft else base.transfer
        val newCap = if (salaryEdited && plannedCap != null) plannedCap else base.salaryCap
        val transferChanged = transferEdited && transferDraft != null && newTransfer != base.transfer
        val salaryChanged = salaryEdited && plannedCap != null && newCap != base.salaryCap

        // A valid edit to one field still saves when the other draft is malformed. The malformed
        // field is skipped and keeps its existing applied value.
        if (!transferChanged && !salaryChanged) {
            val problems = listOfNotNull(transferProblem, salaryProblem)
            if (problems.isNotEmpty()) return fail(cs, problems.joinToString(" "))
            return null
        }

        val payload = source.copyOf()
        if (transferChanged && !fmt.writeTransfer(payload, newTransfer)) {
            return fail(cs, "The budget block was not recognised, so nothing was written.")
        }
        if (salaryChanged && !fmt.writeSalary(payload, newCap)) {
            return fail(cs, "The budget block was not recognised, so nothing was written.")
        }
        val check = fmt.read(payload)
        if (check == null || check.transfer != newTransfer || check.salaryCap != newCap) {
            return fail(cs, "The edited values did not read back. Nothing was changed.")
        }
        val stray = strayBytes(payload, source, allowedBudgetRanges(fmt))
        if (stray > 0) {
            return fail(cs, "$stray byte(s) outside the budget fields changed. Nothing was changed.")
        }
        val skipped = buildList {
            if (transferProblem != null && salaryChanged) add("Transfer Budget")
            if (salaryProblem != null && transferChanged) add("Salary Budget")
        }
        return Edit(payload, check, null, skipped)
    }

    /** The focus-points edit asked for by one career's draft, or null when nothing changes. */
    private fun buildFocusEdit(cs: CareerState): Edit? {
        val fmt = focusFor(cs)
        val start = cs.originalFocus
        if (start == null) {
            if (cs.focusDraft.isNotBlank()) {
                fail(cs, "The focus points block was not recognised in this save, so nothing can be written.")
            }
            return null
        }
        val draft = draftFocusOf(cs)
        if (draft == null) {
            return fail(cs, "Enter focus points between 0 and ${fmt.max}.")
        }
        if (draft == (cs.appliedFocus ?: start)) return null
        val payload = cs.pkg.bytes.copyOf()
        if (!fmt.write(payload, draft)) {
            return fail(cs, "The focus points block was not recognised, so nothing was written.")
        }
        val check = fmt.read(payload)
        if (check == null || check.focusPoints != draft) {
            return fail(cs, "The edited focus points did not read back. Nothing was changed.")
        }
        val stray = strayBytes(payload, cs.pkg.bytes, allowedFocusRanges(fmt))
        if (stray > 0) {
            return fail(cs, "$stray byte(s) outside the focus points fields changed. Nothing was changed.")
        }
        return Edit(payload, null, draft)
    }

    /** Applies the drafts of every selected career in one all-or-nothing transaction. */
    fun saveChanges() {
        if (busy != null) return
        if (careers.isEmpty()) return
        val selected = careers.filter { it.selected }
        if (selected.isEmpty()) {
            lastError = "Select at least one career before you save."
            return
        }
        for (cs in careers) cs.error = null
        lastError = null

        class Planned(
            val cs: CareerState,
            val payload: ByteArray,
            val values: MlBudget.Values?,
            val focus: Int?,
            val skipped: List<String>
        )

        busy = "Preparing the save..."
        var launched = false
        try {
        val planned = ArrayList<Planned>()
        // Validate every selected career before anything is persisted. The first failure stops
        // the whole batch, so no career in it is reported as applied.
        for (cs in selected) {
            val edit = if (cs.isMasterLeague) buildBudgetEdit(cs) else buildFocusEdit(cs)
            if (cs.error != null) return
            if (edit != null) planned.add(Planned(cs, edit.payload, edit.ml, edit.focus, edit.skipped))
        }
        if (planned.isEmpty()) {
            lastError = "Enter a different value in at least one selected career before you save."
            return
        }

        val targetStore = sessions
        val targetSnapshot = snapshotId
        if (targetStore == null || targetSnapshot == null) {
            lastError = "Session storage is not available. Nothing was saved."
            return
        }
        val ticket = coordinator.ticket("save")
        val plannedById = HashMap<String, Edit>()
        for (p in planned) plannedById[p.cs.id] = Edit(p.payload, p.values, p.focus, p.skipped)
        val records = sessionCareers(careers, plannedById)
        val working = HashMap<String, ByteArray>()
        for (cs in careers) {
            val p = planned.firstOrNull { it.cs.id == cs.id }
            val bytes = p?.payload ?: cs.working
            if (bytes != null) working[cs.id] = bytes
        }
        scope.launch {
            try {
                coordinator.execute(ticket) { generation ->
                    fun publish() {
                        for (p in planned) {
                            val before = p.cs.appliedValues ?: p.cs.originalValues
                            if (p.values != null && before != null) {
                                if (p.values.transfer != before.transfer) {
                                    p.cs.transferUndo.addLast(before.transfer)
                                }
                                if (p.values.salaryCap != before.salaryCap) {
                                    p.cs.salaryUndo.addLast(before.salaryCap)
                                }
                            }
                            p.cs.transferError = null
                            p.cs.salaryError = null
                            if (p.values == null && p.focus != null) {
                                val beforeFocus = p.cs.appliedFocus ?: p.cs.originalFocus
                                if (beforeFocus != null && p.focus != beforeFocus) {
                                    p.cs.focusUndo.addLast(beforeFocus)
                                }
                            }
                            p.cs.publishApplied(p.payload, p.values, p.focus)
                            // Put the drafts back to the values just applied. A repeated Save
                            // Changes then sees no draft and cannot apply the same edit twice.
                            syncDraftsToApplied(p.cs)
                        }
                        val skipped = planned.flatMap { it.skipped }.distinct()
                        banner = "Changes applied in memory for ${planned.size} career(s) · " +
                            "press EXPORT SAVE" +
                            if (skipped.isEmpty()) "" else
                                " (${skipped.joinToString(" and ")} draft was invalid and was not applied)"
                    }

                    val record = SessionStore.Session(
                        sourceSha256 = targetSnapshot,
                        sourceSize = sourceBytesSize,
                        sourceName = sourceName ?: "save.zip",
                        sourceUri = sourceUri,
                        archive = backup?.archive == true,
                        packagePath = "",
                        payloadSize = 0L,
                        transfer = 0L,
                        salaryCap = 0L,
                        workingSha256 = null,
                        applied = false,
                        updatedAt = System.currentTimeMillis(),
                        careers = records
                    )
                    coordinator.commitSection {
                        val outcome = withContext(Dispatchers.IO) {
                            targetStore.commitBatch(generation, record, working)
                        }
                        publish()
                        val skipped = planned.flatMap { it.skipped }.distinct()
                        val skippedNote = if (skipped.isEmpty()) "" else
                            " (${skipped.joinToString(" and ")} draft was invalid and was not applied)"
                        banner = when (outcome) {
                            is SessionStore.Outcome.Committed ->
                                "Changes applied in memory for ${planned.size} career(s) · " +
                                    "press EXPORT SAVE$skippedNote"
                            is SessionStore.Outcome.Unconfirmed ->
                                "Changes saved, but the storage did not confirm the commit. " +
                                    "It will be checked at the next start$skippedNote"
                        }
                    }
                }
            } catch (e: StaleOperationException) {
                lastError = "A newer action replaced this save. Nothing was saved."
            } catch (e: CancellationException) {
                banner = "The save was cancelled before it was committed. Nothing was saved."
            } catch (e: Exception) {
                lastError = "The save was not applied: " +
                    "${e.message ?: "The session could not be stored."} No career in the batch " +
                    "was changed."
            } finally {
                busy = null
            }
        }
        launched = true
        } finally {
            if (!launched) busy = null
        }
    }

    // --------------------------------------------------------------- export

    /**
     * Builds one archive that holds every applied career change, verifies it and puts it in a
     * ZIP. Every stage is shown only after the stage before it passed.
     */
    fun exportToDownloads() {
        if (busy != null) return
        if (careers.isEmpty()) {
            lastError = "Import a save before you export."
            return
        }
        val applied = careers.filter { it.working != null }
        if (applied.isEmpty()) {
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
        if (!source.archive && applied.size != 1) {
            lastError = "Export stage 'building save' failed: a single save file cannot hold " +
                "${applied.size} careers. Import the backup ZIP instead."
            return
        }
        val replacements = LinkedHashMap<String, ByteArray>()
        for (cs in applied) replacements[cs.pkg.dataPath] = cs.working!!
        val hasMl = applied.any { it.isMasterLeague }
        val hasBal = applied.any { !it.isMasterLeague }
        val zipName = ExportArchiveBuilder.combinedFileName(game, hasMl, hasBal, applied.size)
        val first = applied.first()
        val entryName = first.pkg.dataPath.substringAfterLast('/')
            .ifBlank { zipName.removeSuffix(".zip") + ".bin" }
        val ticket = coordinator.ticket("export")
        busy = "Building save..."
        scope.launch {
            try {
                coordinator.execute(ticket) {
                    if (snapshotStore != null && id != null) {
                        val snapshotStatus = withContext(Dispatchers.IO) {
                            snapshotStore.verify(id, sourceBytesSize)
                        }
                        if (snapshotStatus != SnapshotStore.Status.OK) {
                            lastError = "Export stage 'building save' failed: the stored original is " +
                                (if (snapshotStatus == SnapshotStore.Status.MISSING) "missing" else "damaged") +
                                ". Import the save again."
                            return@execute
                        }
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
                        ExportFile(zipName, "", ExportArchiveBuilder.wrap(rebuilt, entryName))
                    }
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

                    pendingExport = PendingDelivery(archive, expected)
                    exportPickerRequest += 1
                    banner = "ZIP file ready. Choose the file name and destination to save it."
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

    /** The suggested name shown by the system save dialog. */
    val exportSuggestedName: String
        get() = pendingExport?.file?.fileName ?: "PES_save.zip"

    /** The URI of the last chosen export file, offered to the system picker as a hint. */
    val lastExportFileUri: Uri?
        get() = safLocations.uri(SafKeys.EXPORT_FILE)?.let { runCatching { Uri.parse(it) }.getOrNull() }

    /**
     * Writes the verified ZIP to the exact file the user named in ACTION_CREATE_DOCUMENT.
     * The system picker resolves duplicate names; the file is still read back and checked.
     */
    fun deliverToDocument(uri: Uri, saf: SafExport) {
        val pending = pendingExport
        if (pending == null) {
            lastError = "The export was lost. Press EXPORT SAVE again."
            return
        }
        delivery = saf
        busy = "Saving ${pending.file.fileName}..."
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    saf.writeDocument(
                        uri,
                        pending.file.fileName,
                        pending.file.bytes,
                        verifyStoredStream = { input ->
                            ExportArchiveBuilder.verifyStream(input, pending.expected)
                        }
                    )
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
                        lastDestination = result.folder
                        lastDestinationUri = uri
                        safLocations.remember(
                            SafKeys.EXPORT_FILE, uri.toString(), "${result.folder}/${result.name}"
                        )
                        pendingExport = null
                        banner = "ZIP file saved and verified."
                        refreshStorage()
                    }
                    is DeliveryResult.Collision -> {
                        lastError = "The system save dialog returned a name that already exists. Try a new name."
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

    /** The destination folder the user picked. A duplicate name asks before anything is written. */
    fun deliverTo(tree: Uri, saf: SafExport) {
        val pending = pendingExport ?: return
        delivery = saf
        lastDestinationUri = tree
        lastDestination = saf.label(tree)
        safLocations.remember(SafKeys.EXPORT_FILE, tree.toString(), lastDestination)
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
                    saf.write(
                        tree,
                        name,
                        pending.file.bytes,
                        overwrite,
                        verifyStoredStream = { input ->
                            ExportArchiveBuilder.verifyStream(input, pending.expected)
                        }
                    )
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
                        lastDestination = result.folder
                        pendingExport = null
                        banner = "ZIP file saved and verified."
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

    // -------------------------------------------------------------- restore

    /** Restores an unfinished session after a process death. Schema 4 restores every career. */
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
                        is SessionStore.Load.Ok -> restoreLoaded(store, loaded)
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

    private suspend fun restoreLoaded(store: SessionStore, loaded: SessionStore.Load.Ok) {
        val session = loaded.session
        val snapshotBytes = withContext(Dispatchers.IO) {
            store.snapshotStore.bytes(session.sourceSha256, session.sourceSize)
        }
        val outcome = withContext(Dispatchers.Default) {
            SaveImporter.import(snapshotBytes, session.sourceName)
        }
        if (outcome !is ImportOutcome.Native) {
            banner = "The interrupted session could not be restored."
            return
        }
        val restoredBackup = outcome.backup
        val targetGame = session.careers.firstOrNull()?.let { record ->
            PesGame.entries.firstOrNull { it.name == record.game }
        } ?: session.packagePath.takeIf { it.isNotBlank() }?.let {
            restoredBackup.packageFor(it)?.header?.pesGame
        } ?: session.focusPackagePath?.takeIf { it.isNotBlank() }?.let {
            restoredBackup.packageFor(it)?.header?.pesGame
        }
        if (targetGame != null) {
            game = targetGame
            theme = themes.themeFor(targetGame)
        }
        if (session.careers.isNotEmpty()) {
            restoreBatch(store, loaded, restoredBackup)
        } else {
            restoreLegacy(store, loaded, restoredBackup)
        }
    }

    private suspend fun restoreBatch(
        store: SessionStore,
        loaded: SessionStore.Load.Ok,
        restoredBackup: NativeBackup
    ) {
        val session = loaded.session
        val refs = CareerCatalog.forNative(restoredBackup)
        val restored = ArrayList<CareerState>()
        var warnings = false
        for ((index, record) in session.careers.withIndex()) {
            val ref = refs.firstOrNull { it.stableId == record.slotId }
                ?: refs.firstOrNull {
                    it.dataPath == record.packagePath && it.mode.name == record.mode
                }
                ?: continue
            val pkg = restoredBackup.packageFor(ref.dataPath) ?: continue
            val cs = makeCareer(ref, pkg, restoredBackup)
            cs.selected = record.selected
            if (record.applied) {
                val hash = record.workingSha256
                val bytes = if (hash != null) {
                    withContext(Dispatchers.IO) {
                        store.loadCareerWorking(loaded.generation, index, hash)
                    }
                } else null
                var ok = false
                if (bytes != null) {
                    if (cs.isMasterLeague) {
                        val values = budgetFor(cs).read(bytes)
                        if (values != null && values.transfer == record.transfer &&
                            values.salaryCap == record.salaryCap
                        ) {
                            cs.publishApplied(bytes, values, null)
                            ok = true
                        }
                    } else {
                        val read = focusFor(cs).read(bytes)
                        if (read != null && read.focusPoints == record.focusApplied) {
                            cs.publishApplied(bytes, null, read.focusPoints)
                            ok = true
                        }
                    }
                }
                if (!ok) warnings = true
            }
            restored.add(cs)
        }
        if (restored.isEmpty()) {
            banner = "The interrupted session holds none of its careers any more."
            return
        }
        publishRestored(restoredBackup, session, restored)
        recovered = true
        banner = when {
            loaded.previousGeneration ->
                "The last session was damaged. The previous committed session was restored."
            warnings ->
                "Session restored, but a working copy did not verify. The imported value is " +
                    "shown for that career."
            else -> "Session restored for ${restored.size} career(s). Press EXPORT SAVE to continue."
        }
    }

    /** Schema 2 and 3 sessions: one Master League package and an optional Become a Legend package. */
    private suspend fun restoreLegacy(
        store: SessionStore,
        loaded: SessionStore.Load.Ok,
        restoredBackup: NativeBackup
    ) {
        val session = loaded.session
        val refs = CareerCatalog.forNative(restoredBackup)
        val restored = ArrayList<CareerState>()
        var warning: String? = null

        val masterRef = refs.firstOrNull {
            it.isMasterLeague && it.dataPath == session.packagePath
        }
        if (masterRef != null) {
            restoredBackup.packageFor(masterRef.dataPath)?.let { pkg ->
                val cs = makeCareer(masterRef, pkg, restoredBackup)
                if (session.applied && session.workingSha256 != null) {
                    val bytes = withContext(Dispatchers.IO) {
                        store.loadWorking(loaded.generation, session.workingSha256)
                    }
                    if (bytes != null) {
                        val values = budgetFor(cs).read(bytes)
                        if (values != null && values.transfer == session.transfer &&
                            values.salaryCap == session.salaryCap
                        ) {
                            cs.publishApplied(bytes, values, null)
                        } else {
                            warning = "The Master League working copy did not verify."
                        }
                    } else {
                        warning = "The Master League working copy did not verify."
                    }
                }
                restored.add(cs)
            }
        }

        val focusPath = session.focusPackagePath
        val legendRef = if (!focusPath.isNullOrBlank()) {
            refs.firstOrNull { !it.isMasterLeague && it.dataPath == focusPath }
        } else {
            refs.firstOrNull { !it.isMasterLeague }
        }
        if (legendRef != null) {
            restoredBackup.packageFor(legendRef.dataPath)?.let { pkg ->
                val cs = makeCareer(legendRef, pkg, restoredBackup)
                if (session.focusApplied != null) {
                    val storedFocus = session.focusWorkingSha256?.let { hash ->
                        withContext(Dispatchers.IO) {
                            store.loadFocusWorking(loaded.generation, hash)
                        }
                    }
                    val bal = BalSession.restore(
                        original = cs.originalFocus ?: session.focusOriginal,
                        applied = session.focusApplied,
                        workingSha256 = session.focusWorkingSha256,
                        storedWorking = storedFocus
                    )
                    if (bal.working != null && bal.applied != null) {
                        cs.publishApplied(bal.working, null, bal.applied)
                    } else {
                        warning = "The focus points working copy did not verify."
                    }
                }
                restored.add(cs)
            }
        }

        if (restored.isEmpty()) {
            banner = "The interrupted session holds neither save any more."
            return
        }
        publishRestored(restoredBackup, session, restored)
        recovered = true
        banner = when {
            loaded.previousGeneration ->
                "The last session was damaged. The previous committed session was restored."
            session.focusApplied != null && restored.none { !it.isMasterLeague && it.applied } ->
                "Session restored, but the focus points copy did not verify. " +
                    "The imported value is shown."
            warning != null -> "Session restored, but $warning The imported value is shown."
            else -> "Session restored. Press EXPORT SAVE to continue."
        }
    }

    private fun publishRestored(
        restoredBackup: NativeBackup,
        session: SessionStore.Session,
        restored: List<CareerState>
    ) {
        backup = restoredBackup
        careers = restored
        activeCareerId = (restored.firstOrNull { it.selected } ?: restored.first()).id
        sourceName = session.sourceName
        sourceUri = session.sourceUri
        snapshotId = session.sourceSha256
        sourceBytesSize = session.sourceSize
        val detected = detectCurrency(
            restored.firstOrNull { it.isMasterLeague }?.pkg?.bytes ?: restored.first().pkg.bytes
        )
        adopt(
            if (detected != null) CurrencyChoice(detected, CurrencySource.DETECTED)
            else currencies.choice(game)
        )
        for (cs in restored) syncDraftsToApplied(cs)
        lastExported = null
        lastExport = null
    }

    // ---------------------------------------------------------------- verify

    /**
     * Re-imports the export and checks every written value and every other byte.
     *
     * The archive is compared entry by entry against the import, so unselected careers, `.bak`
     * folders, SYSTEM packages and other entries stay byte-identical. Every readable career is
     * then re-imported and read back for its game, save type, package, payload size, applied
     * values and untouched bytes.
     */
    private fun verify(bytes: ByteArray, replacements: Map<String, ByteArray>): String? {
        if (careers.isEmpty()) {
            return "Export stage 'verify' failed: no save is loaded. Nothing was published."
        }
        backup?.verifyArchive(bytes, replacements)?.let {
            return "Export stage 'archive' failed: $it Nothing was published."
        }

        val expectations = ArrayList<ExportExpectation>()
        for (cs in careers) {
            if (cs.isMasterLeague) {
                val expected = cs.appliedValues ?: cs.originalValues ?: continue
                val fmt = budgetFor(cs)
                expectations.add(
                    ExportExpectation(
                        game = cs.game,
                        saveType = cs.pkg.saveType,
                        dataPath = cs.pkg.dataPath,
                        originalLoader = { cs.pkg.bytes },
                        allowed = allowedBudgetRanges(fmt),
                        budget = fmt,
                        expectedBudget = expected
                    )
                )
            } else {
                val expected = cs.appliedFocus ?: cs.originalFocus ?: continue
                val fmt = focusFor(cs)
                expectations.add(
                    ExportExpectation(
                        game = cs.game,
                        saveType = cs.pkg.saveType,
                        dataPath = cs.pkg.dataPath,
                        originalLoader = { cs.pkg.bytes },
                        allowed = allowedFocusRanges(fmt),
                        focus = fmt,
                        expectedFocus = expected
                    )
                )
            }
        }
        if (expectations.isEmpty()) {
            return "Export stage 'verify' failed: no career value was tracked. Nothing was published."
        }
        return ExportCheck.verify(bytes, expectations)
    }

    // ---------------------------------------------------------------- revert

    /** Puts one career back to the values it was imported with. Other careers are kept. */
    fun revertCareer(id: String) {
        val target = careers.firstOrNull { it.id == id } ?: return
        if (busy != null) return
        if (target.working == null && pendingSummary(target) == null && target.error == null) return
        revertSelected(id)
    }

    /** Puts the save back to the values it was imported with for every career. */
    fun revert() {
        if (careers.isEmpty()) return
        revertSelected(null)
    }

    private fun revertSelected(targetId: String?) {
        val store = sessions
        if (store == null || snapshotId == null) {
            lastError = "Session storage is not available. Nothing was reverted."
            return
        }
        val ticket = coordinator.ticket("revert")
        busy = "Reverting"
        scope.launch {
            try {
                coordinator.execute(ticket) { generation ->
                    fun publish() {
                        for (cs in careers) {
                            if (targetId == null || cs.id == targetId) {
                                cs.publishApplied(null, null, null)
                                if (cs.isMasterLeague) {
                                    val start = cs.originalValues
                                    cs.transferDraft =
                                        start?.transfer?.let { currency.displayOrNull(it)?.toString() }.orEmpty()
                                    cs.salaryCurrentDraft = ""
                                    cs.salaryNewDraft = ""
                                    cs.transferUndo.clear()
                                    cs.salaryUndo.clear()
                                    cs.transferError = null
                                    cs.salaryError = null
                                } else {
                                    cs.focusDraft = cs.originalFocus?.toString().orEmpty()
                                    cs.focusUndo.clear()
                                }
                            }
                        }
                        banner = if (targetId == null) {
                            "Reverted to the values in the save"
                        } else {
                            "Reverted ${careers.firstOrNull { it.id == targetId }?.displayName ?: "the career"} " +
                                "to the values in the save"
                        }
                    }

                    val record = SessionStore.Session(
                        sourceSha256 = snapshotId ?: "",
                        sourceSize = sourceBytesSize,
                        sourceName = sourceName ?: "save.zip",
                        sourceUri = sourceUri,
                        archive = backup?.archive == true,
                        packagePath = "",
                        payloadSize = 0L,
                        transfer = 0L,
                        salaryCap = 0L,
                        workingSha256 = null,
                        applied = false,
                        updatedAt = System.currentTimeMillis(),
                        careers = sessionsWithReverted(targetId)
                    )
                    val working = HashMap<String, ByteArray>()
                    for (cs in careers) {
                        // A reverted career has no working copy; REVERT ALL reverts every career.
                        if (targetId == null || cs.id == targetId) continue
                        cs.working?.let { working[cs.id] = it }
                    }
                    coordinator.commitSection {
                        val outcome = withContext(Dispatchers.IO) {
                            store.commitBatch(generation, record, working)
                        }
                        publish()
                        if (outcome is SessionStore.Outcome.Unconfirmed) {
                            banner = "Reverted, but the storage did not confirm the commit. " +
                                "It will be checked at the next start."
                        }
                    }
                }
            } catch (e: StaleOperationException) {
                lastError = "A newer action replaced the revert. Nothing was changed."
            } catch (e: CancellationException) {
                banner = "The revert was cancelled."
            } catch (e: Exception) {
                lastError = "The revert was not applied: " +
                    "${e.message ?: "The revert could not be stored."} Nothing was changed."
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
        val cs = activeMl ?: return null
        val values = cs.appliedValues ?: cs.originalValues ?: return null
        val shownNow = parse(cs.salaryCurrentDraft) ?: return null
        val shownUnits = currency.units(shownNow) ?: return null
        val wages = budgetFor(cs).wages(values.salaryCap, shownUnits) ?: return null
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

    // ----------------------------------------------------------- session data

    /**
     * The schema 4 career records of the current state, with optional planned edits applied.
     * Planned entries are new working copies that are not published yet.
     */
    private fun sessionCareers(
        list: List<CareerState>,
        planned: Map<String, Edit> = emptyMap()
    ): List<CareerSession> = list.map { cs ->
        val p = planned[cs.id]
        val working = p?.payload ?: cs.working
        val values = when {
            p != null && cs.isMasterLeague -> p.ml
            else -> cs.appliedValues
        }
        val focus = when {
            p != null && !cs.isMasterLeague -> p.focus
            else -> cs.appliedFocus
        }
        CareerSession(
            slotId = cs.id,
            game = cs.game.name,
            mode = cs.mode.name,
            packagePath = cs.pkg.dataPath,
            payloadSize = (working?.size ?: cs.pkg.payloadSize).toLong(),
            originalTransfer = cs.originalValues?.transfer ?: 0L,
            originalSalaryCap = cs.originalValues?.salaryCap ?: 0L,
            originalFocus = cs.originalFocus,
            selected = cs.selected,
            applied = working != null,
            transfer = values?.transfer ?: cs.originalValues?.transfer ?: 0L,
            salaryCap = values?.salaryCap ?: cs.originalValues?.salaryCap ?: 0L,
            focusApplied = focus,
            workingSha256 = working?.let { Hashing.sha256(it) }
        )
    }

    /** Schema 4 records after reverting [targetId] (or every career when it is null). */
    private fun sessionsWithReverted(targetId: String?): List<CareerSession> = careers.map { cs ->
        val reverted = targetId == null || cs.id == targetId
        val working = if (reverted) null else cs.working
        val values = if (reverted) null else cs.appliedValues
        val focus = if (reverted) null else cs.appliedFocus
        CareerSession(
            slotId = cs.id,
            game = cs.game.name,
            mode = cs.mode.name,
            packagePath = cs.pkg.dataPath,
            payloadSize = (working?.size ?: cs.pkg.payloadSize).toLong(),
            originalTransfer = cs.originalValues?.transfer ?: 0L,
            originalSalaryCap = cs.originalValues?.salaryCap ?: 0L,
            originalFocus = cs.originalFocus,
            selected = cs.selected,
            applied = working != null,
            transfer = values?.transfer ?: cs.originalValues?.transfer ?: 0L,
            salaryCap = values?.salaryCap ?: cs.originalValues?.salaryCap ?: 0L,
            focusApplied = focus,
            workingSha256 = working?.let { Hashing.sha256(it) }
        )
    }
}
