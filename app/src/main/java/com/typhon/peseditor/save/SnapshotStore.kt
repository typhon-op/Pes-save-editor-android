package com.typhon.peseditor.save

import com.typhon.peseditor.core.Hashing
import java.io.File

/**
 * Immutable copies of the exact bytes the user imported, named by SHA-256.
 *
 * A snapshot is written once, through a temp file and a rename. Every use re-checks the size and
 * hash. A damaged file is never removed here; the user removes it by hand.
 */
class SnapshotStore(root: File) {

    private val dir = File(root, "originals").apply { mkdirs() }

    enum class Status { OK, MISSING, DAMAGED }

    data class Info(
        val id: String,
        val file: File,
        val size: Long,
        val modified: Long,
        val status: Status
    )

    fun save(bytes: ByteArray, sourceName: String): Info {
        val id = Hashing.sha256(bytes)
        val target = File(dir, "$id.bin")
        if (target.isFile && target.length() == bytes.size.toLong()) {
            val existing = verify(id, bytes.size.toLong())
            if (existing == Status.OK) return info(id)!!
        }
        val tmp = File(dir, "$id.bin.tmp")
        tmp.outputStream().use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            throw SaveException("The original snapshot could not be stored. Nothing was changed.")
        }
        target.setReadOnly()
        require(verify(id, bytes.size.toLong()) == Status.OK) {
            "The original snapshot failed its own hash check."
        }
        return info(id)!!
    }

    fun verify(id: String, expectedSize: Long? = null): Status {
        val file = File(dir, "$id.bin")
        if (!file.isFile) return Status.MISSING
        if (expectedSize != null && file.length() != expectedSize) return Status.DAMAGED
        if (file.length() <= 0) return Status.DAMAGED
        val actual = runCatching {
            file.inputStream().use { Hashing.sha256(it) }
        }.getOrNull() ?: return Status.DAMAGED
        return if (actual == id) Status.OK else Status.DAMAGED
    }

    fun bytes(id: String, expectedSize: Long? = null): ByteArray {
        val status = verify(id, expectedSize)
        if (status != Status.OK) {
            throw SaveException(
                if (status == Status.MISSING) {
                    "The stored original is missing. Import the save again."
                } else {
                    "The stored original is damaged. Import the save again."
                }
            )
        }
        return File(dir, "$id.bin").readBytes()
    }

    fun info(id: String): Info? {
        val file = File(dir, "$id.bin")
        if (!file.isFile) return null
        return Info(id, file, file.length(), file.lastModified(), verify(id))
    }

    fun list(): List<Info> = dir.listFiles()
        ?.filter { it.isFile && it.name.endsWith(".bin") }
        ?.sortedByDescending { it.lastModified() }
        ?.map { file ->
            val id = file.name.removeSuffix(".bin")
            Info(id, file, file.length(), file.lastModified(), verify(id))
        } ?: emptyList()

    fun totalBytes(): Long = list().sumOf { it.size }

    /** What a cleanup would remove, given the snapshot the editor is using now. */
    fun cleanupPlan(activeId: String?, keepNewest: Int = 1): CleanupPlan =
        StorageCleanup.plan(
            snapshots = list().map { StoredSnapshot(it.id, it.size, it.modified) },
            activeId = activeId,
            keepNewest = keepNewest
        )

    /**
     * Removes the originals the plan names. Returns the bytes actually freed.
     *
     * The active snapshot is protected a second time by [delete], so a bad plan cannot remove it.
     */
    fun removeUnused(activeId: String?, keepNewest: Int = 1): Long {
        val plan = cleanupPlan(activeId, keepNewest)
        var freed = 0L
        for (id in plan.remove) {
            val size = File(dir, "$id.bin").takeIf { it.isFile }?.length() ?: 0L
            if (delete(id, activeId)) freed += size
        }
        return freed
    }

    /** Returns false when the id is the active one or the file is not a snapshot. */
    fun delete(id: String, activeId: String?): Boolean {
        if (id == activeId) return false
        if (id.length != 64 || id.any { it !in "0123456789abcdef" }) return false
        val file = File(dir, "$id.bin")
        if (!file.isFile) return false
        return file.delete()
    }
}
