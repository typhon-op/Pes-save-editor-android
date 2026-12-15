package com.typhon.peseditor.pes13

import com.typhon.peseditor.core.Hashing
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/**
 * Editing, export and re-import on a complete synthetic KONAMI folder.
 *
 * These tests prove the pipeline: the edited value is written into the working copy, the exact
 * folder is written out, the written files are read back, the value is read again from the
 * written save, and no byte outside the authorized field moved.
 */
class Pes13EditingTest {

    private val mlPath = "Pro Evolution Soccer 2013/save/ML01.bin"
    private val balPath = "Pro Evolution Soccer 2013/save/BL01.bin"

    private fun session(): Pes13Session =
        Pes13Session(Pes13Detect.detect(Pes13Fixtures.folder(), "KONAMI"))

    private fun tempFolder(): java.io.File = Files.createTempDirectory("pes13").toFile()

    @Test
    fun `an ability edit is written and reads back from the exported file`() {
        val session = session()
        val save = session.save(balPath)!!
        assertNotNull(save.abilityBlock)
        val before = save.abilityValue(0)!!

        assertNull(session.setAbility(balPath, 0, 99))
        assertTrue(session.hasChanges)
        assertEquals(1, session.changedValueCount)

        val files = session.workingFiles()
        val sealed = files.getValue(balPath)
        assertEquals(save.size, sealed.size)

        val again = Pes13Save.parse(Pes13Crypt.decrypt(sealed), "BL01.bin")
        assertEquals(99, again.abilityValue(0))
        // The flag bit of that byte is kept.
        val oldRaw = save.plain[Pes13Format.ABILITY_BASE].toInt()
        val newRaw = again.plain[Pes13Format.ABILITY_BASE].toInt()
        assertEquals(oldRaw and 0x80, newRaw and 0x80)
        assertEquals(before and 0x7F, oldRaw and 0x7F)
        // Every other ability is unchanged.
        for (ability in Pes13Attributes.all.drop(1)) {
            assertEquals(ability.name, save.abilityValue(ability.index), again.abilityValue(ability.index))
        }
    }

    @Test
    fun `every copy of the ability block is kept in sync`() {
        val session = session()
        val save = session.save(balPath)!!
        val copies = save.abilityBlock!!.copies
        assertTrue("expected at least the two known copies", copies.size >= 2)
        assertNull(session.setAbility(balPath, 5, 42))
        val plain = Pes13Crypt.decrypt(session.workingFiles().getValue(balPath))
        val offset = Pes13Attributes.all[5].byteOffset
        for (copy in copies) {
            assertEquals("copy at 0x%X".format(copy), 42, plain[copy + offset].toInt() and 0x7F)
        }
    }

    @Test
    fun `an ability value outside 1 to 99 is refused and changes nothing`() {
        val session = session()
        assertTrue(session.setAbility(balPath, 0, 0)!!.contains("1 to 99"))
        assertTrue(session.setAbility(balPath, 0, 100)!!.contains("1 to 99"))
        assertFalse(session.hasChanges)
        assertFalse(session.canUndo)
    }

    @Test
    fun `a Master League save offers no player abilities`() {
        val session = session()
        assertNull(session.save(mlPath)!!.abilityBlock)
        assertTrue(session.setAbility(mlPath, 0, 90)!!.contains("no verified player ability block"))
    }

    @Test
    fun `the money table is edited in game units and stored times one hundred`() {
        val session = session()
        val save = session.save(mlPath)!!
        val table = save.moneyTable!!
        assertEquals(1500, table.count)
        assertEquals(3_001_000L, table.gameValue(1))

        assertNull(session.setMoney(mlPath, 1, 12_345_678L))
        val plain = Pes13Crypt.decrypt(session.workingFiles().getValue(mlPath))
        val stored = Pes13Format.readI64(plain, table.base + 1 * Pes13Format.MONEY_STRIDE)
        assertEquals(1_234_567_800L, stored)
        // The next record is untouched.
        assertEquals(
            table.stored[2],
            Pes13Format.readI64(plain, table.base + 2 * Pes13Format.MONEY_STRIDE)
        )
    }

    @Test
    fun `a money value above the verified maximum is refused`() {
        val session = session()
        assertTrue(session.setMoney(mlPath, 1, -1)!!.contains("0 to"))
        assertTrue(session.setMoney(mlPath, 1, Pes13MoneyTable.MAX_GAME_VALUE + 1)!!.contains("0 to"))
        assertTrue(session.setMoney(mlPath, 99_999, 10)!!.contains("0 to 1499"))
        assertFalse(session.hasChanges)
    }

    @Test
    fun `the club value is edited as a stored 64-bit word`() {
        val session = session()
        val save = session.save(mlPath)!!
        assertEquals(24_880_000_000L, save.clubValue)
        assertNull(session.setClubValue(mlPath, 5_000_000_000L))
        val plain = Pes13Crypt.decrypt(session.workingFiles().getValue(mlPath))
        assertEquals(5_000_000_000L, Pes13Format.readI64(plain, Pes13Format.CLUB_VALUE_ML))
        assertTrue(session.setClubValue(mlPath, -1)!!.contains("0 to"))
    }

    @Test
    fun `undo restores the previous value and revert clears every edit`() {
        val session = session()
        val original = session.save(balPath)!!.abilityValue(3)!!

        assertNull(session.setAbility(balPath, 3, 88))
        assertEquals(88, session.applied.getValue(balPath).abilities[3])
        assertEquals("Stamina", session.undoLast())
        assertFalse(session.hasChanges)
        assertEquals(original, Pes13Crypt.decrypt(session.workingFiles().getValue(balPath))
            .let { Pes13Save.parse(it, "BL01.bin").abilityValue(3) })

        assertNull(session.setAbility(balPath, 3, 90))
        assertNull(session.setMoney(mlPath, 4, 7_000_000L))
        session.revertAll()
        assertFalse(session.hasChanges)
        assertFalse(session.canUndo)
        assertArrayEquals(
            session.layout.originals.getValue(balPath),
            session.workingFiles().getValue(balPath)
        )
    }

    @Test
    fun `undo goes back through several edits of the same value`() {
        val session = session()
        val original = session.save(balPath)!!.abilityValue(2)!!
        assertNull(session.setAbility(balPath, 2, 60))
        assertNull(session.setAbility(balPath, 2, 61))
        session.undoLast()
        assertEquals(60, session.applied.getValue(balPath).abilities[2])
        session.undoLast()
        assertFalse(session.hasChanges)
        assertEquals(original, session.save(balPath)!!.abilityValue(2))
    }

    @Test
    fun `an edited save gets a fresh internal CRC32 and both outer CRC16s`() {
        val session = session()
        assertNull(session.setAbility(balPath, 0, 90))
        assertNull(session.setClubValue(mlPath, 24_880_000_100L))
        for (path in listOf(balPath, mlPath)) {
            val plain = Pes13Crypt.decrypt(session.workingFiles().getValue(path))
            assertTrue(path, Pes13Crypt.crcsValid(plain))
            assertTrue(path, Pes13Crypt.bodyCrc32Valid(plain))
            assertEquals(path, Pes13Crypt.bodyCrc32(plain), Pes13Format.readU32(plain, Pes13Crypt.BODY_CRC32))
        }
    }

    @Test
    fun `a second edit after export and re-import also writes a fresh internal CRC32`() {
        val first = session()
        assertNull(first.setAbility(balPath, 0, 90))
        val firstPlain = Pes13Crypt.decrypt(first.workingFiles().getValue(balPath))
        assertTrue(Pes13Crypt.bodyCrc32Valid(firstPlain))

        val temp = tempFolder()
        LocalFolder(temp, "export").writeAll(first.workingFiles())
        val reimported = Pes13Detect.detect(LocalFolder(temp, "export").readAll(), "export")
        assertTrue(first.verifyReimport(reimported).isEmpty())

        val second = Pes13Session(reimported)
        assertNull(second.setAbility(balPath, 0, 91))
        val secondPlain = Pes13Crypt.decrypt(second.workingFiles().getValue(balPath))
        assertTrue(Pes13Crypt.crcsValid(secondPlain))
        assertTrue(Pes13Crypt.bodyCrc32Valid(secondPlain))
        assertEquals(91, Pes13Save.parse(secondPlain, "BL01.bin").abilityValue(0))

        // Two edits of the club value in one session.
        val club = session()
        assertNull(club.setClubValue(mlPath, 24_880_000_100L))
        assertNull(club.setClubValue(mlPath, 24_880_000_200L))
        val clubPlain = Pes13Crypt.decrypt(club.workingFiles().getValue(mlPath))
        assertTrue(Pes13Crypt.crcsValid(clubPlain))
        assertTrue(Pes13Crypt.bodyCrc32Valid(clubPlain))
        assertEquals(24_880_000_200L, Pes13Format.readI64(clubPlain, Pes13Format.CLUB_VALUE_ML))
    }

    @Test
    fun `a save with a stale internal CRC32 is refused`() {
        val session = session()
        val save = session.save(mlPath)!!
        val old = Pes13Format.readU32(save.plain, Pes13Format.CHECKSUM_OFFSET)
        assertNull(session.setClubValue(mlPath, 24_880_000_100L))
        val edits = session.editsFor(mlPath)
        val good = session.workingFiles().getValue(mlPath)
        assertTrue(save.verifyExport(good, edits).ok)

        // Put the old CRC32 back but keep the outer CRC16s valid, as the old editor did.
        val stalePlain = Pes13Crypt.decrypt(good)
        for (i in 0 until 4) stalePlain[Pes13Crypt.BODY_CRC32 + i] = ((old ushr (8 * i)) and 0xFF).toByte()
        val stale = Pes13Crypt.encrypt(stalePlain)
        val staleDecrypted = Pes13Crypt.decrypt(stale)
        assertTrue(Pes13Crypt.crcsValid(staleDecrypted))
        assertFalse(Pes13Crypt.bodyCrc32Valid(staleDecrypted))

        val check = Pes13Format.inspect(stale, "ML01.bin")
        assertTrue(check is Pes13Check.Fail)
        assertTrue((check as Pes13Check.Fail).reason.contains("CRC32"))
        val result = save.verifyExport(stale, edits)
        assertFalse("a stale CRC32 was accepted", result.ok)
        assertTrue(result.issues.joinToString().contains("CRC32"))
    }

    @Test
    fun `the whole folder is exported and reads back with the same hashes`() {
        val session = session()
        assertNull(session.setAbility(balPath, 7, 95))
        val working = session.workingFiles()
        val temp = tempFolder()
        val writer = LocalFolder(temp, "export")
        writer.writeAll(working)
        val readBack = LocalFolder(temp, "export").readAll().associate { it.path to it.bytes }

        assertEquals(working.size, readBack.size)
        for ((path, bytes) in working) {
            assertEquals(path, Hashing.sha256(bytes), Hashing.sha256(readBack.getValue(path)))
        }
        val result = session.verifyExport(readBack)
        assertTrue(result.issues.joinToString(), result.ok)
        assertEquals(5, result.files)
        assertEquals(1, result.changedFiles)
        assertEquals(Pes13Session.folderHash(working), result.folderSha256)
    }

    @Test
    fun `re-importing the exported folder reads the edited values`() {
        val session = session()
        assertNull(session.setAbility(balPath, 4, 87))
        assertNull(session.setMoney(mlPath, 9, 4_444_444L))
        val temp = tempFolder()
        LocalFolder(temp, "export").writeAll(session.workingFiles())
        val reimported = Pes13Detect.detect(LocalFolder(temp, "export").readAll(), "export")

        assertTrue(session.verifyReimport(reimported).isEmpty())
        assertEquals(87, reimported.saves.getValue("Pro Evolution Soccer 2013/save/BL01.bin").abilityValue(4))
        assertEquals(
            4_444_444L,
            reimported.saves.getValue("Pro Evolution Soccer 2013/save/ML01.bin").moneyTable!!.gameValue(9)
        )
    }

    @Test
    fun `the original imported bytes are never changed`() {
        val session = session()
        val before = session.layout.originals.getValue(balPath).copyOf()
        assertNull(session.setAbility(balPath, 1, 77))
        session.workingFiles()
        assertArrayEquals(before, session.layout.originals.getValue(balPath))
        assertArrayEquals(before, Pes13Fixtures.folder().first { it.path == balPath }.bytes)
    }

    @Test
    fun `an export that lost a file is refused`() {
        val session = session()
        val working = session.workingFiles()
        val tampered = working.toMutableMap()
        tampered.remove("Pro Evolution Soccer 2013/settings.dat")
        val result = session.verifyExport(tampered)
        assertFalse(result.ok)
        assertTrue(result.issues.first().contains("missing"))
    }

    @Test
    fun `an export with a changed byte in an unrelated file is refused`() {
        val session = session()
        val working = session.workingFiles().toMutableMap()
        val option = working.getValue("Pro Evolution Soccer 2013/save/OPTION.bin").copyOf()
        option[0x1000] = (option[0x1000].toInt() xor 0x11).toByte()
        working["Pro Evolution Soccer 2013/save/OPTION.bin"] = option
        val result = session.verifyExport(working)
        assertFalse(result.ok)
        assertTrue(result.issues.joinToString().contains("OPTION.bin"))
    }

    @Test
    fun `an exported save with a stray change outside the edited field is refused`() {
        val session = session()
        assertNull(session.setAbility(balPath, 0, 90))
        val save = session.save(balPath)!!
        val plain = save.expectedPlain(session.editsFor(balPath)).copyOf()
        // A stray change far away from the ability block, with a valid internal CRC32 so the
        // structure check passes and the byte-range check is what refuses it.
        plain[0x600000] = (plain[0x600000].toInt() xor 0x01).toByte()
        Pes13Crypt.updateBodyCrc32(plain)
        val strayed = Pes13Crypt.encrypt(plain)
        val result = save.verifyExport(strayed, session.editsFor(balPath))
        assertFalse(result.ok)
        assertTrue(result.issues.joinToString().contains("outside the edited fields"))
    }

    @Test
    fun `an edit to one file leaves the other saves byte-identical`() {
        val session = session()
        val mlBefore = session.layout.originals.getValue(mlPath).copyOf()
        assertNull(session.setAbility(balPath, 0, 91))
        val working = session.workingFiles()
        assertArrayEquals(mlBefore, working.getValue(mlPath))
        assertArrayEquals(
            session.layout.originals.getValue("Pro Evolution Soccer 2013/settings.dat"),
            working.getValue("Pro Evolution Soccer 2013/settings.dat")
        )
    }

    @Test
    fun `sealing an edited save keeps the file size and the save type`() {
        val session = session()
        assertNull(session.setMoney(mlPath, 100, 123_456L))
        val sealed = session.workingFiles().getValue(mlPath)
        val check = Pes13Format.inspect(sealed, "ML01.bin")
        assertTrue(check is Pes13Check.Ok)
        assertEquals(session.save(mlPath)!!.size, sealed.size)
        assertEquals(Pes13Kind.MASTER_LEAGUE, (check as Pes13Check.Ok).header.kind)
    }
}
