package com.typhon.peseditor

import com.typhon.peseditor.export.ExportJournal
import com.typhon.peseditor.export.ExportRecord
import com.typhon.peseditor.export.ExportState
import com.typhon.peseditor.save.FileSyncEngine
import com.typhon.peseditor.save.SaveException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Journal replacement failure paths. A fake sync engine injects a failed write, a failed
 * replacement and a failed read-back.
 */
class ExportJournalDurabilityTest {

    private class FakeSync : FileSyncEngine {
        var failReplaceTargetName: String? = null
        var appendGarbage = false

        override fun writeDurable(file: File, bytes: ByteArray) {
            file.parentFile?.mkdirs()
            val content = if (appendGarbage) bytes + "x".toByteArray() else bytes
            file.writeBytes(content)
        }

        override fun syncDirectory(dir: File): Boolean = true

        override fun replace(source: File, target: File): Boolean {
            if (target.name == failReplaceTargetName) throw SaveException("injected replace failure")
            if (target.exists()) target.delete()
            if (!source.renameTo(target)) throw SaveException("rename failed")
            return true
        }
    }

    private fun journal(sync: FakeSync = FakeSync()): Pair<ExportJournal, FakeSync> {
        val dir = kotlin.io.path.createTempDirectory("typhon-journal").toFile()
        return ExportJournal(File(dir, "export.json"), sync) to sync
    }

    private fun record(op: String, state: ExportState = ExportState.WRITING) = ExportRecord(
        opId = op,
        requestedName = "PES2018_ML-TYPHON-$op.zip",
        uri = "content://media/downloads/1",
        expectedSha256 = "a".repeat(64),
        expectedSize = 12,
        state = state,
        createdAt = 1
    )

    @Test
    fun `journal round trip and clear`() {
        val (log, _) = journal()
        val record = record("0123456789abcdef")
        log.save(record)
        assertEquals(record, log.load())
        log.clear()
        assertNull(log.load())
    }

    @Test
    fun `missing journal loads nothing`() {
        val (log, _) = journal()
        assertNull(log.load())
    }

    @Test
    fun `malformed current journal falls back to the last valid record`() {
        val (log, _) = journal()
        val first = record("1111111111111111", ExportState.PENDING_INSERT)
        val second = record("2222222222222222", ExportState.WRITING)
        log.save(first)
        log.save(second)

        log.file.writeText("{broken")

        assertEquals(first, log.load())
    }

    @Test
    fun `partially written journal is ignored and the old record survives`() {
        val (log, _) = journal()
        val record = record("3333333333333333")
        log.save(record)
        File(log.file.parentFile, "${log.file.name}.tmp").writeText("{\"schema\":1,\"opId\":\"44")

        assertEquals(record, log.load())
    }

    @Test
    fun `failed replacement keeps the previous journal`() {
        val (log, sync) = journal()
        val first = record("5555555555555555")
        val second = record("6666666666666666")
        log.save(first)
        log.save(second)

        sync.failReplaceTargetName = log.file.name
        assertThrows(IllegalStateException::class.java) { log.save(record("7777777777777777")) }

        assertEquals(second, log.load())
        assertTrue("old journal file must stay", log.file.isFile)
    }

    @Test
    fun `a write that does not read back is refused`() {
        val (log, sync) = journal()
        val record = record("8888888888888888")
        log.save(record)

        sync.appendGarbage = true
        assertThrows(IllegalStateException::class.java) {
            log.save(record("9999999999999999"))
        }
        assertEquals(record, log.load())
    }

    @Test
    fun `an incomplete record is refused`() {
        assertFalse(
            ExportRecord(
                opId = "short",
                requestedName = "x",
                uri = null,
                expectedSha256 = "a".repeat(64),
                expectedSize = 1,
                state = ExportState.WRITING,
                createdAt = 0
            ).valid()
        )

        val (log, _) = journal()
        assertThrows(IllegalArgumentException::class.java) {
            log.save(
                ExportRecord(
                    opId = "a".repeat(16),
                    requestedName = "x",
                    uri = null,
                    expectedSha256 = "",
                    expectedSize = 1,
                    state = ExportState.WRITING,
                    createdAt = 0
                )
            )
        }
    }
}
