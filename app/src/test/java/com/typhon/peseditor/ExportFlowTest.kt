package com.typhon.peseditor

import com.typhon.peseditor.save.BalFocus
import com.typhon.peseditor.save.ExportCheck
import com.typhon.peseditor.save.ExportExpectation
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.NativeFormat
import com.typhon.peseditor.save.NativePackage
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.PesGame
import com.typhon.peseditor.save.SaveImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Export and re-import through the real package path, for both games.
 *
 * PES 2017 uses the two supplied Master League archives (`P17.zip` S1/S2) and the two supplied
 * Become a Legend archives. PES 2018 Become a Legend uses the supplied `Focus+.zip` package.
 * No PES 2018 Master League save was supplied, so that case starts from the supplied PES 2018
 * Become a Legend package: the real header, team table, staff table and ZIP entries are kept and
 * only the save-type word and the two money words are set, which is stated in the test that
 * builds it. Every export below is a real ZIP rebuilt from a real package, re-imported by the
 * same code the app uses.
 */
class ExportFlowTest {

    private fun resource(path: String): ByteArray =
        javaClass.getResourceAsStream(path)?.readBytes()
            ?: throw AssertionError("test resource $path is missing")

    private fun open(bytes: ByteArray, name: String): NativeBackup {
        val outcome = SaveImporter.import(bytes, name)
        assertTrue("$name was not recognised", outcome is ImportOutcome.Native)
        return (outcome as ImportOutcome.Native).backup
    }

    private fun master(backup: NativeBackup): NativePackage =
        backup.packages.firstOrNull {
            it.saveType == NativeSaveType.MASTER_LEAGUE && !it.backupCopy
        } ?: throw AssertionError("no Master League package")

    private fun legend(backup: NativeBackup): NativePackage =
        backup.packages.firstOrNull {
            it.saveType == NativeSaveType.BECOME_A_LEGEND && !it.backupCopy
        } ?: throw AssertionError("no Become a Legend package")

    private fun putLe32(target: ByteArray, offset: Int, value: Int) {
        for (i in 0 until 4) target[offset + i] = ((value ushr (8 * i)) and 0xFF).toByte()
    }

    private fun putBe32(target: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 4) target[offset + i] = ((value ushr (8 * (3 - i))) and 0xFF).toByte()
    }

    /**
     * A PES 2018 Master League backup built from the supplied PES 2018 package.
     *
     * The header, every table, the archive entries and all metadata are the supplied ones. Only
     * the save-type word (Become a Legend -> Master League) and the transfer and salary words are
     * set, to the values measured on the user's real PES 2018 Master League saves.
     */
    private fun derivedPes2018MasterArchive(): ByteArray {
        val source = open(resource("/bal/focus-0.zip"), "focus-0.zip")
        val bl = legend(source)
        val payload = bl.bytes.copyOf()
        putLe32(payload, NativeFormat.TYPE_OFFSET, NativeSaveType.MASTER_LEAGUE.code)
        putBe32(payload, MlBudget.TRANSFER_OFFSET, 676_002L)
        putBe32(payload, MlBudget.SALARY_OFFSET, 1_458_838L)
        return source.rebuild(mapOf(bl.dataPath to payload))
    }

    private fun budgetExpectation(
        game: PesGame,
        pkg: NativePackage,
        expected: MlBudget.Values
    ): ExportExpectation {
        val format = MlBudget.forGame(game)
        val allowed = buildList {
            add(format.transferOffset until format.transferOffset + 4)
            format.salaryOffset?.let { add(it until it + 4) }
        }
        return ExportExpectation(
            game = game,
            saveType = pkg.saveType,
            dataPath = pkg.dataPath,
            original = pkg.bytes,
            allowed = allowed,
            budget = format,
            expectedBudget = expected
        )
    }

    /** The export the app produces for one edited package. */
    private fun export(backup: NativeBackup, path: String, payload: ByteArray): ByteArray =
        backup.rebuild(mapOf(path to payload))

    // ------------------------------------------------------------------- master league

    private fun masterLeagueRoundTrip(
        game: PesGame,
        backup: NativeBackup,
        originalArchive: ByteArray
    ) {
        val format = MlBudget.forGame(game)
        val pkg = master(backup)
        val originalSize = pkg.bytes.size
        val imported = format.read(pkg.bytes)
        assertNotNull("the ${game.label} budget block was not recognised", imported)
        val start = imported!!

        // 2-6: change the Transfer Budget, export, re-import, read the exact values back.
        val transfer = start.transfer + 3_000_100L
        val transferEdit = pkg.bytes.copyOf()
        assertTrue(format.write(transferEdit, transfer, start.salaryCap))
        val first = export(backup, pkg.dataPath, transferEdit)
        assertNull(
            "transfer export failed verification",
            ExportCheck.verify(first, listOf(budgetExpectation(game, pkg, format.read(transferEdit)!!)))
        )
        val firstBackup = open(first, "export.zip")
        val firstPkg = firstBackup.packageFor(pkg.dataPath)!!
        assertEquals(game, firstPkg.save.header.pesGame)
        assertEquals(NativeSaveType.MASTER_LEAGUE, firstPkg.saveType)
        assertEquals(originalSize, firstPkg.bytes.size)
        val afterTransfer = format.read(firstPkg.bytes)!!
        assertEquals(transfer, afterTransfer.transfer)
        assertEquals("the salary word moved with the transfer edit", start.salaryCap, afterTransfer.salaryCap)

        // 7-10: change the Salary Budget, export and re-import again. The transfer stays put.
        val wanted = start.transfer + 1_000_000L
        val newCap = format.capFor(start.salaryCap, 12_000_000L, wanted)!!
        val salaryEdit = transferEdit.copyOf()
        assertTrue(format.write(salaryEdit, transfer, newCap))
        val second = export(backup, pkg.dataPath, salaryEdit)
        val expected = format.read(salaryEdit)!!
        assertNull(
            "salary export failed verification",
            ExportCheck.verify(second, listOf(budgetExpectation(game, pkg, expected)))
        )
        val secondPkg = open(second, "export.zip").packageFor(pkg.dataPath)!!
        val afterSalary = format.read(secondPkg.bytes)!!
        assertEquals(newCap, afterSalary.salaryCap)
        assertEquals("the transfer word moved with the salary edit", transfer, afterSalary.transfer)
        // The wage bill did not change: the cap moved by exactly the requested difference.
        assertEquals(start.salaryCap - 12_000_000L, format.wages(afterSalary.salaryCap, wanted))

        // 11: the imported archive was never written; reading it again gives the first values.
        val untouched = format.read(
            open(originalArchive, "original.zip").packageFor(pkg.dataPath)!!.bytes
        )!!
        assertEquals(start.transfer, untouched.transfer)
        assertEquals(start.salaryCap, untouched.salaryCap)
        // The imported working state still holds the imported words too.
        assertEquals(start, format.read(pkg.bytes))
    }

    @Test
    fun `pes 2017 master league export and re-import`() {
        val archive = resource("/pes17/ml-s1.zip")
        val backup = open(archive, "pes17-ml.zip")
        val start = MlBudget.PES2017.read(master(backup).bytes)!!
        assertEquals(58_694_800L, start.transfer)

        masterLeagueRoundTrip(PesGame.PES2017, backup, archive)
    }

    @Test
    fun `pes 2018 master league export and re-import`() {
        val archive = derivedPes2018MasterArchive()
        val backup = open(archive, "pes18-ml.zip")
        val start = MlBudget.PES2018.read(master(backup).bytes)
        assertNotNull("the derived PES 2018 block is not trusted", start)
        assertEquals(67_600_200L, start!!.transfer)
        assertEquals(145_883_800L, start.salaryCap)

        masterLeagueRoundTrip(PesGame.PES2018, backup, archive)
    }

    @Test
    fun `become a legend export and re-import for both games`() {
        val cases = listOf(
            Triple(PesGame.PES2017, "/pes17/bal-f1.zip", 5),
            Triple(PesGame.PES2018, "/bal/focus-0.zip", 6)
        )
        for ((game, path, wanted) in cases) {
            val backup = open(resource(path), "legend.zip")
            val pkg = legend(backup)
            val format = BalFocus.forGame(game)
            val start = format.read(pkg.bytes)!!
            assertEquals(game, pkg.save.header.pesGame)

            val edited = pkg.bytes.copyOf()
            assertTrue(format.write(edited, wanted))
            val exported = export(backup, pkg.dataPath, edited)
            val expectation = ExportExpectation(
                game = game,
                saveType = NativeSaveType.BECOME_A_LEGEND,
                dataPath = pkg.dataPath,
                original = pkg.bytes,
                // The pool byte may be raised with the value, so both bytes are allowed.
                allowed = listOf(
                    format.focusOffset until format.focusOffset + 1,
                    format.totalOffset until format.totalOffset + 1
                ),
                focus = format,
                expectedFocus = wanted
            )
            assertNull("${game.label} BAL export failed", ExportCheck.verify(exported, listOf(expectation)))

            val again = open(exported, "export.zip").packageFor(pkg.dataPath)!!
            assertEquals(game, again.save.header.pesGame)
            assertEquals(NativeSaveType.BECOME_A_LEGEND, again.saveType)
            assertEquals(wanted, format.read(again.bytes)!!.focusPoints)
            assertEquals(start.allocated, format.read(again.bytes)!!.allocated)
            // The pool is raised only when the points left plus the points spent need it.
            assertEquals(maxOf(start.total, wanted + start.allocated), format.read(again.bytes)!!.total)
            assertTrue(format.read(again.bytes)!!.consistent)
            // The original package still holds its imported value.
            assertEquals(start.focusPoints, format.read(legend(open(resource(path), "legend.zip")).bytes)!!.focusPoints)
        }
    }

    @Test
    fun `a save imported as a bare data bin is exported and checked as a bare file`() {
        val archive = open(resource("/pes17/ml-s1.zip"), "ml-s1.zip")
        val pkg = master(archive)
        val format = MlBudget.PES2017
        val start = format.read(pkg.bytes)!!

        // The user selected the payload file itself, not the ZIP that holds it.
        val lone = SaveImporter.import(pkg.bytes, "data.bin") as ImportOutcome.Native
        val lonePkg = lone.backup.packageFor("data.bin")!!
        val edited = lonePkg.bytes.copyOf()
        assertTrue(format.write(edited, start.transfer + 500_000L, start.salaryCap))

        val exported = lone.backup.rebuild(mapOf(lonePkg.dataPath to edited))
        assertTrue("a bare import must export a bare file", !SaveImporter.isZip(exported))
        assertNull(
            "the bare export failed verification",
            ExportCheck.verify(
                exported,
                listOf(budgetExpectation(PesGame.PES2017, lonePkg, format.read(edited)!!))
            )
        )
        assertEquals(start.transfer + 500_000L, format.read(exported)!!.transfer)
        assertEquals(start.salaryCap, format.read(exported)!!.salaryCap)
    }

    // ------------------------------------------------------------------- refusals

    @Test
    fun `a corrupted export is refused at the named stage`() {
        val backup = open(resource("/pes17/ml-s1.zip"), "pes17-ml.zip")
        val pkg = master(backup)
        val format = MlBudget.PES2017
        val start = format.read(pkg.bytes)!!
        val edited = pkg.bytes.copyOf()
        assertTrue(format.write(edited, start.transfer + 1_000_000L, start.salaryCap))
        val expectation = budgetExpectation(PesGame.PES2017, pkg, format.read(edited)!!)

        // A payload with one byte of its header damaged is no longer a native save.
        val damaged = edited.copyOf()
        damaged[NativeFormat.HEADER_TAG_OFFSET] = 0x5A
        val damagedExport = export(backup, pkg.dataPath, damaged)
        val reason = ExportCheck.verify(damagedExport, listOf(expectation))
        assertNotNull("the damaged payload must be refused", reason)
        assertTrue("reason was $reason", reason!!.contains("stage"))

        // A truncated archive cannot be read again.
        val truncated = export(backup, pkg.dataPath, edited)
        val cut = truncated.copyOf(truncated.size / 2)
        val cutReason = ExportCheck.verify(cut, listOf(expectation))
        assertNotNull(cutReason)
        assertTrue("reason was $cutReason", cutReason!!.startsWith("Export stage"))

        // A file that is not an archive or a native save at all is refused too.
        val junk = ByteArray(4096) { 0x7F }
        assertNotNull(ExportCheck.verify(junk, listOf(expectation)))
    }

    @Test
    fun `an export that reads back as the other game is refused`() {
        val backup = open(resource("/pes17/ml-s1.zip"), "pes17-ml.zip")
        val pkg = master(backup)
        val format = MlBudget.PES2017
        val start = format.read(pkg.bytes)!!
        val edited = pkg.bytes.copyOf()
        assertTrue(format.write(edited, start.transfer + 2_000_000L, start.salaryCap))
        val exported = export(backup, pkg.dataPath, edited)

        // Claim the export is PES 2018: the game detection stage must catch it.
        val wrongGame = ExportExpectation(
            game = PesGame.PES2018,
            saveType = NativeSaveType.MASTER_LEAGUE,
            dataPath = pkg.dataPath,
            original = pkg.bytes,
            allowed = listOf(0 until 4),
            budget = MlBudget.PES2018,
            expectedBudget = MlBudget.Values(1L, 1L)
        )
        val reason = ExportCheck.verify(exported, listOf(wrongGame))
        assertNotNull(reason)
        assertTrue("reason was $reason", reason!!.contains("game detection"))
    }

    @Test
    fun `an export that changes bytes outside the edited fields is refused`() {
        val backup = open(resource("/pes17/ml-s1.zip"), "pes17-ml.zip")
        val pkg = master(backup)
        val format = MlBudget.PES2017
        val start = format.read(pkg.bytes)!!
        val edited = pkg.bytes.copyOf()
        assertTrue(format.write(edited, start.transfer + 1_000_000L, start.salaryCap))
        // A byte outside the two budget words changes as well.
        edited[0x900000] = (edited[0x900000].toInt() xor 0x01).toByte()
        val exported = export(backup, pkg.dataPath, edited)
        val reason = ExportCheck.verify(
            exported,
            listOf(budgetExpectation(PesGame.PES2017, pkg, format.read(edited)!!))
        )
        assertNotNull("the stray byte must be refused", reason)
        assertTrue("reason was $reason", reason!!.contains("byte check"))
    }
}
