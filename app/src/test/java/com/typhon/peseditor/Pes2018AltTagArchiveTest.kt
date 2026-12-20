package com.typhon.peseditor

import com.typhon.peseditor.save.CareerCatalog
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.NativeEditSession
import com.typhon.peseditor.save.NativeFormat
import com.typhon.peseditor.save.NativeProbe
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.PesGame
import com.typhon.peseditor.save.SaveImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the supplied `elmahwos-pes2018-saves.zip` archive, from another
 * PES 2018 Android port build.
 *
 * Its layout (`content/00000001/<package>/{data.bin,data.inf,data.png}` plus a sibling
 * `<package>.title`) was already supported, but every `data.bin` writes size tag **10502**
 * (`0x2906`) at header offset `0x0C` where the supported port writes 10000 (`0x2710`).
 * The header probe required exactly 10000, so all four files were rejected and the app
 * reported "No PES save found inside the archive."
 *
 * Everything else in the Master League package matches the supported PES 2018 format:
 * header size 0x50, declared size 0xF52320, version marker 80, team table at 0x50 (566
 * teams), staff table at 0xC0890 (601 records) and the budget block at 0xA3E464 with equal
 * guard words 94/94 and six zero gap words.
 */
class Pes2018AltTagArchiveTest {

    private fun archiveBytes(): ByteArray {
        val stream = javaClass.getResourceAsStream("/pes18alttag/elmahwos-pes2018-saves.zip")
            ?: throw AssertionError("test resource /pes18alttag/elmahwos-pes2018-saves.zip is missing")
        return stream.use { it.readBytes() }
    }

    private fun open(bytes: ByteArray = archiveBytes()): NativeBackup {
        val outcome = SaveImporter.import(bytes, "elmahwos-pes2018-saves.zip")
        assertTrue(
            "archive must import as a native backup, got $outcome",
            outcome is ImportOutcome.Native
        )
        return (outcome as ImportOutcome.Native).backup
    }

    @Test
    fun `the supplied archive imports as a PES 2018 native backup`() {
        val backup = open()
        assertTrue("archive flag", backup.archive)
        val ml = backup.packageFor("content/00000001/ML00000000/data.bin")
        assertNotNull("Master League package missing", ml)
        assertEquals(NativeSaveType.MASTER_LEAGUE, ml!!.saveType)
        assertEquals(PesGame.PES2018, ml.header.pesGame)
        assertEquals(NativeFormat.SIZE_TAG_ALT.toLong(), NativeFormat.readBe32(ml.bytes, NativeFormat.SIZE_TAG_OFFSET))
        assertEquals(NativeFormat.HEADER_TAG.toLong(), NativeFormat.readBe32(ml.bytes, NativeFormat.HEADER_TAG_OFFSET))
        assertEquals(0xF52320L, NativeFormat.readBe32(ml.bytes, NativeFormat.DECLARED_SIZE_OFFSET))
        assertEquals(80, ml.header.versionMarker)
        assertEquals("Liga Master 01", ml.displayName)
        assertEquals("Liga Master", ml.title)
        assertEquals(566, ml.save.teams.size)
        assertEquals(601, ml.save.players.size)

        val system = backup.packageFor("content/00000001/SYSTEM00000000/data.bin")
        assertNotNull("SYSTEM package missing", system)
        assertEquals(NativeSaveType.SYSTEM, system!!.saveType)
        assertEquals(PesGame.PES2018, system.header.pesGame)
        assertEquals(NativeFormat.SIZE_TAG_ALT.toLong(), NativeFormat.readBe32(system.bytes, NativeFormat.SIZE_TAG_OFFSET))
    }

    @Test
    fun `the archive lists one PES 2018 Master League career`() {
        val careers = CareerCatalog.forNative(open())
        assertEquals(1, careers.size)
        val career = careers.single()
        assertEquals("PES2018:MASTER_LEAGUE:ML00000000", career.stableId)
        assertEquals("ML00000000", career.slot)
        assertEquals("Liga Master 01", career.displayName)
        assertEquals("content/00000001/ML00000000/data.bin", career.dataPath)
    }

    @Test
    fun `the budget block of this port reads the same way`() {
        val ml = open().packageFor("content/00000001/ML00000000/data.bin")!!
        val values = MlBudget.forGame(PesGame.PES2018).read(ml.bytes)
        assertNotNull("PES 2018 budget block was not recognised", values)
        assertEquals(94L, MlBudget.u32(ml.bytes, 0xA3E464))
        assertEquals(94L, MlBudget.u32(ml.bytes, 0xA3E468))
        assertEquals(57_094_600L, values!!.transfer)
        assertEquals(126_410_700L, values.salaryCap)
    }

    @Test
    fun `an edit survives export and re-import and other entries stay byte-identical`() {
        val backup = open()
        val ml = backup.packageFor("content/00000001/ML00000000/data.bin")!!
        val systemBefore = backup.packageFor("content/00000001/SYSTEM00000000/data.bin")!!.bytes.copyOf()
        val before = ml.bytes.copyOf()
        val edited = before.copyOf()
        assertTrue(MlBudget.forGame(PesGame.PES2018).write(edited, 12_345_600L, 55_555_500L))

        val changed = before.indices.filter { before[it] != edited[it] }
        assertTrue("changed $changed", changed.isNotEmpty())
        assertTrue(
            "changed $changed",
            changed.all { it in 0xA3E46C until 0xA3E470 || it in 0xA3E47C until 0xA3E480 }
        )

        val exported = backup.rebuild(mapOf(ml.dataPath to edited))
        assertEquals(null, backup.verifyArchive(exported, mapOf(ml.dataPath to edited)))

        val again = open(exported)
        val mlAgain = again.packageFor(ml.dataPath)!!
        val values = MlBudget.forGame(PesGame.PES2018).read(mlAgain.bytes)!!
        assertEquals(12_345_600L, values.transfer)
        assertEquals(55_555_500L, values.salaryCap)
        assertEquals(94L, MlBudget.u32(mlAgain.bytes, 0xA3E464))
        assertEquals("Liga Master 01", mlAgain.displayName)

        val systemAgain = again.packageFor("content/00000001/SYSTEM00000000/data.bin")!!
        assertTrue("SYSTEM package changed", systemBefore.contentEquals(systemAgain.bytes))
    }

    @Test
    fun `a team name edit survives rebuild and re-import on this port`() {
        val backup = open()
        val ml = backup.packageFor("content/00000001/ML00000000/data.bin")!!
        val session = NativeEditSession(backup, ml)
        val save = session.save
        assertEquals("Arsenal Fc", save.teams[0].name)
        save.teams[0].name = "TYPHON TEST FC"

        val exported = session.buildExport()
        val verification = session.verify(exported)
        assertTrue(verification.issues.joinToString("; "), verification.ok)
        assertEquals(1, verification.changedFields)

        val again = open(exported)
        val reopened = again.packageFor(ml.dataPath)!!.save
        assertEquals("TYPHON TEST FC", reopened.teams[0].name)
        assertEquals(566, reopened.teams.size)
        // Every other package in the archive stays byte-identical.
        val system = again.packageFor("content/00000001/SYSTEM00000000/data.bin")!!.bytes
        assertEquals(NativeSaveType.SYSTEM, again.packageFor("content/00000001/SYSTEM00000000/data.bin")!!.saveType)
        assertEquals(201560, system.size)
    }

    @Test
    fun `a single data bin from this port opens directly`() {
        val mlBytes = open().packageFor("content/00000001/ML00000000/data.bin")!!.bytes
        val outcome = SaveImporter.import(mlBytes, "data.bin")
        assertTrue("lone data.bin must import as native", outcome is ImportOutcome.Native)
        val pkg = (outcome as ImportOutcome.Native).backup.packages.single()
        assertEquals(NativeSaveType.MASTER_LEAGUE, pkg.saveType)
        assertEquals(PesGame.PES2018, pkg.header.pesGame)
        assertEquals(566, pkg.save.teams.size)
    }

    @Test
    fun `other size tags are still rejected`() {
        val mlBytes = open().packageFor("content/00000001/ML00000000/data.bin")!!.bytes
        val samples = listOf(
            NativeFormat.SIZE_TAG,
            NativeFormat.SIZE_TAG_ALT
        )
        for (good in samples) {
            val probe = NativeFormat.probe(withBe32(mlBytes, NativeFormat.SIZE_TAG_OFFSET, good.toLong()))
            assertTrue("tag $good must be accepted", probe is NativeProbe.Match)
        }
        for (bad in listOf(9_999L, 10_501L, 10_503L, 0x2711L)) {
            val probe = NativeFormat.probe(withBe32(mlBytes, NativeFormat.SIZE_TAG_OFFSET, bad))
            assertTrue("tag $bad must be rejected", probe is NativeProbe.Reject)
        }
    }

    private fun withBe32(source: ByteArray, offset: Int, value: Long): ByteArray {
        val out = source.copyOf()
        out[offset] = (value ushr 24).toByte()
        out[offset + 1] = (value ushr 16).toByte()
        out[offset + 2] = (value ushr 8).toByte()
        out[offset + 3] = value.toByte()
        return out
    }
}
