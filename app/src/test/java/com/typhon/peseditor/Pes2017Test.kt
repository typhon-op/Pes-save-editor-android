package com.typhon.peseditor

import com.typhon.peseditor.core.Hashing
import com.typhon.peseditor.save.BalFocus
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.PesGame
import com.typhon.peseditor.save.SaveImporter
import com.typhon.peseditor.save.SessionStore
import com.typhon.peseditor.save.SnapshotStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PES 2017, on the two supplied Master League saves (S1, S2) and the two supplied Become a
 * Legend saves (F1, F2).
 *
 * The screenshots that came with the archives show S1 = 58,694,800 transfer / 10,788,800
 * salary, and S2 = 62,485,300 transfer / 11,507,300 salary. The transfer word matches both
 * exactly. The salary budget is not a stored word, so no salary offset is claimed here.
 *
 * These tests prove the JVM behaviour of the parser and writer. The game was not used to load
 * an edited 2017 save.
 */
class Pes2017Test {

    private fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream("/pes17/$name")?.readBytes()
            ?: throw AssertionError("test resource /pes17/$name is missing")

    private fun open(name: String): NativeBackup {
        val outcome = SaveImporter.import(resource(name), name)
        assertTrue("$name was not recognised", outcome is ImportOutcome.Native)
        return (outcome as ImportOutcome.Native).backup
    }

    private fun ml(backup: NativeBackup) = backup.packages.firstOrNull {
        it.saveType == NativeSaveType.MASTER_LEAGUE && !it.backupCopy
    } ?: throw AssertionError("no Master League package")

    private fun legend(backup: NativeBackup) = backup.packages.firstOrNull {
        it.saveType == NativeSaveType.BECOME_A_LEGEND && !it.backupCopy
    } ?: throw AssertionError("no Become a Legend package")

    private fun changedOffsets(a: ByteArray, b: ByteArray): List<Int> {
        assertEquals(a.size, b.size)
        return a.indices.filter { a[it] != b[it] }
    }

    // ------------------------------------------------------------------ detection

    @Test
    fun `the four supplied saves are detected as PES 2017`() {
        for (name in listOf("ml-s1.zip", "ml-s2.zip", "bal-f1.zip", "bal-f2.zip")) {
            val backup = open(name)
            val pkg = backup.primary()
            assertEquals(PesGame.PES2017, pkg.save.header.pesGame)
            assertEquals("PES 2017", pkg.save.header.gameLabel)
            assertEquals(25, pkg.save.header.versionMarker)
            assertTrue("the backup must stay a ZIP", backup.archive)
        }
        assertEquals(NativeSaveType.MASTER_LEAGUE, open("ml-s1.zip").primary().saveType)
        assertEquals(NativeSaveType.BECOME_A_LEGEND, open("bal-f1.zip").primary().saveType)
    }

    // -------------------------------------------------------------- transfer budget

    @Test
    fun `the transfer budget reads the value in both screenshots`() {
        val s1 = ml(open("ml-s1.zip"))
        val s2 = ml(open("ml-s2.zip"))
        val one = MlBudget.PES2017.read(s1.bytes)
        val two = MlBudget.PES2017.read(s2.bytes)
        assertNotNull("S1 transfer block not recognised", one)
        assertNotNull("S2 transfer block not recognised", two)
        assertEquals(58_694_800L, one!!.transfer)
        assertEquals(62_485_300L, two!!.transfer)
        // The sale of DANI ROMERA added the fee the game reported: 3,790,500.
        assertEquals(3_790_500L, two.transfer - one.transfer)
        // One word, big-endian, counted in hundreds, at the measured offset.
        assertEquals(0x867968, MlBudget.PES2017.transferOffset)
        assertEquals(586_948L, MlBudget.u32(s1.bytes, 0x867968))
        assertEquals(624_853L, MlBudget.u32(s2.bytes, 0x867968))
        // No salary cap is claimed for this game.
        assertFalse(MlBudget.PES2017.salarySupported)
        assertNull(MlBudget.PES2017.salaryOffset)
        assertEquals(0L, one.salaryCap)
    }

    @Test
    fun `a transfer edit writes that word only and reads back`() {
        val pkg = ml(open("ml-s1.zip"))
        val edited = pkg.bytes.copyOf()
        assertTrue(MlBudget.PES2017.write(edited, 60_000_000L, 0L))
        // Only the four bytes of the transfer word may change (here three of them).
        val changed = changedOffsets(pkg.bytes, edited)
        assertTrue(changed.isNotEmpty())
        assertTrue("changed $changed", changed.all { it in 0x867968 until 0x86796C })
        assertEquals(60_000_000L, MlBudget.PES2017.read(edited)!!.transfer)
        // The PES 2018 block is a different place and must not read this payload.
        assertNull(BalFocus.PES2018.read(pkg.bytes))
        assertNull(MlBudget.PES2018.read(pkg.bytes))
        assertNull(MlBudget.PES2017.read(ByteArray(32)))
    }

    @Test
    fun `a transfer above the accepted maximum is refused`() {
        val pkg = ml(open("ml-s1.zip"))
        val payload = pkg.bytes.copyOf()
        assertFalse(MlBudget.PES2017.write(payload, MlBudget.MAX + 100L, 0L))
        assertFalse(MlBudget.PES2017.write(payload, -1L, 0L))
        // A salary value is not accepted for a game without a verified cap word.
        assertFalse(MlBudget.PES2017.write(payload, 1_000_000L, 5_000_000L))
        assertEquals(58_694_800L, MlBudget.PES2017.read(payload)!!.transfer)
    }

    @Test
    fun `export and re-import of a transfer edit keep every other byte`() {
        val backup = open("ml-s1.zip")
        val pkg = ml(backup)
        val edited = pkg.bytes.copyOf()
        assertTrue(MlBudget.PES2017.write(edited, 55_555_500L, 0L))
        val exported = backup.rebuild(mapOf(pkg.dataPath to edited))

        val again = (SaveImporter.import(exported, "export.zip") as ImportOutcome.Native).backup
        val rebuilt = again.packageFor(pkg.dataPath)!!
        assertEquals(55_555_500L, MlBudget.PES2017.read(rebuilt.bytes)!!.transfer)
        val changed = changedOffsets(pkg.bytes, rebuilt.bytes)
        assertTrue("changed $changed", changed.isNotEmpty())
        assertTrue(changed.all { it in 0x867968 until 0x86796C })
        // Every other archive entry is byte-identical.
        assertEquals(backup.entries.size, again.entries.size)
        for (i in backup.entries.indices) {
            assertEquals(backup.entries[i].name, again.entries[i].name)
            if (backup.entries[i].name == pkg.dataPath) continue
            assertArrayEquals(
                "entry ${backup.entries[i].name} changed",
                backup.entries[i].bytes,
                again.entries[i].bytes
            )
        }
    }

    // ---------------------------------------------------------------- focus points

    @Test
    fun `the focus points read 0 and 21 from the two supplied saves`() {
        val f1 = legend(open("bal-f1.zip"))
        val f2 = legend(open("bal-f2.zip"))
        val one = BalFocus.PES2017.read(f1.bytes)
        val two = BalFocus.PES2017.read(f2.bytes)
        assertNotNull(one)
        assertNotNull(two)
        assertEquals(0, one!!.focusPoints)
        assertEquals(21, two!!.focusPoints)
        // F1 spent 21 points in seven areas of three; F2 still holds the whole pool.
        assertEquals(21, one.allocated)
        assertEquals(0, two.allocated)
        assertEquals(21, one.total)
        assertEquals(21, two.total)
        assertTrue(one.consistent)
        assertTrue(two.consistent)
        // Offsets measured on these two saves, not copied from PES 2018.
        assertEquals(0x9BCBE5, BalFocus.PES2017.focusOffset)
        assertEquals(0x9BCBE6, BalFocus.PES2017.totalOffset)
        assertEquals(0x9BCBDC, BalFocus.PES2017.allocationOffset)
        assertEquals(21, BalFocus.PES2017.max)
    }

    @Test
    fun `the PES 2017 focus block is the only difference in its neighbourhood`() {
        val f1 = legend(open("bal-f1.zip"))
        val f2 = legend(open("bal-f2.zip"))
        val changed = changedOffsets(f1.bytes, f2.bytes).filter {
            it in (BalFocus.OFFSET_2017 - 0x100)..(BalFocus.OFFSET_2017 + 0x100)
        }
        assertEquals(
            (BalFocus.ALLOCATION_OFFSET_2017 until BalFocus.ALLOCATION_OFFSET_2017 + BalFocus.ALLOCATION_COUNT).toList() +
                BalFocus.OFFSET_2017,
            changed
        )
        // The same career, so the payload size is identical.
        assertEquals(f1.bytes.size, f2.bytes.size)
    }

    @Test
    fun `a focus edit writes one byte and survives export and re-import`() {
        val backup = open("bal-f1.zip")
        val pkg = legend(backup)
        val edited = pkg.bytes.copyOf()
        assertTrue(BalFocus.PES2017.write(edited, 7))
        assertEquals(listOf(BalFocus.OFFSET_2017), changedOffsets(pkg.bytes, edited))
        assertEquals(7, BalFocus.PES2017.read(edited)!!.focusPoints)
        assertEquals(21, BalFocus.PES2017.read(edited)!!.allocated)

        val exported = backup.rebuild(mapOf(pkg.dataPath to edited))
        val again = (SaveImporter.import(exported, "export.zip") as ImportOutcome.Native).backup
        val rebuilt = again.packageFor(pkg.dataPath)!!
        assertEquals(7, BalFocus.PES2017.read(rebuilt.bytes)!!.focusPoints)
        assertEquals(listOf(BalFocus.OFFSET_2017), changedOffsets(pkg.bytes, rebuilt.bytes))
        // The PES 2018 offsets do not describe this file.
        assertNull(BalFocus.PES2018.read(pkg.bytes))
    }

    @Test
    fun `a focus value above the verified pool is refused`() {
        val payload = legend(open("bal-f1.zip")).bytes.copyOf()
        assertFalse(BalFocus.PES2017.write(payload, 22))
        assertFalse(BalFocus.PES2017.write(payload, 255))
        assertFalse(BalFocus.PES2017.write(payload, -1))
        assertEquals(0, BalFocus.PES2017.read(payload)!!.focusPoints)
        assertTrue(BalFocus.PES2017.write(payload, 21))
        assertEquals(21, BalFocus.PES2017.read(payload)!!.focusPoints)
    }

    // ------------------------------------------------------------ wrong game

    @Test
    fun `a save of the other game is refused with a clear message`() {
        val pes2017 = open("ml-s1.zip").primary()
        val pes2018 = (SaveImporter.import(
            javaClass.getResourceAsStream("/bal/focus-0.zip")!!.readBytes(),
            "focus-0.zip"
        ) as ImportOutcome.Native).backup.primary()

        assertEquals(PesGame.PES2018, pes2018.save.header.pesGame)
        assertEquals(
            "This is a PES 2018 save. Switch the editor to PES 2018 first.",
            PesGame.rejection(PesGame.PES2017, pes2018)
        )
        assertEquals(
            "This is a PES 2017 save. Switch the editor to PES 2017 first.",
            PesGame.rejection(PesGame.PES2018, pes2017)
        )
        // The game's own saves are accepted.
        assertNull(PesGame.rejection(PesGame.PES2017, pes2017))
        assertNull(PesGame.rejection(PesGame.PES2018, pes2018))
    }

    // ------------------------------------------------------- session, backup, revert

    @Test
    fun `a 2017 Master League session survives a restart and can be reverted`() {
        val dir = kotlin.io.path.createTempDirectory("typhon-p17").toFile()
        val archive = resource("ml-s1.zip")
        val pkg = ml(open("ml-s1.zip"))
        val original = MlBudget.PES2017.read(pkg.bytes)!!.transfer
        val working = pkg.bytes.copyOf()
        assertTrue(MlBudget.PES2017.write(working, 70_000_000L, 0L))

        val before = SessionStore(dir)
        val snapshot = before.snapshotStore.save(archive, "ml-s1.zip")
        assertEquals(SnapshotStore.Status.OK, before.snapshotStore.verify(snapshot.id, archive.size.toLong()))
        val record = SessionStore.Session(
            sourceSha256 = snapshot.id,
            sourceSize = archive.size.toLong(),
            sourceName = "ml-s1.zip",
            sourceUri = null,
            archive = true,
            packagePath = pkg.dataPath,
            payloadSize = working.size.toLong(),
            transfer = 70_000_000L,
            salaryCap = 0L,
            workingSha256 = Hashing.sha256(working),
            applied = true,
            updatedAt = 1L
        )
        assertTrue(before.commit(before.nextGeneration(), record, working) is SessionStore.Outcome.Committed)

        // A new process builds a new store on the same directory.
        val after = SessionStore(dir)
        val loaded = after.load() as SessionStore.Load.Ok
        val copy = after.loadWorking(loaded.generation, loaded.session.workingSha256!!)!!
        assertEquals(70_000_000L, MlBudget.PES2017.read(copy)!!.transfer)
        assertEquals(58_694_800L, MlBudget.PES2017.read(pkg.bytes)!!.transfer)
        assertEquals(58_694_800L, original)
        // The immutable original still holds the imported value.
        val kept = after.snapshotStore.bytes(snapshot.id, archive.size.toLong())
        assertArrayEquals(archive, kept)
        val fromBackup = (SaveImporter.import(kept, "ml-s1.zip") as ImportOutcome.Native)
            .backup.packageFor(pkg.dataPath)!!
        assertEquals(58_694_800L, MlBudget.PES2017.read(fromBackup.bytes)!!.transfer)

        // Revert commits the imported value with no working copy.
        after.commit(
            after.nextGeneration(),
            record.copy(transfer = original, workingSha256 = null, applied = false)
        )
        val reverted = SessionStore(dir).load() as SessionStore.Load.Ok
        assertFalse(reverted.session.applied)
        assertEquals(58_694_800L, reverted.session.transfer)
        assertEquals(58_694_800L, MlBudget.PES2017.read(pkg.bytes)!!.transfer)
    }

    @Test
    fun `the two games use different, unshared offsets`() {
        assertEquals(
            MlBudget.PES2018.transferOffset,
            MlBudget.forGame(PesGame.PES2018).transferOffset
        )
        assertTrue(
            MlBudget.PES2018.transferOffset != MlBudget.PES2017.transferOffset
        )
        assertTrue(
            BalFocus.PES2018.focusOffset != BalFocus.PES2017.focusOffset
        )
        // The 2018 formats refuse a 2017 payload and the other way round.
        val s1 = ml(open("ml-s1.zip"))
        assertNull(MlBudget.PES2018.read(s1.bytes))
        assertEquals(58_694_800L, MlBudget.PES2017.read(s1.bytes)!!.transfer)
    }
}
