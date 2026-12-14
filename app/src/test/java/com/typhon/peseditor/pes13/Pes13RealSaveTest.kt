package com.typhon.peseditor.pes13

import com.typhon.peseditor.core.Hashing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The real KONAMI folder supplied by the user.
 *
 * The folder is private user data and is not committed, so these tests skip on a fresh clone.
 * When `fixtures/raw/konami` is present they run against the exact Android-port files and prove
 * what the synthetic tests cannot: the header strings, the ability values, the money table and
 * the club value of a save the game itself wrote.
 */
class Pes13RealSaveTest {

    private fun fixtureRoot(): File? = listOf(
        File("fixtures/raw/konami"),
        File("../fixtures/raw/konami"),
        File("../../fixtures/raw/konami")
    ).firstOrNull { it.isDirectory }

    private fun open(): Pes13Session {
        val root = fixtureRoot()
        assumeTrue("fixtures/raw/konami is not present", root != null)
        return Pes13Session(Pes13Detect.detect(LocalFolder(root!!, "KONAMI").readAll(), "KONAMI"))
    }

    @Test
    fun `the supplied folder is recognised with all eight entries`() {
        val session = open()
        val layout = session.layout
        assertEquals("Pro Evolution Soccer 2013/save", layout.saveDir)
        assertEquals("Pro Evolution Soccer 2013", layout.title)
        assertEquals(4, layout.saves.size)
        assertEquals("Pro Evolution Soccer 2013/settings.dat", layout.unknownFiles.single().path)
        assertNotNull(layout.masterLeague())
        assertNotNull(layout.becomeALegend())
    }

    @Test
    fun `the header strings of the real saves are read`() {
        val layout = open().layout
        val ml = layout.masterLeague()!!.header
        assertEquals("Master League 01", ml.saveName)
        assertEquals("FC BARCELONA", ml.club)
        assertEquals("LIGA BBVA", ml.league)
        assertEquals("01/08/2012", ml.date)
        assertEquals("Lhoucine", ml.person)

        val bal = layout.becomeALegend()!!.header
        assertEquals("Become a Legend 01", bal.saveName)
        assertEquals("LONDON FC", bal.club)
        assertEquals("English League", bal.league)
        assertEquals("JUAN MATA", bal.person)
    }

    @Test
    fun `the Become a Legend ability values match the measured bytes`() {
        val save = open().layout.becomeALegend()!!
        val block = save.abilityBlock
        assertNotNull(block)
        // Measured on BL01.bin at 0x3402:
        // 55 2e 4c 52 51 01 4d 56 d6 56 d3 cd 51 4e 51 cf 00 4e d1 c8 46 54 56 02 4a 32
        // masked with 0x7F, in attribute order.
        assertEquals(85, save.abilityValue(0))
        assertEquals(46, save.abilityValue(1))
        assertEquals(76, save.abilityValue(2))
        assertEquals(82, save.abilityValue(3))
        assertEquals(81, save.abilityValue(4))
        assertEquals(77, save.abilityValue(5))
        assertEquals(86, save.abilityValue(6))
        assertEquals(86, save.abilityValue(7))
        assertEquals(86, save.abilityValue(8))
        assertEquals(83, save.abilityValue(9))
        assertEquals(77, save.abilityValue(10))
        assertEquals(81, save.abilityValue(13))
        assertEquals(79, save.abilityValue(14))
        assertEquals(72, save.abilityValue(17))
        assertEquals(70, save.abilityValue(18))
        assertEquals(74, save.abilityValue(21))
        assertEquals(50, save.abilityValue(22))
        // Two bytes carry the position flag in bit 7: dribble speed (0xD6) and short pass (0xD3).
        assertEquals(0xD6, save.plain[Pes13Format.ABILITY_BASE + 0x08].toInt() and 0xFF)
        assertEquals(0xD3, save.plain[Pes13Format.ABILITY_BASE + 0x0A].toInt() and 0xFF)
        assertTrue("at least the two known copies", block!!.copies.size >= 2)
    }

    @Test
    fun `the Master League money table and club value are recognised`() {
        val save = open().layout.masterLeague()!!
        val table = save.moneyTable
        assertNotNull(table)
        assertEquals(1500, table!!.count)
        assertEquals(3_796_000L, table.gameValue(1))
        assertEquals(3_367_000L, table.gameValue(2))
        assertEquals(0L, table.gameValue(0))
        assertEquals(24_880_000_000L, save.clubValue)
    }

    @Test
    fun `a real ability edit survives export and re-import`() {
        val session = open()
        val path = "Pro Evolution Soccer 2013/save/BL01.bin"
        val original = session.save(path)!!.abilityValue(0)!!
        val changed = if (original == 90) 91 else 90
        assertNull(session.setAbility(path, 0, changed))
        val working = session.workingFiles()

        val temp = Files.createTempDirectory("pes13-real").toFile()
        LocalFolder(temp, "export").writeAll(working)
        val readBack = LocalFolder(temp, "export").readAll().associate { it.path to it.bytes }
        val check = session.verifyExport(readBack)
        assertTrue(check.issues.joinToString(), check.ok)

        val reimported = Pes13Detect.detect(LocalFolder(temp, "export").readAll(), "export")
        assertTrue(session.verifyReimport(reimported).isEmpty())
        val again = reimported.saves.getValue(path)
        assertEquals(changed, again.abilityValue(0))
        assertEquals(original, session.save(path)!!.abilityValue(0))

        // Everything else is untouched: settings.dat and the other saves keep their hashes.
        for ((other, bytes) in session.layout.originals) {
            if (other == path) continue
            assertEquals(other, Hashing.sha256(bytes), Hashing.sha256(readBack.getValue(other)))
        }
    }
}
