package com.typhon.peseditor.pes13

import com.typhon.peseditor.FakeFileSync
import com.typhon.peseditor.save.BackupStatus
import com.typhon.peseditor.save.Pes13SessionStore
import com.typhon.peseditor.ui.MemoryCurrencyStorage
import com.typhon.peseditor.ui.Pes13State
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * PES 2013 batch editing safety: every value and index is validated before any edit, a failure
 * during a commit rolls the session back, and success is reported only after a commit.
 */
class Pes13EditingSafetyTest {

    private val ml01 = "Pro Evolution Soccer 2013/save/ML01.bin"
    private val ml02 = "Pro Evolution Soccer 2013/save/ML02.bin"
    private val bl01 = "Pro Evolution Soccer 2013/save/BL01.bin"
    private val bl02 = "Pro Evolution Soccer 2013/save/BL02.bin"

    private val folderFiles: List<Pes13TreeFile> by lazy {
        listOf(
        Pes13TreeFile(ml01, Pes13Fixtures.masterLeague(club = "NORTH LONDON", clubValue = 20_000_000_000L)),
        Pes13TreeFile(ml02, Pes13Fixtures.masterLeague(club = "NORTH LONDON", clubValue = 25_000_000_000L)),
        Pes13TreeFile(bl01, Pes13Fixtures.becomeALegend()),
        Pes13TreeFile(bl02, Pes13Fixtures.becomeALegend()),
        Pes13TreeFile("Pro Evolution Soccer 2013/save/EDIT.bin", Pes13Fixtures.editData()),
        Pes13TreeFile("Pro Evolution Soccer 2013/save/OPTION.bin", Pes13Fixtures.option()),
        Pes13TreeFile("Pro Evolution Soccer 2013/settings.dat", byteArrayOf(0x01, 0x02, 0x03, 0x04))
        )
    }

    private fun reader() = object : Pes13FolderReader {
        override val label: String = "KONAMI"
        override fun readAll(subPath: String): List<Pes13TreeFile> = folderFiles
    }

    private fun tempRoot(): File = kotlin.io.path.createTempDirectory("typhon-pes13-safety").toFile()

    private fun store(root: File, sync: FakeFileSync = FakeFileSync()) =
        Pes13SessionStore(root, File(root, "backups"), sync)

    private fun state(root: File, store: Pes13SessionStore = store(root)): Pes13State = Pes13State(
        scope = CoroutineScope(Dispatchers.Unconfined),
        backupRoot = File(root, "backups"),
        currencyStorage = MemoryCurrencyStorage(),
        sessions = store,
        ioDispatcher = Dispatchers.Unconfined
    )

    private fun awaitIdle(state: Pes13State) {
        val deadline = System.currentTimeMillis() + 5000
        while (state.busy != null && System.currentTimeMillis() < deadline) Thread.sleep(5)
        assertNull("busy was still ${state.busy}", state.busy)
    }

    private fun load(root: File): Pes13State {
        val s = state(root)
        s.importFolder(reader())
        awaitIdle(s)
        assertNull(s.lastError)
        return s
    }

    private fun newValue(old: Int): Int = if (old == 90) 80 else 90

    // ------------------------------------------------------------ session level

    @Test
    fun `applyBatch validates every ability index before changing anything`() {
        val layout = Pes13Detect.detect(folderFiles, "KONAMI")
        val session = Pes13Session(layout)
        val old0 = layout.saves.getValue(bl01).abilityValue(0)!!

        val issue = session.applyBatch(
            listOf(
                Pes13AbilityOp(bl01, 0, newValue(old0)),
                Pes13AbilityOp(bl02, 999, 50)
            ),
            emptyList()
        )
        assertNotNull(issue)
        assertTrue(issue!!.contains("Unknown ability index 999"))
        assertTrue("no edit may be applied", session.editsFor(bl01).isEmpty)
        assertTrue(session.editsFor(bl02).isEmpty)
        assertEquals(0, session.undoDepth)
        assertTrue(session.workingFiles().getValue(bl01).contentEquals(layout.originals.getValue(bl01)))
    }

    @Test
    fun `applyBatch validates out of range values and wrong save kinds before changing anything`() {
        val layout = Pes13Detect.detect(folderFiles, "KONAMI")
        val session = Pes13Session(layout)
        val old0 = layout.saves.getValue(bl01).abilityValue(0)!!

        val high = session.applyBatch(
            listOf(
                Pes13AbilityOp(bl01, 0, newValue(old0)),
                Pes13AbilityOp(bl02, 1, 100)
            ),
            emptyList()
        )
        assertNotNull(high)
        assertTrue(high!!.contains("must be 1 to 99"))
        assertTrue(session.editsFor(bl01).isEmpty)

        val low = session.applyBatch(listOf(Pes13AbilityOp(bl01, 0, 0)), emptyList())
        assertNotNull(low)
        assertTrue(session.editsFor(bl01).isEmpty)

        // An ability edit on a Master League save and a club edit on a BAL save are refused.
        val wrongKind = session.applyBatch(
            listOf(Pes13AbilityOp(ml01, 0, 50)),
            listOf(Pes13ClubOp(bl01, 1_000L))
        )
        assertNotNull(wrongKind)
        assertTrue(session.applied.isEmpty())
        assertEquals(0, session.undoDepth)

        // Out-of-range club value is refused and leaves earlier valid ops untouched.
        val badClub = session.applyBatch(
            listOf(Pes13AbilityOp(bl01, 0, newValue(old0))),
            listOf(Pes13ClubOp(ml01, Pes13Save.MAX_CLUB_VALUE + 1))
        )
        assertNotNull(badClub)
        assertTrue(session.applied.isEmpty())
        assertEquals(0, session.undoDepth)
    }

    @Test
    fun `applyBatch applies a valid mixed batch and keeps per-career undo steps`() {
        val layout = Pes13Detect.detect(folderFiles, "KONAMI")
        val session = Pes13Session(layout)
        val oldBl01 = layout.saves.getValue(bl01).abilityValue(0)!!
        val oldBl02 = layout.saves.getValue(bl02).abilityValue(1)!!
        val oldMl01 = layout.saves.getValue(ml01).clubValue!!

        val issue = session.applyBatch(
            listOf(
                Pes13AbilityOp(bl01, 0, newValue(oldBl01)),
                Pes13AbilityOp(bl02, 1, newValue(oldBl02))
            ),
            listOf(
                Pes13ClubOp(ml01, oldMl01 + 100_000_000L),
                Pes13ClubOp(ml02, 27_000_000_000L)
            )
        )
        assertNull(issue)
        assertEquals(newValue(oldBl01), session.editsFor(bl01).abilities[0])
        assertEquals(newValue(oldBl02), session.editsFor(bl02).abilities[1])
        assertEquals(oldMl01 + 100_000_000L, session.editsFor(ml01).clubValue)
        assertEquals(27_000_000_000L, session.editsFor(ml02).clubValue)
        assertEquals(4, session.undoDepth)

        val working = session.workingFiles()
        assertTrue(working.getValue(bl01).contentEquals(session.workingFiles().getValue(bl01)))
        assertTrue(session.verifyExport(working).ok)
        assertTrue(session.verifyReimport(Pes13Detect.detect(working.map { Pes13TreeFile(it.key, it.value) }, "KONAMI")).isEmpty())

        // Undo one step of BL01 only and verify the other files keep their edits.
        val label = session.undoLastFor(bl01)
        assertNotNull(label)
        assertTrue(session.editsFor(bl01).isEmpty)
        assertEquals(newValue(oldBl02), session.editsFor(bl02).abilities[1])
        assertEquals(oldMl01 + 100_000_000L, session.editsFor(ml01).clubValue)
    }

    // -------------------------------------------------------------- state level

    @Test
    fun `state saveChanges refuses an unknown ability index and changes nothing`() {
        val root = tempRoot()
        val s = load(root)
        s.setActive(bl01)
        s.setSelected(bl01, true)
        s.setSelected(bl02, true)
        // BL02 gets a valid draft; BL01 gets an unknown index. Neither may be applied.
        s.draftAbility(999, "50")
        awaitIdle(s)
        s.setActive(bl02)
        s.draftAbility(0, newValue(s.layout!!.saves.getValue(bl02).abilityValue(0)!!).toString())
        awaitIdle(s)
        s.saveChanges()
        awaitIdle(s)

        assertNotNull(s.lastError)
        assertTrue(s.lastError!!.contains("Unknown ability index 999"))
        assertTrue(s.session!!.editsFor(bl01).isEmpty)
        assertTrue("the valid BL02 draft must not be applied either", s.session!!.editsFor(bl02).isEmpty)
        assertEquals("both drafts must stay as drafts", 2, s.draftsPendingCountForTest())
        assertFalse(s.hasChanges)
        val loaded = store(root).load() as Pes13SessionStore.Load.Ok
        assertTrue(loaded.record.edits.isEmpty())
    }

    @Test
    fun `state saveChanges refuses an invalid value and changes nothing`() {
        val root = tempRoot()
        val s = load(root)
        s.setActive(bl01)
        s.setSelected(bl01, true)
        s.draftAbility(0, "100")
        s.setActive(bl02)
        s.setSelected(bl02, true)
        s.draftAbility(0, newValue(s.layout!!.saves.getValue(bl02).abilityValue(0)!!).toString())
        s.saveChanges()
        awaitIdle(s)

        assertNotNull(s.lastError)
        assertTrue(s.lastError!!.contains("must be 1 to 99"))
        assertTrue(s.session!!.applied.isEmpty())
        assertFalse(s.hasChanges)
        assertEquals(0, s.session!!.undoDepth)
    }

    @Test
    fun `state saveChanges reports nothing applied when the commit fails and rolls the session back`() {
        val root = tempRoot()
        val sync = FakeFileSync()
        val store = store(root, sync)
        val s = state(root, store)
        s.importFolder(reader())
        awaitIdle(s)
        assertNull(s.lastError)
        val generationBefore = s.committedGenerationForTest()!!
        val workingBefore = s.session!!.workingFiles()

        // Two careers are selected and both have valid drafts. Fail when the commit record is
        // written, after both working payloads were written to the new generation.
        s.setActive(bl01)
        s.setSelected(bl01, true)
        s.draftAbility(0, newValue(s.layout!!.saves.getValue(bl01).abilityValue(0)!!).toString())
        s.setActive(ml01)
        s.selectCurrency(com.typhon.peseditor.save.Pes13Currency.EUR)
        s.draftClub("300000000")
        sync.failWrite = { file -> file.name.endsWith(".tmp") && file.name.startsWith("CURRENT.") }
        s.saveChanges()
        awaitIdle(s)

        assertNotNull(s.lastError)
        assertTrue(s.lastError!!.contains("was not applied"))
        assertTrue("BL01 must be rolled back", s.session!!.editsFor(bl01).isEmpty)
        assertTrue("ML01 must be rolled back", s.session!!.editsFor(ml01).isEmpty)
        assertEquals(0, s.session!!.undoDepth)
        assertFalse(s.hasChanges)
        assertTrue(s.draftsPending)
        // Banner must not report a successful save.
        assertFalse(s.banner?.contains("working copy") == true)
        assertTrue(
            "working files are unchanged after rollback",
            workingBefore.all { (path, bytes) ->
                s.session!!.workingFiles().getValue(path).contentEquals(bytes)
            }
        )
        // The previous committed generation is still the one that loads.
        sync.failWrite = null
        val loaded = store.load() as Pes13SessionStore.Load.Ok
        assertEquals(generationBefore, loaded.generation)
        assertTrue(loaded.record.edits.isEmpty())
        assertEquals(BackupStatus.OK, store.verifyBackup(loaded.record.folderHash))

        // A later retry works and reports success only after it commits.
        s.saveChanges()
        awaitIdle(s)
        assertNull(s.lastError)
        assertFalse(s.draftsPending)
        assertTrue(s.session!!.editsFor(bl01).abilities.isNotEmpty())
        assertEquals(30_000_000_000L, s.session!!.editsFor(ml01).clubValue)
        val after = store.load() as Pes13SessionStore.Load.Ok
        assertTrue(after.generation > generationBefore)
        assertEquals(setOf(bl01, ml01), after.record.edits.keys)
        assertTrue(s.banner!!.contains("working copy"))
    }

    @Test
    fun `state saveChanges succeeds for a multi-career batch when the storage works`() {
        val root = tempRoot()
        val s = load(root)
        s.selectCurrency(com.typhon.peseditor.save.Pes13Currency.EUR)
        val newBl01 = newValue(s.layout!!.saves.getValue(bl01).abilityValue(0)!!)
        val newBl02 = newValue(s.layout!!.saves.getValue(bl02).abilityValue(0)!!)

        s.setActive(bl01)
        s.draftAbility(0, newBl01.toString())
        s.setActive(bl02)
        s.draftAbility(0, newBl02.toString())
        s.setActive(ml01)
        s.draftClub("300000000")
        s.setActive(ml02)
        s.draftClub("350000000")
        awaitIdle(s)
        s.saveChanges()
        awaitIdle(s)
        assertNull(s.lastError)
        assertTrue(s.session!!.editsFor(bl01).abilities.isNotEmpty())
        assertTrue(s.session!!.editsFor(bl02).abilities.isNotEmpty())
        assertEquals(30_000_000_000L, s.session!!.editsFor(ml01).clubValue)
        assertEquals(35_000_000_000L, s.session!!.editsFor(ml02).clubValue)
        assertEquals(4, s.session!!.undoDepth)
        assertFalse(s.draftsPending)

        val loaded = store(root).load() as Pes13SessionStore.Load.Ok
        assertEquals(setOf(bl01, bl02, ml01, ml02), loaded.record.edits.keys)
        assertEquals(4, loaded.record.working.size)
        assertEquals(4, loaded.record.undo.size)

        // Export still verifies and re-imports after the batch.
        val working = s.session!!.workingFiles()
        val export = s.session!!.verifyExport(working)
        assertTrue(export.issues.joinToString("; "), export.ok)
        assertEquals(4, export.changedFiles)
    }
}
