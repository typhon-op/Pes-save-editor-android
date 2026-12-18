package com.typhon.peseditor.export

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.typhon.peseditor.core.Hashing
import com.typhon.peseditor.saf.SafSupport
import java.io.InputStream
import java.security.MessageDigest

/**
 * File names for an export. A duplicate is never resolved by appending a number after ".zip";
 * the new file is renamed before the extension and ".zip" always stays last.
 */
object ExportNames {

    /**
     * [name] itself when the destination does not hold it, otherwise the first free name of
     * `base_1.zip`, `base_2.zip`, ... and finally `base_New.zip`. Null when no name is free.
     */
    fun freeName(name: String, taken: Set<String>): String? {
        val lower = taken.map { it.lowercase() }.toSet()
        if (name.lowercase() !in lower) return name
        val base = name.substringBeforeLast('.', name)
        val extension = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
        for (index in 1..99) {
            val candidate = "${base}_$index$extension"
            if (candidate.lowercase() !in lower) return candidate
        }
        val fresh = "${base}_New$extension"
        return if (fresh.lowercase() !in lower) fresh else null
    }

    /** True when the name still ends in ".zip" and has no "(1)" after the extension. */
    fun isCleanArchiveName(name: String): Boolean {
        if (!name.lowercase().endsWith(".zip")) return false
        return !Regex("""\.zip\s*\(\d+\)$""", RegexOption.IGNORE_CASE).containsMatchIn(name)
    }
}

/** The outcome of writing one export into a folder the user picked with the Storage Access Framework. */
sealed class DeliveryResult {
    class Written(
        val name: String,
        val folder: String,
        val size: Long,
        val sha256: String,
        val uri: String
    ) : DeliveryResult()

    /** The destination already holds [name]; nothing was written. */
    class Collision(val name: String, val alternative: String?) : DeliveryResult()

    class Failed(val message: String) : DeliveryResult()
}

/**
 * Writes an export to a folder the user chose with Android's Storage Access Framework.
 *
 * The folder is reached through the tree URI the picker returned, so no storage permission is
 * needed and the user keeps control. A file is written only when the destination is known, and
 * the file is always read back and hashed before it is reported as written.
 */
class SafExport(private val context: Context) {

    private val resolver get() = context.contentResolver

    /** The display name of the folder the user picked, for the success message. */
    fun label(tree: Uri): String = runCatching {
        val root = DocumentsContract.getTreeDocumentId(tree)
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, root)
        resolver.query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: runCatching { DocumentsContract.getTreeDocumentId(tree).substringAfterLast(':').substringAfterLast('/') }
            .getOrDefault("the folder you picked")

    /** Every file name directly in the picked folder. */
    fun fileNames(tree: Uri): Set<String> = runCatching {
        val root = DocumentsContract.getTreeDocumentId(tree)
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, root)
        val out = HashSet<String>()
        resolver.query(
            uri,
            arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE),
            null, null, null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val mime = cursor.getString(1)
                if (mime == Document.MIME_TYPE_DIR) continue
                cursor.getString(0)?.let { out.add(it) }
            }
        }
        out
    }.getOrDefault(emptySet())

    fun hasFile(tree: Uri, name: String): Boolean =
        fileNames(tree).any { it.equals(name, ignoreCase = true) }

    /** [name], or the first free name the destination allows. */
    fun freeName(tree: Uri, name: String): String? = ExportNames.freeName(name, fileNames(tree))

    /**
     * Writes [bytes] as [name] in the picked folder. With [overwrite] false an existing file is
     * reported as a collision and nothing is changed. [verifyStored] checks the bytes read back
     * before the file is reported as written; a non-null answer is a failure.
     */
    fun write(
        tree: Uri,
        name: String,
        bytes: ByteArray,
        overwrite: Boolean,
        verifyStoredStream: ((InputStream) -> String?)? = null,
        verifyStored: ((ByteArray) -> String?)? = null
    ): DeliveryResult {
        if (!ExportNames.isCleanArchiveName(name)) {
            return DeliveryResult.Failed("The export name $name does not end in .zip.")
        }
        SafSupport.restrictedTreeReason(tree)?.let { return DeliveryResult.Failed(it) }
        val root = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull()
            ?: return DeliveryResult.Failed("The destination folder could not be read.")
        val names = fileNames(tree)
        val existing = names.firstOrNull { it.equals(name, ignoreCase = true) }
        if (existing != null && !overwrite) {
            return DeliveryResult.Collision(name, ExportNames.freeName(name, names))
        }
        val rootUri = DocumentsContract.buildDocumentUriUsingTree(tree, root)

        val target = try {
            if (existing != null) {
                val child = childId(tree, root, existing)
                    ?: return DeliveryResult.Failed("The existing $existing could not be found.")
                DocumentsContract.buildDocumentUriUsingTree(tree, child)
            } else {
                DocumentsContract.createDocument(resolver, rootUri, "application/zip", name)
                    ?: return DeliveryResult.Failed("The file $name could not be created in the folder you picked.")
            }
        } catch (e: SecurityException) {
            return DeliveryResult.Failed(
                "Access to the destination was denied or revoked. Pick the folder again. " +
                    "Nothing was written."
            )
        } catch (e: UnsupportedOperationException) {
            return DeliveryResult.Failed(
                "The provider does not support creating $name in that folder."
            )
        } catch (e: Exception) {
            return DeliveryResult.Failed("The file $name could not be created: ${e.message ?: "the provider refused it"}.")
        }

        try {
            openForWrite(target)?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: return DeliveryResult.Failed("The file $name could not be opened for writing.")
        } catch (e: SecurityException) {
            return DeliveryResult.Failed(
                "Access to the destination was denied or revoked. Pick the folder again. " +
                    "The file $name was not verified."
            )
        } catch (e: Exception) {
            return DeliveryResult.Failed("The file $name could not be written: ${e.message ?: "the provider refused it"}.")
        }

        // Read the file back: the hash and size decide, never the provider's metadata. The
        // stream path never holds the whole archive in memory at once.
        val stored = checkStored(target, bytes, verifyStoredStream, verifyStored)
        if (stored is Stored.Failed) {
            return DeliveryResult.Failed(stored.message)
        }
        stored as Stored.Ok
        return DeliveryResult.Written(
            name = name,
            folder = label(tree),
            size = stored.size,
            sha256 = stored.sha256,
            uri = target.toString()
        )
    }

    /**
     * Writes one export to a document URI returned by ACTION_CREATE_DOCUMENT. The system picker
     * already resolved the name and destination. The file is read back and checked exactly as
     * for folder export; a revoked grant or provider error is reported, never hidden.
     */
    fun writeDocument(
        uri: Uri,
        suggestedName: String,
        bytes: ByteArray,
        verifyStoredStream: ((InputStream) -> String?)? = null,
        verifyStored: ((ByteArray) -> String?)? = null
    ): DeliveryResult {
        if (!ExportNames.isCleanArchiveName(suggestedName)) {
            return DeliveryResult.Failed("The export name $suggestedName does not end in .zip.")
        }
        try {
            openForWrite(uri)?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: return DeliveryResult.Failed(
                "The provider does not support writing the selected document."
            )
        } catch (e: SecurityException) {
            return DeliveryResult.Failed(
                "Access to the selected document was denied or revoked. Pick a new file. " +
                    "Nothing is verified."
            )
        } catch (e: Exception) {
            return DeliveryResult.Failed(
                "The selected file could not be written: ${e.message ?: "the provider refused it"}."
            )
        }
        val stored = checkStored(uri, bytes, verifyStoredStream, verifyStored)
        if (stored is Stored.Failed) {
            return DeliveryResult.Failed(stored.message)
        }
        stored as Stored.Ok
        val storedName = SafSupport.displayName(resolver, uri) ?: suggestedName
        return DeliveryResult.Written(
            name = storedName,
            folder = SafSupport.locationLabel(uri),
            size = stored.size,
            sha256 = stored.sha256,
            uri = uri.toString()
        )
    }

    private sealed interface Stored {
        class Ok(val size: Long, val sha256: String) : Stored
        class Failed(val message: String) : Stored
    }

    /**
     * Reads [uri] back and checks it against the written [bytes]. With a byte callback the
     * legacy in-memory compare runs (small tests); otherwise the file is read in chunks, so a
     * large archive does not need a second full copy in the heap.
     */
    private fun checkStored(
        uri: Uri,
        bytes: ByteArray,
        verifyStream: ((InputStream) -> String?)?,
        verifyBytes: ((ByteArray) -> String?)?
    ): Stored {
        if (verifyBytes != null) {
            val stored = try {
                resolver.openInputStream(uri)?.use { it.readBytes() }
            } catch (e: Exception) {
                null
            } ?: return Stored.Failed(
                "The file was written but could not be read back. It is not verified."
            )
            if (stored.size != bytes.size || !stored.contentEquals(bytes)) {
                return Stored.Failed(
                    "The file holds ${stored.size} byte(s) but ${bytes.size} were written. " +
                        "It is not verified."
                )
            }
            verifyBytes.invoke(stored)?.let { issue ->
                return Stored.Failed("The written ZIP did not pass its content check: $issue")
            }
            return Stored.Ok(stored.size.toLong(), Hashing.sha256(stored))
        }

        val expectedSha = Hashing.sha256(bytes)
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        try {
            resolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (n > 0) {
                        size += n
                        digest.update(buffer, 0, n)
                    }
                }
            } ?: return Stored.Failed(
                "The file was written but could not be read back. It is not verified."
            )
        } catch (e: Exception) {
            return Stored.Failed(
                "The file was written but could not be read back. It is not verified."
            )
        }
        if (size != bytes.size.toLong()) {
            return Stored.Failed(
                "The selected file holds $size byte(s) but ${bytes.size} were written. " +
                    "It is not verified."
            )
        }
        val storedSha = Hashing.hex(digest.digest())
        if (storedSha != expectedSha) {
            return Stored.Failed(
                "The file holds different bytes than were written. It is not verified."
            )
        }
        if (verifyStream != null) {
            val issue = try {
                val input = resolver.openInputStream(uri)
                if (input == null) {
                    "the written file could not be opened again"
                } else {
                    input.use { stream -> verifyStream.invoke(stream) }
                }
            } catch (e: Exception) {
                "the written ZIP could not be checked (${e.message ?: e.javaClass.simpleName})"
            }
            if (issue != null) {
                return Stored.Failed("The written ZIP did not pass its content check: $issue")
            }
        }
        return Stored.Ok(size, storedSha)
    }

    /** Display name of a document URI, or null when the provider does not answer. */
    fun documentName(uri: Uri): String? = SafSupport.displayName(resolver, uri)

    /** A short label for the folder of a document URI. */
    fun documentLocation(uri: Uri): String = SafSupport.locationLabel(uri)

    private fun openForWrite(uri: Uri): java.io.OutputStream? = try {
        resolver.openOutputStream(uri, "wt")
    } catch (e: IllegalArgumentException) {
        resolver.openOutputStream(uri, "w")
    } catch (e: java.io.FileNotFoundException) {
        resolver.openOutputStream(uri, "w")
    }

    private fun childId(tree: Uri, parentId: String, name: String): String? = runCatching {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        resolver.query(
            uri,
            arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val display = cursor.getString(1)
                if (display != null && display.equals(name, ignoreCase = true)) {
                    return@use cursor.getString(0)
                }
            }
            null
        }
    }.getOrNull()
}
