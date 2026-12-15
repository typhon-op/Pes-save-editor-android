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
 * The export pipeline on the user's real PES 2013 KONAMI folder.
 *
 * The folder is private user data and is not committed, so these tests skip on a fresh clone.
 * When `fixtures/raw/konami` is present they run against the exact files of `KONAMI.zip`
 * (SHA-256 `f7131eff42c041a36dda9e549cb7abb3c8fdd4bdc5abc5714a25a38a187b1235`):
 *
 * ```
 * ML01.bin    63aaaa8001c2c7a4aa95f14a4ab96529aeb897740a895ef51dba588b20042449
 * BL01.bin    666d4a1946d077abf45a8aebfdafa2f9292783078a744f9177ef12222e35d77a
 * EDIT.bin    9536348c854b12d722e611bba4f77735ba9713baedeb25a1138d6e8913aafccf
 * OPTION.bin  3d09f7e53e1c906915779b61dd433e85fe8f8f48edfa0b1092a0e94e1ffe09a8
 * settings.dat ceae4ec98849c92e6500d2b6329524c6dd6b7432166e604fade0556dbdf66bc6
 * ```
 *
 * The tests prove what the application can prove without the game: an export with no edit is
 * byte-identical to the import, an edited export differs only in the edited field and the two
 * CRC words, the written folder passes the application's own verification and re-import, and a
 * damaged export is refused.
 */
class Pes13RealExportTest {

    private val saveDir = "Pro Evolution Soccer 2013/save"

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

    /** Writes the working copy to a fresh directory and reads it back, as the app does. */
    private fun roundTrip(session: Pes13Session): Pair<Pes13ExportResult, Pes13Layout> {
        val temp = Files.createTempDirectory("pes13-export").toFile()
        LocalFolder(temp, "export").writeAll(session.workingFiles())
        val readBack = LocalFolder(temp, "export").readAll().associate { it.path to it.bytes }
        val result = session.verifyExport(readBack)
        val reimported = Pes13Detect.detect(LocalFolder(temp, "export").readAll(), "export")
        return result to reimported
    }

    @Test
    fun `the supplied files are the exact archive files`() {
        val session = open()
        val expected = mapOf(
            "$saveDir/ML01.bin" to "63aaaa8001c2c7a4aa95f14a4ab96529aeb897740a895ef51dba588b20042449",
            "$saveDir/BL01.bin" to "666d4a1946d077abf45a8aebfdafa2f9292783078a744f9177ef12222e35d77a",
            "$saveDir/EDIT.bin" to "9536348c854b12d722e611bba4f77735ba9713baedeb25a1138d6e8913aafccf",
            "$saveDir/OPTION.bin" to "3d09f7e53e1c906915779b61dd433e85fe8f8f48edfa0b1092a0e94e1ffe09a8",
            "Pro Evolution Soccer 2013/settings.dat" to
                "ceae4ec98849c92e6500d2b6329524c6dd6b7432166e604fade0556dbdf66bc6"
        )
        for ((path, sha) in expected) {
            val bytes = session.layout.originals[path]
            assertNotNull("$path is missing", bytes)
            assertEquals(path, sha, Hashing.sha256(bytes!!))
        }
    }

    @Test
    fun `an export with no edit is byte-identical to the import`() {
        val session = open()
        assertFalse(session.hasChanges)
        val working = session.workingFiles()
        assertEquals(session.layout.originals.size, working.size)
        for ((path, original) in session.layout.originals) {
            assertTrue("$path changed without an edit", original.contentEquals(working.getValue(path)))
        }
        assertEquals(
            Pes13Session.folderHash(session.layout.originals),
            Pes13Session.folderHash(working)
        )
    }

    @Test
    fun `a club value edit changes only the club word and the two CRCs`() {
        val session = open()
        val path = "$saveDir/ML01.bin"
        val save = session.save(path)!!
        val original = save.clubValue!!
        val wanted = 18_700_000_000L
        assertNull(session.setClubValue(path, wanted))

        val (result, reimported) = roundTrip(session)
        assertTrue(result.issues.joinToString(), result.ok)
        assertEquals(1, result.changedFiles)
        assertTrue(session.verifyReimport(reimported).isEmpty())

        val written = session.workingFiles().getValue(path)
        val plainBefore = save.plain
        val plainAfter = Pes13Crypt.decrypt(written)
        val changed = plainBefore.indices.filter { plainBefore[it] != plainAfter[it] }
        // The club word is 8 bytes; only the bytes that differ are counted, plus the CRCs.
        assertTrue(
            "changed $changed",
            changed.all {
                it in 0x1B7904 until 0x1B790C || it in 0x304 until 0x308 || it in 0x310 until 0x314
            }
        )
        assertEquals(wanted, Pes13Format.readI64(plainAfter, Pes13Format.CLUB_VALUE_ML))
        assertEquals(original, Pes13Format.readI64(plainBefore, Pes13Format.CLUB_VALUE_ML))
        assertTrue(Pes13Crypt.crcsValid(plainAfter))
        assertTrue(Pes13Crypt.bodyCrc32Valid(plainAfter))
        assertTrue(changed.any { it in 0x310 until 0x314 })

        // The companion files are untouched, byte for byte.
        for (other in listOf("$saveDir/BL01.bin", "$saveDir/EDIT.bin", "$saveDir/OPTION.bin", "Pro Evolution Soccer 2013/settings.dat")) {
            assertEquals(other, Hashing.sha256(session.layout.originals.getValue(other)), Hashing.sha256(session.workingFiles().getValue(other)))
        }
    }

    @Test
    fun `an ability edit changes only the ability bytes and the two CRCs`() {
        val session = open()
        val path = "$saveDir/BL01.bin"
        val save = session.save(path)!!
        val block = save.abilityBlock!!
        val before = save.abilityValue(0)!!
        val wanted = if (before == 90) 91 else 90
        assertNull(session.setAbility(path, 0, wanted))

        val (result, reimported) = roundTrip(session)
        assertTrue(result.issues.joinToString(), result.ok)
        assertTrue(session.verifyReimport(reimported).isEmpty())
        assertEquals(wanted, reimported.saves.getValue(path).abilityValue(0))

        val plainBefore = save.plain
        val plainAfter = Pes13Crypt.decrypt(session.workingFiles().getValue(path))
        val changed = plainBefore.indices.filter { plainBefore[it] != plainAfter[it] }
        val allowed = block.copies.toSet()
        assertTrue(
            "changed $changed",
            changed.all {
                it in allowed || it in 0x304 until 0x308 || it in 0x310 until 0x314
            }
        )
        assertEquals(block.count, changed.count { it in allowed })
        assertTrue(changed.any { it in 0x310 until 0x314 })
        // The internal CRC32 and both outer CRC16s are valid in the written file.
        assertTrue(Pes13Crypt.crcsValid(plainAfter))
        assertTrue(Pes13Crypt.bodyCrc32Valid(plainAfter))
    }

    @Test
    fun `the four supplied saves pass the internal CRC32 and zero-edit export is byte-identical`() {
        val session = open()
        val expected = mapOf(
            "ML01.bin" to 0x8FDC81F9L,
            "BL01.bin" to 0x264088AEL,
            "EDIT.bin" to 0x3343EC10L,
            "OPTION.bin" to 0x7B828024L
        )
        assertEquals(4, session.layout.saves.size)
        val working = session.workingFiles()
        for ((name, crc) in expected) {
            val path = "$saveDir/$name"
            val bytes = session.layout.originals.getValue(path)
            val check = Pes13Format.inspect(bytes, name)
            assertTrue("$name: ${(check as? Pes13Check.Fail)?.reason}", check is Pes13Check.Ok)
            val plain = (check as Pes13Check.Ok).plain
            assertEquals(name, crc, Pes13Format.readU32(plain, Pes13Format.CHECKSUM_OFFSET))
            assertEquals(name, crc, Pes13Crypt.bodyCrc32(plain))
            assertTrue(name, Pes13Crypt.bodyCrc32Valid(plain))
            assertTrue(name, Pes13Crypt.crcsValid(plain))
            assertTrue("$name changed without an edit", bytes.contentEquals(working.getValue(path)))
        }
        for ((path, original) in session.layout.originals) {
            assertTrue("$path changed without an edit", original.contentEquals(working.getValue(path)))
        }
        // The files on disk were only read, never written.
        val onDisk = LocalFolder(fixtureRoot()!!, "KONAMI").readAll().associate { it.path to it.bytes }
        for ((path, original) in session.layout.originals) {
            assertTrue("$path on disk changed", original.contentEquals(onDisk.getValue(path)))
        }
    }

    @Test
    fun `a minimal club value edit writes the verified internal CRC32`() {
        val session = open()
        val path = "$saveDir/ML01.bin"
        val save = session.save(path)!!
        val original = save.clubValue!!
        assertEquals(24_880_000_000L, original)
        val wanted = original + 100L // 24,880,000,100 stored units: the smallest UI step
        assertNull(session.setClubValue(path, wanted))

        val (result, reimported) = roundTrip(session)
        assertTrue(result.issues.joinToString(), result.ok)
        assertEquals(1, result.changedFiles)
        assertTrue(session.verifyReimport(reimported).isEmpty())
        assertEquals(wanted, reimported.saves.getValue(path).clubValue)

        val written = session.workingFiles().getValue(path)
        val plainBefore = save.plain
        val plainAfter = Pes13Crypt.decrypt(written)
        assertTrue(Pes13Crypt.crcsValid(plainAfter))
        assertTrue(Pes13Crypt.bodyCrc32Valid(plainAfter))
        assertEquals(0x2C57783EL, Pes13Format.readU32(plainAfter, Pes13Format.CHECKSUM_OFFSET))
        assertEquals(0x2C57783EL, Pes13Crypt.bodyCrc32(plainAfter))
        assertEquals(wanted, Pes13Format.readI64(plainAfter, Pes13Format.CLUB_VALUE_ML))

        val changed = plainBefore.indices.filter { plainBefore[it] != plainAfter[it] }
        val allowed = (0x1B7904 until 0x1B790C) + (0x304 until 0x308) + (0x310 until 0x314)
        assertTrue(
            "changed ${changed.map { "0x%X".format(it) }}",
            changed.all { it in allowed }
        )
        assertTrue("club value byte did not change", 0x1B7904 in changed)
        assertTrue("internal CRC32 did not change", changed.any { it in 0x310 until 0x314 })

        // No other file changed, in memory or on disk.
        val working = session.workingFiles()
        for ((other, bytes) in session.layout.originals) {
            if (other == path) continue
            assertTrue(other, bytes.contentEquals(working.getValue(other)))
        }
        val onDisk = LocalFolder(fixtureRoot()!!, "KONAMI").readAll().associate { it.path to it.bytes }
        for ((other, bytes) in session.layout.originals) {
            assertTrue(other, bytes.contentEquals(onDisk.getValue(other)))
        }
    }

    @Test
    fun `a minimal BAL attack edit writes the verified internal CRC32 and keeps every copy in sync`() {
        val session = open()
        val path = "$saveDir/BL01.bin"
        val save = session.save(path)!!
        val block = save.abilityBlock!!
        assertEquals(5, block.count)
        assertEquals(85, save.abilityValue(0))
        val wanted = 86
        assertNull(session.setAbility(path, 0, wanted))

        val (result, reimported) = roundTrip(session)
        assertTrue(result.issues.joinToString(), result.ok)
        assertEquals(1, result.changedFiles)
        assertTrue(session.verifyReimport(reimported).isEmpty())
        assertEquals(wanted, reimported.saves.getValue(path).abilityValue(0))

        val written = session.workingFiles().getValue(path)
        val plainBefore = save.plain
        val plainAfter = Pes13Crypt.decrypt(written)
        assertTrue(Pes13Crypt.crcsValid(plainAfter))
        assertTrue(Pes13Crypt.bodyCrc32Valid(plainAfter))
        assertEquals(0xA7A41286L, Pes13Format.readU32(plainAfter, Pes13Format.CHECKSUM_OFFSET))
        assertEquals(0xA7A41286L, Pes13Crypt.bodyCrc32(plainAfter))
        for (copy in block.copies) {
            assertEquals("copy at 0x%X".format(copy), wanted, plainAfter[copy].toInt() and 0x7F)
        }
        val reread = reimported.saves.getValue(path)
        for (copy in block.copies) {
            assertEquals("copy at 0x%X".format(copy), wanted, reread.plain[copy].toInt() and 0x7F)
        }

        val abilityBytes = block.copies.toSet()
        val changed = plainBefore.indices.filter { plainBefore[it] != plainAfter[it] }
        assertTrue(
            "changed ${changed.map { "0x%X".format(it) }}",
            changed.all {
                it in abilityBytes || it in 0x304 until 0x308 || it in 0x310 until 0x314
            }
        )
        assertEquals(block.count, changed.count { it in abilityBytes })
        assertTrue("internal CRC32 did not change", changed.any { it in 0x310 until 0x314 })

        // No other file changed, in memory or on disk.
        val working = session.workingFiles()
        for ((other, bytes) in session.layout.originals) {
            if (other == path) continue
            assertTrue(other, bytes.contentEquals(working.getValue(other)))
        }
        val onDisk = LocalFolder(fixtureRoot()!!, "KONAMI").readAll().associate { it.path to it.bytes }
        for ((other, bytes) in session.layout.originals) {
            assertTrue(other, bytes.contentEquals(onDisk.getValue(other)))
        }
    }

    @Test
    fun `a second edit of the real saves does not leave a stale CRC32`() {
        val session = open()
        val path = "$saveDir/BL01.bin"
        assertNull(session.setAbility(path, 0, 86))
        val first = Pes13Crypt.decrypt(session.workingFiles().getValue(path))
        assertTrue(Pes13Crypt.bodyCrc32Valid(first))
        assertEquals(0xA7A41286L, Pes13Format.readU32(first, Pes13Format.CHECKSUM_OFFSET))

        assertNull(session.setAbility(path, 0, 87))
        val second = Pes13Crypt.decrypt(session.workingFiles().getValue(path))
        assertTrue(Pes13Crypt.crcsValid(second))
        assertTrue(Pes13Crypt.bodyCrc32Valid(second))
        assertTrue(Pes13Format.readU32(second, Pes13Format.CHECKSUM_OFFSET) != 0xA7A41286L)
        assertEquals(87, Pes13Save.parse(second, "BL01.bin").abilityValue(0))

        val (result, reimported) = roundTrip(session)
        assertTrue(result.issues.joinToString(), result.ok)
        assertTrue(session.verifyReimport(reimported).isEmpty())
        assertEquals(87, reimported.saves.getValue(path).abilityValue(0))
    }

    @Test
    fun `a damaged export is refused`() {
        val session = open()
        val path = "$saveDir/ML01.bin"
        assertNull(session.setClubValue(path, 18_700_000_000L))
        val working = session.workingFiles().toMutableMap()
        val damaged = working.getValue(path).copyOf()
        // Flip one body byte outside the edited field: the body CRC no longer matches.
        damaged[0x4000] = (damaged[0x4000].toInt() xor 0xFF).toByte()
        working[path] = damaged
        val result = session.verifyExport(working)
        assertFalse("a damaged export was accepted", result.ok)
        assertTrue(result.issues.isNotEmpty())
    }

    @Test
    fun `a missing companion file is refused`() {
        val session = open()
        assertNull(session.setClubValue("$saveDir/ML01.bin", 18_700_000_000L))
        val working = session.workingFiles().toMutableMap()
        working.remove("$saveDir/OPTION.bin")
        val result = session.verifyExport(working)
        assertFalse(result.ok)
        assertTrue(result.issues.joinToString(), result.issues.any { it.contains("missing") })
    }
}
