package com.typhon.peseditor.saf

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.typhon.peseditor.core.Hashing
import com.typhon.peseditor.export.DeliveryResult
import com.typhon.peseditor.export.SafExport
import com.typhon.peseditor.pes13.Pes13Exception
import com.typhon.peseditor.pes13.SafFolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.io.FileNotFoundException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Storage Access Framework checks with a provider that behaves like a document provider:
 * file and folder import/export, ACTION_CREATE_DOCUMENT writing, persisted locations, cancelled
 * pickers, revoked access, provider errors, unsupported create/open operations and read-back
 * export integrity.
 */
@RunWith(RobolectricTestRunner::class)
class SafTest {

    companion object {
        const val AUTHORITY = "com.typhon.peseditor.test.saf"
    }

    private data class Node(
        val id: String,
        val name: String,
        val mime: String,
        val parent: String?,
        val file: File
    )

    private class FakeDocumentsProvider : ContentProvider() {
        val nodes = LinkedHashMap<String, Node>()
        val rootId = "primary:Documents/KONAMI"
        private var counter = 0
        var deny = false
        var unsupportedCreate = false
        var unsupportedOpen = false
        var swallowWrites = false
        private lateinit var rootDir: File

        override fun onCreate(): Boolean {
            rootDir = File(context!!.cacheDir, "fake-saf-" + System.nanoTime()).apply { mkdirs() }
            val rootFile = File(rootDir, "KONAMI")
            val root = Node(rootId, "KONAMI", Document.MIME_TYPE_DIR, null, rootFile)
            nodes[rootId] = root
            rootFile.mkdirs()
            return true
        }

        private fun checkDeny() {
            if (deny) throw SecurityException("Permission Denial: access revoked")
        }

        fun add(parent: String, name: String, mime: String, bytes: ByteArray? = null): Node {
            val parentNode = nodes[parent] ?: nodes.getValue(rootId)
            var id = "${parentNode.id}/$name"
            while (nodes.containsKey(id)) id = "${parentNode.id}/$name~${++counter}"
            val file = if (mime == Document.MIME_TYPE_DIR) {
                File(parentNode.file, name).apply { mkdirs() }
            } else {
                File(parentNode.file, "$name~${counter}").apply {
                    if (bytes != null) writeBytes(bytes) else writeBytes(ByteArray(0))
                }
            }
            val node = Node(id, name, mime, parentNode.id, file)
            nodes[id] = node
            return node
        }

        private fun nodeOf(uri: Uri): Node? {
            val segments = uri.pathSegments
            val id = if (segments.lastOrNull() == "children") {
                segments.getOrNull(segments.size - 2)
            } else {
                segments.lastOrNull()
            }
            return nodes[id]
        }

        private fun children(uri: Uri): List<Node>? {
            val node = nodeOf(uri) ?: return null
            return nodes.values.filter { it.parent == node.id }
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor? {
            checkDeny()
            val columns = projection ?: arrayOf(
                Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE
            )
            val cursor = MatrixCursor(columns)
            val isChildren = uri.pathSegments.lastOrNull() == "children"
            val rows = if (isChildren) children(uri) ?: emptyList() else listOfNotNull(nodeOf(uri))
            for (node in rows) {
                cursor.addRow(columns.map { column ->
                    when (column) {
                        Document.COLUMN_DOCUMENT_ID -> node.id
                        Document.COLUMN_DISPLAY_NAME -> node.name
                        Document.COLUMN_MIME_TYPE -> node.mime
                        Document.COLUMN_SIZE -> node.file.length()
                        Document.COLUMN_LAST_MODIFIED -> 0L
                        Document.COLUMN_FLAGS -> 0
                        else -> null
                    }
                })
            }
            return cursor
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            checkDeny()
            if (unsupportedOpen) throw FileNotFoundException("Unsupported operation")
            val node = nodeOf(uri) ?: throw FileNotFoundException("No such document")
            if (!node.file.exists()) {
                if (!node.file.parentFile!!.exists()) throw FileNotFoundException("No parent folder")
                node.file.writeBytes(ByteArray(0))
            }
            val pfdMode = when {
                mode == "r" -> ParcelFileDescriptor.MODE_READ_ONLY
                mode.startsWith("wt") ->
                    ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or
                        ParcelFileDescriptor.MODE_TRUNCATE
                else -> ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE
            }
            val target = if (mode == "r") {
                node.file
            } else if (swallowWrites) {
                File(rootDir, "discard-${node.id.hashCode()}").apply {
                    if (!exists()) writeBytes(ByteArray(0))
                }
            } else {
                node.file
            }
            return ParcelFileDescriptor.open(target, pfdMode)
        }

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
            checkDeny()
            if (method != "android:createDocument") return super.call(method, arg, extras)
            if (unsupportedCreate) throw UnsupportedOperationException("Provider does not support createDocument")
            val parentUri = extras?.getParcelable<Uri>("uri") ?: return null
            val parent = nodeOf(parentUri) ?: return null
            val mimeKey = extras.keySet().firstOrNull { it.contains("mime", ignoreCase = true) }
            val nameKey = extras.keySet().firstOrNull { it.contains("display", ignoreCase = true) || it.contains("name", ignoreCase = true) }
            val mime = (mimeKey?.let { extras.getString(it) }) ?: "application/octet-stream"
            val name = (nameKey?.let { extras.getString(it) }) ?: "unnamed"
            val node = add(parent.id, name, mime)
            val uri = DocumentsContract.buildDocumentUriUsingTree(
                DocumentsContract.buildTreeDocumentUri(AUTHORITY, rootId), node.id
            )
            return Bundle().apply { putParcelable("uri", uri) }
        }

        override fun getType(uri: Uri): String? = nodeOf(uri)?.mime
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(
            uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?
        ): Int = 0
    }

    private lateinit var provider: FakeDocumentsProvider
    private lateinit var context: Context
    private lateinit var tree: Uri

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        provider = Robolectric.buildContentProvider(FakeDocumentsProvider::class.java)
            .create(AUTHORITY)
            .get()
        tree = DocumentsContract.buildTreeDocumentUri(AUTHORITY, provider.rootId)
    }

    private fun zipBytes(name: String, content: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(content.toByteArray())
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    private fun documentUri(id: String): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree, id)

    // ----------------------------------------------------------- file import

    @Test
    fun `file import reads the selected document name, location and bytes`() {
        val bytes = zipBytes("save.bin", "data")
        val saved = provider.add("root", "PES2018_ML.zip", "application/zip", bytes)
        val uri = documentUri(saved.id)

        assertEquals("PES2018_ML.zip", SafSupport.displayName(context.contentResolver, uri))
        assertEquals("KONAMI", SafSupport.locationLabel(uri))
        val read = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        assertTrue(bytes.contentEquals(read))
        assertEquals(Hashing.sha256(bytes), Hashing.sha256(read))
    }

    @Test
    fun `cancelled import and export report no file change`() {
        val state = com.typhon.peseditor.ui.BudgetState(
            scope = CoroutineScope(Dispatchers.Unconfined),
            themeStorage = object : com.typhon.peseditor.ui.ThemeStorage {
                override fun read(key: String): String? = null
                override fun write(key: String, value: String) = Unit
            },
            currencyStorage = com.typhon.peseditor.ui.MemoryCurrencyStorage(),
            safLocations = MemorySafLocations()
        )
        state.cancelImport()
        assertTrue(state.banner!!.contains("cancelled"))
        state.cancelDelivery()
        assertNull(state.pendingExport)
        assertTrue(state.banner!!.contains("cancelled"))
    }

    // --------------------------------------------------------- folder import

    @Test
    fun `folder import returns every file with its relative path`() {
        val save = provider.add("root", "save", Document.MIME_TYPE_DIR)
        provider.add(save.id, "ML01.bin", "application/octet-stream", ByteArray(4) { 1 })
        val other = provider.add("root", "settings.dat", "application/octet-stream", byteArrayOf(9))

        val reader = SafFolder(context, tree, "KONAMI")
        val files = reader.readAll()
        assertEquals(
            listOf("save/ML01.bin", "settings.dat").toSet(),
            files.map { it.path }.toSet()
        )
        assertTrue(files.first { it.path == "save/ML01.bin" }.bytes.contentEquals(ByteArray(4) { 1 }))
        assertTrue(files.first { it.path == "settings.dat" }.bytes.contentEquals(byteArrayOf(9)))
        assertEquals(other.id, provider.nodes.values.first { it.name == "settings.dat" }.id)
    }

    // ------------------------------------------------- folder export + integrity

    @Test
    fun `folder export writes files and reads them back with a verified hash`() {
        val saf = SafExport(context)
        val bytes = zipBytes("save/MY01.bin", "hello")
        val result = saf.write(tree, "PES2013_export.zip", bytes, overwrite = false)
        assertTrue(result.toString(), result is DeliveryResult.Written)
        result as DeliveryResult.Written
        assertEquals("PES2013_export.zip", result.name)
        assertEquals("KONAMI", result.folder)
        assertEquals(bytes.size.toLong(), result.size)
        assertEquals(Hashing.sha256(bytes), result.sha256)

        // The stored file is the exact ZIP, not only the provider's metadata.
        val stored = provider.nodes.values.first { it.name == "PES2013_export.zip" }
        assertTrue(bytes.contentEquals(stored.file.readBytes()))
        // No duplicate when overwrite is false.
        val again = saf.write(tree, "PES2013_export.zip", bytes, overwrite = false)
        assertTrue(again is DeliveryResult.Collision)

        // PES 2013 folder writer creates subfolders and files through the same tree.
        val folder = SafFolder(context, tree, "KONAMI")
        val files = mapOf(
            "KONAMI/Pro Evolution Soccer 2013/save/ML01.bin" to ByteArray(8) { 2 },
            "KONAMI/Pro Evolution Soccer 2013/settings.dat" to byteArrayOf(7)
        )
        folder.writeAll(files)
        val back = folder.readAll("KONAMI").associate { it.path.removePrefix("KONAMI/") to it.bytes }
        assertEquals(files.keys.map { it.removePrefix("KONAMI/") }.toSet(), back.keys)
        assertTrue(files["KONAMI/Pro Evolution Soccer 2013/save/ML01.bin"]!!.contentEquals(
            back.getValue("Pro Evolution Soccer 2013/save/ML01.bin")
        ))
        assertTrue(files["KONAMI/Pro Evolution Soccer 2013/settings.dat"]!!.contentEquals(
            back.getValue("Pro Evolution Soccer 2013/settings.dat")
        ))
        assertEquals("KONAMI", folder.label)
    }

    // ------------------------------------------- individual file (CreateDocument)

    @Test
    fun `create document export writes the selected file and verifies its content`() {
        val saf = SafExport(context)
        val target = provider.add("root", "Chosen.zip", "application/zip", ByteArray(0))
        val bytes = zipBytes("PES2018_ML.zip", "save-data")
        var checked = false
        val result = saf.writeDocument(documentUri(target.id), "Chosen.zip", bytes) { stored ->
            checked = true
            if (stored.contentEquals(bytes)) null else "mismatch"
        }
        assertTrue(result.toString(), result is DeliveryResult.Written)
        result as DeliveryResult.Written
        assertEquals("Chosen.zip", result.name)
        assertEquals("KONAMI", result.folder)
        assertEquals(bytes.size.toLong(), result.size)
        assertEquals(Hashing.sha256(bytes), result.sha256)
        assertTrue(checked)
        assertTrue(bytes.contentEquals(target.file.readBytes()))
        assertEquals("Chosen.zip", saf.documentName(documentUri(target.id)))
        assertEquals("KONAMI", saf.documentLocation(documentUri(target.id)))
    }

    @Test
    fun `create document export passes streaming content verification`() {
        val saf = SafExport(context)
        val target = provider.add("root", "Chosen.zip", "application/zip", ByteArray(0))
        val bytes = zipBytes("PES2017_ML.zip", "save-data")
        var checked = false
        val result = saf.writeDocument(documentUri(target.id), "Chosen.zip", bytes, verifyStoredStream = { input ->
            checked = true
            val stored = input.readBytes()
            if (stored.contentEquals(bytes)) null else "mismatch"
        })
        assertTrue("a valid stream check must report Written: $result", result is DeliveryResult.Written)
        assertTrue(checked)
        result as DeliveryResult.Written
        assertEquals(bytes.size.toLong(), result.size)
        assertEquals(Hashing.sha256(bytes), result.sha256)
        assertTrue(bytes.contentEquals(target.file.readBytes()))
    }

    @Test
    fun `create document export rejects a streaming content failure`() {
        val saf = SafExport(context)
        val target = provider.add("root", "Chosen.zip", "application/zip", ByteArray(0))
        val result = saf.writeDocument(
            documentUri(target.id),
            "Chosen.zip",
            zipBytes("a", "b"),
            verifyStoredStream = { "bad CRC" }
        )
        assertTrue(result is DeliveryResult.Failed)
        val message = (result as DeliveryResult.Failed).message
        assertTrue(message, message.contains("content check") && message.contains("bad CRC"))
    }

    @Test
    fun `folder export passes streaming content verification`() {
        val saf = SafExport(context)
        val bytes = zipBytes("save/MY01.bin", "hello")
        val result = saf.write(
            tree,
            "PES2017_export.zip",
            bytes,
            overwrite = false,
            verifyStoredStream = { input ->
                val stored = input.readBytes()
                if (stored.contentEquals(bytes)) null else "mismatch"
            }
        )
        assertTrue("a valid folder stream check must report Written: $result", result is DeliveryResult.Written)
    }

    @Test
    fun `create document export fails when the stored bytes do not match`() {
        val saf = SafExport(context)
        val target = provider.add("root", "Chosen.zip", "application/zip", byteArrayOf(1, 2, 3))
        provider.swallowWrites = true
        val result = saf.writeDocument(documentUri(target.id), "Chosen.zip", zipBytes("a", "b"))
        assertTrue(result is DeliveryResult.Failed)
        assertTrue((result as DeliveryResult.Failed).message, (result as DeliveryResult.Failed).message.contains("not verified"))
    }

    @Test
    fun `content verification failure rejects a matching file`() {
        val saf = SafExport(context)
        val target = provider.add("root", "Chosen.zip", "application/zip", ByteArray(0))
        val result = saf.writeDocument(documentUri(target.id), "Chosen.zip", zipBytes("a", "b")) { "bad CRC" }
        assertTrue(result is DeliveryResult.Failed)
        assertTrue((result as DeliveryResult.Failed).message.contains("bad CRC"))
    }

    // ---------------------------------------------------- persistent permissions

    @Test
    fun `persisted locations remember the last file and folder`() {
        val locations = PrefSafLocations(context)
        locations.remember(SafKeys.IMPORT_FILE, "content://a/1", "Download/PES2018_ML.zip")
        locations.remember(SafKeys.PES13_EXPORT_FOLDER, "content://b/tree/x", "Download")
        val again = PrefSafLocations(context)
        assertEquals("content://a/1", again.uri(SafKeys.IMPORT_FILE))
        assertEquals("Download/PES2018_ML.zip", again.label(SafKeys.IMPORT_FILE))
        assertEquals("content://b/tree/x", again.uri(SafKeys.PES13_EXPORT_FOLDER))
        assertEquals("Download", again.label(SafKeys.PES13_EXPORT_FOLDER))
    }

    @Test
    fun `persistable permission is requested and reported for read or write`() {
        val saved = provider.add("root", "PES2018_ML.zip", "application/zip", ByteArray(1))
        val fileUri = documentUri(saved.id)
        val result = SafSupport.takePersistable(context.contentResolver, fileUri, write = false)
        assertTrue(result == PersistResult.PERSISTED || result == PersistResult.NOT_SUPPORTED)
        val treeResult = SafSupport.takePersistable(context.contentResolver, tree, write = true)
        assertTrue(treeResult == PersistResult.PERSISTED || treeResult == PersistResult.NOT_SUPPORTED)
    }

    @Test
    fun `locations survive state helpers for PES 2013 folder picks`() {
        val root = kotlin.io.path.createTempDirectory("typhon-saf-state").toFile()
        val locations = MemorySafLocations()
        val state = com.typhon.peseditor.ui.Pes13State(
            scope = CoroutineScope(Dispatchers.Unconfined),
            backupRoot = File(root, "backups"),
            safLocations = locations,
            ioDispatcher = Dispatchers.Unconfined
        )
        state.rememberImportLocation("content://tree/root", "KONAMI")
        state.rememberExportLocation("content://tree/export", "Download")
        assertEquals(Uri.parse("content://tree/root"), state.importFolderStartUri())
        assertEquals(Uri.parse("content://tree/export"), state.exportFolderStartUri())
        assertEquals("Download", state.exportDestination)
        state.cancelFolderPick()
        assertTrue(state.banner!!.contains("cancelled"))
        state.cancelExport()
        assertTrue(state.banner!!.contains("cancelled"))
    }

    // --------------------------------------------------------- restricted trees

    @Test
    fun `Android data and obb trees are rejected on Android 11 and newer`() {
        val data = DocumentsContract.buildTreeDocumentUri(
            AUTHORITY, "primary:Android/data/com.konami.pes2013/files/KONAMI"
        )
        val obb = DocumentsContract.buildTreeDocumentUri(
            AUTHORITY, "primary:Android/obb/com.konami.pes2013"
        )
        val android = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "primary:Android")
        val safe = DocumentsContract.buildTreeDocumentUri(
            AUTHORITY, "primary:Documents/KONAMI/Pro Evolution Soccer 2013/save"
        )
        for (sdk in listOf(30, 31, 33, 34)) {
            assertNotNull(SafSupport.restrictedTreeReason(data, sdk))
            assertNotNull(SafSupport.restrictedTreeReason(obb, sdk))
            assertNotNull(SafSupport.restrictedTreeReason(android, sdk))
            assertNull(SafSupport.restrictedTreeReason(safe, sdk))
            assertTrue(
                SafSupport.restrictedTreeReason(data, sdk)!!.contains("does not bypass this restriction")
            )
        }
        // Before Android 11 the picker path is not classified as blocked.
        assertNull(SafSupport.restrictedTreeReason(data, 29))
        assertTrue(SafSupport.ANDROID_DATA_NOTICE.contains("Android/data"))
        assertTrue(SafSupport.ANDROID_DATA_NOTICE.contains("no root"))
    }

    @Test
    fun `blocked tree is refused before any folder read or write`() {
        val blocked = DocumentsContract.buildTreeDocumentUri(
            AUTHORITY, "primary:Android/data/com.konami.pes2013/files/KONAMI"
        )
        val saf = SafExport(context)
        val export = saf.write(blocked, "x.zip", zipBytes("a", "b"), overwrite = true)
        assertTrue(export is DeliveryResult.Failed)
        assertTrue((export as DeliveryResult.Failed).message.contains("Android/data"))
        val folder = SafFolder(context, blocked, "KONAMI")
        val error = runCatching { folder.readAll() }.exceptionOrNull()
        assertTrue(error is Pes13Exception)
        assertTrue(error!!.message!!.contains("Android/data"))
    }

    // -------------------------------------------- revocation and provider errors

    @Test
    fun `revoked folder access is reported for read and write`() {
        val save = provider.add("root", "save", Document.MIME_TYPE_DIR)
        provider.add(save.id, "ML01.bin", "application/octet-stream", ByteArray(2))
        val folder = SafFolder(context, tree, "KONAMI")
        provider.deny = true

        val read = runCatching { folder.readAll() }.exceptionOrNull()
        assertTrue(read is Pes13Exception)
        assertTrue(read!!.message!!.contains("revoked", ignoreCase = true))

        val write = runCatching { folder.writeAll(mapOf("KONAMI/save/ML01.bin" to ByteArray(1))) }
            .exceptionOrNull()
        assertTrue(write is Pes13Exception)
        assertTrue(write!!.message!!.contains("revoked", ignoreCase = true) || write.message!!.contains("denied"))
    }

    @Test
    fun `revoked export access and provider errors return failures, not written files`() {
        val saf = SafExport(context)
        val target = provider.add("root", "Chosen.zip", "application/zip", ByteArray(1))
        val bytes = zipBytes("a", "b")
        provider.deny = true
        val folderResult = saf.write(tree, "x.zip", bytes, overwrite = true)
        assertTrue(folderResult is DeliveryResult.Failed)
        assertTrue((folderResult as DeliveryResult.Failed).message, (folderResult as DeliveryResult.Failed).message.contains("denied or revoked"))
        val docResult = saf.writeDocument(documentUri(target.id), "Chosen.zip", bytes)
        assertTrue(docResult is DeliveryResult.Failed)
        assertTrue((docResult as DeliveryResult.Failed).message, (docResult as DeliveryResult.Failed).message.contains("denied or revoked"))

        provider.deny = false
        provider.unsupportedOpen = true
        val folderError = saf.write(tree, "x.zip", bytes, overwrite = true)
        assertTrue(folderError is DeliveryResult.Failed)
        val docError = saf.writeDocument(documentUri(target.id), "Chosen.zip", bytes)
        assertTrue(docError is DeliveryResult.Failed)
    }

    @Test
    fun `unsupported provider create operations are reported clearly`() {
        val saf = SafExport(context)
        val bytes = zipBytes("a", "b")
        provider.unsupportedCreate = true
        val result = saf.write(tree, "x.zip", bytes, overwrite = false)
        assertTrue(result is DeliveryResult.Failed)
        assertTrue(
            (result as DeliveryResult.Failed).message,
            (result as DeliveryResult.Failed).message.contains("does not support creating")
        )

        val folder = SafFolder(context, tree, "KONAMI")
        val error = runCatching {
            folder.writeAll(mapOf("KONAMI/newdir/ML01.bin" to bytes))
        }.exceptionOrNull()
        assertTrue("error was $error", error is Pes13Exception)
        assertTrue(error!!.message!!, error.message!!.contains("does not support creating"))
    }

    @Test
    fun `missing document fails with a clear message`() {
        val saf = SafExport(context)
        val missing = documentUri("does-not-exist")
        val result = saf.writeDocument(missing, "x.zip", zipBytes("a", "b"))
        assertTrue(result is DeliveryResult.Failed)
        assertFalse(result.toString().contains("Written"))
    }
}
