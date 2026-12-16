package com.typhon.peseditor.pes13

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.typhon.peseditor.core.Hashing
import com.typhon.peseditor.saf.SafSupport

/**
 * A folder chosen with Android's Storage Access Framework, read and written as a tree.
 *
 * The folder picker grants access to a tree; every file is reached through the document ids of
 * that tree, so no storage permission is needed and the user keeps control of the directory.
 * Unknown files are read and written like any other file, and every subdirectory is created
 * again at the destination.
 */
class SafFolder(
    private val context: Context,
    private val treeUri: Uri,
    override val label: String
) : Pes13FolderReader, Pes13FolderWriter {

    private val resolver get() = context.contentResolver

    override fun readAll(subPath: String): List<Pes13TreeFile> {
        SafSupport.restrictedTreeReason(treeUri)?.let { throw Pes13Exception(it) }
        val rootId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (e: Exception) {
            throw Pes13Exception(SafSupport.failureMessage("The selected folder could not be read", e))
        }
        val out = ArrayList<Pes13TreeFile>()
        val startId = if (subPath.isEmpty()) rootId else findDirId(rootId, subPath) ?: return out
        walk(startId, subPath, 0, out)
        return out
    }

    private fun findDirId(parentId: String, path: String): String? {
        var current = parentId
        for (segment in path.split('/')) {
            if (segment.isEmpty()) continue
            val child = children(current).firstOrNull { it.name == segment && it.isDir } ?: return null
            current = child.id
        }
        return current
    }

    private fun walk(documentId: String, prefix: String, depth: Int, out: MutableList<Pes13TreeFile>) {
        if (depth > 8) return
        for (child in children(documentId)) {
            val path = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
            if (child.isDir) {
                walk(child.id, path, depth + 1, out)
            } else {
                val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, child.id)
                val size = documentSize(uri)
                if (size != null && size > Pes13FolderIo.MAX_FILE_BYTES) {
                    throw Pes13Exception(
                        "${child.name} is larger than 64 MB, which no PES 2013 save is."
                    )
                }
                val bytes = try {
                    resolver.openInputStream(uri)?.use { stream ->
                        Pes13FolderIo.readBounded(stream, child.name, size)
                    }
                } catch (e: java.util.concurrent.CancellationException) {
                    throw e
                } catch (e: Pes13Exception) {
                    throw e
                } catch (e: SecurityException) {
                    throw Pes13Exception(
                        "Access to the selected folder was revoked before ${child.name} could be read. " +
                            "Pick the folder again."
                    )
                } catch (e: Exception) {
                    throw Pes13Exception(SafSupport.failureMessage("Could not read ${child.name}", e))
                } ?: throw Pes13Exception("Could not read ${child.name} from the selected folder.")
                out.add(Pes13TreeFile(path, bytes))
            }
        }
    }

    private fun documentSize(uri: Uri): Long? {
        val cursor = try {
            resolver.query(uri, arrayOf(Document.COLUMN_SIZE), null, null, null)
        } catch (e: Exception) {
            null
        } ?: return null
        cursor.use {
            if (it.moveToFirst() && !it.isNull(0)) return it.getLong(0)
        }
        return null
    }

    private class Child(val id: String, val name: String, val isDir: Boolean)

    private fun children(documentId: String): List<Child> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
        val out = ArrayList<Child>()
        val cursor = try {
            resolver.query(
                uri,
                arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE),
                null, null, null
            )
        } catch (e: SecurityException) {
            throw Pes13Exception(
                "Access to the selected folder was denied or revoked. Pick the folder again."
            )
        } catch (e: Exception) {
            throw Pes13Exception(SafSupport.failureMessage("The selected folder could not be listed", e))
        }
        cursor?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                val mime = cursor.getString(2)
                out.add(Child(id, name, mime == Document.MIME_TYPE_DIR))
            }
        } ?: throw Pes13Exception("The selected folder could not be listed by its provider.")
        return out
    }

    /**
     * Writes every file below the tree root. A directory that already holds a file of the same
     * name gets that file replaced through its document, so no duplicate is created.
     */
    override fun writeAll(files: Map<String, ByteArray>) {
        SafSupport.restrictedTreeReason(treeUri)?.let { throw Pes13Exception(it) }
        val rootId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (e: Exception) {
            throw Pes13Exception(SafSupport.failureMessage("The destination folder could not be opened", e))
        }
        val dirIds = HashMap<String, String>()
        dirIds[""] = rootId
        for ((path, bytes) in files) {
            val dir = path.substringBeforeLast('/', "")
            val name = path.substringAfterLast('/')
            val parentId = ensureDir(dir, dirIds)
            writeFile(parentId, name, bytes)
        }
    }

    private fun ensureDir(path: String, cache: HashMap<String, String>): String {
        cache[path]?.let { return it }
        val parent = ensureDir(path.substringBeforeLast('/', ""), cache)
        val name = path.substringAfterLast('/')
        val existing = children(parent).firstOrNull { it.name == name && it.isDir }
        val id = existing?.id ?: run {
            val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parent)
            val created = try {
                DocumentsContract.createDocument(resolver, parentUri, Document.MIME_TYPE_DIR, name)
            } catch (e: SecurityException) {
                throw Pes13Exception(
                    "Access to the destination folder was denied or revoked. Pick the folder again."
                )
            } catch (e: UnsupportedOperationException) {
                throw Pes13Exception(
                    "The provider does not support creating the folder $name at the destination."
                )
            } catch (e: Exception) {
                throw Pes13Exception(SafSupport.failureMessage("Could not create the folder $name", e))
            } ?: throw Pes13Exception(
                "The provider does not support creating the folder $name at the destination."
            )
            DocumentsContract.getDocumentId(created)
        }
        cache[path] = id
        return id
    }

    private fun writeFile(parentId: String, name: String, bytes: ByteArray) {
        val existing = children(parentId).firstOrNull { it.name == name && !it.isDir }
        val target = if (existing != null) {
            DocumentsContract.buildDocumentUriUsingTree(treeUri, existing.id)
        } else {
            val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId)
            try {
                DocumentsContract.createDocument(resolver, parentUri, "application/octet-stream", name)
            } catch (e: SecurityException) {
                throw Pes13Exception(
                    "Access to the destination folder was denied or revoked before $name could be created."
                )
            } catch (e: UnsupportedOperationException) {
                throw Pes13Exception("The provider does not support creating $name at the destination.")
            } catch (e: Exception) {
                throw Pes13Exception(SafSupport.failureMessage("Could not create $name", e))
            } ?: throw Pes13Exception(
                "The provider does not support creating $name at the destination."
            )
        }
        // No rename, delete or seek is assumed: write the stream and let the caller read it back.
        val stream = try {
            openForWrite(target)
        } catch (e: SecurityException) {
            throw Pes13Exception("Access to the destination was denied or revoked before writing $name.")
        } catch (e: Exception) {
            throw Pes13Exception(SafSupport.failureMessage("Could not open $name for writing", e))
        } ?: throw Pes13Exception(
            "The provider does not support writing $name at the destination."
        )
        try {
            stream.use { out ->
                out.write(bytes)
                out.flush()
            }
        } catch (e: Exception) {
            throw Pes13Exception(SafSupport.failureMessage("Could not write $name", e))
        }
    }

    /** Tries truncate mode first, then plain write mode for providers that reject "wt". */
    private fun openForWrite(uri: Uri): java.io.OutputStream? {
        return try {
            resolver.openOutputStream(uri, "wt")
        } catch (e: IllegalArgumentException) {
            resolver.openOutputStream(uri, "w")
        } catch (e: java.io.FileNotFoundException) {
            resolver.openOutputStream(uri, "w")
        }
    }

    /** SHA-256 of the folder as it stands in the tree, or null when a file cannot be read. */
    fun folderHash(subPath: String = ""): String? = runCatching {
        Pes13Session.folderHash(readAll(subPath).associate { it.path to it.bytes })
    }.getOrNull()

    companion object {
        /** A folder name that cannot escape the destination tree. */
        fun safeFolderName(label: String): String {
            val cleaned = label.map { if (it.isLetterOrDigit() || it in " -_.") it else '_' }.joinToString("")
            return cleaned.trim().ifEmpty { "KONAMI" }
        }

        fun describe(uri: Uri): String = Hashing.hex(uri.toString().toByteArray()).take(8)
    }
}
