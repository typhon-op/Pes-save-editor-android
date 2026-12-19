package com.typhon.peseditor

import com.typhon.peseditor.save.CareerCatalog
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.SaveImporter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * PES 2017 Master League budgets on the supplied problem archive
 * (`pes2017problem.zip`, `saves/ML00000000` and `saves/ML00000001`).
 *
 * The first career `ML00000000` failed before because its word at `0x867960`
 * (transfer offset - 8) is `0x0004F7F2`, not zero: the old trust rule required the two words
 * before the transfer word to be zero and rejected the block. The second career
 * `ML00000001` has zero there and worked.
 *
 * Raw words (u32 BE, counted in hundreds):
 *  `ML00000000`: transfer 76,152 (7,615,200) at 0x867968, cap 1,879,884 (187,988,400) at 0x867980
 *  `ML00000001`: transfer 347,328 (34,732,800) at 0x867968, cap 1,234,411 (123,441,100) at 0x867980
 */
class Pes2017FirstCareerTest {

    private fun payload(name: String): ByteArray {
        val stream = javaClass.getResourceAsStream("/pes17problem/$name.bin.gz")
            ?: throw AssertionError("test resource /pes17problem/$name.bin.gz is missing")
        return GZIPInputStream(stream).use { it.readBytes() }
    }

    /** A backup ZIP with the three supplied careers, named as in the original archive. */
    private fun archive(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for (name in listOf("ML00000000", "ML00000001", "ML00000002")) {
                zip.putNextEntry(ZipEntry("saves/$name/data.bin"))
                zip.write(payload(name))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun open(bytes: ByteArray): NativeBackup {
        val outcome = SaveImporter.import(bytes, "pes2017problem.zip")
        assertTrue("archive was not recognised as native", outcome is ImportOutcome.Native)
        return (outcome as ImportOutcome.Native).backup
    }

    private fun changedOffsets(a: ByteArray, b: ByteArray): List<Int> {
        assertEquals(a.size, b.size)
        return a.indices.filter { a[it] != b[it] }
    }

    @Test
    fun `the archive maps ML00000000 to the first career and ML00000001 to the second`() {
        val backup = open(archive())
        assertNotNull(backup.packageFor("saves/ML00000000/data.bin"))
        assertNotNull(backup.packageFor("saves/ML00000001/data.bin"))
        val careers = CareerCatalog.forNative(backup)
        val slots = careers.map { it.slot }
        assertTrue("slots were $slots", "ML00000000" in slots)
        assertTrue("slots were $slots", "ML00000001" in slots)
        assertEquals(
            "PES2017:MASTER_LEAGUE:ML00000000",
            careers.first { it.slot == "ML00000000" }.stableId
        )
        assertEquals(
            "PES2017:MASTER_LEAGUE:ML00000001",
            careers.first { it.slot == "ML00000001" }.stableId
        )
    }

    @Test
    fun `ML00000000 transfer and salary budgets are read`() {
        val bytes = payload("ML00000000")
        // The old trust rule failed on this word; it belongs to the preceding record.
        assertEquals(0x0004F7F2L, MlBudget.u32(bytes, 0x867960))
        assertEquals(0L, MlBudget.u32(bytes, 0x867964))

        val read = MlBudget.PES2017.read(bytes)
        assertNotNull("ML00000000 budget block was not recognised", read)
        assertEquals(7_615_200L, read!!.transfer)
        assertEquals(187_988_400L, read.salaryCap)
        assertEquals(76_152L, MlBudget.u32(bytes, 0x867968))
        assertEquals(1_879_884L, MlBudget.u32(bytes, 0x867980))
    }

    @Test
    fun `ML00000001 transfer and salary budgets are still read`() {
        val bytes = payload("ML00000001")
        val read = MlBudget.PES2017.read(bytes)
        assertNotNull("ML00000001 budget block was not recognised", read)
        assertEquals(34_732_800L, read!!.transfer)
        assertEquals(123_441_100L, read.salaryCap)
        assertEquals(347_328L, MlBudget.u32(bytes, 0x867968))
        assertEquals(1_234_411L, MlBudget.u32(bytes, 0x867980))
    }

    @Test
    fun `ML00000002 transfer and salary budgets are read`() {
        val bytes = payload("ML00000002")
        // The word before the transfer belongs to the preceding record and is not zero either.
        assertEquals(0x0000904FL, MlBudget.u32(bytes, 0x867960))
        assertEquals(0L, MlBudget.u32(bytes, 0x867964))

        val read = MlBudget.PES2017.read(bytes)
        assertNotNull("ML00000002 budget block was not recognised", read)
        assertEquals(8_141_800L, read!!.transfer)
        assertEquals(140_990_900L, read.salaryCap)
        assertEquals(81_418L, MlBudget.u32(bytes, 0x867968))
        assertEquals(1_409_909L, MlBudget.u32(bytes, 0x867980))
    }

    @Test
    fun `editing both budgets in ML00000000 writes only the two words and reads back`() {
        val original = payload("ML00000000")
        val edited = original.copyOf()
        assertTrue(MlBudget.PES2017.write(edited, 12_345_600L, 55_555_500L))

        val changed = changedOffsets(original, edited)
        assertTrue("changed $changed", changed.isNotEmpty())
        assertTrue(
            "changed $changed",
            changed.all {
                it in 0x867968 until 0x86796C || it in 0x867980 until 0x867984
            }
        )
        val after = MlBudget.PES2017.read(edited)!!
        assertEquals(12_345_600L, after.transfer)
        assertEquals(55_555_500L, after.salaryCap)
        assertEquals(555_555L, MlBudget.u32(edited, 0x867980))
        // The word before the transfer stays untouched, and so does the second career.
        assertEquals(0x0004F7F2L, MlBudget.u32(edited, 0x867960))
        val second = payload("ML00000001")
        assertEquals(34_732_800L, MlBudget.PES2017.read(second)!!.transfer)
        assertEquals(123_441_100L, MlBudget.PES2017.read(second)!!.salaryCap)
    }

    @Test
    fun `first career edit survives archive export and keeps ML00000001 byte-identical`() {
        val backup = open(archive())
        val first = backup.packageFor("saves/ML00000000/data.bin")!!
        val second = backup.packageFor("saves/ML00000001/data.bin")!!
        val third = backup.packageFor("saves/ML00000002/data.bin")!!
        val secondBefore = second.bytes.copyOf()
        val thirdBefore = third.bytes.copyOf()
        val firstBefore = first.bytes.copyOf()

        val editedFirst = firstBefore.copyOf()
        assertTrue(MlBudget.PES2017.write(editedFirst, 20_000_000L, 90_000_000L))
        val exported = backup.rebuild(mapOf(first.dataPath to editedFirst))

        val again = open(exported)
        val firstAgain = again.packageFor("saves/ML00000000/data.bin")!!
        val secondAgain = again.packageFor("saves/ML00000001/data.bin")!!
        val thirdAgain = again.packageFor("saves/ML00000002/data.bin")!!
        val after = MlBudget.PES2017.read(firstAgain.bytes)!!
        assertEquals(20_000_000L, after.transfer)
        assertEquals(90_000_000L, after.salaryCap)

        val changed = changedOffsets(firstBefore, firstAgain.bytes)
        assertTrue("changed $changed", changed.isNotEmpty())
        assertTrue(
            "changed $changed",
            changed.all {
                it in 0x867968 until 0x86796C || it in 0x867980 until 0x867984
            }
        )
        // The second and third careers are byte-identical and still read the same budgets.
        assertArrayEquals(secondBefore, secondAgain.bytes)
        assertEquals(34_732_800L, MlBudget.PES2017.read(secondAgain.bytes)!!.transfer)
        assertEquals(123_441_100L, MlBudget.PES2017.read(secondAgain.bytes)!!.salaryCap)
        assertArrayEquals(thirdBefore, thirdAgain.bytes)
        assertEquals(8_141_800L, MlBudget.PES2017.read(thirdAgain.bytes)!!.transfer)
        assertEquals(140_990_900L, MlBudget.PES2017.read(thirdAgain.bytes)!!.salaryCap)
        // The original payload buffer used by the test is never modified.
        val untouched = payload("ML00000000")
        assertEquals(7_615_200L, MlBudget.PES2017.read(untouched)!!.transfer)
    }
}
