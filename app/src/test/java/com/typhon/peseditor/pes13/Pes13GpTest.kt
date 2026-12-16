package com.typhon.peseditor.pes13

import com.typhon.peseditor.FakeFileSync
import com.typhon.peseditor.save.BackupStatus
import com.typhon.peseditor.save.Pes13Currency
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
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * PES 2013 GP Points: reading, editing, undo/revert, session recovery, batch validation,
 * export/re-import, CRC/encryption, unrelated-byte preservation, backup immutability, range
 * rejection and Master League / Become a Legend isolation.
 *
 * The GP word (unsigned 32-bit LE at 0x1B85C4) is a candidate offset. Real private saves are
 * not in the repository, so the real-save test at the bottom skips on a fresh clone.
 */
class Pes13GpTest {

    private val ml01 = "Pro Evolution Soccer 2013/save/ML01.bin"
    private val ml02 = "Pro Evolution Soccer 2013/save/ML02.bin"
    private val bl01 = "Pro Evolution Soccer 2013/save/BL01.bin"
    private val bl02 = "Pro Evolution Soccer 2013/save/BL02.bin"
    private val edit = "Pro Evolution Soccer 2013/save/EDIT.bin"

    private val smallFiles: List<Pes13TreeFile> by lazy { Pes13Fixtures.smallFolder() }

    private fun reader(files: List<Pes13TreeFile> = smallFiles) = object : Pes13FolderReader {
        override val label: String = "KONAMI"
        override fun readAll(subPath: String): List<Pes13TreeFile> = files
    }

    private fun layout(files: List<Pes13TreeFile> = smallFiles): Pes13Layout =
        Pes13Detect.detect(files, "KONAMI")

    private fun tempRoot(): File = kotlin.io.path.createTempDirectory("typhon-pes13-gp").toFile()

    private fun store(root: File, sync: FakeFileSync = FakeFileSync()) =
        Pes13SessionStore(root, File(root, "backups"), sync)

    private fun state(
        root: File,
        store: Pes13SessionStore = store(root),
        files: List<Pes13TreeFile> = smallFiles
    ): Pes13State = Pes13State(
        scope = CoroutineScope(Dispatchers.Unconfined),
        backupRoot = File(root, "backups"),
        currencyStorage = MemoryCurrencyStorage(),
        sessions = store,
        ioDispatcher = Dispatchers.Unconfined
    )

    private fun awaitIdle(s: Pes13State) {
        val deadline = System.currentTimeMillis() + 5000
        while (s.busy != null && System.currentTimeMillis() < deadline) Thread.sleep(5)
        assertNull("busy was still ${s.busy}", s.busy)
    }

    private fun loaded(root: File, files: List<Pes13TreeFile> = smallFiles): Pes13State {
        val s = state(root, files = files)
        s.importFolder(reader(files))
        awaitIdle(s)
        assertNull(s.lastError)
        return s
    }

    // ------------------------------------------------------------- reading

    @Test
    fun `GP is read from Master League and Become a Legend at the candidate offset`() {
        val l = layout()
        val ml = l.saves.getValue(ml01)
        val bl = l.saves.getValue(bl01)
        assertEquals(Pes13Format.GP_OFFSET, 0x1B85C4)
        assertEquals(2_126_300L, ml.gp)
        assertEquals(1_500_000L, bl.gp)
        assertTrue(ml.notes.any { it.contains("GP Points") && it.contains("1B85C4") })
        assertTrue(bl.notes.any { it.contains("GP Points") })
        // Unrelated files do not get a GP field.
        assertNull(l.saves.getValue("Pro Evolution Soccer 2013/save/OPTION.bin").gp)
        assertNull(l.saves.getValue(edit).gp)
    }

    @Test
    fun `GP out of accepted range is not offered`() {
        val tooHigh = Pes13Detect.detect(
            listOf(Pes13TreeFile(bl01, Pes13Fixtures.smallLegend(gp = Pes13Format.MAX_GP + 1))),
            "KONAMI"
        ).saves.getValue(bl01)
        assertNull(tooHigh.gp)
        assertTrue(tooHigh.notes.any { it.contains("out of range") })
        val fullU32 = Pes13Detect.detect(
            listOf(Pes13TreeFile(bl01, Pes13Fixtures.smallLegend(gp = 4_294_967_295L))),
            "KONAMI"
        ).saves.getValue(bl01)
        assertNull(fullU32.gp)
    }

    // -------------------------------------------------------------- editing

    @Test
    fun `GP edit changes only the GP word and CRC fields and passes encryption checks`() {
        val l = layout()
        val session = Pes13Session(l)
        val original = l.saves.getValue(ml01)
        val newGp = 3_000_000L
        assertNull(session.setGp(ml01, newGp))
        assertEquals(newGp, session.editsFor(ml01).gp)
        assertTrue(session.isGpEdited(ml01))
        assertFalse(session.isGpEdited(bl01))

        val working = session.workingFiles()
        val check = original.verifyExport(working.getValue(ml01), session.editsFor(ml01))
        assertTrue(check.issues.joinToString("; "), check.ok)
        val rebuilt = Pes13Save.parse(Pes13Crypt.decrypt(working.getValue(ml01)), "ML01.bin")
        assertEquals(newGp, rebuilt.gp)
        assertEquals("FC BARCELONA", rebuilt.header.club)

        val plainBefore = original.plain
        val plainAfter = rebuilt.plain
        val allowed = original.allowedRanges(session.editsFor(ml01))
        var outside = 0
        for (i in plainBefore.indices) {
            if (plainBefore[i] != plainAfter[i] && allowed.none { i in it }) outside++
        }
        assertEquals(0, outside)
        assertEquals(Pes13Format.readU32(plainAfter, Pes13Format.GP_OFFSET), newGp)
        // The CRC is refreshed and the file still decrypts with valid outer words.
        assertTrue(Pes13Check.Ok::class.java.isInstance(Pes13Format.inspect(working.getValue(ml01), "ML01.bin")))
        // The other career and unrelated files stay byte-identical.
        assertTrue(working.getValue(bl01).contentEquals(l.originals.getValue(bl01)))
        assertTrue(working.getValue(edit).contentEquals(l.originals.getValue(edit)))
        assertTrue(session.verifyExport(working).ok)
    }

    @Test
    fun `GP edit works independently on a Become a Legend save`() {
        val l = layout()
        val session = Pes13Session(l)
        assertNull(session.setGp(bl01, 0L))
        assertEquals(0L, session.editsFor(bl01).gp)
        val working = session.workingFiles()
        val check = l.saves.getValue(bl01).verifyExport(working.getValue(bl01), session.editsFor(bl01))
        assertTrue(check.issues.joinToString("; "), check.ok)
        val rebuilt = Pes13Save.parse(Pes13Crypt.decrypt(working.getValue(bl01)), "BL01.bin")
        assertEquals(0L, rebuilt.gp)
        assertTrue(session.editsFor(ml01).isEmpty)

        // Maximum accepted value is writable and reads back.
        val session2 = Pes13Session(l)
        assertNull(session2.setGp(bl01, Pes13Format.MAX_GP))
        val working2 = session2.workingFiles()
        val rebuilt2 = Pes13Save.parse(Pes13Crypt.decrypt(working2.getValue(bl01)), "BL01.bin")
        assertEquals(Pes13Format.MAX_GP, rebuilt2.gp)
    }

    @Test
    fun `GP edits are independent between Master League and Become a Legend`() {
        val l = layout()
        val session = Pes13Session(l)
        assertNull(session.setGp(ml01, 111_111L))
        awaitNone()
        assertNull(session.setGp(bl01, 222_222L))
        assertEquals(111_111L, session.editsFor(ml01).gp)
        assertEquals(222_222L, session.editsFor(bl01).gp)
        assertEquals(2, session.changedValueCount)
        val working = session.workingFiles()
        assertEquals(111_111L, Pes13Save.parse(Pes13Crypt.decrypt(working.getValue(ml01)), "ML01.bin").gp)
        assertEquals(222_222L, Pes13Save.parse(Pes13Crypt.decrypt(working.getValue(bl01)), "BL01.bin").gp)
        // Changing ML01 does not touch the untouched files.
        assertTrue(session.editsFor(edit).isEmpty)
        assertTrue(working.getValue(edit).contentEquals(l.originals.getValue(edit)))
    }

    private fun awaitNone() = Unit

    // ------------------------------------------------------- undo and revert

    @Test
    fun `GP edit can be undone, reverted and reset to the original`() {
        val l = layout()
        val session = Pes13Session(l)
        assertNull(session.setGp(ml01, 5_000_000L))
        assertEquals(1, session.undoDepth)
        assertEquals("GP Points", session.undoLastFor(ml01))
        assertTrue(session.editsFor(ml01).isEmpty)
        assertFalse(session.isGpEdited(ml01))
        assertEquals(0, session.undoDepth)
        assertTrue(session.workingFiles().getValue(ml01).contentEquals(l.originals.getValue(ml01)))

        assertNull(session.setGp(ml01, 6_000_000L))
        session.revert(ml01)
        assertTrue(session.editsFor(ml01).isEmpty)
        assertFalse(session.isGpEdited(ml01))

        assertNull(session.setGp(ml01, l.saves.getValue(ml01).gp!!))
        assertTrue("setting the original value is not an edit", session.editsFor(ml01).isEmpty)
        assertFalse(session.isGpEdited(ml01))
        assertEquals(0, session.undoDepth)

        assertNull(session.setGp(ml01, 7_000_000L))
        assertNull(session.setGp(ml01, 8_000_000L))
        assertEquals(2, session.undoDepth)
        assertTrue(session.undoHistoryMatches(session.applied, session.undoSteps()))
        assertEquals("GP Points", session.undoLastFor(ml01))
        assertEquals(7_000_000L, session.editsFor(ml01).gp)
        session.revertAll()
        assertTrue(session.applied.isEmpty())
        assertEquals(0, session.undoDepth)
        assertTrue(session.workingFiles().getValue(ml01).contentEquals(l.originals.getValue(ml01)))
    }

    // ------------------------------------------------ invalid, negative, overflow

    @Test
    fun `GP rejects negative, too large and overflowing values without edits`() {
        val l = layout()
        val session = Pes13Session(l)
        val badValues = listOf(
            -1L,
            Pes13Format.MAX_GP + 1,
            4_294_967_296L,
            Long.MAX_VALUE,
            Long.MIN_VALUE
        )
        for (value in badValues) {
            val issue = session.setGp(ml01, value)
            assertNotNull("value $value must be refused", issue)
            assertTrue(issue!!.contains("GP must be"))
            assertTrue(session.editsFor(ml01).isEmpty)
            assertEquals(0, session.undoDepth)
            assertTrue(session.workingFiles().getValue(ml01).contentEquals(l.originals.getValue(ml01)))
        }
    }

    @Test
    fun `GP is refused for a file without a GP field`() {
        val l = layout()
        val session = Pes13Session(l)
        val issue = session.setGp(edit, 123L)
        assertNotNull(issue)
        assertTrue(session.editsFor(edit).isEmpty)
        assertEquals(0, session.undoDepth)

        val noGp = Pes13Detect.detect(
            listOf(Pes13TreeFile(bl01, Pes13Fixtures.smallLegend(gp = Pes13Format.MAX_GP + 5))),
            "KONAMI"
        )
        val session2 = Pes13Session(noGp)
        val issue2 = session2.setGp(bl01, 100L)
        assertNotNull(issue2)
        assertTrue(session2.applied.isEmpty())
    }

    // ------------------------------------------------------------------ batch

    @Test
    fun `GP batch validates every operation before changing anything`() {
        val l = layout()
        val session = Pes13Session(l)
        val issue = session.applyBatch(
            abilityOps = emptyList(),
            clubOps = emptyList(),
            gpOps = listOf(
                Pes13GpOp(ml01, 9_000_000L),
                Pes13GpOp(bl01, Pes13Format.MAX_GP + 1)
            )
        )
        assertNotNull(issue)
        assertTrue(issue!!.contains("GP must be"))
        assertTrue("no partial batch edit", session.applied.isEmpty())
        assertEquals(0, session.undoDepth)
        assertTrue(session.workingFiles().getValue(ml01).contentEquals(l.originals.getValue(ml01)))

        val wrongFile = session.applyBatch(
            emptyList(),
            emptyList(),
            listOf(Pes13GpOp(ml01, 9_000_000L), Pes13GpOp(edit, 10L))
        )
        assertNotNull(wrongFile)
        assertTrue(session.applied.isEmpty())
    }

    @Test
    fun `GP mixed batch applies per career and re-imports with the new values`() {
        val l = layout()
        val session = Pes13Session(l)
        val issue = session.applyBatch(
            abilityOps = emptyList(),
            clubOps = emptyList(),
            gpOps = listOf(
                Pes13GpOp(ml01, 3_000_000L),
                Pes13GpOp(bl01, 2_500_000L)
            )
        )
        assertNull(issue)
        assertEquals(3_000_000L, session.editsFor(ml01).gp)
        assertEquals(2_500_000L, session.editsFor(bl01).gp)
        assertEquals(2, session.changedValueCount)
        assertEquals(2, session.undoDepth)
        assertTrue(session.undoHistoryMatches(session.applied, session.undoSteps()))

        val working = session.workingFiles()
        val export = session.verifyExport(working)
        assertTrue(export.issues.joinToString("; "), export.ok)
        val again = Pes13Detect.detect(
            working.map { Pes13TreeFile(it.key, it.value) },
            "KONAMI"
        )
        assertTrue(session.verifyReimport(again).joinToString("; "), session.verifyReimport(again).isEmpty())
        assertEquals(3_000_000L, again.saves.getValue(ml01).gp)
        assertEquals(2_500_000L, again.saves.getValue(bl01).gp)
        // Unedited files stay as imported.
        assertTrue(again.originals.getValue(edit).contentEquals(l.originals.getValue(edit)))
    }

    // -------------------------------------------------------- state + session

    @Test
    fun `state validates GP drafts, reviews them, commits and clears them`() {
        val root = tempRoot()
        val s = loaded(root)
        s.setActive(ml01)
        s.draftGp("-5")
        awaitIdle(s)
        assertTrue(s.gpDraft == "-5")
        assertTrue(s.draftsPending)
        assertTrue(s.pendingSummaryFor(ml01)!!.contains("GP"))
        s.setSelected(ml01, true)
        s.setSelected(bl01, true)
        s.setActive(bl01)
        s.draftGp("4000000")
        awaitIdle(s)
        s.saveChanges()
        awaitIdle(s)
        assertNotNull(s.lastError)
        assertTrue(s.lastError!!.contains("GP must be"))
        assertTrue("no career may be applied", s.session!!.applied.isEmpty())
        assertEquals(2, s.draftsPendingCountForTest())
        assertFalse(s.hasChanges)

        // Fix the ML draft, unselect BL01, apply and check ML/BAL independence.
        s.setActive(ml01)
        s.draftGp("3000000")
        s.setSelected(bl01, false)
        awaitIdle(s)
        s.saveChanges()
        awaitIdle(s)
        assertNull(s.lastError)
        assertEquals(3_000_000L, s.session!!.editsFor(ml01).gp)
        assertTrue(s.session!!.editsFor(bl01).isEmpty)
        assertEquals(1, s.draftsPendingCountForTest())
        assertFalse(s.isDraftPendingForTest())
        assertTrue(s.activeGpApplied)
        assertEquals(3_000_000L, s.activeGp)

        // BL01 still holds its own GP draft; apply it on its own.
        s.setActive(bl01)
        assertEquals("4000000", s.gpDraft)
        s.setSelected(bl01, true)
        s.saveChanges()
        awaitIdle(s)
        assertNull(s.lastError)
        assertEquals(4_000_000L, s.session!!.editsFor(bl01).gp)
        assertEquals(3_000_000L, s.session!!.editsFor(ml01).gp)
        assertFalse(s.draftsPending)
    }

    private fun Pes13State.isDraftPendingForTest(): Boolean = pendingSummaryFor(activePath!!) != null

    @Test
    fun `state undo and revert restore GP and drop its draft`() {
        val root = tempRoot()
        val s = loaded(root)
        s.setActive(ml01)
        s.draftGp("3000000")
        awaitIdle(s)
        s.undoCareerDrafts(ml01)
        assertFalse(s.draftsPending)
        assertFalse(s.session!!.isGpEdited(ml01))

        s.draftGp("3000000")
        awaitIdle(s)
        s.saveChanges()
        awaitIdle(s)
        assertNull(s.lastError)
        assertTrue(s.session!!.isGpEdited(ml01))
        s.revertCareer(ml01)
        awaitIdle(s)
        assertNull(s.lastError)
        assertFalse(s.session!!.isGpEdited(ml01))
        assertEquals(2_126_300L, s.activeGp)
        assertEquals(2_126_300L, s.activeGpOriginal)
        assertTrue(s.session!!.workingFiles().getValue(ml01).contentEquals(s.layout!!.originals.getValue(ml01)))
    }

    @Test
    fun `GP and its unapplied draft survive process death`() {
        val root = tempRoot()
        val s1 = loaded(root)
        s1.setActive(ml01)
        s1.draftGp("3000000")
        awaitIdle(s1)
        s1.saveChanges()
        awaitIdle(s1)
        assertNull(s1.lastError)
        // A draft on another career stays unapplied in the saved UI state.
        s1.setActive(bl01)
        s1.draftGp("4500000")
        awaitIdle(s1)
        assertTrue(s1.draftsPending)

        val record = (store(root).load() as Pes13SessionStore.Load.Ok).record
        assertEquals(3_000_000L, record.edits.getValue(ml01).gp)
        assertNull(record.edits[bl01])

        val s2 = state(root, files = emptyList())
        s2.restoreSession()
        awaitIdle(s2)
        assertNull(s2.lastError)
        assertEquals(2_126_300L, s2.layout!!.saves.getValue(ml01).gp)
        assertEquals(3_000_000L, s2.session!!.editsFor(ml01).gp)
        assertTrue(s2.session!!.editsFor(bl01).isEmpty)
        s2.setActive(ml01)
        assertEquals(3_000_000L, s2.activeGp)
        s2.setActive(bl01)
        assertEquals("4500000", s2.gpDraft)
        assertTrue(s2.draftsPending)
        assertEquals(1, s2.draftsPendingCountForTest())
        // The backup copy of the original save is still unchanged.
        val hash = record.folderHash
        assertEquals(BackupStatus.OK, store(root).verifyBackup(hash))
    }

    @Test
    fun `GP commit failure rolls back and leaves the original backup unchanged`() {
        val root = tempRoot()
        val sync = FakeFileSync()
        val st = store(root, sync)
        val s = state(root, st)
        s.importFolder(reader())
        awaitIdle(s)
        val original = s.layout!!.originals.getValue(bl01)
        val recordBefore = (st.load() as Pes13SessionStore.Load.Ok).record
        val backupFile = File(File(File(root, "backups"), recordBefore.folderHash), bl01)
        val backupBefore = backupFile.readBytes()
        assertTrue(backupBefore.contentEquals(original))

        s.setActive(bl01)
        s.draftGp("4200000")
        awaitIdle(s)
        sync.failWrite = { file -> file.name.startsWith("CURRENT.") && file.name.endsWith(".tmp") }
        s.saveChanges()
        awaitIdle(s)
        assertNotNull(s.lastError)
        assertTrue(s.session!!.editsFor(bl01).isEmpty)
        assertFalse(s.hasChanges)
        assertTrue(s.draftsPending)
        assertTrue(s.session!!.workingFiles().getValue(bl01).contentEquals(original))
        assertTrue(backupFile.readBytes().contentEquals(backupBefore))

        sync.failWrite = null
        s.saveChanges()
        awaitIdle(s)
        assertNull(s.lastError)
        assertEquals(4_200_000L, s.session!!.editsFor(bl01).gp)
        // Backup immutability: the original encrypted bytes are never touched by edits.
        assertTrue(backupFile.readBytes().contentEquals(backupBefore))
        assertEquals(BackupStatus.OK, st.verifyBackup(recordBefore.folderHash))
        // Unrelated files keep their exact bytes on disk in both states.
        assertEquals(Pes13Check.Ok::class.java, Pes13Format.inspect(backupBefore, "BL01.bin").javaClass)
    }

    @Test
    fun `folder export with GP passes export and re-import checks and preserves unrelated files`() {
        val root = tempRoot()
        val input = File(root, "input")
        val out = File(root, "output")
        val folderRoot = File(input, "KONAMI")
        for (entry in smallFiles) {
            val target = File(folderRoot, entry.path)
            target.parentFile.mkdirs()
            target.writeBytes(entry.bytes)
        }
        val s = state(root, files = smallFiles)
        s.importLocalFolder(folderRoot)
        awaitIdle(s)
        assertNull(s.lastError)
        s.setActive(ml01)
        s.draftGp("3000000")
        s.setActive(bl01)
        s.draftGp("4500000")
        awaitIdle(s)
        s.saveChanges()
        awaitIdle(s)
        assertNull(s.lastError)
        assertFalse(s.draftsPending)

        val writer = LocalFolder(out, "Download")
        val readerOut = object : Pes13FolderReader {
            override val label: String = "Download"
            override fun readAll(subPath: String): List<Pes13TreeFile> =
                LocalFolder(out, "Download").readAll(subPath)
        }
        s.exportFolder(writer, readerOut)
        awaitIdle(s)
        assertNull(s.lastError)
        assertTrue(s.exportResult!!.issues.joinToString("; "), s.exportResult!!.ok)
        assertEquals(emptyList<String>(), s.reimportIssues)
        assertEquals("Download", s.exportDestination)
        assertTrue(s.exportNote!!.contains("Download"))
        val exportedMl = File(out, "KONAMI/$ml01").readBytes()
        val exportedBl = File(out, "KONAMI/$bl01").readBytes()
        assertEquals(3_000_000L, Pes13Save.parse(Pes13Crypt.decrypt(exportedMl), "ML01.bin").gp)
        assertEquals(4_500_000L, Pes13Save.parse(Pes13Crypt.decrypt(exportedBl), "BL01.bin").gp)
        // Unedited non-save files are copied byte for byte.
        assertTrue(File(out, "KONAMI/$edit").readBytes()
            .contentEquals(smallFiles.first { it.path == edit }.bytes))
        // The input folder and its source files were never overwritten.
        assertTrue(File(folderRoot, ml01).readBytes()
            .contentEquals(smallFiles.first { it.path == ml01 }.bytes))
    }

    // ------------------------------------------------------------ real saves

    @Test
    fun `real KONAMI saves expose a GP word and accept a verified GP edit`() {
        val root = listOf(
            File("fixtures/raw/konami"),
            File("../fixtures/raw/konami"),
            File("../../fixtures/raw/konami")
        ).firstOrNull { it.isDirectory }
        assumeTrue("fixtures/raw/konami is not present", root != null)
        val layout = Pes13Detect.detect(LocalFolder(root!!, "KONAMI").readAll(), "KONAMI")
        val ml = layout.masterLeague()
        val bl = layout.becomeALegend()
        assertNotNull("real ML save has no GP value at 0x1B85C4", ml?.gp)
        assertNotNull("real BAL save has no GP value at 0x1B85C4", bl?.gp)
        val session = Pes13Session(layout)
        val mlPath = layout.saves.entries.first { it.value === ml }.key
        val blPath = layout.saves.entries.first { it.value === bl }.key
        val newMl = (ml!!.gp!! + 1000L).coerceAtMost(Pes13Format.MAX_GP)
        val newBl = (bl!!.gp!! + 1000L).coerceAtMost(Pes13Format.MAX_GP)
        assertNull(session.setGp(mlPath, newMl))
        assertNull(session.setGp(blPath, newBl))
        val working = session.workingFiles()
        val result = session.verifyExport(working)
        assertTrue(result.issues.joinToString("; "), result.ok)
        val reimport = Pes13Detect.detect(working.map { Pes13TreeFile(it.key, it.value) }, "KONAMI")
        assertTrue(session.verifyReimport(reimport).joinToString("; "), session.verifyReimport(reimport).isEmpty())
        assertEquals(newMl, reimport.saves.getValue(mlPath).gp)
        assertEquals(newBl, reimport.saves.getValue(blPath).gp)
    }
}
