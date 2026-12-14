package com.typhon.peseditor

import com.typhon.peseditor.core.Hashing
import com.typhon.peseditor.export.ExportJournal
import com.typhon.peseditor.export.ExportRecord
import com.typhon.peseditor.export.ExportResult
import com.typhon.peseditor.export.ExportState
import com.typhon.peseditor.export.MediaExport
import com.typhon.peseditor.export.MediaGateway
import com.typhon.peseditor.export.MediaRow
import com.typhon.peseditor.export.OperationIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

class MediaExportTest {

    private val app = "com.typhon.peseditor"

    private class FakeGateway : MediaGateway {
        class Entry(var name: String, var owner: String?, var pending: Boolean, var data: ByteArray, var uri: String) {
            var deleted = false
        }

        val rows = LinkedHashMap<String, Entry>()
        private var next = 1
        var failWrite = false
        var failPublish = false
        var reportedSize: Long? = null
        var defaultOwner: String? = "com.typhon.peseditor"
        var failRow = false
        /** Android reports SIZE 0 for a row that is still pending; this fake can do the same. */
        var hideSizeWhilePending = false
        /** Write this many bytes instead of all of them, to model a truncated write. */
        var truncateTo: Int = -1
        var lastFolder: String? = null

        override fun insertPending(
            displayName: String,
            mimeType: String,
            size: Long,
            folder: String
        ): String? {
            val uri = "content://media/downloads/${next++}"
            rows[uri] = Entry(displayName, null, true, ByteArray(0), uri)
            lastFolder = folder
            return uri
        }

        override fun write(uri: String): OutputStream {
            if (failWrite) throw IllegalStateException("write failed")
            val entry = rows.getValue(uri)
            return object : ByteArrayOutputStream() {
                override fun close() {
                    val all = toByteArray()
                    entry.data = if (truncateTo in 0 until all.size) all.copyOf(truncateTo) else all
                    super.close()
                }
            }
        }

        override fun read(uri: String): InputStream = ByteArrayInputStream(rows.getValue(uri).data)

        override fun row(uri: String): MediaRow? {
            if (failRow) throw IllegalStateException("provider failure")
            return rows[uri]?.let { rowOf(it) }
        }

        override fun findByToken(token: String): List<MediaRow> =
            rows.values.filter { it.name.contains(token) }.map { rowOf(it) }

        override fun setPending(uri: String, pending: Boolean): Boolean {
            if (!pending && failPublish) return false
            rows.getValue(uri).pending = pending
            return true
        }

        override fun delete(uri: String): Boolean {
            rows[uri]?.deleted = true
            rows.remove(uri)
            return true
        }

        private fun rowOf(e: Entry): MediaRow = MediaRow(
            uri = e.uri,
            ownerPackage = e.owner ?: defaultOwner,
            displayName = e.name,
            pending = e.pending,
            size = reportedSize ?: if (hideSizeWhilePending && e.pending) {
                0L
            } else {
                e.data.size.toLong()
            },
            sha256 = if (reportedSize != null) null else Hashing.sha256(e.data)
        )
    }

    private fun journal(): ExportJournal {
        val file = File(kotlin.io.path.createTempDirectory("typhon-export").toFile(), "export.json")
        return ExportJournal(file)
    }

    private fun export(gateway: FakeGateway, journal: ExportJournal, bytes: ByteArray): ExportResult =
        MediaExport(gateway, journal, app, clock = { 1L }, newId = { "abcdef0123456789" })
            .export(bytes, "PES2018_ML_Export.zip")

    @Test
    fun `export publishes only after a matching read-back`() {
        val gateway = FakeGateway()
        val journal = journal()
        val bytes = ByteArray(300) { it.toByte() }
        val result = export(gateway, journal, bytes)
        assertTrue(result is ExportResult.Published)
        val row = gateway.rows.values.single()
        assertFalse(row.pending)
        assertTrue(bytes.contentEquals(row.data))
        assertNull("journal cleared after publish", journal.load())
    }

    @Test
    fun `failed write removes the pending row and never publishes`() {
        val gateway = FakeGateway().apply { failWrite = true }
        val journal = journal()
        val result = export(gateway, journal, byteArrayOf(1, 2, 3))
        assertTrue(result is ExportResult.Failed)
        assertTrue(gateway.rows.isEmpty())
        assertNull(journal.load())
    }

    @Test
    fun `publish failure leaves nothing visible and reports failure`() {
        val gateway = FakeGateway().apply { failPublish = true }
        val journal = journal()
        val result = export(gateway, journal, byteArrayOf(1, 2, 3))
        assertTrue(result is ExportResult.Failed)
        assertTrue(gateway.rows.isEmpty())
    }

    private fun pendingComplete(token: String, bytes: ByteArray): Pair<FakeGateway, ExportJournal> {
        val gateway = FakeGateway()
        val journal = journal()
        val uri = gateway.insertPending(
            "PES2018_ML-TYPHON-$token.zip",
            MediaExport.MIME,
            bytes.size.toLong(),
            MediaExport.FOLDER
        )!!
        gateway.rows.getValue(uri).data = bytes
        journal.save(
            ExportRecord(
                opId = token,
                requestedName = "PES2018_ML-TYPHON-$token.zip",
                uri = uri,
                expectedSha256 = Hashing.sha256(bytes),
                expectedSize = bytes.size.toLong(),
                state = ExportState.WRITING,
                createdAt = 1
            )
        )
        return gateway to journal
    }

    @Test
    fun `recovery publishes a complete pending row found by token`() {
        val token = "0123456789abcdef"
        val (gateway, journal) = pendingComplete(token, ByteArray(50) { 7 })
        val result = MediaExport(gateway, journal, app, newId = { token }).recover()
        assertTrue(result is ExportResult.Published)
        assertTrue((result as ExportResult.Published).recovered)
        assertFalse(gateway.rows.values.single().pending)
    }

    @Test
    fun `recovery deletes only an incomplete pending row`() {
        val token = "1111111111111111"
        val (gateway, journal) = pendingComplete(token, ByteArray(50) { 7 })
        val uri = gateway.rows.keys.single()
        gateway.rows.getValue(uri).data = byteArrayOf(1, 2, 3)
        val result = MediaExport(gateway, journal, app).recover()
        assertTrue(result is ExportResult.Failed)
        assertTrue(gateway.rows.isEmpty())
    }

    @Test
    fun `recovery finds a row when the URI was never journaled`() {
        val token = "2222222222222222"
        val bytes = ByteArray(64) { 3 }
        val gateway = FakeGateway()
        gateway.insertPending(
            "PES2018_ML-TYPHON-$token.zip",
            MediaExport.MIME,
            bytes.size.toLong(),
            MediaExport.FOLDER
        )
        gateway.rows.values.first().data = bytes
        val journal = journal()
        journal.save(
            ExportRecord(token, "PES2018_ML-TYPHON-$token.zip", null, Hashing.sha256(bytes), bytes.size.toLong(), ExportState.PENDING_INSERT, 1)
        )
        val result = MediaExport(gateway, journal, app).recover()
        assertTrue(result is ExportResult.Published)
    }

    @Test
    fun `visible row with a wrong hash is never deleted`() {
        val token = "3333333333333333"
        val bytes = ByteArray(20) { 5 }
        val gateway = FakeGateway()
        val uri = gateway.insertPending(
            "PES2018_ML-TYPHON-$token.zip",
            MediaExport.MIME,
            bytes.size.toLong(),
            MediaExport.FOLDER
        )!!
        gateway.rows.getValue(uri).apply { pending = false; data = bytes }
        val journal = journal()
        journal.save(
            ExportRecord(token, "PES2018_ML-TYPHON-$token.zip", uri, Hashing.sha256(byteArrayOf(9)), bytes.size.toLong(), ExportState.VERIFIED, 1)
        )
        val result = MediaExport(gateway, journal, app).recover()
        assertTrue(result is ExportResult.Failed)
        assertNotNull("visible file must stay", gateway.rows[uri])
    }

    @Test
    fun `crash after publishing before the journal update is completed without rewriting`() {
        val token = "4444444444444444"
        val bytes = ByteArray(30) { 1 }
        val gateway = FakeGateway()
        val uri = gateway.insertPending(
            "PES2018_ML-TYPHON-$token.zip",
            MediaExport.MIME,
            bytes.size.toLong(),
            MediaExport.FOLDER
        )!!
        gateway.rows.getValue(uri).apply { pending = false; data = bytes }
        val journal = journal()
        journal.save(
            ExportRecord(token, "PES2018_ML-TYPHON-$token.zip", uri, Hashing.sha256(bytes), bytes.size.toLong(), ExportState.VERIFIED, 1)
        )
        val result = MediaExport(gateway, journal, app).recover()
        assertTrue(result is ExportResult.Published)
        assertNull(journal.load())
    }

    @Test
    fun `two token matches are refused and nothing is deleted`() {
        val token = "5555555555555555"
        val gateway = FakeGateway()
        gateway.insertPending("PES2018_ML-TYPHON-$token.zip", MediaExport.MIME, 1, MediaExport.FOLDER)
        gateway.insertPending("PES2018_ML-TYPHON-$token.zip", MediaExport.MIME, 1, MediaExport.FOLDER)
        val journal = journal()
        journal.save(
            ExportRecord(token, "PES2018_ML-TYPHON-$token.zip", null, "0".repeat(64), 1, ExportState.WRITING, 1)
        )
        val result = MediaExport(gateway, journal, app).recover()
        assertTrue(result is ExportResult.Refused)
        assertEquals(2, gateway.rows.size)
    }

    @Test
    fun `foreign owner is refused`() {
        val token = "6666666666666666"
        val gateway = FakeGateway()
        val uri = gateway.insertPending(
            "PES2018_ML-TYPHON-$token.zip",
            MediaExport.MIME,
            3,
            MediaExport.FOLDER
        )!!
        gateway.rows.getValue(uri).apply { owner = "com.other.app"; data = byteArrayOf(1, 2, 3) }
        val journal = journal()
        journal.save(ExportRecord(token, "x", uri, Hashing.sha256(byteArrayOf(1, 2, 3)), 3, ExportState.WRITING, 1))
        val result = MediaExport(gateway, journal, app).recover()
        assertTrue(result is ExportResult.Refused)
        assertNotNull(gateway.rows[uri])
    }

    @Test
    fun `journal round trip and corrupt file`() {
        val journal = journal()
        val record = ExportRecord("a".repeat(16), "name", null, "b".repeat(64), 12, ExportState.WRITING, 5)
        journal.save(record)
        assertEquals(record, journal.load())
        journal.file.writeText("{broken")
        assertNull(journal.load())
    }

    @Test
    fun `operation ids are 16 hex characters and differ`() {
        val ids = (1..50).map { OperationIds.next() }.toSet()
        assertEquals(50, ids.size)
        assertTrue(ids.all { it.length == 16 && it.all { c -> c in "0123456789abcdef" } })
    }

    @Test
    fun `null ownership is never enough to delete a pending row`() {
        val token = "7777777777777777"
        val (gateway, journal) = pendingComplete(token, ByteArray(20) { 2 })
        gateway.defaultOwner = null

        val result = MediaExport(gateway, journal, app).recover()

        assertTrue("result was $result", result is ExportResult.Refused)
        assertNotNull("pending row must stay", gateway.rows.values.singleOrNull())
        assertNotNull("journal must stay for the next start", journal.load())
    }

    @Test
    fun `a similar but different name is refused`() {
        val token = "8888888888888888"
        val bytes = ByteArray(16) { 4 }
        val gateway = FakeGateway()
        val uri = gateway.insertPending(
            "PES2018_ML_Export-copy.zip",
            MediaExport.MIME,
            bytes.size.toLong(),
            MediaExport.FOLDER
        )!!
        gateway.rows.getValue(uri).data = bytes
        val journal = journal()
        journal.save(
            ExportRecord(
                token,
                "PES2018_ML_Export.zip",
                null,
                Hashing.sha256(bytes),
                bytes.size.toLong(),
                ExportState.WRITING,
                1
            )
        )

        val result = MediaExport(gateway, journal, app).recover()

        assertTrue("result was $result", result is ExportResult.Refused)
        assertNotNull(gateway.rows[uri])
    }

    @Test
    fun `an interrupted export is found by its exact name when the uri is gone`() {
        val bytes = ByteArray(24) { 6 }
        val gateway = FakeGateway()
        val uri = gateway.insertPending(
            "PES2018_ML_Export.zip",
            MediaExport.MIME,
            bytes.size.toLong(),
            MediaExport.FOLDER
        )!!
        gateway.rows.getValue(uri).data = bytes
        val journal = journal()
        journal.save(
            ExportRecord(
                "abcdef0123456789",
                "PES2018_ML_Export.zip",
                null,
                Hashing.sha256(bytes),
                bytes.size.toLong(),
                ExportState.WRITING,
                1
            )
        )

        val result = MediaExport(gateway, journal, app).recover()

        assertTrue("result was $result", result is ExportResult.Published)
        assertFalse("the finished file must be visible", gateway.rows.values.single().pending)
        assertNull(journal.load())
    }

    @Test
    fun `provider exception keeps the journal`() {
        val token = "9999999999999999"
        val gateway = FakeGateway().apply { failRow = true }
        val journal = journal()
        journal.save(
            ExportRecord(token, "x", "content://media/downloads/1", "a".repeat(64), 3, ExportState.WRITING, 1)
        )

        val result = MediaExport(gateway, journal, app).recover()

        assertTrue(result is ExportResult.Failed)
        assertNotNull(journal.load())
    }

    @Test
    fun `failed export with unknown ownership leaves the pending row and the journal`() {
        val gateway = FakeGateway().apply {
            failWrite = true
            defaultOwner = null
        }
        val journal = journal()

        val result = export(gateway, journal, byteArrayOf(1, 2, 3))

        assertTrue("result was $result", result is ExportResult.Refused)
        assertTrue(gateway.rows.isNotEmpty())
        assertNotNull(journal.load())
    }

    @Test
    fun `a pending row that reports size 0 still exports`() {
        // Android does not publish SIZE for a row that is still pending. The old check compared
        // that 0 with the written size, so every export failed before it was published.
        val gateway = FakeGateway().apply { hideSizeWhilePending = true }
        val journal = journal()
        val bytes = ByteArray(4096) { (it % 251).toByte() }

        val result = export(gateway, journal, bytes)

        assertTrue("result was $result", result is ExportResult.Published)
        val row = gateway.rows.values.single()
        assertFalse(row.pending)
        assertTrue(bytes.contentEquals(row.data))
        assertNull(journal.load())
    }

    @Test
    fun `a truncated write fails at the read back stage and is removed`() {
        val gateway = FakeGateway().apply { truncateTo = 2 }
        val journal = journal()

        val result = export(gateway, journal, ByteArray(300) { it.toByte() })

        assertTrue("result was $result", result is ExportResult.Failed)
        val message = (result as ExportResult.Failed).message
        assertTrue(message, message.contains("read back"))
        assertTrue(message, message.contains("2 byte"))
        assertTrue("the incomplete row must be removed", gateway.rows.isEmpty())
        assertNull(journal.load())
    }

    @Test
    fun `the export uses the folder the caller asked for`() {
        val gateway = FakeGateway()
        val result = MediaExport(gateway, journal(), app, newId = { "abcdef0123456789" })
            .export(byteArrayOf(1, 2, 3), "PES2017_ML_Export.zip", "Download/PES2017")

        assertTrue("result was $result", result is ExportResult.Published)
        assertEquals("Download/PES2017", gateway.lastFolder)
        assertEquals("PES2017_ML_Export.zip", gateway.rows.values.single().name)
    }

    @Test
    fun `a stored archive that fails its own check is never published`() {
        val gateway = FakeGateway()
        val journal = journal()
        val result = MediaExport(gateway, journal, app, newId = { "abcdef0123456789" })
            .export(byteArrayOf(1, 2, 3), "PES2018_ML_Export.zip", verifyStored = {
                "The ZIP archive holds no file."
            })

        assertTrue("result was $result", result is ExportResult.Failed)
        val message = (result as ExportResult.Failed).message
        assertTrue(message, message.contains("checking the ZIP contents"))
        assertTrue("the unverified row must be removed", gateway.rows.isEmpty())
        assertNull(journal.load())
    }

    @Test
    fun `the stored archive check reads the bytes that were written`() {
        val gateway = FakeGateway()
        val bytes = ByteArray(64) { it.toByte() }
        var seen: ByteArray? = null
        val result = MediaExport(gateway, journal(), app, newId = { "abcdef0123456789" })
            .export(bytes, "PES2018_ML_Export.zip", verifyStored = { stored ->
                seen = stored
                null
            })

        assertTrue("result was $result", result is ExportResult.Published)
        assertNotNull(seen)
        assertTrue(bytes.contentEquals(seen))
    }
}
