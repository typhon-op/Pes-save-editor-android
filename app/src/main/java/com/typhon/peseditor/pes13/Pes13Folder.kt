package com.typhon.peseditor.pes13

import com.typhon.peseditor.core.Hashing
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/** One file read from a save folder, with its path relative to the folder the user picked. */
class Pes13TreeFile(val path: String, val bytes: ByteArray)

/**
 * A folder the editor can read: the Android folder picker, or a plain directory in tests.
 * [subPath] reads one subtree only; an empty path reads the whole tree.
 */
interface Pes13FolderReader {
    val label: String
    fun readAll(subPath: String = ""): List<Pes13TreeFile>
}

/** A folder the editor can write, preserving relative paths. */
interface Pes13FolderWriter {
    /** Display name of the destination folder, when known. */
    val label: String get() = "the folder you picked"
    fun writeAll(files: Map<String, ByteArray>)
}

/** One row of the file table: what the folder holds and what the editor will do with it. */
data class Pes13FileRow(
    val path: String,
    val name: String,
    val size: Int,
    val sha256: String,
    val kind: Pes13Kind?,
    val status: String
)

/**
 * A recognised PES 2013 save folder.
 *
 * [originals] holds every file exactly as it was read, unknown files included, so an export can
 * write the complete folder back.
 */
class Pes13Layout(
    val rootLabel: String,
    val title: String,
    val saveDir: String,
    val konamiPath: String,
    val rows: List<Pes13FileRow>,
    val saves: Map<String, Pes13Save>,
    val originals: Map<String, ByteArray>
) {
    val hasMasterLeague: Boolean get() = saves.values.any { it.kind == Pes13Kind.MASTER_LEAGUE }

    val hasBecomeALegend: Boolean get() = saves.values.any { it.kind == Pes13Kind.BECOME_A_LEGEND }

    val careerSaves: List<Pes13Save>
        get() = saves.values.filter { it.kind.editable }.sortedBy { it.fileName }

    fun masterLeague(): Pes13Save? =
        careerSaves.firstOrNull { it.kind == Pes13Kind.MASTER_LEAGUE }

    fun becomeALegend(): Pes13Save? =
        careerSaves.firstOrNull { it.kind == Pes13Kind.BECOME_A_LEGEND }

    val unknownFiles: List<Pes13FileRow> get() = rows.filter { it.kind == null }

    /** "3 saves, 1 kept file" - what the import found. */
    fun summary(): String {
        val savesText = if (saves.isEmpty()) "no save files" else "${saves.size} save file(s)"
        val kept = unknownFiles.size
        return if (kept == 0) savesText else "$savesText, $kept kept file(s)"
    }
}

/** One inspected file, with the folder it came from and whether the game's own name was used. */
private class Pes13Candidate(
    val path: String,
    val name: String,
    val named: Boolean,
    val check: Pes13Check
) {
    /**
     * True when this file is a career save the editor may open. A file that does not carry the
     * game's own name is accepted only when its own header names the same mode, so a renamed
     * copy cannot be read as the other kind.
     */
    fun isUsable(): Boolean {
        val ok = check as? Pes13Check.Ok ?: return false
        if (!ok.header.kind.editable) return false
        if (named) return true
        return when (ok.header.kind) {
            Pes13Kind.MASTER_LEAGUE -> ok.header.modeName.equals("Master League", ignoreCase = true)
            Pes13Kind.BECOME_A_LEGEND -> ok.header.modeName.equals("Become a Legend", ignoreCase = true)
            else -> false
        }
    }
}

/**
 * Finds the KONAMI save folder inside the tree the user picked.
 *
 * The folder is accepted when it holds at least one real career save (Master League or Become a
 * Legend). Each file is checked on its own: a malformed or unsupported save is listed as
 * "Rejected" with its reason and is never edited, but it does not hide a valid save of the other
 * kind. The folder is refused only when it holds no usable career save at all.
 */
object Pes13Detect {

    const val MAX_FILES = 2000
    const val MAX_TOTAL_BYTES = 400L * 1024 * 1024
    const val MAX_FILE_BYTES = 64L * 1024 * 1024

    fun detect(files: List<Pes13TreeFile>, rootLabel: String): Pes13Layout {
        if (files.isEmpty()) throw Pes13Exception("The selected folder is empty.")
        if (files.size > MAX_FILES) {
            throw Pes13Exception("The selected folder holds ${files.size} files; the editor reads at most $MAX_FILES.")
        }
        val total = files.sumOf { it.bytes.size.toLong() }
        if (total > MAX_TOTAL_BYTES) {
            throw Pes13Exception("The selected folder holds ${total / (1024 * 1024)} MB; the editor reads at most ${MAX_TOTAL_BYTES / (1024 * 1024)} MB.")
        }
        for (file in files) {
            if (file.bytes.size > MAX_FILE_BYTES) {
                throw Pes13Exception("${file.path} is larger than 64 MB, which no PES 2013 save is.")
            }
        }

        val originals = LinkedHashMap<String, ByteArray>()
        for (file in files) originals[normalise(file.path)] = file.bytes

        // Every file that can carry a save is inspected: a file named as the game names it
        // (ML01.bin, BL01.bin, EDIT.bin, OPTION.bin) and also any .bin whose content proves it
        // is a career save. A save is never recognised by its name alone: the full structural
        // check (magic, declared size, type byte, both checksums) must pass.
        val candidates = LinkedHashMap<String, MutableList<Pes13Candidate>>()
        val byPath = HashMap<String, Pes13Candidate>()
        for ((path, bytes) in originals) {
            val name = path.substringAfterLast('/')
            val named = Pes13Format.isSaveFileName(name)
            if (!named && !name.lowercase().endsWith(".bin")) continue
            val candidate = Pes13Candidate(
                path = path,
                name = name,
                named = named,
                check = Pes13Format.inspect(bytes, name)
            )
            val dir = path.substringBeforeLast('/', "")
            candidates.getOrPut(dir) { ArrayList() }.add(candidate)
            byPath[path] = candidate
        }
        if (candidates.isEmpty()) {
            throw Pes13Exception(
                "No PES 2013 save file was found. Pick the KONAMI folder that holds " +
                    "\"Pro Evolution Soccer 2013/save\" with ML01.bin, BL01.bin, EDIT.bin and OPTION.bin."
            )
        }

        val scored = candidates.entries.map { (dir, list) ->
            val usable = list.filter { it.isUsable() }
            // A save named as the game names it wins over a same-kind copy with another name.
            Triple(dir, usable.count { it.named } * 1000 + usable.size, list)
        }
        val best = scored.maxByOrNull { it.second } ?: throw Pes13Exception("No PES 2013 save folder was found.")
        val saveDir = best.first
        val usableInBest = best.third.filter { it.isUsable() }
        if (usableInBest.isEmpty()) {
            val reasons = best.third.mapNotNull { (it.check as? Pes13Check.Fail)?.reason }
            throw Pes13Exception(
                "The folder \"$saveDir\" has PES 2013 save files but no usable career save: " +
                    reasons.distinct().joinToString("; ").ifBlank { "no Master League or Become a Legend file was found" } +
                    ". Nothing was changed."
            )
        }

        // Master League and Become a Legend are chosen independently: one rejected file of one
        // kind never hides a valid save of the other kind.
        fun pick(kind: Pes13Kind): Pes13Candidate? = best.third
            .filter { it.isUsable() && (it.check as Pes13Check.Ok).header.kind == kind }
            .sortedWith(compareByDescending<Pes13Candidate> { it.named }.thenBy { it.name })
            .firstOrNull()

        val ml = pick(Pes13Kind.MASTER_LEAGUE)
        val bal = pick(Pes13Kind.BECOME_A_LEGEND)

        val saves = LinkedHashMap<String, Pes13Save>()
        val rows = ArrayList<Pes13FileRow>()
        for ((path, bytes) in originals) {
            val name = path.substringAfterLast('/')
            val candidate = byPath[path]
            val inSaveDir = path.substringBeforeLast('/', "") == saveDir
            val chosen = candidate != null && (path == ml?.path || path == bal?.path)
            val sha = Hashing.sha256(bytes)
            val check = candidate?.check
            when {
                check is Pes13Check.Ok && (chosen || inSaveDir) -> {
                    saves[path] = Pes13Save.parse(check.plain, name)
                    rows.add(
                        Pes13FileRow(
                            path, name, bytes.size, sha, check.header.kind,
                            if (chosen) "Ready" else "Kept unchanged"
                        )
                    )
                }
                check is Pes13Check.Ok -> rows.add(
                    Pes13FileRow(path, name, bytes.size, sha, check.header.kind, "Kept unchanged")
                )
                check is Pes13Check.Fail -> rows.add(
                    Pes13FileRow(
                        path, name, bytes.size, sha, null,
                        "Rejected · " + check.reason.take(160)
                    )
                )
                else -> rows.add(
                    Pes13FileRow(path, name, bytes.size, sha, null, "Kept unchanged")
                )
            }
        }
        rows.sortBy { it.path }

        // The game folder is the directory that holds "save", never the save folder itself.
        val segments = saveDir.split('/').filter { it.isNotEmpty() }
        val title = when {
            segments.isEmpty() -> rootLabel
            segments.last().equals("save", ignoreCase = true) && segments.size >= 2 -> segments[segments.size - 2]
            else -> segments.last()
        }
        val konami = konamiPath(saveDir)
        return Pes13Layout(rootLabel, title, saveDir, konami, rows, saves, originals)
    }

    /** The path up to and including a directory named KONAMI in any letter case, or "". */
    fun konamiPath(saveDir: String): String {
        val parts = saveDir.split('/')
        for (i in parts.indices) {
            if (parts[i].equals("KONAMI", ignoreCase = true)) {
                return parts.subList(0, i + 1).joinToString("/")
            }
        }
        return ""
    }

    private fun normalise(path: String): String =
        path.replace('\\', '/').trimStart('/').removePrefix("./")
}

/** One undoable change, enough to put the value back exactly. */
data class Pes13Undo(
    val label: String,
    val path: String,
    val field: Field,
    val index: Int,
    val oldValue: Long
) {
    enum class Field { ABILITY, MONEY, CLUB, GP }
}

/** One ability change of a batch, validated before any edit is applied. */
data class Pes13AbilityOp(val path: String, val index: Int, val value: Int)

/** One club value change of a batch, validated before any edit is applied. */
data class Pes13ClubOp(val path: String, val stored: Long)

/** One GP Points change of a batch, validated before any edit is applied. */
data class Pes13GpOp(val path: String, val value: Long)

/** A copy of the applied edits and the undo stack, enough to roll back a failed batch. */
class Pes13SessionState(
    val applied: Map<String, Pes13Edits>,
    val undo: List<Pes13Undo>
)

/** The outcome of checking the exported folder against the working copy. */
class Pes13ExportResult(
    val ok: Boolean,
    val issues: List<String>,
    val files: Int,
    val changedFiles: Int,
    val bytes: Long,
    val folderSha256: String,
    val detail: String
)

/**
 * The editing session over one PES 2013 save folder.
 *
 * The imported bytes are kept untouched in [layout] and are never written back to the source
 * folder. Every edit lives in [applied] and is written into a fresh working copy only when
 * [workingFiles] is called, so an edit is always all-or-nothing.
 */
class Pes13Session(val layout: Pes13Layout) {

    val applied = LinkedHashMap<String, Pes13Edits>()
    private val undoStack = ArrayList<Pes13Undo>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val undoDepth: Int get() = undoStack.size

    /** True only when [path] itself has an undo step. Never answered by another file's step. */
    fun canUndoFor(path: String): Boolean = undoStack.any { it.path == path }

    fun undoSteps(): List<Pes13Undo> = undoStack.toList()

    /** Immutable copy of the applied edits and the undo stack. */
    fun snapshot(): Pes13SessionState = Pes13SessionState(LinkedHashMap(applied), undoStack.toList())

    /** Puts a snapshot back exactly. Used to roll back a failed multi-career operation. */
    fun restore(snapshot: Pes13SessionState) {
        applied.clear()
        applied.putAll(snapshot.applied)
        undoStack.clear()
        undoStack.addAll(snapshot.undo)
    }

    /** Restores a committed record that was already validated by the session store. */
    fun restoreState(edits: Map<String, Pes13Edits>, undo: List<Pes13Undo>) {
        applied.clear()
        for ((path, edit) in edits) if (!edit.isEmpty) applied[path] = edit
        undoStack.clear()
        undoStack.addAll(undo)
    }

    val hasChanges: Boolean get() = applied.values.any { !it.isEmpty }

    val changedValueCount: Int
        get() = applied.values.sumOf {
            it.abilities.size + it.money.size + (if (it.clubValue != null) 1 else 0) +
                (if (it.gp != null) 1 else 0)
        }

    fun editsFor(path: String): Pes13Edits = applied[path] ?: Pes13Edits()

    fun save(path: String): Pes13Save? = layout.saves[path]

    // ---------------------------------------------------------------- editing

    fun setAbility(path: String, index: Int, value: Int): String? {
        val save = layout.saves[path] ?: return "That file is not an editable PES 2013 save."
        if (save.abilityBlock == null) return "This save has no verified player ability block."
        val ability = Pes13Attributes.all.getOrNull(index) ?: return "Unknown ability index $index."
        if (value !in Pes13Attributes.MIN_VALUE..Pes13Attributes.MAX_VALUE) {
            return "${ability.name} must be ${Pes13Attributes.MIN_VALUE} to ${Pes13Attributes.MAX_VALUE}."
        }
        // The value before this edit: an earlier edit if there was one, otherwise the file.
        val current = editsFor(path)
        val old = current.abilities[index] ?: save.abilityValue(index) ?: return "Unknown ability index $index."
        if (old == value) return null
        applied[path] = current.withAbility(index, value)
        undoStack.add(Pes13Undo(ability.name, path, Pes13Undo.Field.ABILITY, index, old.toLong()))
        return null
    }

    fun setMoney(path: String, record: Int, gameValue: Long): String? {
        val save = layout.saves[path] ?: return "That file is not an editable PES 2013 save."
        val table = save.moneyTable ?: return "This save has no recognised Master League money table."
        if (record !in 0 until table.count) return "Money record must be 0 to ${table.count - 1}."
        if (!table.isAcceptable(gameValue)) {
            return "The value must be 0 to ${Pes13MoneyTable.MAX_GAME_VALUE}."
        }
        val stored = gameValue * Pes13Format.MONEY_SCALE
        val current = editsFor(path)
        val old = current.money[record] ?: table.stored[record]
        if (old == stored) return null
        applied[path] = current.withMoney(record, stored)
        undoStack.add(Pes13Undo("Money record $record", path, Pes13Undo.Field.MONEY, record, old))
        return null
    }

    fun setClubValue(path: String, stored: Long): String? {
        val save = layout.saves[path] ?: return "That file is not an editable PES 2013 save."
        val original = save.clubValue ?: return "This save has no recognised club value word."
        if (stored < 0 || stored > Pes13Save.MAX_CLUB_VALUE) {
            return "The club value must be 0 to ${Pes13Save.MAX_CLUB_VALUE}."
        }
        val current = editsFor(path)
        val old = current.clubValue ?: original
        if (old == stored) return null
        applied[path] = current.withClubValue(stored)
        undoStack.add(Pes13Undo("Club value", path, Pes13Undo.Field.CLUB, 0, old))
        return null
    }

    fun setGp(path: String, value: Long): String? {
        val save = layout.saves[path] ?: return "That file is not an editable PES 2013 save."
        val original = save.gp ?: return "This save has no recognised GP value word."
        if (save.kind != Pes13Kind.MASTER_LEAGUE && save.kind != Pes13Kind.BECOME_A_LEGEND) {
            return "GP can be edited in Master League and Become a Legend saves only."
        }
        if (value < 0 || value > Pes13Format.MAX_GP) {
            return "GP must be 0 to ${Pes13Format.MAX_GP}."
        }
        val current = editsFor(path)
        val old = current.gp ?: original
        if (old == value) return null
        applied[path] = current.withGp(value)
        undoStack.add(Pes13Undo("GP Points", path, Pes13Undo.Field.GP, 0, old))
        return null
    }

    /**
     * Applies a batch of ability, club value and GP edits as one step.
     *
     * Every operation is validated first, then applied to a captured snapshot. If anything still
     * fails, the snapshot is restored, so no partial batch is ever left in [applied].
     */
    fun applyBatch(
        abilityOps: List<Pes13AbilityOp>,
        clubOps: List<Pes13ClubOp>,
        gpOps: List<Pes13GpOp> = emptyList()
    ): String? {
        for (op in abilityOps) {
            val save = layout.saves[op.path] ?: return "That file is not an editable PES 2013 save."
            if (save.kind != Pes13Kind.BECOME_A_LEGEND || save.abilityBlock == null) {
                return "This save has no verified player ability block."
            }
            if (op.index !in Pes13Attributes.all.indices) return "Unknown ability index ${op.index}."
            if (save.abilityValue(op.index) == null) return "Unknown ability index ${op.index}."
            if (op.value !in Pes13Attributes.MIN_VALUE..Pes13Attributes.MAX_VALUE) {
                return "${Pes13Attributes.all[op.index].name} must be ${Pes13Attributes.MIN_VALUE} to ${Pes13Attributes.MAX_VALUE}."
            }
        }
        for (op in clubOps) {
            val save = layout.saves[op.path] ?: return "That file is not an editable PES 2013 save."
            if (save.kind != Pes13Kind.MASTER_LEAGUE || save.clubValue == null) {
                return "This save has no recognised Master League club value."
            }
            if (op.stored < 0 || op.stored > Pes13Save.MAX_CLUB_VALUE) {
                return "The club value must be 0 to ${Pes13Save.MAX_CLUB_VALUE}."
            }
        }
        for (op in gpOps) {
            val save = layout.saves[op.path] ?: return "That file is not an editable PES 2013 save."
            if ((save.kind != Pes13Kind.MASTER_LEAGUE && save.kind != Pes13Kind.BECOME_A_LEGEND) || save.gp == null) {
                return "This save has no recognised GP value word."
            }
            if (op.value < 0 || op.value > Pes13Format.MAX_GP) {
                return "GP must be 0 to ${Pes13Format.MAX_GP}."
            }
        }
        val before = snapshot()
        for (op in abilityOps) {
            val issue = setAbility(op.path, op.index, op.value)
            if (issue != null) {
                restore(before)
                return issue
            }
        }
        for (op in clubOps) {
            val issue = setClubValue(op.path, op.stored)
            if (issue != null) {
                restore(before)
                return issue
            }
        }
        for (op in gpOps) {
            val issue = setGp(op.path, op.value)
            if (issue != null) {
                restore(before)
                return issue
            }
        }
        return null
    }

    /**
     * True when [undo] can be replayed from [edits] back to the untouched original files.
     * A restored undo stack is used only when this holds.
     */
    fun undoHistoryMatches(edits: Map<String, Pes13Edits>, undo: List<Pes13Undo>): Boolean {
        val sim = LinkedHashMap<String, Pes13Edits>()
        for ((path, edit) in edits) if (!edit.isEmpty) sim[path] = edit
        for (step in undo.asReversed()) {
            val save = layout.saves[step.path] ?: return false
            val cur = sim[step.path] ?: Pes13Edits()
            val next = when (step.field) {
                Pes13Undo.Field.ABILITY -> {
                    if (step.index !in Pes13Attributes.all.indices) return false
                    if (step.oldValue !in Pes13Attributes.MIN_VALUE.toLong()..Pes13Attributes.MAX_VALUE.toLong()) return false
                    val original = save.abilityValue(step.index)?.toLong() ?: return false
                    val abilities = cur.abilities.toMutableMap()
                    if (original == step.oldValue) abilities.remove(step.index)
                    else abilities[step.index] = step.oldValue.toInt()
                    cur.copy(abilities = abilities)
                }
                Pes13Undo.Field.MONEY -> {
                    val table = save.moneyTable ?: return false
                    if (step.index !in 0 until table.count) return false
                    if (step.oldValue < 0) return false
                    val original = table.stored[step.index]
                    val money = cur.money.toMutableMap()
                    if (original == step.oldValue) money.remove(step.index)
                    else money[step.index] = step.oldValue
                    cur.copy(money = money)
                }
                Pes13Undo.Field.CLUB -> {
                    val original = save.clubValue ?: return false
                    if (step.oldValue < 0 || step.oldValue > Pes13Save.MAX_CLUB_VALUE) return false
                    cur.copy(clubValue = if (original == step.oldValue) null else step.oldValue)
                }
                Pes13Undo.Field.GP -> {
                    val original = save.gp ?: return false
                    if (step.oldValue < 0 || step.oldValue > Pes13Format.MAX_GP) return false
                    cur.copy(gp = if (original == step.oldValue) null else step.oldValue)
                }
            }
            if (next.isEmpty) sim.remove(step.path) else sim[step.path] = next
        }
        return sim.isEmpty()
    }

    fun undoLast(): String? {
        val step = undoStack.removeLastOrNull() ?: return null
        applyUndo(step)
        return step.label
    }

    /** Undoes the latest change of one file only. Other files keep their undo steps. */
    fun undoLastFor(path: String): String? {
        val index = undoStack.indexOfLast { it.path == path }
        if (index < 0) return null
        val step = undoStack.removeAt(index)
        applyUndo(step)
        return step.label
    }

    /** Drops every applied edit and undo step of one file only. Other files are kept. */
    fun revert(path: String) {
        applied.remove(path)
        undoStack.removeAll { it.path == path }
    }

    private fun applyUndo(step: Pes13Undo) {
        val current = editsFor(step.path)
        val next = when (step.field) {
            Pes13Undo.Field.ABILITY -> {
                val abilities = current.abilities.toMutableMap()
                val original = layout.saves[step.path]?.abilityValue(step.index)?.toLong()
                if (original == step.oldValue) abilities.remove(step.index)
                else abilities[step.index] = step.oldValue.toInt()
                current.copy(abilities = abilities)
            }
            Pes13Undo.Field.MONEY -> {
                val money = current.money.toMutableMap()
                val original = layout.saves[step.path]?.moneyTable?.stored?.getOrNull(step.index)
                if (original == step.oldValue) money.remove(step.index) else money[step.index] = step.oldValue
                current.copy(money = money)
            }
            Pes13Undo.Field.CLUB -> {
                val original = layout.saves[step.path]?.clubValue
                current.copy(clubValue = if (original == step.oldValue) null else step.oldValue)
            }
            Pes13Undo.Field.GP -> {
                val original = layout.saves[step.path]?.gp
                current.copy(gp = if (original == step.oldValue) null else step.oldValue)
            }
        }
        if (next.isEmpty) applied.remove(step.path) else applied[step.path] = next
    }

    fun revertAll() {
        applied.clear()
        undoStack.clear()
    }

    /** True when a field currently carries an edited value. */
    fun isEdited(path: String, abilityIndex: Int): Boolean =
        editsFor(path).abilities.containsKey(abilityIndex)

    fun isMoneyEdited(path: String, record: Int): Boolean =
        editsFor(path).money.containsKey(record)

    fun isClubEdited(path: String): Boolean = editsFor(path).clubValue != null

    fun isGpEdited(path: String): Boolean = editsFor(path).gp != null

    // ------------------------------------------------------------------ export

    /** The complete folder to export: every file, with the edited saves sealed. */
    fun workingFiles(): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        for ((path, bytes) in layout.originals) {
            val edit = applied[path]
            val save = layout.saves[path]
            out[path] = if (edit != null && !edit.isEmpty && save != null) {
                save.buildPayload(edit)
            } else {
                bytes
            }
        }
        return out
    }

    /**
     * Checks the folder that was written against the working copy: same paths, same bytes, and
     * every edited value reads back from the written file.
     */
    fun verifyExport(readBack: Map<String, ByteArray>): Pes13ExportResult {
        val working = workingFiles()
        val issues = ArrayList<String>()
        val missing = working.keys - readBack.keys
        val extra = readBack.keys - working.keys
        if (missing.isNotEmpty()) issues.add("${missing.size} file(s) are missing from the export: ${missing.take(3).joinToString(", ")}.")
        if (extra.isNotEmpty()) issues.add("${extra.size} unexpected file(s) appeared in the export: ${extra.take(3).joinToString(", ")}.")
        var changed = 0
        for ((path, bytes) in working) {
            val written = readBack[path] ?: continue
            if (!written.contentEquals(bytes)) {
                issues.add("$path does not match the working copy after writing.")
                continue
            }
            val original = layout.originals[path]
            if (original != null && !original.contentEquals(written)) changed++
        }
        for ((path, edit) in applied) {
            if (edit.isEmpty) continue
            val save = layout.saves[path] ?: continue
            val written = readBack[path] ?: continue
            val check = save.verifyExport(written, edit)
            if (!check.ok) issues.addAll(check.issues)
        }
        val total = working.values.sumOf { it.size.toLong() }
        return Pes13ExportResult(
            ok = issues.isEmpty(),
            issues = issues,
            files = working.size,
            changedFiles = changed,
            bytes = total,
            folderSha256 = folderHash(working),
            detail = "${working.size} file(s), $total bytes, $changed changed"
        )
    }

    /**
     * Checks a folder that was imported again after an export.
     *
     * The re-imported folder is compared by its paths relative to the imported root, so a folder
     * that was written inside a named export folder is judged on the same keys as the original.
     */
    fun verifyReimport(reimported: Pes13Layout): List<String> {
        val issues = ArrayList<String>()
        val missing = layout.originals.keys - reimported.originals.keys
        if (missing.isNotEmpty()) {
            issues.add("${missing.size} file(s) are missing after the export: ${missing.take(3).joinToString(", ")}.")
        }
        for ((path, edit) in applied) {
            if (edit.isEmpty) continue
            val save = reimported.saves[path]
            if (save == null) {
                issues.add("$path was not recognised after the export.")
                continue
            }
            for ((index, value) in edit.abilities) {
                val got = save.abilityValue(index)
                if (got != value) {
                    issues.add("${Pes13Attributes.all.getOrNull(index)?.name ?: "ability $index"} reads $got, expected $value.")
                }
            }
            for ((record, stored) in edit.money) {
                val got = save.moneyTable?.stored?.getOrNull(record)
                if (got != stored) issues.add("Money record $record reads $got, expected $stored.")
            }
            edit.clubValue?.let { expected ->
                if (save.clubValue != expected) issues.add("The club value reads ${save.clubValue}, expected $expected.")
            }
            edit.gp?.let { expected ->
                if (save.gp != expected) issues.add("The GP value reads ${save.gp}, expected $expected.")
            }
        }
        val unknown = reimported.originals.keys - layout.originals.keys
        if (unknown.isNotEmpty()) issues.add("The imported folder holds ${unknown.size} file(s) the original did not.")
        return issues
    }

    companion object {
        /** One hash over the folder: paths and bytes, in path order, streamed into SHA-256. */
        fun folderHash(files: Map<String, ByteArray>): String {
            val digest = MessageDigest.getInstance("SHA-256")
            for (path in files.keys.sorted()) {
                digest.update(path.toByteArray(Charsets.UTF_8))
                digest.update(0)
                digest.update(files.getValue(path))
                digest.update(0)
            }
            return Hashing.hex(digest.digest())
        }
    }
}

/**
 * A plain directory, used for automated tests and for reading a folder the user picked when the
 * app has direct file access. The Android folder picker is handled by [SafFolder].
 */
class LocalFolder(private val root: File, override val label: String = root.name) :
    Pes13FolderReader, Pes13FolderWriter {

    override fun readAll(subPath: String): List<Pes13TreeFile> {
        val out = ArrayList<Pes13TreeFile>()
        fun walk(dir: File, prefix: String, depth: Int) {
            if (depth > 8) return
            val children = dir.listFiles() ?: return
            for (child in children.sortedBy { it.name }) {
                if (child.isDirectory) {
                    walk(child, if (prefix.isEmpty()) child.name else "$prefix/${child.name}", depth + 1)
                } else if (child.isFile) {
                    val name = child.name
                    val size = child.length()
                    if (size > Pes13Detect.MAX_FILE_BYTES) {
                        throw Pes13Exception("$name is larger than 64 MB, which no PES 2013 save is.")
                    }
                    val bytes = try {
                        child.inputStream().use { Pes13FolderIo.readBounded(it, name, size) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Pes13Exception) {
                        throw e
                    } catch (e: Exception) {
                        throw Pes13Exception("Could not read $name: ${e.message ?: e.javaClass.simpleName}")
                    }
                    out.add(
                        Pes13TreeFile(
                            if (prefix.isEmpty()) child.name else "$prefix/${child.name}",
                            bytes
                        )
                    )
                }
            }
        }
        val start = if (subPath.isEmpty()) root else File(root, subPath)
        if (!start.isDirectory) return emptyList()
        walk(start, subPath, 0)
        return out
    }

    override fun writeAll(files: Map<String, ByteArray>) {
        for ((path, bytes) in files) {
            val target = File(root, path)
            target.parentFile?.mkdirs()
            val tmp = File(target.absolutePath + ".tmp")
            tmp.outputStream().use { stream ->
                stream.write(bytes)
                stream.flush()
                stream.fd.sync()
            }
            if (target.exists() && !target.delete()) {
                throw Pes13Exception("Could not replace ${target.name}.")
            }
            if (!tmp.renameTo(target)) throw Pes13Exception("Could not write ${target.name}.")
        }
    }
}

/** Bounded file reads, so one oversized file cannot allocate an unbounded buffer. */
internal object Pes13FolderIo {
    const val MAX_FILE_BYTES = Pes13Detect.MAX_FILE_BYTES

    fun readBounded(input: InputStream, name: String, expectedSize: Long? = null): ByteArray {
        if (expectedSize != null && expectedSize > MAX_FILE_BYTES) {
            throw Pes13Exception("$name is larger than 64 MB, which no PES 2013 save is.")
        }
        if (expectedSize != null && expectedSize >= 0L && expectedSize <= Int.MAX_VALUE) {
            val size = expectedSize.toInt()
            val out = ByteArray(size)
            var pos = 0
            while (pos < size) {
                checkCancelled()
                val n = input.read(out, pos, size - pos)
                if (n < 0) {
                    throw Pes13Exception("$name ended early: read $pos of $size bytes.")
                }
                pos += n
            }
            if (input.read() != -1) {
                throw Pes13Exception("$name grew while it was being read.")
            }
            return out
        }
        val out = ByteArrayOutputStream(64 * 1024)
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            checkCancelled()
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > MAX_FILE_BYTES) {
                throw Pes13Exception("$name is larger than 64 MB, which no PES 2013 save is.")
            }
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun checkCancelled() {
        if (Thread.currentThread().isInterrupted) {
            throw CancellationException("The folder import was cancelled.")
        }
    }
}
