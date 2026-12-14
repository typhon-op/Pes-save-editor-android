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
import com.typhon.peseditor.pes13.Pes13Layout
import com.typhon.peseditor.pes13.Pes13MoneyTable
import com.typhon.peseditor.pes13.Pes13Format
import com.typhon.peseditor.pes13.Pes13Save
import com.typhon.peseditor.pes13.Pes13Session
import com.typhon.peseditor.save.Pes13Currency
import com.typhon.peseditor.pes13.SafFolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The PES 2013 workspace: one imported KONAMI folder, its drafts, its applied edits and the
 * export proof. Kept apart from [BudgetState] so neither game's save data or offsets mix.
 *
 * The imported folder is copied once to the app's private storage before the first change, so a
 * backup exists even if the user overwrites the exported folder.
 */
class Pes13State(
    private val scope: CoroutineScope,
    private val backupRoot: File,
    private val currencyStorage: CurrencyStorage = MemoryCurrencyStorage()
) {
    /**
     * The PES 2013 currency. It has its own key and its own factors (EUR/USD/GBP 1.0x, JPY
     * 100.0x), so it is independent of the PES 2017 and PES 2018 workspaces.
     *
     * No supplied PES 2013 file holds a currency field, so the state starts as UNKNOWN and the
     * screen says "Unknown currency" until the user picks one. A selection is stored and restored
     * after a restart; it is always labelled as a choice, never as a detection.
     */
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
        // Every draft was typed in the old currency, so they are dropped rather than misread.
        moneyDrafts = emptyMap()
        moneyValueDraft = ""
        clubDraft = ""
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

    /** Draft text, keyed by ability index. */
    var abilityDrafts by mutableStateOf(mapOf<Int, String>())
        private set
    var moneyDrafts by mutableStateOf(mapOf<Int, String>())
        private set
    var clubDraft by mutableStateOf("")
        private set
    var moneyIndexDraft by mutableStateOf("")
    var moneyValueDraft by mutableStateOf("")

    val isLoaded: Boolean get() = session != null
    val hasChanges: Boolean get() = session?.hasChanges == true

    val draftsPending: Boolean
        get() = abilityDrafts.isNotEmpty() || moneyDrafts.isNotEmpty() || clubDraft.isNotBlank()

    val hasUnsaved: Boolean get() = hasChanges || draftsPending

    val canExport: Boolean get() = session != null && busy == null

    val canUndo: Boolean get() = session?.canUndo == true

    /** The save the ability card edits: the Become a Legend file of the imported folder. */
    val balSave get() = layout?.becomeALegend()
    val mlSave get() = layout?.masterLeague()

    val balPath: String? get() = layout?.saves?.entries?.firstOrNull {
        it.value.kind == com.typhon.peseditor.pes13.Pes13Kind.BECOME_A_LEGEND
    }?.key

    val mlPath: String? get() = layout?.saves?.entries?.firstOrNull {
        it.value.kind == com.typhon.peseditor.pes13.Pes13Kind.MASTER_LEAGUE
    }?.key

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
        this.abilityDrafts = emptyMap()
        this.moneyDrafts = emptyMap()
        this.clubDraft = ""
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

    fun draftAbility(index: Int, text: String) {
        abilityDrafts = if (text.isBlank()) abilityDrafts - index else abilityDrafts + (index to text)
    }

    fun draftClub(text: String) {
        clubDraft = text.filter { it.isDigit() }.take(18)
    }

    /**
     * Adds a money draft. The field holds the value as the game shows it in the selected
     * currency; it is converted back to the Euro reference before it is kept. A value the
     * currency cannot show exactly, or one outside the verified range, is refused.
     */
    fun addMoneyDraft() {
        val record = moneyIndexDraft.trim().toIntOrNull()
        val displayed = moneyValueDraft.trim().toLongOrNull()
        val table = mlSave?.moneyTable
        if (table == null) {
            lastError = "Import a Master League folder to edit money values."
            return
        }
        if (record == null || record !in 0 until table.count) {
            lastError = "The record must be 0 to ${table.count - 1}."
            return
        }
        if (!currencyKnown) {
            lastError = "Select the currency first. The PES 2013 save holds no currency field."
            return
        }
        val value = displayed?.let { currency.referenceOrNull(it) }
        if (value == null) {
            lastError = "Enter the value in ${currency.displayName} that the game shows. " +
                (if (currency.numerator == 1L) "" else "It must be a multiple of ${currency.numerator}. ")
            return
        }
        if (!table.isAcceptable(value)) {
            lastError = "The value must be 0 to ${shown(Pes13MoneyTable.MAX_GAME_VALUE) ?: "—"} " +
                "${currency.code}, the largest this game can hold."
            return
        }
        moneyDrafts = moneyDrafts + (record to value.toString())
        moneyIndexDraft = ""
        moneyValueDraft = ""
    }

    fun removeMoneyDraft(record: Int) {
        moneyDrafts = moneyDrafts - record
    }

    /** Applies every draft to the working session. All or nothing. */
    fun saveChanges() {
        val session = session ?: run {
            lastError = "Import a PES 2013 folder first."
            return
        }
        val path = balPath
        val abilityEntries = abilityDrafts.entries.toList()
        for ((index, text) in abilityEntries) {
            val value = text.trim().toIntOrNull()
            if (value == null || value !in Pes13Attributes.MIN_VALUE..Pes13Attributes.MAX_VALUE) {
                lastError = "${Pes13Attributes.all.getOrNull(index)?.name ?: "Ability"} must be 1 to 99."
                return
            }
            if (path == null) {
                lastError = "This folder has no Become a Legend save."
                return
            }
            val issue = session.setAbility(path, index, value)
            if (issue != null) {
                lastError = issue
                return
            }
        }
        abilityDrafts = emptyMap()

        val moneyPath = mlPath
        for ((record, text) in moneyDrafts.entries.toList()) {
            val value = text.trim().toLongOrNull()
            if (value == null || moneyPath == null) {
                lastError = "Money record $record is not a value the save can hold."
                return
            }
            val issue = session.setMoney(moneyPath, record, value)
            if (issue != null) {
                lastError = issue
                return
            }
            moneyDrafts = moneyDrafts - record
        }

        if (clubDraft.isNotBlank()) {
            val displayed = clubDraft.trim().toLongOrNull()
            val reference = displayed?.let { currency.referenceOrNull(it) }
            val stored = reference?.let {
                try {
                    Math.multiplyExact(it, Pes13Format.MONEY_SCALE)
                } catch (e: ArithmeticException) {
                    null
                }
            }
            if (stored == null || moneyPath == null) {
                lastError = if (displayed == null) {
                    "The club value is not a number this save can hold."
                } else {
                    "Enter the club value in ${currency.displayName} that the game shows, " +
                        "within the range this save can hold."
                }
                return
            }
            if (stored < 0 || stored > Pes13Save.MAX_CLUB_VALUE) {
                lastError = "The club value is larger than this save can hold."
                return
            }
            val issue = session.setClubValue(moneyPath, stored)
            if (issue != null) {
                lastError = issue
                return
            }
            clubDraft = ""
        }

        banner = if (session.hasChanges) {
            "${session.changedValueCount} value(s) are in the working copy. Export the folder to write them."
        } else {
            "No value changed."
        }
    }

    fun undoLast() {
        val session = session ?: return
        val label = session.undoLast()
        banner = if (label != null) "Undid $label." else "Nothing to undo."
    }

    fun revertAll() {
        session?.revertAll()
        abilityDrafts = emptyMap()
        moneyDrafts = emptyMap()
        clubDraft = ""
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
                Pes13Detect.detect(reader.readAll(label), label)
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
