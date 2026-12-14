package com.typhon.peseditor

import com.typhon.peseditor.core.Hashing
import com.typhon.peseditor.export.ExportArchiveBuilder
import com.typhon.peseditor.export.ExportFile
import com.typhon.peseditor.save.PesGame
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The ZIP the user receives: its name, its folder, its entries and its contents. */
class ExportArchiveTest {

    private fun zipOf(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun `pes 2017 master league export has its own name and folder`() {
        assertEquals("PES2017_ML_Export.zip", ExportArchiveBuilder.fileName(PesGame.PES2017, true))
        assertEquals("Download/PES2017", ExportArchiveBuilder.folder(PesGame.PES2017))
    }

    @Test
    fun `pes 2018 master league export has its own name and folder`() {
        assertEquals("PES2018_ML_Export.zip", ExportArchiveBuilder.fileName(PesGame.PES2018, true))
        assertEquals("Download/PES2018", ExportArchiveBuilder.folder(PesGame.PES2018))
    }

    @Test
    fun `a become a legend save gets a named zip too`() {
        assertEquals("PES2017_BAL_Export.zip", ExportArchiveBuilder.fileName(PesGame.PES2017, false))
    }

    @Test
    fun `a rebuilt zip is delivered unchanged`() {
        val original = zipOf(mapOf("dir/" to ByteArray(0), "dir/DATA0000" to byteArrayOf(1, 2, 3)))
        val delivered = ExportArchiveBuilder.wrap(original, "DATA0000")
        assertArrayEquals(original, delivered)
        val entries = ExportArchiveBuilder.read(delivered)
        assertEquals(listOf("dir/", "dir/DATA0000"), entries.map { it.name })
        assertArrayEquals(byteArrayOf(1, 2, 3), entries[1].bytes)
    }

    @Test
    fun `a bare package is wrapped in one zip entry with its exact bytes`() {
        val packageBytes = ByteArray(2048) { (it % 251).toByte() }
        val delivered = ExportArchiveBuilder.wrap(packageBytes, "DATA0010")
        assertTrue(ExportArchiveBuilder.isZip(delivered))
        val entries = ExportArchiveBuilder.read(delivered)
        assertEquals(1, entries.size)
        assertEquals("DATA0010", entries[0].name)
        assertArrayEquals(packageBytes, entries[0].bytes)
        assertNull(ExportArchiveBuilder.verify(delivered, mapOf("DATA0010" to packageBytes)))
    }

    @Test
    fun `a matching zip passes and reports its real size and hash`() {
        val edited = byteArrayOf(9, 8, 7, 6)
        val zip = zipOf(mapOf("DATA0000" to edited, "DATA0001" to byteArrayOf(5)))
        val file = ExportFile("PES2018_ML_Export.zip", "Download/PES2018", zip)
        assertNull(ExportArchiveBuilder.verify(zip, mapOf("DATA0000" to edited)))
        assertEquals(zip.size.toLong(), file.size)
        assertEquals(Hashing.sha256(zip), file.sha256)
        assertTrue(file.size > 0)
    }

    @Test
    fun `a missing save file is refused`() {
        val zip = zipOf(mapOf("DATA0000" to byteArrayOf(1)))
        val why = ExportArchiveBuilder.verify(zip, mapOf("DATA0001" to byteArrayOf(1)))
        assertNotNull(why)
        assertTrue(why!!, why.contains("does not hold DATA0001"))
    }

    @Test
    fun `changed content is refused`() {
        val zip = zipOf(mapOf("DATA0000" to byteArrayOf(1, 1, 1)))
        val why = ExportArchiveBuilder.verify(zip, mapOf("DATA0000" to byteArrayOf(1, 1)))
        assertNotNull(why)
        assertTrue(why!!, why.contains("DATA0000"))
    }

    @Test
    fun `a file that is not a zip is refused`() {
        val why = ExportArchiveBuilder.verify(byteArrayOf(1, 2, 3, 4), emptyMap())
        assertNotNull(why)
        assertTrue(why!!, why.contains("not a ZIP"))
    }

    @Test
    fun `an empty file is refused`() {
        val why = ExportArchiveBuilder.verify(ByteArray(0), emptyMap())
        assertNotNull(why)
        assertTrue(why!!, why.contains("empty"))
    }

    @Test
    fun `a zip with only empty files is refused`() {
        val zip = zipOf(mapOf("DATA0000" to ByteArray(0)))
        val why = ExportArchiveBuilder.verify(zip, emptyMap())
        assertNotNull(why)
        assertTrue(why!!, why.contains("empty"))
    }

    @Test
    fun `entry names cannot point outside the archive`() {
        assertEquals("data.bin", ExportArchiveBuilder.safeEntryName("/data.bin"))
        assertEquals("a/b.bin", ExportArchiveBuilder.safeEntryName("a\\b.bin"))
        assertEquals("save.bin", ExportArchiveBuilder.safeEntryName(""))
        assertFalse(ExportArchiveBuilder.isZip(ByteArray(2)))
    }
}
