package com.typhon.peseditor.pes13

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Folder detection: the KONAMI layout, the save folder, and every rejection path. */
class Pes13FolderTest {

    private fun detect(files: List<Pes13TreeFile>, label: String = "KONAMI"): Pes13Layout =
        Pes13Detect.detect(files, label)

    @Test
    fun `the KONAMI folder is found and named`() {
        val layout = detect(Pes13Fixtures.folder())
        assertEquals("Pro Evolution Soccer 2013/save", layout.saveDir)
        assertEquals("Pro Evolution Soccer 2013", layout.title)
        assertEquals(4, layout.saves.size)
        assertTrue(layout.hasMasterLeague)
        assertTrue(layout.hasBecomeALegend)
        assertEquals("ML01.bin", layout.masterLeague()!!.fileName)
        assertEquals("BL01.bin", layout.becomeALegend()!!.fileName)
    }

    @Test
    fun `files the game does not write are kept and never edited`() {
        val layout = detect(Pes13Fixtures.folder())
        val settings = layout.rows.first { it.name == "settings.dat" }
        assertNull(settings.kind)
        assertEquals("Kept unchanged", settings.status)
        assertEquals(1, layout.unknownFiles.size)
        assertNull(layout.saves["Pro Evolution Soccer 2013/settings.dat"])
    }

    @Test
    fun `a KONAMI folder selected from its parent is still recognised`() {
        val nested = Pes13Fixtures.folder().map {
            Pes13TreeFile("KONAMI/" + it.path, it.bytes)
        }
        val layout = detect(nested, "Documents")
        assertEquals("KONAMI/Pro Evolution Soccer 2013/save", layout.saveDir)
        assertEquals("KONAMI", layout.konamiPath)
        assertEquals(4, layout.saves.size)
    }

    @Test
    fun `a save folder picked directly is recognised`() {
        val only = Pes13Fixtures.folder().map {
            Pes13TreeFile(it.path.removePrefix("Pro Evolution Soccer 2013/"), it.bytes)
        }
        val layout = detect(only, "save")
        assertEquals("save", layout.saveDir)
        assertEquals(4, layout.saves.size)
    }

    @Test
    fun `a folder with no PES 2013 files is refused with a clear message`() {
        val error = runCatching {
            detect(listOf(Pes13TreeFile("readme.txt", "hello".toByteArray())))
        }.exceptionOrNull()
        assertTrue(error is Pes13Exception)
        assertTrue(error!!.message!!.contains("No PES 2013 save file"))
    }

    @Test
    fun `an empty folder is refused`() {
        val error = runCatching { detect(emptyList()) }.exceptionOrNull()
        assertTrue(error is Pes13Exception)
    }

    @Test
    fun `a save file with a wrong declared size is refused`() {
        val good = Pes13Fixtures.masterLeague()
        val plain = Pes13Crypt.decrypt(good)
        Pes13Format.writeI64(plain, Pes13Format.DECLARED_SIZE_OFFSET, 1234)
        val broken = Pes13Crypt.encrypt(plain)
        val files = Pes13Fixtures.folder().map {
            if (it.path.endsWith("ML01.bin")) Pes13TreeFile(it.path, broken) else it
        }
        val error = runCatching { detect(files) }.exceptionOrNull()
        assertTrue(error is Pes13Exception)
        assertTrue(error!!.message!!.contains("declares"))
    }

    @Test
    fun `a file whose content is not the type its name promises is refused`() {
        val files = Pes13Fixtures.folder().map {
            if (it.path.endsWith("ML01.bin")) Pes13TreeFile(it.path, Pes13Fixtures.becomeALegend()) else it
        }
        val error = runCatching { detect(files) }.exceptionOrNull()
        assertTrue(error is Pes13Exception)
        assertTrue(error!!.message!!.contains("named ML01.bin"))
    }

    @Test
    fun `a corrupted checksum is refused`() {
        val good = Pes13Fixtures.becomeALegend()
        good[0x4000] = (good[0x4000].toInt() xor 0x7F).toByte()
        val files = Pes13Fixtures.folder().map {
            if (it.path.endsWith("BL01.bin")) Pes13TreeFile(it.path, good) else it
        }
        val error = runCatching { detect(files) }.exceptionOrNull()
        assertTrue(error is Pes13Exception)
        assertTrue(error!!.message!!.contains("checksum"))
    }

    @Test
    fun `a folder with only system data is refused`() {
        val error = runCatching {
            detect(
                listOf(
                    Pes13TreeFile("save/OPTION.bin", Pes13Fixtures.option()),
                    Pes13TreeFile("save/EDIT.bin", Pes13Fixtures.editData())
                )
            )
        }.exceptionOrNull()
        assertTrue(error is Pes13Exception)
        assertTrue(error!!.message!!.contains("no usable career save"))
    }

    @Test
    fun `the header strings are read in order`() {
        val layout = detect(Pes13Fixtures.folder())
        val ml = layout.masterLeague()!!
        assertEquals("Master League 01", ml.header.saveName)
        assertEquals("FC BARCELONA", ml.header.club)
        assertEquals("LIGA BBVA", ml.header.league)
        assertEquals("01/08/2012", ml.header.date)
        assertEquals("Lhoucine", ml.header.person)
        assertEquals("Master League", ml.header.modeName)
        assertEquals(Pes13Kind.MASTER_LEAGUE, ml.kind)

        val bal = layout.becomeALegend()!!
        assertEquals("JUAN MATA", bal.header.person)
        assertEquals(Pes13Kind.BECOME_A_LEGEND, bal.kind)
        assertNotNull(bal.abilityBlock)
    }

    @Test
    fun `every file in the folder is listed with its own hash`() {
        val layout = detect(Pes13Fixtures.folder())
        assertEquals(5, layout.rows.size)
        val hashes = layout.rows.map { it.sha256 }.toSet()
        assertEquals(5, hashes.size)
        for (row in layout.rows) assertEquals(64, row.sha256.length)
    }
}
