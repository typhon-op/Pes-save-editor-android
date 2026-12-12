package com.typhon.peseditor

import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.SaveImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The user's three real saves of one PES 2018 Master League career, with the values the game
 * shows on its finance screen. Skipped when the archives are absent (they are private data).
 *
 *   save1  67,600,200 / 31,560,600   new career
 *   save2  47,335,800 / 74,613,400   players released
 *   save3  47,335,800 / 72,613,400   youth player signed
 */
class UserSavesTest {

    private val shown = mapOf(
        "save1.zip" to (67_600_200L to 31_560_600L),
        "save2.zip" to (47_335_800L to 74_613_400L),
        "save3.zip" to (47_335_800L to 72_613_400L)
    )

    private fun fixture(name: String): File {
        val candidates = listOf(
            File("fixtures/raw/user/$name"),
            File("../fixtures/raw/user/$name"),
            File("../../fixtures/raw/user/$name")
        )
        return candidates.firstOrNull { it.isFile } ?: candidates.first()
    }

    private fun backup(name: String): NativeBackup {
        val file = fixture(name)
        assumeTrue("fixture $name is not present", file.isFile && file.length() > 0)
        val outcome = SaveImporter.import(file.readBytes(), name)
        assertTrue("must import as a native backup", outcome is ImportOutcome.Native)
        return (outcome as ImportOutcome.Native).backup
    }

    @Test
    fun `every save reads the transfer budget the game shows`() {
        for ((name, values) in shown) {
            val pkg = backup(name).packages.first { it.saveType == NativeSaveType.MASTER_LEAGUE }
            val read = MlBudget.read(pkg.bytes)
            assertEquals("$name budget block", true, read != null)
            assertEquals("$name transfer", values.first, read!!.transfer)
            // The cap is 145,883,800 in all three, so the shown salary must be cap - wages.
            assertEquals("$name cap", 145_883_800L, read.salaryCap)
            assertEquals("$name wages", 145_883_800L - values.second, MlBudget.wages(read.salaryCap, values.second))
        }
    }

    @Test
    fun `transfer edit changes four bytes and leaves the salary word alone`() {
        for ((name, values) in shown) {
            val backup = backup(name)
            val pkg = backup.packages.first { it.saveType == NativeSaveType.MASTER_LEAGUE }
            val original = pkg.bytes.copyOf()
            val read = MlBudget.read(pkg.bytes)!!

            val payload = pkg.bytes.copyOf()
            assertTrue(MlBudget.write(payload, values.first + 1_000_000, read.salaryCap))
            val exported = backup.rebuild(mapOf(pkg.dataPath to payload))

            val again = (SaveImporter.import(exported, "x.zip") as ImportOutcome.Native).backup
                .packageFor(pkg.dataPath)!!
            val after = MlBudget.read(again.bytes)!!
            assertEquals("$name transfer", values.first + 1_000_000, after.transfer)
            assertEquals("$name salary cap untouched", read.salaryCap, again.bytes.let {
                MlBudget.read(it)!!.salaryCap
            })
            val changed = original.indices.filter { original[it] != again.bytes[it] }
            assertTrue("$name changed bytes $changed", changed.all {
                it in MlBudget.TRANSFER_OFFSET until MlBudget.TRANSFER_OFFSET + 4
            })
        }
    }

    @Test
    fun `salary edit writes the cap and leaves the transfer word alone`() {
        for ((name, values) in shown) {
            val backup = backup(name)
            val pkg = backup.packages.first { it.saveType == NativeSaveType.MASTER_LEAGUE }
            val original = pkg.bytes.copyOf()
            val read = MlBudget.read(pkg.bytes)!!

            // Raise the shown salary by 3,000,000.
            val cap = MlBudget.capFor(read.salaryCap, values.second, values.second + 3_000_000)!!
            val payload = pkg.bytes.copyOf()
            assertTrue(MlBudget.write(payload, read.transfer, cap))
            val exported = backup.rebuild(mapOf(pkg.dataPath to payload))

            val again = (SaveImporter.import(exported, "x.zip") as ImportOutcome.Native).backup
                .packageFor(pkg.dataPath)!!
            val after = MlBudget.read(again.bytes)!!
            assertEquals("$name transfer untouched", read.transfer, after.transfer)
            assertEquals("$name shown salary", values.second + 3_000_000, MlBudget.wages(after.salaryCap, 0)!! - MlBudget.wages(read.salaryCap, 0)!! + values.second)
            val changed = original.indices.filter { original[it] != again.bytes[it] }
            assertTrue("$name changed bytes $changed", changed.all {
                it in MlBudget.SALARY_OFFSET until MlBudget.SALARY_OFFSET + 4
            })
        }
    }

    @Test
    fun `both budgets in one export verify byte for byte`() {
        for ((name, values) in shown) {
            val backup = backup(name)
            val pkg = backup.packages.first { it.saveType == NativeSaveType.MASTER_LEAGUE }
            val original = pkg.bytes.copyOf()
            val read = MlBudget.read(pkg.bytes)!!

            val cap = MlBudget.capFor(read.salaryCap, values.second, 50_000_000)!!
            val payload = pkg.bytes.copyOf()
            assertTrue(MlBudget.write(payload, 12_345_600, cap))
            val exported = backup.rebuild(mapOf(pkg.dataPath to payload))
            val again = (SaveImporter.import(exported, "x.zip") as ImportOutcome.Native).backup
                .packageFor(pkg.dataPath)!!
            val after = MlBudget.read(again.bytes)!!
            assertEquals(12_345_600L, after.transfer)
            assertEquals(cap, after.salaryCap)
            assertNull("unexpected bytes", original.indices.firstOrNull {
                original[it] != again.bytes[it] &&
                    it !in MlBudget.TRANSFER_OFFSET until MlBudget.TRANSFER_OFFSET + 4 &&
                    it !in MlBudget.SALARY_OFFSET until MlBudget.SALARY_OFFSET + 4
            })
        }
    }
}
