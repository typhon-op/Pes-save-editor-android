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
 * PES 2018 Master League budgets on the additional archive (`Two saves .zip`, `Pes 2018.zip`).
 *
 * Both careers pass the existing guard rule: the two words before the transfer word at
 * `0xA3E464`/`0xA3E468` are equal and in range (94, 94), and the six gap words are zero.
 * Unlike PES 2017, the words before the budget block are not required to be zero.
 *
 * Raw words (u32 BE, counted in hundreds):
 *  `ML00000000`: transfer 1,994,619 (199,461,900) at 0xA3E46C, cap 2,765,840 (276,584,000) at 0xA3E47C
 *  `ML00000001`: transfer 550,854 (55,085,400) at 0xA3E46C, cap 1,244,732 (124,473,200) at 0xA3E47C
 */
class Pes2018CareersTest {

    private fun payload(name: String): ByteArray {
        val stream = javaClass.getResourceAsStream("/pes18careers/$name.bin.gz")
            ?: throw AssertionError("test resource /pes18careers/$name.bin.gz is missing")
        return GZIPInputStream(stream).use { it.readBytes() }
    }

    private fun archive(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for (name in listOf("ML00000000", "ML00000001")) {
                zip.putNextEntry(ZipEntry("content/00000001/$name/data.bin"))
                zip.write(payload(name))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun open(bytes: ByteArray): NativeBackup {
        val outcome = SaveImporter.import(bytes, "Pes 2018.zip")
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
        val careers = CareerCatalog.forNative(backup)
        val slots = careers.map { it.slot }
        assertTrue("slots were $slots", "ML00000000" in slots)
        assertTrue("slots were $slots", "ML00000001" in slots)
        assertEquals(
            "PES2018:MASTER_LEAGUE:ML00000000",
            careers.first { it.slot == "ML00000000" }.stableId
        )
        assertEquals(
            "PES2018:MASTER_LEAGUE:ML00000001",
            careers.first { it.slot == "ML00000001" }.stableId
        )
    }

    @Test
    fun `first and second career budget blocks pass the PES 2018 trust rule`() {
        for (name in listOf("ML00000000", "ML00000001")) {
            val bytes = payload(name)
            assertEquals(94L, MlBudget.u32(bytes, 0xA3E464))
            assertEquals(94L, MlBudget.u32(bytes, 0xA3E468))
            for (gap in intArrayOf(4, 8, 12, 20, 24, 28)) {
                assertEquals(0L, MlBudget.u32(bytes, MlBudget.TRANSFER_OFFSET + gap))
            }
            assertNotNull("$name budget block was not recognised", MlBudget.PES2018.read(bytes))
        }
    }

    @Test
    fun `both careers transfer and salary budgets are read`() {
        val first = MlBudget.PES2018.read(payload("ML00000000"))
        assertNotNull("ML00000000 budget block was not recognised", first)
        assertEquals(199_461_900L, first!!.transfer)
        assertEquals(276_584_000L, first.salaryCap)
        assertEquals(1_994_619L, MlBudget.u32(payload("ML00000000"), 0xA3E46C))
        assertEquals(2_765_840L, MlBudget.u32(payload("ML00000000"), 0xA3E47C))

        val second = MlBudget.PES2018.read(payload("ML00000001"))
        assertNotNull("ML00000001 budget block was not recognised", second)
        assertEquals(55_085_400L, second!!.transfer)
        assertEquals(124_473_200L, second.salaryCap)
        assertEquals(550_854L, MlBudget.u32(payload("ML00000001"), 0xA3E46C))
        assertEquals(1_244_732L, MlBudget.u32(payload("ML00000001"), 0xA3E47C))
    }

    @Test
    fun `editing both budgets in each career writes only the two words and reads back`() {
        val edits = mapOf(
            "ML00000000" to (12_345_600L to 55_555_500L),
            "ML00000001" to (20_000_000L to 90_000_000L)
        )
        for ((name, values) in edits) {
            val original = payload(name)
            val edited = original.copyOf()
            assertTrue(MlBudget.PES2018.write(edited, values.first, values.second))

            val changed = changedOffsets(original, edited)
            assertTrue("changed $changed", changed.isNotEmpty())
            assertTrue(
                "changed $changed",
                changed.all {
                    it in 0xA3E46C until 0xA3E470 || it in 0xA3E47C until 0xA3E480
                }
            )
            val after = MlBudget.PES2018.read(edited)!!
            assertEquals(values.first, after.transfer)
            assertEquals(values.second, after.salaryCap)
            // Guard words and gap words stay untouched.
            assertEquals(94L, MlBudget.u32(edited, 0xA3E464))
            assertEquals(94L, MlBudget.u32(edited, 0xA3E468))
        }
    }

    @Test
    fun `edited careers survive archive export and the other career stays byte-identical`() {
        val backup = open(archive())
        val first = backup.packageFor("content/00000001/ML00000000/data.bin")!!
        val second = backup.packageFor("content/00000001/ML00000001/data.bin")!!
        val firstBefore = first.bytes.copyOf()
        val secondBefore = second.bytes.copyOf()

        val editedFirst = firstBefore.copyOf()
        val editedSecond = secondBefore.copyOf()
        assertTrue(MlBudget.PES2018.write(editedFirst, 12_345_600L, 55_555_500L))
        assertTrue(MlBudget.PES2018.write(editedSecond, 20_000_000L, 90_000_000L))
        val exported = backup.rebuild(
            mapOf(first.dataPath to editedFirst, second.dataPath to editedSecond)
        )

        val again = open(exported)
        val firstAgain = again.packageFor(first.dataPath)!!
        val secondAgain = again.packageFor(second.dataPath)!!
        val firstValues = MlBudget.PES2018.read(firstAgain.bytes)!!
        val secondValues = MlBudget.PES2018.read(secondAgain.bytes)!!
        assertEquals(12_345_600L, firstValues.transfer)
        assertEquals(55_555_500L, firstValues.salaryCap)
        assertEquals(20_000_000L, secondValues.transfer)
        assertEquals(90_000_000L, secondValues.salaryCap)

        val changedFirst = changedOffsets(firstBefore, firstAgain.bytes)
        assertTrue(
            "changed $changedFirst",
            changedFirst.all {
                it in 0xA3E46C until 0xA3E470 || it in 0xA3E47C until 0xA3E480
            }
        )
        val changedSecond = changedOffsets(secondBefore, secondAgain.bytes)
        assertTrue(
            "changed $changedSecond",
            changedSecond.all {
                it in 0xA3E46C until 0xA3E470 || it in 0xA3E47C until 0xA3E480
            }
        )
        // Unedited bytes of each career are unchanged, and the original resource is untouched.
        val untouched = payload("ML00000000")
        assertEquals(199_461_900L, MlBudget.PES2018.read(untouched)!!.transfer)
    }

    @Test
    fun `editing only one career leaves the other career byte-identical`() {
        val backup = open(archive())
        val first = backup.packageFor("content/00000001/ML00000000/data.bin")!!
        val second = backup.packageFor("content/00000001/ML00000001/data.bin")!!
        val secondBefore = second.bytes.copyOf()
        val editedFirst = first.bytes.copyOf()
        assertTrue(MlBudget.PES2018.write(editedFirst, 1_000_000L, 2_000_000L))
        val exported = backup.rebuild(mapOf(first.dataPath to editedFirst))

        val again = open(exported)
        val secondAgain = again.packageFor(second.dataPath)!!
        assertArrayEquals(secondBefore, secondAgain.bytes)
        val firstValues = MlBudget.PES2018.read(again.packageFor(first.dataPath)!!.bytes)!!
        assertEquals(1_000_000L, firstValues.transfer)
        assertEquals(2_000_000L, firstValues.salaryCap)
        val secondValues = MlBudget.PES2018.read(secondAgain.bytes)!!
        assertEquals(55_085_400L, secondValues.transfer)
        assertEquals(124_473_200L, secondValues.salaryCap)
    }
}
