package com.typhon.peseditor.pes13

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
 * Regression tests for PES 2013 undo isolation: Undo must act only on the active career and
 * must never fall back to another career's global undo step.
 */
class Pes13UndoTest {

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

    private fun reader(files: List<Pes13TreeFile> = folderFiles) = object : Pes13FolderReader {
        override val label: String = "KONAMI"
        override fun readAll(subPath: String): List<Pes13TreeFile> = files
    }

    private fun tempRoot(): File = kotlin.io.path.createTempDirectory("typhon-pes13-undo").toFile()

    private fun state(root: File): Pes13State {
        val store = Pes13SessionStore(root, File(root, "backups"))
        return Pes13State(
            scope = CoroutineScope(Dispatchers.Unconfined),
            backupRoot = File(root, "backups"),
            currencyStorage = MemoryCurrencyStorage(),
            sessions = store,
            ioDispatcher = Dispatchers.Unconfined
        )
    }

    private fun load(root: File): Pes13State {
        val s = state(root)
        s.importFolder(reader())
        awaitIdle(s)
        assertNull(s.lastError)
        assertNotNull(s.session)
        return s
    }

    private fun awaitIdle(state: Pes13State) {
        val deadline = System.currentTimeMillis() + 5000
        while (state.busy != null && System.currentTimeMillis() < deadline) Thread.sleep(5)
        assertNull("busy was still ${state.busy}", state.busy)
    }

    private fun newAbility(state: Pes13State, path: String): String {
        val old = state.layout!!.saves.getValue(path).abilityValue(0)!!
        return (if (old == 90) 80 else 90).toString()
    }

    @Test
    fun `active career with an undo step undoes only that career`() {
        val root = tempRoot()
        val state = load(root)
        val bl01Old = state.layout!!.saves.getValue(bl01).abilityValue(0)!!
        val bl02Old = state.layout!!.saves.getValue(bl02).abilityValue(0)!!

        state.setActive(bl01)
        state.draftAbility(0, newAbility(state, bl01))
        state.setSelected(bl02, true)
        state.setActive(bl02)
        state.draftAbility(0, newAbility(state, bl02))
        state.saveChanges()
        awaitIdle(state)
        assertNull(state.lastError)
        assertTrue(state.session!!.editsFor(bl01).abilities.isNotEmpty())
        assertTrue(state.session!!.editsFor(bl02).abilities.isNotEmpty())

        state.setActive(bl01)
        assertTrue("active career has an undo step", state.canUndo)
        val workingBefore = state.session!!.workingFiles()
        state.undoLast()
        awaitIdle(state)
        assertNull(state.lastError)

        assertTrue("BL01 must be back to its original value", state.session!!.editsFor(bl01).isEmpty)
        assertEquals(bl01Old, state.session!!.workingFiles().getValue(bl01).let {
            Pes13Save.parse(Pes13Crypt.decrypt(it), "BL01.bin").abilityValue(0)
        })
        assertFalse("BL02 must keep its edit", state.session!!.editsFor(bl02).isEmpty)
        val workingAfter = state.session!!.workingFiles()
        assertTrue("BL01 file changed by undo", !workingAfter.getValue(bl01).contentEquals(workingBefore.getValue(bl01)))
        assertTrue("BL02 file must not change", workingAfter.getValue(bl02).contentEquals(workingBefore.getValue(bl02)))
        assertTrue("ML01 must not change", workingAfter.getValue(ml01).contentEquals(workingBefore.getValue(ml01)))
        assertEquals(bl02Old, state.layout!!.saves.getValue(bl02).abilityValue(0))
    }

    @Test
    fun `active career with no undo does nothing even when another career has one`() {
        val root = tempRoot()
        val state = load(root)

        // Only BL02 gets an applied edit.
        state.setActive(bl02)
        state.draftAbility(0, newAbility(state, bl02))
        state.setSelected(bl01, false)
        state.saveChanges()
        awaitIdle(state)
        assertNull(state.lastError)
        assertTrue(state.session!!.editsFor(bl02).abilities.isNotEmpty())
        val draftDepth = state.session!!.undoDepth
        val workingBefore = state.session!!.workingFiles()

        // Switch to BL01, which has no undo step. The bottom Undo control must be disabled.
        state.setActive(bl01)
        assertFalse("BL01 has no undo step, so Undo must be disabled", state.canUndo)
        state.undoLast()
        awaitIdle(state)

        assertEquals("Nothing to undo.", state.banner)
        assertNull(state.lastError)
        assertTrue("BL02's edit must survive", state.session!!.editsFor(bl02).abilities.isNotEmpty())
        assertEquals("undo stack must be unchanged", draftDepth, state.session!!.undoDepth)
        assertTrue(
            "no file may change when nothing is undone",
            workingBefore.all { (path, bytes) ->
                state.session!!.workingFiles().getValue(path).contentEquals(bytes)
            }
        )
    }

    @Test
    fun `switching careers never undoes another career's change`() {
        val root = tempRoot()
        val state = load(root)

        state.setActive(bl01)
        state.draftAbility(0, newAbility(state, bl01))
        state.setSelected(bl02, false)
        state.saveChanges()
        awaitIdle(state)
        state.setActive(bl02)
        state.setSelected(bl02, true)
        state.draftAbility(0, newAbility(state, bl02))
        state.setSelected(bl01, true)
        state.saveChanges()
        awaitIdle(state)
        assertNull(state.lastError)
        assertTrue(state.session!!.editsFor(bl01).abilities.isNotEmpty())
        assertTrue(state.session!!.editsFor(bl02).abilities.isNotEmpty())

        // Active BL01 -> Undo removes only BL01.
        state.setActive(bl01)
        assertTrue(state.canUndo)
        state.undoLast()
        awaitIdle(state)
        assertTrue(state.session!!.editsFor(bl01).isEmpty)
        assertFalse("BL02 must still be applied", state.session!!.editsFor(bl02).isEmpty)
        assertFalse("BL01 has no more steps", state.canUndo)

        // A second Undo on BL01 must not touch BL02.
        val before = state.session!!.workingFiles()
        state.undoLast()
        awaitIdle(state)
        assertEquals("Nothing to undo.", state.banner)
        assertFalse(state.session!!.editsFor(bl02).isEmpty)
        assertTrue(before.all { (path, bytes) -> state.session!!.workingFiles().getValue(path).contentEquals(bytes) })

        // Switching to BL02 now allows its own undo.
        state.setActive(bl02)
        assertTrue(state.canUndo)
        state.undoLast()
        awaitIdle(state)
        assertTrue(state.session!!.editsFor(bl02).isEmpty)
        assertFalse(state.session!!.hasChanges)
    }

    @Test
    fun `undo modifies only the intended file on disk`() {
        val root = tempRoot()
        val state = load(root)
        val store = Pes13SessionStore(root, File(root, "backups"))

        state.setActive(ml01)
        state.setSelected(ml02, false)
        state.selectCurrency(com.typhon.peseditor.save.Pes13Currency.EUR)
        state.draftClub("300000000")
        state.saveChanges()
        awaitIdle(state)
        assertNull(state.lastError)
        assertTrue(state.session!!.editsFor(ml01).clubValue != null)

        state.setActive(ml02)
        state.setSelected(ml02, true)
        state.draftClub("400000000")
        state.saveChanges()
        awaitIdle(state)
        assertNull(state.lastError)
        assertTrue(state.session!!.editsFor(ml02).clubValue != null)

        state.setActive(ml01)
        state.undoLast()
        awaitIdle(state)
        assertNull(state.lastError)
        assertTrue(state.session!!.editsFor(ml01).isEmpty)
        assertFalse(state.session!!.editsFor(ml02).isEmpty)

        // The committed session now holds ML02's edit only.
        val loaded = store.load()
        assertTrue("load was $loaded", loaded is Pes13SessionStore.Load.Ok)
        loaded as Pes13SessionStore.Load.Ok
        assertEquals(setOf(ml02), loaded.record.edits.keys)
        assertEquals(1, loaded.record.working.size)
        val payload = File(root, "session13/generations/${loaded.record.generation}/${loaded.record.working.single().file}")
        assertTrue(payload.isFile)
        val read = Pes13Save.parse(Pes13Crypt.decrypt(payload.readBytes()), "ML02.bin")
        assertEquals(40_000_000_000L, read.clubValue)

        // Original backup is untouched.
        assertEquals(BackupStatus.OK, store.verifyBackup(loaded.record.folderHash))
    }
}
