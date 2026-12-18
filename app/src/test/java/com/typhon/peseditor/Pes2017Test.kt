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
 * exactly. The salary cap is the word at `0x867980` (117,725,600 in both saves); the game shows
 * it minus the squad's wages, which it computes and never stores. The cap was proven on a third
 * save of one career, where a board bonus of 168,600 moved that word and no other by 1,686 units.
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
        // The cap is stored too; the game shows the cap minus the squad's wages.
        assertTrue(MlBudget.PES2017.salarySupported)
        assertEquals(0x867980, MlBudget.PES2017.salaryOffset)
        assertEquals(117_725_600L, one.salaryCap)
        assertEquals(117_725_600L, two.salaryCap)
        assertEquals(1_177_256L, MlBudget.u32(s1.bytes, 0x867980))
    }

    @Test
    fun `a transfer edit writes that word only and reads back`() {
        val pkg = ml(open("ml-s1.zip"))
        val cap = MlBudget.PES2017.read(pkg.bytes)!!.salaryCap
        val edited = pkg.bytes.copyOf()
        assertTrue(MlBudget.PES2017.write(edited, 60_000_000L, cap))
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
        val cap = MlBudget.PES2017.read(payload)!!.salaryCap
        assertFalse(MlBudget.PES2017.write(payload, MlBudget.MAX + 100L, cap))
        assertFalse(MlBudget.PES2017.write(payload, -1L, cap))
        // The cap word is checked the same way.
        assertFalse(MlBudget.PES2017.write(payload, 1_000_000L, MlBudget.MAX + 100L))
        assertFalse(MlBudget.PES2017.write(payload, 1_000_000L, -1L))
        assertEquals(58_694_800L, MlBudget.PES2017.read(payload)!!.transfer)
        assertEquals(cap, MlBudget.PES2017.read(payload)!!.salaryCap)
    }

    @Test
    fun `export and re-import of a transfer edit keep every other byte`() {
        val backup = open("ml-s1.zip")
        val pkg = ml(backup)
        val cap = MlBudget.PES2017.read(pkg.bytes)!!.salaryCap
        val edited = pkg.bytes.copyOf()
        assertTrue(MlBudget.PES2017.write(edited, 55_555_500L, cap))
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

    // ---------------------------------------------------------------- salary budget

    @Test
    fun `the salary cap reads the club allowance in both saves`() {
        val s1 = ml(open("ml-s1.zip"))
        val s2 = ml(open("ml-s2.zip"))
        val one = MlBudget.PES2017.read(s1.bytes)!!
        val two = MlBudget.PES2017.read(s2.bytes)!!
        // The cap did not move while the shown Salary Budget did.
        assertEquals(one.salaryCap, two.salaryCap)
        assertEquals(117_725_600L, one.salaryCap)
        // wages = cap - salary shown. The file of S2 is the state after the youth signing.
        assertEquals(106_936_800L, MlBudget.wages(one.salaryCap, 10_788_800L))
        assertEquals(106_356_300L, MlBudget.wages(two.salaryCap, 11_369_300L))
        // Sale of ROMERA 718,500 minus the signing of MIRCOLIAN 138,000.
        assertEquals(
            580_500L,
            MlBudget.wages(one.salaryCap, 10_788_800L)!! -
                MlBudget.wages(two.salaryCap, 11_369_300L)!!
        )
    }

    @Test
    fun `a salary edit writes the cap and keeps the transfer word`() {
        val pkg = ml(open("ml-s1.zip"))
        val read = MlBudget.PES2017.read(pkg.bytes)!!
        // Ask for a Salary Budget of 50,000,000 with the wage bill unchanged.
        val cap = MlBudget.capFor(read.salaryCap, 10_788_800L, 50_000_000L)!!
        assertEquals(156_936_800L, cap)
        val edited = pkg.bytes.copyOf()
        assertTrue(MlBudget.PES2017.write(edited, read.transfer, cap))

        val after = MlBudget.PES2017.read(edited)!!
        assertEquals(read.transfer, after.transfer)
        assertEquals(cap, after.salaryCap)
        // The cap moved by the requested difference, so the wage bill is unchanged.
        assertEquals(
            MlBudget.wages(read.salaryCap, 10_788_800L),
            MlBudget.wages(cap, 50_000_000L)
        )
        val changed = changedOffsets(pkg.bytes, edited)
        assertTrue("changed $changed", changed.isNotEmpty())
        assertTrue("changed $changed", changed.all { it in 0x867980 until 0x867984 })
    }

    @Test
    fun `a salary the game cannot show is refused`() {
        val read = MlBudget.PES2017.read(ml(open("ml-s1.zip")).bytes)!!
        // A shown value above the cap cannot happen in the game.
        assertNull(MlBudget.capFor(read.salaryCap, read.salaryCap + 100, 1_000_000L))
        assertNull(MlBudget.capFor(read.salaryCap, 0, MlBudget.MAX + 100))
        // Raising the shown value above the old cap is legal: the cap grows with it.
        val raised = MlBudget.capFor(read.salaryCap, 10_788_800L, read.salaryCap + 1_000_000L)!!
        assertEquals(read.salaryCap - 10_788_800L + read.salaryCap + 1_000_000L, raised)
        assertTrue(raised <= MlBudget.MAX)
    }

    @Test
    fun `a damaged PES 2017 block is refused instead of written`() {
        val payload = ml(open("ml-s1.zip")).bytes.copyOf()
        payload[0x86796C] = 1  // the word between the two money words is no longer zero
        assertNull(MlBudget.PES2017.read(payload))
        assertFalse(MlBudget.PES2017.write(payload, 1_000_000L, 1_000_000L))

        val other = ml(open("ml-s1.zip")).bytes.copyOf()
        other[0x86797C] = 1    // the word just before the cap is no longer zero
        assertNull(MlBudget.PES2017.read(other))
        assertFalse(MlBudget.PES2017.write(other, 1_000_000L, 1_000_000L))
    }

    @Test
    fun `export and re-import of a salary edit keep every other byte`() {
        val backup = open("ml-s2.zip")
        val pkg = ml(backup)
        val read = MlBudget.PES2017.read(pkg.bytes)!!
        val cap = MlBudget.capFor(read.salaryCap, 11_369_300L, 20_000_000L)!!
        val edited = pkg.bytes.copyOf()
        assertTrue(MlBudget.PES2017.write(edited, read.transfer, cap))

        val exported = backup.rebuild(mapOf(pkg.dataPath to edited))
        val again = (SaveImporter.import(exported, "export.zip") as ImportOutcome.Native).backup
        val rebuilt = again.packageFor(pkg.dataPath)!!
        val after = MlBudget.PES2017.read(rebuilt.bytes)!!
        assertEquals(read.transfer, after.transfer)
        assertEquals(cap, after.salaryCap)
        val changed = changedOffsets(pkg.bytes, rebuilt.bytes)
        assertTrue("changed $changed", changed.isNotEmpty())
        assertTrue("changed $changed", changed.all { it in 0x867980 until 0x867984 })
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
        // Unused points are safely writable from 0 to 21 in both games.
        assertEquals(21, BalFocus.PES2017.max)
        assertEquals(21, BalFocus.PES2018.max)
        assertEquals(6, BalFocus.MAX_PER_AREA)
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
    fun `a focus edit writes the focus byte and the pool and survives export and re-import`() {
        val backup = open("bal-f1.zip")
        val pkg = legend(backup)
        val edited = pkg.bytes.copyOf()
        assertTrue(BalFocus.PES2017.write(edited, 7))
        // 7 left plus 21 spent no longer fits the pool of 21, so the pool is raised to 28.
        assertEquals(
            listOf(BalFocus.OFFSET_2017, BalFocus.TOTAL_OFFSET_2017),
            changedOffsets(pkg.bytes, edited)
        )
        val read = BalFocus.PES2017.read(edited)!!
        assertEquals(7, read.focusPoints)
        assertEquals(21, read.allocated)
        assertEquals(28, read.total)
        assertTrue(read.consistent)

        val exported = backup.rebuild(mapOf(pkg.dataPath to edited))
        val again = (SaveImporter.import(exported, "export.zip") as ImportOutcome.Native).backup
        val rebuilt = again.packageFor(pkg.dataPath)!!
        assertEquals(7, BalFocus.PES2017.read(rebuilt.bytes)!!.focusPoints)
        assertEquals(
            listOf(BalFocus.OFFSET_2017, BalFocus.TOTAL_OFFSET_2017),
            changedOffsets(pkg.bytes, rebuilt.bytes)
        )
        // The PES 2018 offsets do not describe this file.
        assertNull(BalFocus.PES2018.read(pkg.bytes))
    }

    @Test
    fun `21 is editable in PES 2017 and 22 50 99 and 100 are refused`() {
        val backup = open("bal-f1.zip")
        val pkg = legend(backup)
        val start = BalFocus.PES2017.read(pkg.bytes)!!
        val edited = pkg.bytes.copyOf()
        assertTrue(BalFocus.PES2017.write(edited, 0))
        assertTrue(BalFocus.PES2017.write(edited, 21))
        val read = BalFocus.PES2017.read(edited)!!
        assertEquals(21, read.focusPoints)
        assertEquals(21, read.allocated)
        assertEquals(42, read.total)
        assertTrue(read.consistent)
        val expected = listOf(BalFocus.OFFSET_2017, BalFocus.TOTAL_OFFSET_2017)
        assertEquals(expected, changedOffsets(pkg.bytes, edited))
        for (refused in listOf(22, 50, 99, 100, 255, -1)) {
            val copy = edited.copyOf()
            assertFalse("$refused must be refused", BalFocus.PES2017.write(copy, refused))
            assertEquals(21, BalFocus.PES2017.read(copy)!!.focusPoints)
            assertArrayEquals(edited, copy)
        }

        val exported = backup.rebuild(mapOf(pkg.dataPath to edited))
        val again = (SaveImporter.import(exported, "export.zip") as ImportOutcome.Native).backup
        val rebuilt = again.packageFor(pkg.dataPath)!!
        assertEquals(21, BalFocus.PES2017.read(rebuilt.bytes)!!.focusPoints)
        assertEquals(42, BalFocus.PES2017.read(rebuilt.bytes)!!.total)
        assertEquals(expected, changedOffsets(pkg.bytes, rebuilt.bytes))
        assertEquals(start.allocated, BalFocus.PES2017.read(rebuilt.bytes)!!.allocated)
    }

    @Test
    fun `PES 2017 allocated totals 21 22 40 41 and 42 are read and survive export`() {
        val cases = listOf(
            21 to listOf(3, 3, 3, 3, 3, 3, 3),
            22 to listOf(6, 6, 4, 2, 2, 1, 1),
            40 to listOf(6, 6, 6, 6, 6, 6, 4),
            41 to listOf(6, 6, 6, 6, 6, 6, 5),
            42 to listOf(6, 6, 6, 6, 6, 6, 6)
        )
        for ((total, areas) in cases) {
            assertEquals(total, areas.sum())
            val backup = open("bal-f2.zip")
            val pkg = legend(backup)
            val payload = pkg.bytes.copyOf()
            for (i in areas.indices) {
                payload[BalFocus.ALLOCATION_OFFSET_2017 + i] = areas[i].toByte()
            }
            payload[BalFocus.OFFSET_2017] = 0
            payload[BalFocus.TOTAL_OFFSET_2017] = total.toByte()
            val read = BalFocus.PES2017.read(payload)
            assertNotNull("PES 2017 allocated total $total must be recognised", read)
            assertEquals(total, read!!.allocated)
            assertEquals(total, read.total)
            assertTrue(read.consistent)
            // PES 2018 offsets must not read this payload.
            assertNull(BalFocus.PES2018.read(payload))

            val edited = payload.copyOf()
            assertTrue(BalFocus.PES2017.write(edited, 21))
            val after = BalFocus.PES2017.read(edited)!!
            assertEquals(total, after.allocated)
            assertEquals(21, after.focusPoints)
            assertEquals(21 + total, after.total)
            assertTrue(after.consistent)
            val changed = changedOffsets(payload, edited)
            assertTrue(
                changed.all { it == BalFocus.OFFSET_2017 || it == BalFocus.TOTAL_OFFSET_2017 }
            )

            val exported = backup.rebuild(mapOf(pkg.dataPath to edited))
            val again = (SaveImporter.import(exported, "export.zip") as ImportOutcome.Native).backup
            val rebuilt = again.packageFor(pkg.dataPath)!!
            assertArrayEquals(edited, rebuilt.bytes)
            assertEquals(total, BalFocus.PES2017.read(rebuilt.bytes)!!.allocated)
        }
    }

    @Test
    fun `PES 2017 a counter above 6 and broken guards are refused`() {
        val base = legend(open("bal-f2.zip")).bytes.copyOf()
        for (i in 0 until BalFocus.ALLOCATION_COUNT) {
            val payload = base.copyOf()
            for (j in 0 until BalFocus.ALLOCATION_COUNT) {
                payload[BalFocus.ALLOCATION_OFFSET_2017 + j] = (if (j == i) 7 else 0).toByte()
            }
            payload[BalFocus.OFFSET_2017] = 0
            payload[BalFocus.TOTAL_OFFSET_2017] = 7
            assertNull("PES 2017 area ${i + 1} above 6 must be refused", BalFocus.PES2017.read(payload))
        }
        val guard = base.copyOf()
        guard[BalFocus.OFFSET_2017 - 1] = 1
        assertNull(BalFocus.PES2017.read(guard))
        val pool = base.copyOf()
        pool[BalFocus.TOTAL_OFFSET_2017] = 0
        assertNull(BalFocus.PES2017.read(pool))
    }

    @Test
    fun `PES 2017 unused points above 21 are read and preserved without an edit`() {
        val backup = open("bal-f2.zip")
        val pkg = legend(backup)
        val payload = pkg.bytes.copyOf()
        payload[BalFocus.OFFSET_2017] = 25
        payload[BalFocus.TOTAL_OFFSET_2017] = 25
        assertEquals(25, BalFocus.PES2017.read(payload)!!.focusPoints)
        val exported = backup.rebuild(mapOf(pkg.dataPath to payload))
        val again = (SaveImporter.import(exported, "export.zip") as ImportOutcome.Native).backup
        val rebuilt = again.packageFor(pkg.dataPath)!!
        assertEquals(25, BalFocus.PES2017.read(rebuilt.bytes)!!.focusPoints)
        assertArrayEquals(payload, rebuilt.bytes)
        val copy = payload.copyOf()
        assertFalse(BalFocus.PES2017.write(copy, 25))
        assertEquals(25, BalFocus.PES2017.read(copy)!!.focusPoints)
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
        val cap = MlBudget.PES2017.read(pkg.bytes)!!.salaryCap
        val working = pkg.bytes.copyOf()
        assertTrue(MlBudget.PES2017.write(working, 70_000_000L, cap))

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
            salaryCap = cap,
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
