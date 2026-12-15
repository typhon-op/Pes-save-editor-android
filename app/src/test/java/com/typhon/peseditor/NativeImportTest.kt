package com.typhon.peseditor

import com.typhon.peseditor.save.ImportFailure
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.NativeEditSession
import com.typhon.peseditor.save.NativeFormat
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.SaveImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Covers the native Android port format and the multi-format router. All fixtures here are
 * synthetic: the real backups are covered separately and are not redistributed.
 */
class NativeImportTest {

    // ---------------------------------------------------------------- builders

    private fun putLe32(target: ByteArray, offset: Int, value: Int) {
        for (i in 0 until 4) target[offset + i] = ((value ushr (8 * i)) and 0xFF).toByte()
    }

    private fun putBe32(target: ByteArray, offset: Int, value: Int) {
        for (i in 0 until 4) target[offset + i] = ((value ushr (8 * (3 - i))) and 0xFF).toByte()
    }

    private fun writeName(target: ByteArray, offset: Int, width: Int, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        for (i in 0 until width) target[offset + i] = 0
        System.arraycopy(bytes, 0, target, offset, minOf(bytes.size, width - 1))
    }

    private fun nativeSave(
        type: Int = 10,
        version: Int = 80,
        teams: Int = 8,
        players: Int = 30
    ): ByteArray {
        val teamEnd = 0x50 + teams * NativeFormat.TEAM_STRIDE
        val playerBase = teamEnd + 0x200
        val size = playerBase + players * NativeFormat.PLAYER_STRIDE + 0x100
        val out = ByteArray(size)
        putLe32(out, 0, type)
        putBe32(out, 4, 0x50)
        putBe32(out, 8, size - 0x50)
        putBe32(out, 0x0C, 10_000)
        putLe32(out, 0x20, version)
        // opaque integrity block: anything goes, it must survive untouched
        for (i in 0 until 32) out[0x30 + i] = (i * 7 + 1).toByte()
        for (i in 0 until teams) {
            val base = 0x50 + i * NativeFormat.TEAM_STRIDE
            putBe32(out, base, 1000 + i)
            writeName(out, base + 4, 46, "TEAM ${i + 1}")
            writeName(out, base + 0x4A, 4, "T${i + 1}")
            out[base + 0x4A + 4] = 0xFF.toByte()
            out[base + 0x4A + 5] = 0xFF.toByte()
        }
        for (i in 0 until players) {
            val base = playerBase + i * NativeFormat.PLAYER_STRIDE
            // The record signature and the name field offset verified on the retail backups.
            System.arraycopy(NativeFormat.PLAYER_SIGNATURE, 0, out, base, NativeFormat.PLAYER_SIGNATURE.size)
            writeName(out, base + NativeFormat.PLAYER_NAME, 46, "PLAYER ${i + 1}")
        }
        return out
    }

    private fun infBytes(): ByteArray {
        val out = ByteArray(0x180)
        val title = "Master League".toByteArray()
        System.arraycopy(title, 0, out, 0, title.size)
        val description = "ARSENAL FC / English League\n01/08/2016".toByteArray()
        System.arraycopy(description, 0, out, 0x80, description.size)
        return out
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val buffer = ByteArrayOutputStream()
        ZipOutputStream(buffer).use { zip ->
            for ((name, data) in entries) {
                val entry = ZipEntry(name)
                zip.putNextEntry(entry)
                if (!name.endsWith("/")) zip.write(data)
                zip.closeEntry()
            }
        }
        return buffer.toByteArray()
    }

    private fun backupZip(gameSuffix: String = "SYSTEM00000000", payload: ByteArray = nativeSave()): ByteArray =
        zip(
            "saves/profiles.txt" to "machine 1\nfirst user\n".toByteArray(),
            "saves/$gameSuffix/.xcontent" to ByteArray(308),
            "saves/$gameSuffix/data.inf" to infBytes(),
            "saves/$gameSuffix/data.png" to ByteArray(64),
            "saves/$gameSuffix/data.bin" to payload
        )

    // ---------------------------------------------------------------- format

    @Test
    fun `native header is recognised by structure`() {
        val save = NativeSaveCore.parse(nativeSave())
        assertEquals(NativeSaveType.MASTER_LEAGUE, save.saveType)
        assertEquals("PES 2018", save.game?.displayName)
        assertEquals(8, save.teams.size)
        assertEquals("TEAM 1", save.teams[0].name)
        assertEquals("T1", save.teams[0].shortName)
        assertEquals(30, save.players.size)
        assertEquals("PLAYER 1", save.players[0].name)
        assertTrue(save.notes.any { it.contains("version marker 80") })
    }

    @Test
    fun `pes 2018 version markers are accepted`() {
        for (version in listOf(67, 80, 81)) {
            val save = NativeSaveCore.parse(nativeSave(version = version))
            assertEquals("PES 2018", save.game?.displayName)
        }
    }

    @Test
    fun `unknown version marker is rejected with a reason`() {
        val failure = runCatching { NativeSaveCore.parse(nativeSave(version = 88)) }.exceptionOrNull()
        assertNotNull(failure)
        assertTrue(failure!!.message!!.contains("version marker 88"))
    }

    @Test
    fun `a zip is never decrypted as if its own header were a pes save`() {
        // A ZIP that holds no save at all must be rejected with a structural explanation,
        // not the old "header could not be decrypted" message.
        val unrelated = zip("readme.txt" to "hello".toByteArray(), "photo.png" to ByteArray(32))
        val failure = runCatching { SaveImporter.import(unrelated, "holiday.zip") }.exceptionOrNull()
        assertTrue(failure is ImportFailure)
        val message = failure!!.message!!
        assertFalse(message.contains("could not be decrypted"))
        assertTrue(message.contains("No PES save found"))
    }

    // ---------------------------------------------------------------- import

    @Test
    fun `android backup zip is detected and parsed`() {
        val outcome = SaveImporter.import(backupZip(), "pes2017-backup.zip")
        assertTrue(outcome is ImportOutcome.Native)
        val backup = (outcome as ImportOutcome.Native).backup
        assertEquals(1, backup.packages.size)
        val pkg = backup.primary()
        assertEquals(NativeSaveType.MASTER_LEAGUE, pkg.saveType)
        assertEquals("PES 2018", pkg.game?.displayName)
        assertEquals(8, pkg.save.teams.size)
        assertEquals("TEAM 1", pkg.save.teams[0].name)
        assertTrue(backup.diagnostics.any { it.status.name == "ACCEPTED" && it.path.endsWith("data.bin") })
    }

    @Test
    fun `nested directories and several packages are found`() {
        val other = nativeSave(type = 16, version = 67, teams = 8, players = 0)
        val archive = zip(
            "outer/deep/saves/ML00000000/data.bin" to nativeSave(),
            "outer/deep/saves/SYSTEM00000000/data.bin" to other,
            "outer/deep/saves/profiles.txt" to "x".toByteArray()
        )
        val outcome = SaveImporter.import(archive, "nested.zip")
        val backup = (outcome as ImportOutcome.Native).backup
        assertEquals(2, backup.packages.size)
        assertEquals(NativeSaveType.SYSTEM, backup.packages.first { it.dataPath.contains("SYSTEM") }.saveType)
        assertEquals(NativeSaveType.MASTER_LEAGUE, backup.primary().saveType)
    }

    @Test
    fun `nested zip inside a zip is refused with a clear reason`() {
        // Option A: a nested archive is never edited. The user must import the inner ZIP
        // directly, so the export can never look successful while the inner file is unchanged.
        val inner = backupZip()
        val outer = zip("backup.zip" to inner, "notes.txt" to "hi".toByteArray())
        val failure = runCatching { SaveImporter.import(outer, "outer.zip") }.exceptionOrNull()
        assertTrue("expected ImportFailure, got $failure", failure is ImportFailure)
        val message = failure!!.message!!
        assertTrue(message, message.contains("backup.zip"))
        assertTrue(message, message.contains("Nested archives are not supported"))
        assertTrue(message, message.contains("directly"))
        val report = (failure as ImportFailure).report
        assertTrue(report.any { it.status.name == "REJECTED" && it.detail.contains("nested") })
    }

    @Test
    fun `sibling title file names a package and a missing title falls back to the slot`() {
        val title = ByteArray(256)
        val text = "Become a Legend 02".toByteArray(Charsets.UTF_16BE)
        System.arraycopy(text, 0, title, 0, text.size)
        val withTitle = zip(
            "content/00000001/BL00000002/data.bin" to nativeSave(type = 11),
            "content/00000001/BL00000002.title" to title
        )
        val backup = (SaveImporter.import(withTitle, "with-title.zip") as ImportOutcome.Native).backup
        val pkg = backup.primary()
        assertEquals("BL00000002", pkg.slot)
        assertEquals("Become a Legend 02", pkg.displayName)

        val missing = zip("content/00000001/BL00000002/data.bin" to nativeSave(type = 11))
        val noTitle = (SaveImporter.import(missing, "no-title.zip") as ImportOutcome.Native).backup
        assertEquals("BL00000002", noTitle.primary().displayName)

        val broken = zip(
            "content/00000001/BL00000002/data.bin" to nativeSave(type = 11),
            "content/00000001/BL00000002.title" to ByteArray(16) { 0xFF.toByte() }
        )
        val badTitle = (SaveImporter.import(broken, "bad-title.zip") as ImportOutcome.Native).backup
        assertEquals("BL00000002", badTitle.primary().displayName)
    }

    @Test
    fun `empty archive is reported as empty`() {
        val failure = runCatching { SaveImporter.import(zip(), "empty.zip") }.exceptionOrNull()
        assertTrue(failure is ImportFailure)
        assertTrue(failure!!.message!!.contains("archive is empty"))
    }

    @Test
    fun `corrupted archive is reported as damaged`() {
        val broken = byteArrayOf(0x50, 0x4B, 0x03, 0x04) + ByteArray(64) { (it * 31).toByte() }
        val failure = runCatching { SaveImporter.import(broken, "broken.zip") }.exceptionOrNull()
        assertTrue(failure is ImportFailure)
        assertTrue(failure!!.message!!.contains("damaged"))
    }

    @Test
    fun `individual save file can be imported directly`() {
        val outcome = SaveImporter.import(nativeSave(), "data.bin")
        val backup = (outcome as ImportOutcome.Native).backup
        assertFalse(backup.archive)
        assertEquals(8, backup.primary().save.teams.size)
        assertEquals(30, backup.primary().save.players.size)
    }

    @Test
    fun `team and player edits survive a rebuild and re-import`() {
        val outcome = SaveImporter.import(backupZip(), "backup.zip") as ImportOutcome.Native
        val session = NativeEditSession(outcome.backup, outcome.backup.primary())
        val save = session.save

        save.teams[0].name = "TYPHON UNITED"
        save.teams[0].shortName = "TYU"
        save.players[3].name = "L. MESSI"

        val exported = session.buildExport()
        val verification = session.verify(exported)
        assertTrue(verification.issues.joinToString("; "), verification.ok)
        assertEquals(3, verification.changedFields)
        assertTrue("changed bytes ${verification.changedBytes}", verification.changedBytes > 0)
        assertTrue("changed bytes ${verification.changedBytes}", verification.changedBytes < 400)

        // Re-import the produced archive and read the values back through the parser.
        val again = SaveImporter.import(exported, "rebuilt.zip") as ImportOutcome.Native
        val reopened = again.backup.primary().save
        assertEquals("TYPHON UNITED", reopened.teams[0].name)
        assertEquals("TYU", reopened.teams[0].shortName)
        assertEquals("L. MESSI", reopened.players[3].name)
        // Untouched neighbours must be identical.
        assertEquals("TEAM 2", reopened.teams[1].name)
        assertEquals("PLAYER 2", reopened.players[1].name)
        // The opaque header block must be untouched.
        assertTrue(reopened.bytes.copyOfRange(0x30, 0x50).contentEquals(save.bytes.copyOfRange(0x30, 0x50)))
    }

    @Test
    fun `unmodified export preserves every payload byte`() {
        val outcome = SaveImporter.import(backupZip(), "backup.zip") as ImportOutcome.Native
        val session = NativeEditSession(outcome.backup, outcome.backup.primary())
        val exported = session.buildExport()
        val again = SaveImporter.import(exported, "rebuilt.zip") as ImportOutcome.Native
        assertTrue(again.backup.primary().bytes.contentEquals(outcome.backup.primary().bytes))
        assertTrue(session.verify(exported).ok)
    }

    @Test
    fun `overlong names are truncated to the field width`() {
        val save = NativeSaveCore.parse(nativeSave())
        save.teams[0].name = "A".repeat(120)
        val rebuilt = save.applyChanges()
        val reopened = NativeSaveCore.parse(rebuilt)
        assertEquals(45, reopened.teams[0].name.length)
    }

    @Test
    fun `rejected candidate files appear in the technical report`() {
        val archive = zip(
            "saves/ML00000000/data.bin" to nativeSave(version = 99),
            "saves/ML00000000/data.inf" to "Master League".toByteArray()
        )
        val failure = runCatching { SaveImporter.import(archive, "wrong.zip") }.exceptionOrNull()
        assertTrue(failure is ImportFailure)
        val report = (failure as ImportFailure).report
        assertTrue(report.any { it.status.name == "REJECTED" && it.detail.contains("version marker 99") })
    }
}

/** Small indirection so the test reads naturally. */
private object NativeSaveCore {
    fun parse(bytes: ByteArray) = com.typhon.peseditor.save.NativeSave.parse(bytes)
}
