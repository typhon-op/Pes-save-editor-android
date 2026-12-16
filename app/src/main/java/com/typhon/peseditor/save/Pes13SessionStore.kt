package com.typhon.peseditor.save

import com.typhon.peseditor.core.Hashing
import com.typhon.peseditor.pes13.Pes13Attributes
import com.typhon.peseditor.pes13.Pes13Detect
import com.typhon.peseditor.pes13.Pes13Edits
import com.typhon.peseditor.pes13.Pes13Exception
import com.typhon.peseditor.pes13.Pes13Format
import com.typhon.peseditor.pes13.Pes13Layout
import com.typhon.peseditor.pes13.Pes13MoneyTable
import com.typhon.peseditor.pes13.Pes13Save
import com.typhon.peseditor.pes13.Pes13Session
import com.typhon.peseditor.pes13.Pes13TreeFile
import com.typhon.peseditor.pes13.Pes13Undo
import java.io.File
import java.security.MessageDigest

/** Health of the immutable original folder copy kept for one folder hash. */
enum class BackupStatus { OK, MISSING, DAMAGED }

/** One rebuilt working file inside a committed generation. */
data class Pes13WorkingRef(
    val path: String,
    val file: String,
    val size: Long,
    val sha256: String
)

/** The authoritative PES 2013 commit record. Everything here belongs to one generation. */
data class Pes13Record(
    val generation: Long,
    val folderHash: String,
    val sourceLabel: String,
    val updatedAt: Long,
    val selection: List<String>,
    val activePath: String?,
    val edits: Map<String, Pes13Edits>,
    val working: List<Pes13WorkingRef>,
    val undo: List<Pes13Undo>
)

/** Drafts, selection and active career. Never an applied edit. */
data class Pes13UiState(
    val generation: Long,
    val folderHash: String,
    val selection: List<String>,
    val activePath: String?,
    val abilityDrafts: Map<String, Map<Int, String>>,
    val clubDrafts: Map<String, String>,
    val gpDrafts: Map<String, String> = emptyMap()
)

/**
 * Persistent storage for one PES 2013 folder session.
 *
 * Files:
 *
 * ```
 * backups/<folderHash>/...                 immutable copy of every original file
 * session13/CURRENT                        authoritative commit record (generation + edits)
 * session13/CURRENT.previous               previous committed record, kept for recovery
 * session13/STATE                          drafts, selection and active career
 * session13/STATE.previous                 the STATE before the last change
 * session13/generations/<n>/payload-<i>.bin  rebuilt working files of generation <n>
 * session13/generations/<n>/generation.json  metadata of generation <n>
 * ```
 *
 * A generation is rebuilt from the verified originals, verified with [Pes13Save.verifyExport],
 * written, read back and synced before CURRENT names it. CURRENT is replaced through an atomic
 * rename and the old CURRENT is kept as CURRENT.previous. Loading never scans orphan
 * generations: it reads CURRENT, or CURRENT.previous when CURRENT is not valid. Recovery files
 * are never deleted by a failed load or commit.
 */
class Pes13SessionStore(
    root: File,
    private val backupRoot: File = File(root, "backups"),
    private val sync: FileSyncEngine = FileSync
) {

    private val dir = File(root, "session13").apply { mkdirs() }
    private val generationsDir = File(dir, "generations").apply { mkdirs() }
    private val current = File(dir, "CURRENT")
    private val previous = File(dir, "CURRENT.previous")
    private val stateFile = File(dir, "STATE")
    private val statePrevious = File(dir, "STATE.previous")

    sealed interface Load {
        data class Ok(
            val record: Pes13Record,
            val previousGeneration: Boolean = false,
            val undoReset: Boolean = false,
            val undoResetReason: String? = null
        ) : Load {
            val generation: Long get() = record.generation
        }

        data object Empty : Load
        data class Rejected(val reason: String) : Load
    }

    sealed interface Outcome {
        data class Committed(val generation: Long, val directorySynced: Boolean) : Outcome
        data class Unconfirmed(val generation: Long, val cause: String) : Outcome
    }

    private class Commit(val generation: Long, val record: Pes13Record)

    private class Validation(val problem: String?, val undoReset: Boolean = false)

    // ------------------------------------------------------------------ backup

    fun backupFolder(folderHash: String): File = File(backupRoot, folderHash)

    /** Recalculates the folder hash of the private backup. `.verified` is not trusted. */
    fun verifyBackup(folderHash: String): BackupStatus {
        if (!isSha256(folderHash)) return BackupStatus.DAMAGED
        val folder = File(backupRoot, folderHash)
        if (!folder.isDirectory) return BackupStatus.MISSING
        val files = listTreeFiles(folder) ?: return BackupStatus.DAMAGED
        if (files.isEmpty()) return BackupStatus.DAMAGED
        return if (folderHashOnDisk(files) == folderHash) BackupStatus.OK else BackupStatus.DAMAGED
    }

    /** Verified original files of the backup, or null when the backup is missing or damaged. */
    fun readBackupFiles(folderHash: String): Map<String, ByteArray>? {
        if (verifyBackup(folderHash) != BackupStatus.OK) return null
        return readTree(File(backupRoot, folderHash))
    }

    /**
     * Stores the imported folder once and returns its hash. An existing, valid backup is reused
     * and never changed. A damaged backup is reported and left untouched.
     */
    fun ensureBackup(layout: Pes13Layout): String {
        val id = Pes13Session.folderHash(layout.originals)
        when (verifyBackup(id)) {
            BackupStatus.OK -> {
                markReadOnly(File(backupRoot, id))
                return id
            }
            BackupStatus.DAMAGED -> throw Pes13Exception(
                "The private backup of this folder is damaged. It was kept untouched. " +
                    "Free space in the app storage before you import the folder again."
            )
            BackupStatus.MISSING -> Unit
        }
        backupRoot.mkdirs()
        val tmp = File(backupRoot, ".$id.tmp-${System.nanoTime()}")
        try {
            for ((path, bytes) in layout.originals) {
                val file = File(tmp, path)
                file.parentFile?.mkdirs()
                sync.writeDurable(file, bytes)
                if (runCatching { fileSha256(file) }.getOrNull() != Hashing.sha256(bytes)) {
                    throw Pes13Exception("The backup of $path could not be verified. Nothing was changed.")
                }
            }
            val onDisk = listTreeFiles(tmp)
                ?: throw Pes13Exception("The private backup could not be read back. Nothing was changed.")
            if (folderHashOnDisk(onDisk) != id) {
                throw Pes13Exception("The private backup did not verify. Nothing was changed.")
            }
            val target = File(backupRoot, id)
            if (target.exists()) {
                when (verifyBackup(id)) {
                    BackupStatus.OK -> {
                        tmp.deleteRecursively()
                        markReadOnly(target)
                        return id
                    }
                    else -> throw Pes13Exception(
                        "The private backup of this folder is damaged. It was kept untouched."
                    )
                }
            }
            if (!tmp.renameTo(target)) {
                if (verifyBackup(id) == BackupStatus.OK) {
                    tmp.deleteRecursively()
                    markReadOnly(target)
                    return id
                }
                throw Pes13Exception("The private backup could not be stored. Nothing was changed.")
            }
            runCatching { sync.syncDirectory(backupRoot) }
            File(target, ".verified").writeText(id)
            markReadOnly(target)
            return id
        } catch (e: Exception) {
            runCatching { tmp.deleteRecursively() }
            throw e
        }
    }

    private fun markReadOnly(folder: File) {
        runCatching {
            folder.walkBottomUp().filter { it.isFile }.forEach { it.setReadOnly() }
        }
    }

    // ------------------------------------------------------------ generations

    @Synchronized
    fun nextGeneration(): Long {
        var highest = 0L
        for (file in listOf(current, previous)) {
            readCommit(file)?.let { if (it.generation > highest) highest = it.generation }
        }
        generationsDir.listFiles()?.forEach { entry ->
            entry.name.toLongOrNull()?.let { if (it > highest) highest = it }
        }
        return highest + 1
    }

    /**
     * Rebuilds every edited payload from the verified originals, validates it, writes a new
     * generation and publishes one commit record.
     *
     * Throws [SaveException] before CURRENT changes when anything fails, so the previous commit
     * stays authoritative. Returns [Outcome.Unconfirmed] only when CURRENT was replaced but the
     * session directory sync failed.
     */
    fun commit(
        generation: Long,
        folderHash: String,
        sourceLabel: String,
        selection: List<String>,
        activePath: String?,
        edits: Map<String, Pes13Edits>,
        undo: List<Pes13Undo>,
        updatedAt: Long = System.currentTimeMillis()
    ): Outcome {
        require(generation > 0) { "generation must be positive" }
        require(isSha256(folderHash)) { "folder hash is not valid" }
        val committed = HashSet<Long>()
        readCommit(current)?.let { committed.add(it.generation) }
        readCommit(previous)?.let { committed.add(it.generation) }
        if (generation in committed) {
            throw SaveException("Generation $generation is already committed. Nothing was committed.")
        }
        if (verifyBackup(folderHash) != BackupStatus.OK) {
            throw SaveException(
                "The stored original folder is missing or damaged. Nothing was committed. " +
                    "The recovery files were kept."
            )
        }
        val originals = readBackupFiles(folderHash)
            ?: throw SaveException("The stored original folder could not be read. Nothing was committed.")
        val layout = try {
            Pes13Detect.detect(originals.map { (path, bytes) -> Pes13TreeFile(path, bytes) }, sourceLabel)
        } catch (e: Pes13Exception) {
            throw SaveException("The stored original folder is no longer a PES 2013 folder: ${e.message} Nothing was committed.")
        }

        val cleanEdits = LinkedHashMap<String, Pes13Edits>()
        for (path in edits.keys.sorted()) {
            val edit = edits.getValue(path)
            if (edit.isEmpty) continue
            val problem = editProblem(layout, path, edit)
            if (problem != null) throw SaveException("$problem Nothing was committed.")
            cleanEdits[path] = edit
        }
        for (path in selection) {
            if (!layout.saves.containsKey(path)) {
                throw SaveException("The session names a career that is not in the folder ($path). Nothing was committed.")
            }
        }
        if (activePath != null && !layout.saves.containsKey(activePath)) {
            throw SaveException("The session names an active career that is not in the folder ($activePath). Nothing was committed.")
        }
        if (undo.isNotEmpty()) {
            val session = Pes13Session(layout)
            if (!session.undoHistoryMatches(cleanEdits, undo)) {
                throw SaveException("The undo history does not match the applied edits. Nothing was committed.")
            }
        }

        val genDir = File(generationsDir, generation.toString())
        if (genDir.exists()) genDir.deleteRecursively()
        genDir.mkdirs()

        val working = ArrayList<Pes13WorkingRef>()
        for ((index, path) in cleanEdits.keys.withIndex()) {
            val edit = cleanEdits.getValue(path)
            val save = layout.saves.getValue(path)
            val payload = save.buildPayload(edit)
            val check = save.verifyExport(payload, edit)
            if (!check.ok) {
                throw SaveException(
                    "The rebuilt payload for $path did not verify: ${check.issues.joinToString("; ")}. " +
                        "Nothing was committed."
                )
            }
            val fileName = "payload-$index.bin"
            val hash = Hashing.sha256(payload)
            writeDurableVerified(genDir, fileName, payload, hash)
            working.add(Pes13WorkingRef(path, fileName, payload.size.toLong(), hash))
        }
        writeGenerationMetadata(genDir, generation, folderHash, working)

        val record = Pes13Record(
            generation = generation,
            folderHash = folderHash,
            sourceLabel = sourceLabel,
            updatedAt = updatedAt,
            selection = selection.distinct(),
            activePath = activePath,
            edits = cleanEdits,
            working = working,
            undo = undo.toList()
        )
        return publishRecord(generation, record)
    }

    private fun writeDurableVerified(dir: File, name: String, bytes: ByteArray, sha256: String) {
        val tmp = File(dir, "$name.tmp")
        try {
            sync.writeDurable(tmp, bytes)
        } catch (e: Exception) {
            throw SaveException("The working file $name could not be written. Nothing was committed.", e)
        }
        val read = runCatching { tmp.readBytes() }.getOrNull()
        if (read == null || read.size != bytes.size || Hashing.sha256(read) != sha256) {
            tmp.delete()
            throw SaveException("The working file $name did not read back. Nothing was committed.")
        }
        try {
            sync.replace(tmp, File(dir, name))
        } catch (e: Exception) {
            tmp.delete()
            throw SaveException("The working file $name could not be stored. Nothing was committed.", e)
        }
        try {
            sync.syncDirectory(dir)
        } catch (e: SyncFailureException) {
            throw SaveException("The working file $name could not be made durable. Nothing was committed.", e)
        }
    }

    private fun writeGenerationMetadata(
        dir: File,
        generation: Long,
        folderHash: String,
        working: List<Pes13WorkingRef>
    ) {
        val text = buildString {
            append("{\"schema\":1")
            append(",\"generation\":").append(generation)
            append(",\"folderHash\":\"").append(folderHash).append('"')
            append(",\"payloadCount\":").append(working.size)
            for ((i, w) in working.withIndex()) {
                val p = "payload.$i."
                append(",\"${p}path\":\"").append(esc(w.path)).append('"')
                append(",\"${p}file\":\"").append(esc(w.file)).append('"')
                append(",\"${p}size\":").append(w.size)
                append(",\"${p}sha256\":\"").append(esc(w.sha256)).append('"')
            }
            append('}')
        }
        val bytes = text.toByteArray(Charsets.UTF_8)
        val tmp = File(dir, "generation.json.tmp")
        try {
            sync.writeDurable(tmp, bytes)
        } catch (e: Exception) {
            throw SaveException("The generation metadata could not be written. Nothing was committed.", e)
        }
        val read = runCatching { tmp.readText() }.getOrNull()
        if (read != text) {
            tmp.delete()
            throw SaveException("The generation metadata did not read back. Nothing was committed.")
        }
        try {
            sync.replace(tmp, File(dir, "generation.json"))
        } catch (e: Exception) {
            tmp.delete()
            throw SaveException("The generation metadata could not be stored. Nothing was committed.", e)
        }
        try {
            sync.syncDirectory(dir)
        } catch (e: SyncFailureException) {
            throw SaveException("The generation metadata could not be made durable. Nothing was committed.", e)
        }
    }

    private fun publishRecord(generation: Long, record: Pes13Record): Outcome {
        val tmp = File(dir, "CURRENT.$generation.tmp")
        try {
            sync.writeDurable(tmp, encodeRecord(record).toByteArray(Charsets.UTF_8))
        } catch (e: Exception) {
            throw SaveException("The commit record could not be written. Nothing was committed.", e)
        }
        val readBack = readCommit(tmp)
        if (readBack == null || readBack.generation != generation || readBack.record != record) {
            tmp.delete()
            throw SaveException("The new commit record did not read back. Nothing was committed.")
        }
        if (current.isFile) {
            val oldText = runCatching { current.readText() }.getOrNull()
            if (oldText != null && readCommit(current) != null) {
                val previousTmp = File(dir, "CURRENT.previous.tmp")
                try {
                    sync.writeDurable(previousTmp, oldText.toByteArray(Charsets.UTF_8))
                } catch (e: Exception) {
                    throw SaveException("The previous commit record could not be kept. Nothing was committed.", e)
                }
                if (readCommit(previousTmp) == null) {
                    previousTmp.delete()
                    throw SaveException("The previous commit record did not read back. Nothing was committed.")
                }
                sync.replace(previousTmp, previous)
            }
        }
        try {
            sync.replace(tmp, current)
        } catch (e: Exception) {
            tmp.delete()
            throw SaveException("The session could not be committed. The previous session was kept.", e)
        }
        val after = readCommit(current)
        if (after == null || after.generation != generation) {
            return Outcome.Unconfirmed(
                generation,
                "The commit record did not read back after it was replaced."
            )
        }
        try {
            sync.syncDirectory(dir)
        } catch (e: SyncFailureException) {
            return Outcome.Unconfirmed(
                generation,
                e.message ?: "The session directory could not be synchronized."
            )
        }
        cleanup(generation)
        return Outcome.Committed(generation, true)
    }

    /** Removes generations that neither CURRENT nor CURRENT.previous names. */
    private fun cleanup(currentGeneration: Long) {
        val keep = HashSet<Long>()
        keep.add(currentGeneration)
        readCommit(previous)?.let { keep.add(it.generation) }
        readCommit(current)?.let { keep.add(it.generation) }
        generationsDir.listFiles()?.forEach { entry ->
            val generation = entry.name.toLongOrNull() ?: return@forEach
            if (generation !in keep) runCatching { entry.deleteRecursively() }
        }
    }

    /**
     * Reads the last committed generation. CURRENT is used when it validates; otherwise
     * CURRENT.previous is tried. Nothing on disk is deleted when both are rejected.
     */
    fun load(): Load {
        if (!current.isFile && !previous.isFile) return Load.Empty
        val currentCommit = readCommit(current)
        val currentCheck = if (currentCommit == null) {
            Validation("The PES 2013 session record is damaged.")
        } else {
            validate(currentCommit)
        }
        if (currentCommit != null && currentCheck.problem == null) {
            return Load.Ok(
                record = if (currentCheck.undoReset) currentCommit.record.copy(undo = emptyList()) else currentCommit.record,
                previousGeneration = false,
                undoReset = currentCheck.undoReset,
                undoResetReason = if (currentCheck.undoReset) UNDO_RESET_REASON else null
            )
        }
        if (previous.isFile) {
            val previousCommit = readCommit(previous)
            if (previousCommit != null) {
                val previousCheck = validate(previousCommit)
                if (previousCheck.problem == null) {
                    return Load.Ok(
                        record = if (previousCheck.undoReset) previousCommit.record.copy(undo = emptyList()) else previousCommit.record,
                        previousGeneration = true,
                        undoReset = previousCheck.undoReset,
                        undoResetReason = if (previousCheck.undoReset) UNDO_RESET_REASON else null
                    )
                }
            }
        }
        return Load.Rejected(
            currentCheck.problem ?: "The previous PES 2013 session record is damaged. Recovery files were kept."
        )
    }

    private fun validate(commit: Commit): Validation {
        val record = commit.record
        if (!isSha256(record.folderHash)) return Validation("The session has no valid folder hash.")
        when (verifyBackup(record.folderHash)) {
            BackupStatus.MISSING -> return Validation(
                "The stored original folder is missing. The recovery files were kept."
            )
            BackupStatus.DAMAGED -> return Validation(
                "The stored original folder is damaged. The recovery files were kept."
            )
            BackupStatus.OK -> Unit
        }
        val originals = readBackupFiles(record.folderHash)
            ?: return Validation("The stored original folder could not be read.")
        val layout = try {
            Pes13Detect.detect(
                originals.map { (path, bytes) -> Pes13TreeFile(path, bytes) },
                record.sourceLabel
            )
        } catch (e: Pes13Exception) {
            return Validation("The stored original folder is not a PES 2013 folder: ${e.message}")
        }
        val genDir = File(generationsDir, commit.generation.toString())
        // The metadata file written with the generation must agree with the commit record.
        val meta = readFlat(File(genDir, "generation.json")) ?: return Validation(
            "The generation metadata is missing or damaged. The recovery files were kept."
        )
        if (meta["schema"] != "1" ||
            meta["generation"]?.toLongOrNull() != commit.generation ||
            meta["folderHash"] != record.folderHash ||
            meta["payloadCount"]?.toIntOrNull() != record.working.size
        ) {
            return Validation("The generation metadata does not match the commit record.")
        }
        for ((i, w) in record.working.withIndex()) {
            val p = "payload.$i."
            if (meta[p + "path"] != w.path || meta[p + "file"] != w.file ||
                meta[p + "size"]?.toLongOrNull() != w.size || meta[p + "sha256"] != w.sha256
            ) {
                return Validation("The generation metadata does not match its working files.")
            }
        }

        if (record.edits.size != record.working.size) {
            return Validation("The session working files do not match its applied edits.")
        }
        for (path in record.edits.keys) {
            if (!layout.saves.containsKey(path)) {
                return Validation("The session holds an edit for a file that is not in the folder ($path).")
            }
        }
        for (w in record.working) {
            val edit = record.edits[w.path] ?: return Validation(
                "A working file has no applied edit (${w.path})."
            )
            if (edit.isEmpty) return Validation("An applied edit is empty (${w.path}).")
            val problem = editProblem(layout, w.path, edit)
            if (problem != null) return Validation(problem)
            val save = layout.saves.getValue(w.path)
            if (w.file != "payload-${record.working.indexOf(w)}.bin") {
                return Validation("The working file name is not valid (${w.file}).")
            }
            val file = File(genDir, w.file)
            if (!file.isFile) return Validation(
                "The working copy of ${w.path} is missing. The recovery files were kept."
            )
            val bytes = runCatching { file.readBytes() }.getOrNull() ?: return Validation(
                "The working copy of ${w.path} is unreadable. The recovery files were kept."
            )
            if (bytes.size.toLong() != w.size) {
                return Validation("The working copy of ${w.path} has a different size.")
            }
            if (Hashing.sha256(bytes) != w.sha256) {
                return Validation("The working copy of ${w.path} is damaged.")
            }
            val check = save.verifyExport(bytes, edit)
            if (!check.ok) {
                return Validation(
                    "The working copy of ${w.path} did not verify: ${check.issues.joinToString("; ")}"
                )
            }
            val canonical = save.buildPayload(edit)
            if (!canonical.contentEquals(bytes)) {
                return Validation("The working copy of ${w.path} was not rebuilt from the original.")
            }
        }
        if (record.selection.any { !layout.saves.containsKey(it) }) {
            return Validation("The session selects a career that is not in the folder.")
        }
        if (record.activePath != null && !layout.saves.containsKey(record.activePath)) {
            return Validation("The session active career is not in the folder.")
        }
        if (record.undo.isNotEmpty()) {
            val session = Pes13Session(layout)
            if (!session.undoHistoryMatches(record.edits, record.undo)) {
                return Validation(null, undoReset = true)
            }
        }
        return Validation(null)
    }

    private fun editProblem(layout: Pes13Layout, path: String, edit: Pes13Edits): String? {
        val save = layout.saves[path] ?: return "That file is not an editable PES 2013 save ($path)."
        for ((index, value) in edit.abilities) {
            if (edit.abilities.isEmpty()) continue
            if (save.abilityBlock == null) return "The save $path has no verified ability block."
            if (index !in Pes13Attributes.all.indices) return "Unknown ability index $index in $path."
            if (save.abilityValue(index) == null) return "Unknown ability index $index in $path."
            if (value !in Pes13Attributes.MIN_VALUE..Pes13Attributes.MAX_VALUE) {
                return "The ability value $value in $path is out of range."
            }
        }
        for ((record, stored) in edit.money) {
            val table = save.moneyTable ?: return "The save $path has no recognised money table."
            if (record !in 0 until table.count) return "Money record $record in $path is out of range."
            if (stored < 0 || stored > Pes13MoneyTable.MAX_GAME_VALUE * 100L) {
                return "The money value in $path is out of range."
            }
        }
        edit.clubValue?.let { value ->
            if (save.clubValue == null) return "The save $path has no recognised club value."
            if (value < 0 || value > Pes13Save.MAX_CLUB_VALUE) {
                return "The club value in $path is out of range."
            }
        }
        edit.gp?.let { value ->
            if (save.gp == null) return "The save $path has no recognised GP value word."
            if (value < 0 || value > Pes13Format.MAX_GP) {
                return "The GP value in $path is out of range."
            }
        }
        return null
    }

    // ------------------------------------------------------------------- state

    /** Writes drafts, selection and active career for the committed generation. */
    fun saveState(state: Pes13UiState): Boolean {
        val commit = readCommit(current) ?: return false
        if (commit.generation != state.generation || commit.record.folderHash != state.folderHash) {
            return false
        }
        val text = encodeState(state)
        val tmp = File(dir, "STATE.tmp")
        return try {
            sync.writeDurable(tmp, text.toByteArray(Charsets.UTF_8))
            if (readStateFile(tmp) != normalize(state)) {
                tmp.delete()
                return false
            }
            if (stateFile.isFile && readStateFile(stateFile) != null) {
                val prevTmp = File(dir, "STATE.previous.tmp")
                sync.writeDurable(prevTmp, stateFile.readText().toByteArray(Charsets.UTF_8))
                sync.replace(prevTmp, statePrevious)
            }
            sync.replace(tmp, stateFile)
            runCatching { sync.syncDirectory(dir) }
            true
        } catch (e: Exception) {
            runCatching { tmp.delete() }
            false
        }
    }

    /** Reads the saved UI state when it belongs to [record]; null otherwise. */
    fun loadState(record: Pes13Record): Pes13UiState? {
        val state = readStateFile(stateFile) ?: readStateFile(statePrevious) ?: return null
        if (state.generation != record.generation || state.folderHash != record.folderHash) return null
        return state
    }

    private fun normalize(state: Pes13UiState): Pes13UiState = state.copy(
        selection = state.selection.distinct(),
        abilityDrafts = state.abilityDrafts.filterValues { it.isNotEmpty() },
        clubDrafts = state.clubDrafts.filterValues { it.isNotBlank() },
        gpDrafts = state.gpDrafts.filterValues { it.isNotBlank() }
    )

    // --------------------------------------------------------------- internals

    /** Relative paths of every file below [folder], excluding the root `.verified` marker. */
    private fun listTreeFiles(folder: File): Map<String, File>? {
        if (!folder.isDirectory) return null
        val out = LinkedHashMap<String, File>()
        fun walk(dir: File, prefix: String): Boolean {
            val children = dir.listFiles() ?: return false
            for (child in children) {
                val rel = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
                if (child.isDirectory) {
                    if (!walk(child, rel)) return false
                } else if (child.isFile) {
                    if (prefix.isEmpty() && child.name == ".verified") continue
                    out[rel] = child
                }
            }
            return true
        }
        return if (walk(folder, "")) out else null
    }

    /** The same SHA-256 as [Pes13Session.folderHash], read file by file without holding the folder. */
    private fun folderHashOnDisk(files: Map<String, File>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        for (path in files.keys.sorted()) {
            digest.update(path.toByteArray(Charsets.UTF_8))
            digest.update(0)
            files.getValue(path).inputStream().use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            digest.update(0)
        }
        return Hashing.hex(digest.digest())
    }

    private fun fileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return Hashing.hex(digest.digest())
    }

    private fun readTree(folder: File): Map<String, ByteArray>? {
        if (!folder.isDirectory) return null
        val out = LinkedHashMap<String, ByteArray>()
        fun walk(dir: File, prefix: String): Boolean {
            val children = dir.listFiles() ?: return false
            for (child in children.sortedBy { it.name }) {
                val rel = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
                if (child.isDirectory) {
                    if (!walk(child, rel)) return false
                } else if (child.isFile) {
                    if (prefix.isEmpty() && child.name == ".verified") continue
                    val bytes = runCatching { child.readBytes() }.getOrNull() ?: return false
                    out[rel] = bytes
                }
            }
            return true
        }
        return if (walk(folder, "")) out else null
    }

    private fun isSha256(value: String): Boolean =
        value.length == 64 && value.all { it in "0123456789abcdef" }

    private fun encodeRecord(r: Pes13Record): String = buildString {
        append("{\"schema\":1")
        append(",\"generation\":").append(r.generation)
        append(",\"folderHash\":\"").append(esc(r.folderHash)).append('"')
        append(",\"sourceLabel\":\"").append(esc(r.sourceLabel)).append('"')
        append(",\"updatedAt\":").append(r.updatedAt)
        append(",\"selectionCount\":").append(r.selection.size)
        for ((i, path) in r.selection.withIndex()) {
            append(",\"selection.$i\":\"").append(esc(path)).append('"')
        }
        append(",\"activePath\":").append(r.activePath?.let { "\"${esc(it)}\"" } ?: "null")
        append(",\"editCount\":").append(r.edits.size)
        for ((i, path) in r.edits.keys.withIndex()) {
            val edit = r.edits.getValue(path)
            val p = "edit.$i."
            append(",\"${p}path\":\"").append(esc(path)).append('"')
            append(",\"${p}abilities\":\"").append(
                esc(edit.abilities.entries.joinToString(";") { "${it.key}:${it.value}" })
            ).append('"')
            append(",\"${p}money\":\"").append(
                esc(edit.money.entries.joinToString(";") { "${it.key}:${it.value}" })
            ).append('"')
            append(",\"${p}club\":").append(edit.clubValue?.toString() ?: "null")
            append(",\"${p}gp\":").append(edit.gp?.toString() ?: "null")
        }
        append(",\"workingCount\":").append(r.working.size)
        for ((i, w) in r.working.withIndex()) {
            val p = "working.$i."
            append(",\"${p}path\":\"").append(esc(w.path)).append('"')
            append(",\"${p}file\":\"").append(esc(w.file)).append('"')
            append(",\"${p}size\":").append(w.size)
            append(",\"${p}sha256\":\"").append(esc(w.sha256)).append('"')
        }
        append(",\"undoCount\":").append(r.undo.size)
        for ((i, u) in r.undo.withIndex()) {
            val p = "undo.$i."
            append(",\"${p}label\":\"").append(esc(u.label)).append('"')
            append(",\"${p}path\":\"").append(esc(u.path)).append('"')
            append(",\"${p}field\":\"").append(u.field.name).append('"')
            append(",\"${p}index\":").append(u.index)
            append(",\"${p}old\":").append(u.oldValue)
        }
        append('}')
    }

    private fun readCommit(file: File): Commit? {
        if (!file.isFile) return null
        val text = runCatching { file.readText() }.getOrNull() ?: return null
        val trimmed = text.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        val map = parseFlat(text) ?: return null
        if (map["schema"] != "1") return null
        val generation = map["generation"]?.toLongOrNull() ?: return null
        if (generation <= 0) return null
        val folderHash = map["folderHash"] ?: return null
        val selectionCount = map["selectionCount"]?.toIntOrNull() ?: return null
        if (selectionCount < 0 || selectionCount > MAX_ENTRIES) return null
        val selection = ArrayList<String>(selectionCount)
        for (i in 0 until selectionCount) selection.add(map["selection.$i"] ?: return null)
        if (!map.containsKey("activePath")) return null
        val activePath = map["activePath"]
        val editCount = map["editCount"]?.toIntOrNull() ?: return null
        if (editCount < 0 || editCount > MAX_ENTRIES) return null
        val edits = LinkedHashMap<String, Pes13Edits>()
        for (i in 0 until editCount) {
            val p = "edit.$i."
            val path = map[p + "path"] ?: return null
            val abilities = parseAbilities(map[p + "abilities"] ?: return null) ?: return null
            val money = parseMoney(map[p + "money"] ?: return null) ?: return null
            val clubRaw = map[p + "club"]
            val club = if (clubRaw == null) null else clubRaw.toLongOrNull() ?: return null
            val gpRaw = map[p + "gp"]
            val gp = if (gpRaw == null) null else gpRaw.toLongOrNull() ?: return null
            val edit = Pes13Edits(abilities, money, club, gp)
            if (edit.isEmpty) return null
            edits[path] = edit
        }
        val workingCount = map["workingCount"]?.toIntOrNull() ?: return null
        if (workingCount < 0 || workingCount > MAX_ENTRIES) return null
        val working = ArrayList<Pes13WorkingRef>(workingCount)
        for (i in 0 until workingCount) {
            val p = "working.$i."
            working.add(
                Pes13WorkingRef(
                    path = map[p + "path"] ?: return null,
                    file = map[p + "file"] ?: return null,
                    size = map[p + "size"]?.toLongOrNull() ?: return null,
                    sha256 = map[p + "sha256"] ?: return null
                )
            )
        }
        val undoCount = map["undoCount"]?.toIntOrNull() ?: return null
        if (undoCount < 0 || undoCount > MAX_UNDO) return null
        val undo = ArrayList<Pes13Undo>(undoCount)
        for (i in 0 until undoCount) {
            val p = "undo.$i."
            val field = runCatching { Pes13Undo.Field.valueOf(map[p + "field"] ?: return null) }.getOrNull()
                ?: return null
            undo.add(
                Pes13Undo(
                    label = map[p + "label"] ?: return null,
                    path = map[p + "path"] ?: return null,
                    field = field,
                    index = map[p + "index"]?.toIntOrNull() ?: return null,
                    oldValue = map[p + "old"]?.toLongOrNull() ?: return null
                )
            )
        }
        val record = Pes13Record(
            generation = generation,
            folderHash = folderHash,
            sourceLabel = map["sourceLabel"] ?: "",
            updatedAt = map["updatedAt"]?.toLongOrNull() ?: 0L,
            selection = selection,
            activePath = activePath,
            edits = edits,
            working = working,
            undo = undo
        )
        return Commit(generation, record)
    }

    private fun parseAbilities(raw: String): Map<Int, Int>? {
        if (raw.isEmpty()) return emptyMap()
        val out = LinkedHashMap<Int, Int>()
        for (part in raw.split(';')) {
            val bits = part.split(':')
            if (bits.size != 2) return null
            val index = bits[0].toIntOrNull() ?: return null
            val value = bits[1].toIntOrNull() ?: return null
            out[index] = value
        }
        return out
    }

    private fun parseMoney(raw: String): Map<Int, Long>? {
        if (raw.isEmpty()) return emptyMap()
        val out = LinkedHashMap<Int, Long>()
        for (part in raw.split(';')) {
            val bits = part.split(':')
            if (bits.size != 2) return null
            val index = bits[0].toIntOrNull() ?: return null
            val value = bits[1].toLongOrNull() ?: return null
            out[index] = value
        }
        return out
    }

    private fun encodeState(s: Pes13UiState): String = buildString {
        val norm = normalize(s)
        append("{\"schema\":1")
        append(",\"generation\":").append(norm.generation)
        append(",\"folderHash\":\"").append(esc(norm.folderHash)).append('"')
        append(",\"updatedAt\":").append(System.currentTimeMillis())
        append(",\"selectionCount\":").append(norm.selection.size)
        for ((i, path) in norm.selection.withIndex()) {
            append(",\"selection.$i\":\"").append(esc(path)).append('"')
        }
        append(",\"activePath\":").append(norm.activePath?.let { "\"${esc(it)}\"" } ?: "null")
        val drafts = ArrayList<Triple<String, Int, String>>()
        for ((path, map) in norm.abilityDrafts) {
            for ((index, text) in map) drafts.add(Triple(path, index, text))
        }
        append(",\"abilityDraftCount\":").append(drafts.size)
        for ((i, d) in drafts.withIndex()) {
            append(",\"abilityDraft.$i.path\":\"").append(esc(d.first)).append('"')
            append(",\"abilityDraft.$i.index\":").append(d.second)
            append(",\"abilityDraft.$i.text\":\"").append(esc(d.third)).append('"')
        }
        val clubs = norm.clubDrafts.entries.toList()
        append(",\"clubDraftCount\":").append(clubs.size)
        for ((i, c) in clubs.withIndex()) {
            append(",\"clubDraft.$i.path\":\"").append(esc(c.key)).append('"')
            append(",\"clubDraft.$i.value\":\"").append(esc(c.value)).append('"')
        }
        val gps = norm.gpDrafts.entries.toList()
        append(",\"gpDraftCount\":").append(gps.size)
        for ((i, g) in gps.withIndex()) {
            append(",\"gpDraft.$i.path\":\"").append(esc(g.key)).append('"')
            append(",\"gpDraft.$i.value\":\"").append(esc(g.value)).append('"')
        }
        append('}')
    }

    private fun readStateFile(file: File): Pes13UiState? {
        if (!file.isFile) return null
        val text = runCatching { file.readText() }.getOrNull() ?: return null
        val trimmed = text.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        val map = parseFlat(text) ?: return null
        if (map["schema"] != "1") return null
        val generation = map["generation"]?.toLongOrNull() ?: return null
        if (generation <= 0) return null
        val folderHash = map["folderHash"] ?: return null
        val selectionCount = map["selectionCount"]?.toIntOrNull() ?: return null
        if (selectionCount < 0 || selectionCount > MAX_ENTRIES) return null
        val selection = ArrayList<String>(selectionCount)
        for (i in 0 until selectionCount) selection.add(map["selection.$i"] ?: return null)
        if (!map.containsKey("activePath")) return null
        val activePath = map["activePath"]
        val adCount = map["abilityDraftCount"]?.toIntOrNull() ?: return null
        if (adCount < 0 || adCount > MAX_ENTRIES) return null
        val ability = LinkedHashMap<String, LinkedHashMap<Int, String>>()
        for (i in 0 until adCount) {
            val path = map["abilityDraft.$i.path"] ?: return null
            val index = map["abilityDraft.$i.index"]?.toIntOrNull() ?: return null
            if (index !in Pes13Attributes.all.indices) return null
            val value = map["abilityDraft.$i.text"] ?: return null
            if (value.length > 16) return null
            ability.getOrPut(path) { LinkedHashMap() }[index] = value
        }
        val clubCount = map["clubDraftCount"]?.toIntOrNull() ?: return null
        if (clubCount < 0 || clubCount > MAX_ENTRIES) return null
        val clubs = LinkedHashMap<String, String>()
        for (i in 0 until clubCount) {
            val path = map["clubDraft.$i.path"] ?: return null
            val value = map["clubDraft.$i.value"] ?: return null
            if (value.length > 32) return null
            clubs[path] = value
        }
        val gpCount = map["gpDraftCount"]?.toIntOrNull() ?: 0
        if (gpCount < 0 || gpCount > MAX_ENTRIES) return null
        val gps = LinkedHashMap<String, String>()
        for (i in 0 until gpCount) {
            val path = map["gpDraft.$i.path"] ?: return null
            val value = map["gpDraft.$i.value"] ?: return null
            if (value.length > 32) return null
            gps[path] = value
        }
        return Pes13UiState(generation, folderHash, selection, activePath, ability, clubs, gps)
    }

    private fun readFlat(file: File): Map<String, String?>? {
        if (!file.isFile) return null
        val text = runCatching { file.readText() }.getOrNull() ?: return null
        return parseFlat(text)
    }

    private fun esc(value: String): String = buildString {
        for (c in value) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                else -> if (c.code >= 32) append(c)
            }
        }
    }

    /** Flat JSON only: string, number, boolean or null values. */
    private fun parseFlat(text: String): Map<String, String?>? {
        if (!text.trim().startsWith("{")) return null
        val out = LinkedHashMap<String, String?>()
        var i = text.indexOf('{') + 1
        while (i < text.length) {
            while (i < text.length && (text[i].isWhitespace() || text[i] == ',')) i++
            if (i >= text.length || text[i] == '}') break
            if (text[i] != '"') return null
            i++
            val key = StringBuilder()
            while (i < text.length && text[i] != '"') {
                if (text[i] == '\\' && i + 1 < text.length) i++
                key.append(text[i]); i++
            }
            i++
            while (i < text.length && text[i] != ':') i++
            i++
            while (i < text.length && text[i].isWhitespace()) i++
            if (i >= text.length) return null
            val value: String?
            if (text[i] == '"') {
                i++
                val v = StringBuilder()
                while (i < text.length && text[i] != '"') {
                    if (text[i] == '\\' && i + 1 < text.length) {
                        i++
                        when (text[i]) {
                            'n' -> v.append('\n')
                            'r' -> v.append('\r')
                            't' -> v.append('\t')
                            else -> v.append(text[i])
                        }
                    } else {
                        v.append(text[i])
                    }
                    i++
                }
                i++
                value = v.toString()
            } else {
                val start = i
                while (i < text.length && text[i] != ',' && text[i] != '}') i++
                val raw = text.substring(start, i).trim()
                value = if (raw == "null") null else raw
            }
            out[key.toString()] = value
        }
        return out
    }

    companion object {
        private const val MAX_ENTRIES = 5000
        private const val MAX_UNDO = 20000
        const val UNDO_RESET_REASON =
            "The saved undo history could not be matched to the applied edits, so undo was reset to empty. " +
                "Applied edits and drafts were kept."
    }
}
