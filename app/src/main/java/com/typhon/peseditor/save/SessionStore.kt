package com.typhon.peseditor.save

import com.typhon.peseditor.core.Hashing
import java.io.File

/**
 * The active session, stored as a small flat JSON commit record so a process death can be
 * recovered.
 *
 * Files:
 *
 * ```
 * session/CURRENT                  the authoritative commit record (generation + session fields)
 * session/CURRENT.previous         the previous committed record, kept for recovery
 * session/generations/<n>/working.bin        the Master League working copy of generation <n>
 * session/generations/<n>/focus-working.bin  the Become a Legend working copy of generation <n>
 * ```
 *
 * A record can describe a Master League package, a Become a Legend package or both. Each
 * package has its own working copy and its own hash. Schema 2 records (Master League only)
 * still load; new records are written as schema 3.
 *
 * A generation is written and verified before CURRENT names it. CURRENT is replaced through a
 * same-directory atomic rename, and the old CURRENT is preserved as CURRENT.previous first.
 * Loading never scans for generations: it reads CURRENT, or CURRENT.previous when CURRENT is
 * damaged. Orphan generations are therefore never adopted.
 *
 * A failure after CURRENT was replaced, for example a failed directory sync, is reported as
 * [Outcome.Unconfirmed]. A failure before that point throws and leaves the previous commit in
 * charge.
 */
class SessionStore(
    root: File,
    private val sync: FileSyncEngine = FileSync
) {

    data class Session(
        val sourceSha256: String,
        val sourceSize: Long,
        val sourceName: String,
        val sourceUri: String?,
        val archive: Boolean,
        val packagePath: String,
        val payloadSize: Long,
        val transfer: Long,
        val salaryCap: Long,
        val workingSha256: String?,
        val applied: Boolean,
        val updatedAt: Long,
        /** Payload path of the Become a Legend package, when the source holds one. */
        val focusPackagePath: String? = null,
        /** Focus points read from the imported save. */
        val focusOriginal: Int? = null,
        /** Focus points applied to the working copy, or null when nothing was applied. */
        val focusApplied: Int? = null,
        /** Size of the Become a Legend payload. */
        val focusPayloadSize: Long = 0L,
        /** Digest of the Become a Legend working copy, null when there is none. */
        val focusWorkingSha256: String? = null
    )

    sealed interface Load {
        /**
         * A valid commit. [previousGeneration] is true when CURRENT was damaged and the
         * previous committed generation was used instead.
         */
        data class Ok(
            val session: Session,
            val generation: Long,
            val previousGeneration: Boolean = false
        ) : Load

        data object Empty : Load
        data class Rejected(val reason: String) : Load
    }

    sealed interface Outcome {
        data class Committed(val generation: Long, val directorySynced: Boolean) : Outcome
        data class Unconfirmed(val generation: Long, val cause: String) : Outcome
    }

    private class Commit(val generation: Long, val session: Session)

    private val dir = File(root, "session").apply { mkdirs() }
    private val generationsDir = File(dir, "generations").apply { mkdirs() }
    private val current = File(dir, "CURRENT")

    private companion object {
        const val WORKING = "working.bin"
        const val FOCUS_WORKING = "focus-working.bin"
    }
    private val previous = File(dir, "CURRENT.previous")

    val snapshotStore = SnapshotStore(root)

    /** Generation number for the next commit. Callers serialize this through SessionCoordinator. */
    @Synchronized
    fun nextGeneration(): Long {
        var highest = 0L
        for (file in listOf(current, previous)) {
            val commit = readCommit(file) ?: continue
            if (commit.generation > highest) highest = commit.generation
        }
        generationsDir.listFiles()?.forEach { directory ->
            directory.name.toLongOrNull()?.let { if (it > highest) highest = it }
        }
        return highest + 1
    }

    /**
     * Writes the working copies for [generation] and commits [session].
     *
     * Throws [SaveException] when the commit did not happen; the previous commit stays valid.
     * Returns [Outcome.Unconfirmed] when CURRENT was replaced but the directory sync failed.
     */
    fun commit(
        generation: Long,
        session: Session,
        working: ByteArray? = null,
        focusWorking: ByteArray? = null
    ): Outcome {
        require(generation > 0) { "generation must be positive" }
        require(session.sourceSha256.length == 64) { "session has no valid source hash" }
        if (session.applied) {
            val bytes = working
                ?: throw SaveException("The working copy is missing. Nothing was committed.")
            if (bytes.size.toLong() != session.payloadSize) {
                throw SaveException("The working copy has a different size. Nothing was committed.")
            }
            val hash = Hashing.sha256(bytes)
            if (session.workingSha256 != hash) {
                throw SaveException("The working copy hash does not match. Nothing was committed.")
            }
            writeWorking(generation, bytes, hash, workingName = WORKING)
        }
        if (session.focusWorkingSha256 != null) {
            val bytes = focusWorking ?: throw SaveException(
                "The focus points working copy is missing. Nothing was committed."
            )
            if (bytes.size.toLong() != session.focusPayloadSize) {
                throw SaveException(
                    "The focus points working copy has a different size. Nothing was committed."
                )
            }
            val hash = Hashing.sha256(bytes)
            if (session.focusWorkingSha256 != hash) {
                throw SaveException(
                    "The focus points working copy hash does not match. Nothing was committed."
                )
            }
            writeWorking(generation, bytes, hash, workingName = FOCUS_WORKING)
        }

        val text = encode(generation, session)
        val tmp = File(dir, "CURRENT.$generation.tmp")
        sync.writeDurable(tmp, text.toByteArray(Charsets.UTF_8))
        val readBack = readCommit(tmp)
        if (readBack == null || readBack.generation != generation || readBack.session != session) {
            tmp.delete()
            throw SaveException("The new commit record did not read back. Nothing was committed.")
        }

        // Keep the previous commit record before CURRENT changes. A failure here is a
        // pre-commit failure: CURRENT still names the old, valid generation.
        if (current.isFile) {
            val oldText = runCatching { current.readText() }.getOrNull()
            if (oldText != null && readCommit(current) != null) {
                val previousTmp = File(dir, "CURRENT.previous.tmp")
                sync.writeDurable(previousTmp, oldText.toByteArray(Charsets.UTF_8))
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
            throw SaveException(
                "The session could not be committed. The previous session was kept.",
                e
            )
        }

        val after = readCommit(current)
        if (after == null || after.generation != generation) {
            return Outcome.Unconfirmed(
                generation,
                "The commit record did not read back after it was replaced."
            )
        }

        val synced = try {
            sync.syncDirectory(dir)
        } catch (e: SyncFailureException) {
            return Outcome.Unconfirmed(
                generation,
                e.message ?: "The session directory could not be synchronized."
            )
        }

        cleanup(generation)
        return Outcome.Committed(generation, synced)
    }

    fun load(): Load {
        if (!current.isFile && !previous.isFile) return Load.Empty

        val currentCommit = readCommit(current)
        val currentProblem = when {
            currentCommit == null -> "The session file is damaged."
            else -> validate(currentCommit)
        }
        if (currentProblem == null) {
            return Load.Ok(currentCommit!!.session, currentCommit.generation)
        }

        if (previous.isFile) {
            val previousCommit = readCommit(previous)
            if (previousCommit != null && validate(previousCommit) == null) {
                return Load.Ok(previousCommit.session, previousCommit.generation, previousGeneration = true)
            }
        }
        return Load.Rejected(currentProblem)
    }

    /** Bytes of the working copy that belongs to [generation], or null when damaged. */
    fun loadWorking(generation: Long, hash: String): ByteArray? =
        loadWorkingFile(generation, hash, WORKING)

    /** Bytes of the Become a Legend working copy, or null when damaged or absent. */
    fun loadFocusWorking(generation: Long, hash: String): ByteArray? =
        loadWorkingFile(generation, hash, FOCUS_WORKING)

    private fun loadWorkingFile(generation: Long, hash: String, workingName: String): ByteArray? {
        val file = workingFile(generation, workingName)
        if (!file.isFile) return null
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        return if (Hashing.sha256(bytes) == hash) bytes else null
    }

    /** Bytes used by the commit records and every generation directory. */
    fun sessionBytes(): Long {
        var total = 0L
        for (file in listOf(current, previous)) {
            if (file.isFile) total += file.length()
        }
        generationsDir.listFiles()?.forEach { directory ->
            total += directory.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
        }
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name != current.name && file.name != previous.name) {
                total += file.length()
            }
        }
        return total
    }

    /**
     * Removes generation directories that no commit record names, plus temporary files left by
     * an interrupted write. Returns the bytes actually freed.
     *
     * A generation reached through CURRENT or CURRENT.previous is never removed, so the active
     * session and its recovery copy survive.
     */
    fun pruneOrphans(): Long {
        var freed = 0L
        val keep = HashSet<Long>()
        readCommit(current)?.let { keep.add(it.generation) }
        readCommit(previous)?.let { keep.add(it.generation) }

        generationsDir.listFiles()?.forEach { directory ->
            val generation = directory.name.toLongOrNull()
            if (generation != null && generation in keep) return@forEach
            val bytes = directory.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
            if (directory.deleteRecursively()) freed += bytes
        }

        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".tmp")) {
                val bytes = file.length()
                if (file.delete()) freed += bytes
            }
        }
        return freed
    }

    /** Removes the commit records and generations. Snapshots under `originals` are untouched. */
    fun clear() {
        current.delete()
        previous.delete()
        generationsDir.deleteRecursively()
    }

    // ------------------------------------------------------------------ internals

    private fun writeWorking(
        generation: Long,
        bytes: ByteArray,
        hash: String,
        workingName: String
    ) {
        val directory = File(generationsDir, generation.toString()).apply { mkdirs() }
        val tmp = File(directory, "$workingName.tmp")
        sync.writeDurable(tmp, bytes)
        val read = runCatching { tmp.readBytes() }.getOrNull()
        if (read == null || read.size != bytes.size || Hashing.sha256(read) != hash) {
            tmp.delete()
            throw SaveException("The working copy did not read back. Nothing was committed.")
        }
        try {
            sync.replace(tmp, File(directory, workingName))
        } catch (e: Exception) {
            tmp.delete()
            throw SaveException("The working copy could not be stored. Nothing was committed.", e)
        }
        try {
            sync.syncDirectory(directory)
        } catch (e: SyncFailureException) {
            throw SaveException(
                "The working copy could not be made durable. Nothing was committed.",
                e
            )
        }
    }

    private fun workingFile(generation: Long, workingName: String): File =
        File(File(generationsDir, generation.toString()), workingName)

    private fun validate(commit: Commit): String? {
        val session = commit.session
        if (session.sourceSha256.length != 64) return "The session has no valid source hash."
        if (session.sourceSize <= 0) return "The session has no valid source size."
        when (snapshotStore.verify(session.sourceSha256, session.sourceSize)) {
            SnapshotStore.Status.MISSING ->
                return "The stored original is missing. Import the save again."
            SnapshotStore.Status.DAMAGED ->
                return "The stored original is damaged. Import the save again."
            SnapshotStore.Status.OK -> Unit
        }
        if (session.applied) {
            val expected = session.workingSha256
                ?: return "The session has no working-copy hash."
            val file = workingFile(commit.generation, WORKING)
            if (!file.isFile) {
                return "The working copy is missing. Revert to the original."
            }
            val bytes = runCatching { file.readBytes() }.getOrNull()
                ?: return "The working copy is unreadable. Revert to the original."
            if (bytes.size.toLong() != session.payloadSize) {
                return "The working copy has a different size. Revert to the original."
            }
            if (Hashing.sha256(bytes) != expected) {
                return "The working copy is damaged. Revert to the original."
            }
        }
        val focusOriginal = session.focusOriginal
        val focusApplied = session.focusApplied
        if (focusOriginal != null && focusOriginal !in 0..0xFF) {
            return "The session has an invalid focus points value."
        }
        if (focusApplied != null && focusApplied !in 0..0xFF) {
            return "The session has an invalid focus points value."
        }
        val focusExpected = session.focusWorkingSha256
        if (focusExpected != null) {
            if (focusApplied == null) {
                return "The session has no applied focus points value."
            }
            val file = workingFile(commit.generation, FOCUS_WORKING)
            if (!file.isFile) {
                return "The focus points working copy is missing. Revert to the original."
            }
            val bytes = runCatching { file.readBytes() }.getOrNull()
                ?: return "The focus points working copy is unreadable. Revert to the original."
            if (bytes.size.toLong() != session.focusPayloadSize) {
                return "The focus points working copy has a different size. Revert to the original."
            }
            if (Hashing.sha256(bytes) != focusExpected) {
                return "The focus points working copy is damaged. Revert to the original."
            }
        }
        return null
    }

    /** Retains only the committed generation and the previous committed generation. */
    private fun cleanup(currentGeneration: Long) {
        val keep = HashSet<Long>()
        keep.add(currentGeneration)
        readCommit(previous)?.let { keep.add(it.generation) }
        readCommit(current)?.let { keep.add(it.generation) }
        generationsDir.listFiles()?.forEach { directory ->
            val generation = directory.name.toLongOrNull() ?: return@forEach
            if (generation !in keep) {
                runCatching { directory.deleteRecursively() }
            }
        }
    }

    private fun readCommit(file: File): Commit? {
        if (!file.isFile) return null
        val text = runCatching { file.readText() }.getOrNull() ?: return null
        val trimmed = text.trim()
        // A partly written or appended file is not a commit record.
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        val map = parseFlat(text) ?: return null
        // Schema 2 records hold a Master League package only. Schema 3 adds the optional
        // Become a Legend fields. Both load; new records are written as schema 3.
        if (map["schema"] != "2" && map["schema"] != "3") return null
        val generation = map["generation"]?.toLongOrNull() ?: return null
        if (generation <= 0) return null
        val session = runCatching {
            Session(
                sourceSha256 = map["sourceSha256"] ?: return null,
                sourceSize = map["sourceSize"]?.toLong() ?: return null,
                sourceName = map["sourceName"] ?: "",
                sourceUri = map["sourceUri"],
                archive = map["archive"]?.toBoolean() ?: false,
                packagePath = map["packagePath"] ?: "",
                payloadSize = map["payloadSize"]?.toLong() ?: return null,
                transfer = map["transfer"]?.toLong() ?: return null,
                salaryCap = map["salaryCap"]?.toLong() ?: return null,
                workingSha256 = map["workingSha256"],
                applied = map["applied"]?.toBoolean() ?: false,
                updatedAt = map["updatedAt"]?.toLongOrNull() ?: 0L,
                focusPackagePath = map["focusPackagePath"],
                focusOriginal = map["focusOriginal"]?.toIntOrNull(),
                focusApplied = map["focusApplied"]?.toIntOrNull(),
                focusPayloadSize = map["focusPayloadSize"]?.toLongOrNull() ?: 0L,
                focusWorkingSha256 = map["focusWorkingSha256"]
            )
        }.getOrNull() ?: return null
        return Commit(generation, session)
    }

    private fun encode(generation: Long, s: Session): String = buildString {
        append("{\"schema\":3")
        append(",\"generation\":").append(generation)
        append(",\"sourceSha256\":\"").append(esc(s.sourceSha256)).append('"')
        append(",\"sourceSize\":").append(s.sourceSize)
        append(",\"sourceName\":\"").append(esc(s.sourceName)).append('"')
        append(",\"sourceUri\":").append(s.sourceUri?.let { "\"${esc(it)}\"" } ?: "null")
        append(",\"archive\":").append(s.archive)
        append(",\"packagePath\":\"").append(esc(s.packagePath)).append('"')
        append(",\"payloadSize\":").append(s.payloadSize)
        append(",\"transfer\":").append(s.transfer)
        append(",\"salaryCap\":").append(s.salaryCap)
        append(",\"workingSha256\":").append(s.workingSha256?.let { "\"${esc(it)}\"" } ?: "null")
        append(",\"applied\":").append(s.applied)
        append(",\"focusPackagePath\":").append(
            s.focusPackagePath?.let { "\"${esc(it)}\"" } ?: "null"
        )
        append(",\"focusOriginal\":").append(s.focusOriginal ?: "null")
        append(",\"focusApplied\":").append(s.focusApplied ?: "null")
        append(",\"focusPayloadSize\":").append(s.focusPayloadSize)
        append(",\"focusWorkingSha256\":").append(
            s.focusWorkingSha256?.let { "\"${esc(it)}\"" } ?: "null"
        )
        append(",\"updatedAt\":").append(s.updatedAt)
        append('}')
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
}
