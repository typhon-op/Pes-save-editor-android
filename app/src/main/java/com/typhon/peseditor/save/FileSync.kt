package com.typhon.peseditor.save

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/**
 * Raised when the files were written but the directory entry could not be synchronized.
 *
 * The commit record may already point at the new generation, so the caller must report an
 * unconfirmed commit instead of a plain failure. [SessionStore] turns this into
 * [SessionStore.Outcome.Unconfirmed].
 */
class SyncFailureException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * The small set of file operations that a durable commit needs.
 *
 * It is an interface so tests can inject failures at exact steps (file write, directory
 * synchronization, replacement) without a real power loss.
 */
interface FileSyncEngine {

    /** Writes [bytes] to [file], flushes the stream and syncs the file descriptor. */
    fun writeDurable(file: File, bytes: ByteArray)

    /**
     * Syncs the directory entry that names the files created or renamed inside [dir].
     *
     * Returns true when the platform confirmed the sync. Some filesystems refuse `fsync` on a
     * directory descriptor; that is reported as false instead of being thrown.
     */
    fun syncDirectory(dir: File): Boolean

    /**
     * Replaces [target] with [source] and removes the source name.
     *
     * Returns true when an atomic move was used. A same-directory `rename(2)` is used as the
     * fallback because it atomically replaces on Linux and Android. The target is never
     * deleted first, so a failure leaves the old file intact.
     */
    fun replace(source: File, target: File): Boolean
}

/** Real implementation used by the app. Only the Android/Java platform is assumed. */
object FileSync : FileSyncEngine {

    override fun writeDurable(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
    }

    override fun syncDirectory(dir: File): Boolean = try {
        FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) }
        true
    } catch (e: UnsupportedOperationException) {
        false
    } catch (e: IOException) {
        // A filesystem that cannot sync a directory descriptor is a platform limitation, not
        // a failed write. The commit is still written and verified; only the durability of the
        // directory entry is unconfirmed. SessionStore records that separately.
        false
    }

    override fun replace(source: File, target: File): Boolean = try {
        Files.move(
            source.toPath(),
            target.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING
        )
        true
    } catch (e: AtomicMoveNotSupportedException) {
        // Same-directory rename is atomic on Linux and Android. Never copy over the target.
        if (!source.renameTo(target)) {
            throw SaveException("The new file could not replace the old one. The old file was kept.")
        }
        false
    }
}
