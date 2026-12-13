package com.typhon.peseditor

import com.typhon.peseditor.save.ArchiveEntry
import com.typhon.peseditor.save.NativeBackup
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ArchiveVerifyTest {

    private fun backup(): NativeBackup = NativeBackup(
        sourceName = "test.zip",
        archive = true,
        entries = listOf(
            ArchiveEntry("content/", ByteArray(0), true, 0),
            ArchiveEntry("content/ML/data.bin", byteArrayOf(1, 2, 3, 4), false, 0),
            ArchiveEntry("content/ML/data.inf", byteArrayOf(9, 8, 7), false, 0)
        ),
        packages = emptyList(),
        diagnostics = emptyList(),
        notes = emptyList()
    )

    @Test
    fun `rebuild keeps names, order, folders and unedited bytes`() {
        val source = backup()
        val edited = byteArrayOf(1, 2, 9, 4)
        val exported = source.rebuild(mapOf("content/ML/data.bin" to edited))
        assertNull(source.verifyArchive(exported, mapOf("content/ML/data.bin" to edited)))
    }

    @Test
    fun `changed entry content is refused`() {
        val source = backup()
        val exported = source.rebuild(mapOf("content/ML/data.bin" to byteArrayOf(1, 2, 9, 4)))
        val report = source.verifyArchive(exported, mapOf("content/ML/data.bin" to byteArrayOf(1, 2, 3, 4)))
        assertNotNull(report)
    }

    @Test
    fun `changed entry size is refused`() {
        val source = backup()
        val exported = source.rebuild(mapOf("content/ML/data.bin" to byteArrayOf(1)))
        val report = source.verifyArchive(exported, mapOf("content/ML/data.bin" to byteArrayOf(1, 2, 3, 4)))
        assertNotNull(report)
    }
}
