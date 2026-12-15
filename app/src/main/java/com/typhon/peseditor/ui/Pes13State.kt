package com.typhon.peseditor.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.typhon.peseditor.core.Hashing
import com.typhon.peseditor.pes13.LocalFolder
import com.typhon.peseditor.pes13.Pes13Attributes
import com.typhon.peseditor.pes13.Pes13Detect
import com.typhon.peseditor.pes13.Pes13Exception
import com.typhon.peseditor.pes13.Pes13ExportResult
import com.typhon.peseditor.pes13.Pes13FolderReader
import com.typhon.peseditor.pes13.Pes13FolderWriter
import com.typhon.peseditor.pes13.Pes13Format
import com.typhon.peseditor.pes13.Pes13Kind
import com.typhon.peseditor.pes13.Pes13Layout
import com.typhon.peseditor.pes13.Pes13Save
import com.typhon.peseditor.pes13.Pes13Session
import com.typhon.peseditor.pes13.Pes13TreeFile
import com.typhon.peseditor.save.CareerCatalog
import com.typhon.peseditor.save.Pes13Currency
import com.typhon.peseditor.pes13.SafFolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
    val error: String?
)

/**
 * The PES 2013 workspace: one imported KONAMI folder, its drafts, its applied edits and the
 * export proof. Kept apart from [BudgetState] so neither game's save data or offsets mix.
 *
 * Every career file of the folder (for example ML01.bin, ML02.bin, BL01.bin and BL02.bin) is
 * its own career with its own selection, drafts, applied edits and undo stack. The imported
 * folder is copied once to the app's private storage before the first change.
 */
class Pes13State(
    private val scope: CoroutineScope,
    private val backupRoot: File,
    private val currencyStorage: CurrencyStorage = MemoryCurrencyStorage()
) {
    private val currencies = Pes13CurrencyBook(currencyStorage)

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
    }

    /** What the game shows for a Euro-reference value, or null when it cannot show it exactly. */
    fun shown(reference: Long): Long? = currency.displayOrNull(reference)

    /** The Euro-reference value for a value the user typed as the game shows it. */
    fun referenceOf(displayed: Long): Long? = currency.referenceOrNull(displayed)
    var layout by mutableStateOf<Pes13Layout?>(null)
        private set

    var session by mutableStateOf<Pes13Session?>(null)
        private set

    /** Name of the folder the user picked. */
    var sourceLabel by mutableStateOf<String?>(null)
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

    /** Validation error per career file from the last SAVE CHANGES. */
    private var careerErrors by mutableStateOf<Map<String, String>>(emptyMap())

    /** Drafts of the active career, kept for the editing cards. */
    val abilityDrafts: Map<Int, String>
        get() = activePath?.let { abilityDraftsByPath[it] } ?: emptyMap()

    val clubDraft: String
        get() = activePath?.let { clubDraftsByPath[it] } ?: ""

    val isLoaded: Boolean get() = session != null
    val hasChanges: Boolean get() = session?.hasChanges == true

    val draftsPending: Boolean
        get() = abilityDraftsByPath.values.any { it.isNotEmpty() } ||
            clubDraftsByPath.values.any { it.isNotBlank() }

    val hasUnsaved: Boolean get() = hasChanges || draftsPending

    val canExport: Boolean get() = session != null && busy == null

    val canUndo: Boolean get() = session?.canUndo == true

    /** The save the editing cards show: the active career file. */
    val activeSave: Pes13Save? get() = activePath?.let { layout?.saves?.get(it) }

    val activeModeLabel: String?
        get() = activeSave?.let { if (it.kind == Pes13Kind.MASTER_LEAGUE) "Master League" else "Become a Legend" }

    val activeDraftPending: Boolean
        get() = activePath?.let { path ->
            abilityDraftsByPath[path]?.isNotEmpty() == true ||
                !clubDraftsByPath[path].isNullOrBlank()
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
                !clubDraftsByPath[path].isNullOrBlank()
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
                error = careerErrors[path]
            )
        }
    }

    fun setActive(path: String) {
        if (layout?.saves?.containsKey(path) == true) activePath = path
    }

    fun setSelected(path: String, selected: Boolean) {
        if (layout?.saves?.containsKey(path) != true) return
        selectedPaths = if (selected) selectedPaths + path else selectedPaths - path
    }

    fun selectAllMasterLeague() {
        selectedPaths = selectedPaths + mlPaths()
    }

    fun selectAllBecomeALegend() {
        selectedPaths = selectedPaths + balPaths()
    }

    fun selectAllCareers() {
        selectedPaths = careerPaths().toSet()
    }

    fun clearCareerSelection() {
        selectedPaths = emptySet()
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

    // ------------------------------------------------------------------ import

    fun importFolder(reader: Pes13FolderReader) {
        if (hasUnsaved) {
            lastError = "The loaded folder has changes that are not exported. Export or revert them first."
            return
        }
        run("Reading the folder") {
            val files = reader.readAll()
            val layout = Pes13Detect.detect(files, reader.label)
            val backup = writeBackup(layout)
            apply(layout, reader.label)
            backupText = backup
            banner = "Loaded ${layout.summary()} from ${reader.label}."
        }
    }

    private fun apply(layout: Pes13Layout, label: String) {
        this.layout = layout
        this.session = Pes13Session(layout)
        this.sourceLabel = label
        val rows = CareerCatalog.forPes13(layout)
        this.selectedPaths = rows.map { it.dataPath }.toSet()
        this.activePath = rows.firstOrNull()?.dataPath
        this.abilityDraftsByPath = emptyMap()
        this.clubDraftsByPath = emptyMap()
        this.careerErrors = emptyMap()
        this.exportResult = null
        this.exportNote = null
        this.reimportIssues = emptyList()
    }

    /** Copies the imported folder into private storage, verified by SHA-256 per file. */
    private fun writeBackup(layout: Pes13Layout): String {
        val id = Pes13Session.folderHash(layout.originals)
        val target = File(backupRoot, id)
        if (!File(target, ".verified").isFile) {
            target.mkdirs()
            for ((path, bytes) in layout.originals) {
                val file = File(target, path)
                file.parentFile?.mkdirs()
                if (file.isFile && Hashing.sha256(file.readBytes()) == Hashing.sha256(bytes)) continue
                file.writeBytes(bytes)
                if (Hashing.sha256(file.readBytes()) != Hashing.sha256(bytes)) {
                    throw Pes13Exception("The backup of $path could not be verified.")
                }
            }
            File(target, ".verified").writeText(id)
        }
        val total = layout.originals.values.sumOf { it.size.toLong() }
        return "Backup: ${layout.originals.size} file(s), ${total / (1024 * 1024.0)} MB, id ${id.take(12)}…"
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
    }

    /** Applies every draft of every selected career in one all-or-nothing step. */
    fun saveChanges() {
        val session = session ?: run {
            lastError = "Import a PES 2013 folder first."
            return
        }
        val layout = layout ?: return
        val rows = CareerCatalog.forPes13(layout)
        val selectedRows = rows.filter { it.dataPath in selectedPaths }
        if (selectedRows.isEmpty()) {
            lastError = "Select at least one career before you save."
            return
        }
        careerErrors = emptyMap()
        lastError = null

        class AbilityOp(val path: String, val index: Int, val value: Int)
        class ClubOp(val path: String, val stored: Long)

        val abilityOps = ArrayList<AbilityOp>()
        val clubOps = ArrayList<ClubOp>()
        var anyDraft = false

        fun fail(path: String, displayName: String, reason: String) {
            careerErrors = careerErrors + (path to reason)
            lastError = "$displayName ($path): $reason"
        }

        // Validate every selected career before anything is written to the session.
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
                    val value = text.trim().toIntOrNull()
                    if (value == null || value !in Pes13Attributes.MIN_VALUE..Pes13Attributes.MAX_VALUE) {
                        val name = Pes13Attributes.all.getOrNull(index)?.name ?: "Ability"
                        fail(path, ref.displayName, "$name must be 1 to 99.")
                        return
                    }
                    abilityOps.add(AbilityOp(path, index, value))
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
                val reference = displayed?.let { currency.referenceOrNull(it) }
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
                clubOps.add(ClubOp(path, stored))
            }
        }
        if (!anyDraft) {
            lastError = "Enter a different value in at least one selected career before you save."
            return
        }

        // Every selected career passed validation. Apply the whole batch now.
        for (op in abilityOps) {
            val issue = session.setAbility(op.path, op.index, op.value)
            if (issue != null) {
                fail(op.path, op.path, issue)
                return
            }
        }
        for (op in clubOps) {
            val issue = session.setClubValue(op.path, op.stored)
            if (issue != null) {
                fail(op.path, op.path, issue)
                return
            }
        }
        // Drafts of the selected careers are now applied; drafts of unselected careers stay.
        for (ref in selectedRows) {
            abilityDraftsByPath = abilityDraftsByPath - ref.dataPath
            clubDraftsByPath = clubDraftsByPath - ref.dataPath
        }
        val changedCareers = selectedRows.count { ref ->
            session.editsFor(ref.dataPath).isEmpty.not()
        }
        banner = if (session.hasChanges) {
            "${session.changedValueCount} value(s) are in the working copy for $changedCareers " +
                "career(s). Export the folder to write them."
        } else {
            "No value changed."
        }
    }

    /** Undoes the last applied change of the active career. */
    fun undoLast() {
        val session = session ?: return
        val label = activePath?.let { session.undoLastFor(it) } ?: session.undoLast()
        banner = if (label != null) "Undid $label." else "Nothing to undo."
    }

    /** Undoes the last applied change of one career only. */
    fun undoCareerLast(path: String) {
        val session = session ?: return
        val label = session.undoLastFor(path)
        banner = if (label != null) "Undid $label." else "Nothing to undo for that career."
    }

    /** Drops the drafts of one career only. Applied changes stay in the working copy. */
    fun undoCareerDrafts(path: String) {
        abilityDraftsByPath = abilityDraftsByPath - path
        clubDraftsByPath = clubDraftsByPath - path
        if (careerErrors.containsKey(path)) careerErrors = careerErrors - path
        banner = "Drafts dropped for that career. Applied changes stay in memory."
    }

    /** Reverts one career to the imported values. Other careers are kept. */
    fun revertCareer(path: String) {
        session?.revert(path)
        abilityDraftsByPath = abilityDraftsByPath - path
        clubDraftsByPath = clubDraftsByPath - path
        if (careerErrors.containsKey(path)) careerErrors = careerErrors - path
        banner = "Reverted that career to the values in the save."
    }

    /** Reverts every career and drops every draft. */
    fun revertAll() {
        session?.revertAll()
        abilityDraftsByPath = emptyMap()
        clubDraftsByPath = emptyMap()
        careerErrors = emptyMap()
        exportResult = null
        exportNote = null
        reimportIssues = emptyList()
        banner = "Every edit was dropped. The imported folder is unchanged."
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
            exportNote = buildString {
                append(result.detail)
                append(". Written to the folder you picked, inside \"$label\".")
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
                withContext(Dispatchers.IO) { block() }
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
}
