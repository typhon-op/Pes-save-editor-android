package com.typhon.peseditor.pes13

import com.typhon.peseditor.FakeFileSync
import com.typhon.peseditor.save.Pes13Currency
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
import java.io.RandomAccessFile

/**
 * PES 2013 session store: commits, restart recovery, drafts, undo history and damaged files.
 * Every test uses the synthetic PES 2013 fixtures and the real encryption/CRC code.
 */
class Pes13SessionPersistenceTest {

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

    private fun tempRoot(): File = kotlin.io.path.createTempDirectory("typhon-pes13-session").toFile()

    private fun store(root: File, sync: FakeFileSync = FakeFileSync()): Pes13SessionStore =
        Pes13SessionStore(root, File(root, "backups"), sync)

    private fun state(
        root: File,
        store: Pes13SessionStore = store(root),
        files: List<Pes13TreeFile> = folderFiles
    ): Pes13State = Pes13State(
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

    private fun newAbility(state: Pes13State, path: String, index: Int = 0): String {
        val old = state.layout!!.saves.getValue(path).abilityValue(index)!!
        return (if (old == 90) 80 else 90).toString()
    }

    private fun backupFile(root: File, hash: String, path: String): File =
        File(File(File(root, "backups"), hash), path)

    @Test
    fun `second import replaces every displayed value of the previous folder`() {
        val root = tempRoot()
        val s = state(root)
        s.importFolder(reader())
        awaitIdle(s)
        assertNull(s.lastError)
        s.setActive(ml01)
        s.selectCurrency(Pes13Currency.EUR)
        s.draftGp("12345")
        s.draftClub("999")
        s.saveChanges()
        awaitIdle(s)
        assertNull(s.lastError)
        assertNotNull(s.activeGp)
        // The old save still holds unsaved working changes when the next save is imported.
        assertTrue(s.hasUnsaved)
        s.draftGp("54321")
        awaitIdle(s)

        // The second save has two ML files and two BL files, like the user's second folder.
        val otherFiles = listOf(
            Pes13TreeFile(ml01, Pes13Fixtures.masterLeague(club = "OTHER CLUB", clubValue = 7_000_000_000L, gp = 111L)),
            Pes13TreeFile(ml02, Pes13Fixtures.masterLeague(club = "OTHER CLUB 2", clubValue = 9_000_000_000L, gp = 222L)),
            Pes13TreeFile(bl01, Pes13Fixtures.becomeALegend(gp = 333L)),
            Pes13TreeFile(bl02, Pes13Fixtures.becomeALegend(gp = 444L)),
            Pes13TreeFile("Pro Evolution Soccer 2013/save/OPTION.bin", Pes13Fixtures.option())
        )
        s.importFolder(reader(otherFiles))
        awaitIdle(s)
        assertNull("second import failed: ${s.lastError}", s.lastError)
        assertEquals("KONAMI", s.sourceLabel)
        assertEquals(4, s.careerRows().size)
        assertEquals(otherFiles.map { it.path }.sorted(), s.layout!!.saves.keys.toList().sorted())
        assertEquals("OTHER CLUB", s.layout!!.saves.getValue(ml01).header.club)
        assertEquals(111L, s.layout!!.saves.getValue(ml01).gp)
        assertEquals(222L, s.layout!!.saves.getValue(ml02).gp)
        assertEquals(333L, s.layout!!.saves.getValue(bl01).gp)
        assertEquals(444L, s.layout!!.saves.getValue(bl02).gp)
        assertTrue("no old applied edits may survive", s.session!!.editsFor(ml01).isEmpty)
        assertFalse(s.draftsPending)
        assertFalse(s.hasUnsaved)
        assertEquals("", s.gpDraft)
        assertEquals("", s.clubDraft)
        assertTrue(s.session!!.editsFor(bl01).isEmpty)
        assertTrue(s.session!!.editsFor(ml02).isEmpty)
        assertTrue(s.session!!.editsFor(bl02).isEmpty)
    }

    @Test
    fun `an oversized folder file is refused before it is read into memory`() {
        val dir = tempRoot()
        val saveDir = File(dir, "Pro Evolution Soccer 2013/save").apply { mkdirs() }
        File(saveDir, "OPTION.bin").writeBytes(Pes13Fixtures.option())
        val huge = File(saveDir, "UNKNOWN.bin")
        RandomAccessFile(huge, "rw").use { it.setLength(Pes13Detect.MAX_FILE_BYTES + 1) }
        val error = runCatching { LocalFolder(dir, "KONAMI").readAll() }.exceptionOrNull()
        assertNotNull("a file over 64 MB must be refused", error)
        assertTrue(error is Pes13Exception)
        assertTrue(error!!.message!!.contains("larger than 64 MB"))
    }

    @Test
    fun `session survives process death with applied edits, drafts, selection and active career`() {
        val root = tempRoot()
        val s1 = state(root)
        s1.importFolder(reader())
        awaitIdle(s1)
        assertNull(s1.lastError)
        assertEquals(1L, s1.committedGenerationForTest())

        // Apply one edit to BL01 and one to ML01.
        s1.setActive(bl01)
        s1.draftAbility(0, newAbility(s1, bl01))
        s1.setSelected(ml02, false)
        s1.setSelected(bl02, false)
        s1.setSelected(ml01, true)
        s1.selectCurrency(Pes13Currency.EUR)
        s1.setActive(ml01)
        s1.draftClub("300000000")
        s1.saveChanges()
        awaitIdle(s1)
        assertNull(s1.lastError)
        assertTrue(s1.session!!.editsFor(bl01).abilities.isNotEmpty())
        assertEquals(30_000_000_000L, s1.session!!.editsFor(ml01).clubValue)
        assertTrue(s1.session!!.editsFor(ml02).isEmpty)
        assertTrue(s1.session!!.editsFor(bl02).isEmpty)
        val workingBefore = s1.session!!.workingFiles()
        val selectionBefore = s1.selectedPaths

        // Drafts that were not applied, then active career changes.
        s1.setActive(bl02)
        s1.draftAbility(1, newAbility(s1, bl02, 1))
        s1.setActive(ml02)
        s1.draftClub("123456")
        s1.setSelected(ml02, true)
        s1.setActive(bl02)
        awaitIdle(s1)
        assertTrue(s1.draftsPending)

        // The committed record holds applied edits only; drafts are separate.
        val record = (store(root).load() as Pes13SessionStore.Load.Ok).record
        assertEquals(setOf(bl01, ml01), record.edits.keys)
        assertNull(record.edits[bl02])
        assertEquals(selectionBefore, record.selection.toSet())

        // Simulate a process death: a new state object, no import.
        val s2 = state(root)
        assertFalse(s2.isLoaded)
        s2.restoreSession()
        awaitIdle(s2)
        assertNull(s2.lastError)
        assertTrue("session must be restored without re-import", s2.isLoaded)
        assertEquals(bl02, s2.activePath)
        assertEquals(selectionBefore + ml02, s2.selectedPaths)
        assertTrue(s2.session!!.editsFor(bl01).abilities.isNotEmpty())
        assertEquals(30_000_000_000L, s2.session!!.editsFor(ml01).clubValue)
        assertTrue("BL02 draft must NOT be applied", s2.session!!.editsFor(bl02).isEmpty)
        assertTrue("ML02 draft must NOT be applied", s2.session!!.editsFor(ml02).isEmpty)
        assertTrue("undo history must be restored", s2.session!!.undoDepth >= 2)

        // Drafts of every career are back.
        s2.setActive(bl02)
        assertEquals(newAbility(s2, bl02, 1), s2.abilityDrafts[1])
        s2.setActive(ml02)
        assertEquals("123456", s2.clubDraft)

        // Applied working files equal the pre-death working files.
        val workingAfter = s2.session!!.workingFiles()
        assertEquals(workingBefore.keys, workingAfter.keys)
        for (path in workingBefore.keys) {
            assertTrue("$path must match", workingBefore.getValue(path).contentEquals(workingAfter.getValue(path)))
        }

        // The restored undo history works per career.
        s2.setActive(bl01)
        assertTrue(s2.canUndo)
        s2.undoLast()
        awaitIdle(s2)
        assertNull(s2.lastError)
        assertTrue(s2.session!!.editsFor(bl01).isEmpty)
        assertEquals(30_000_000_000L, s2.session!!.editsFor(ml01).clubValue)
        assertFalse("ML01 must keep its edit", s2.session!!.editsFor(ml01).isEmpty)

        // The drafts that were not applied are still drafts after the new commit.
        s2.setActive(bl02)
        assertEquals(newAbility(s2, bl02, 1), s2.abilityDrafts[1])
        assertTrue(s2.session!!.editsFor(bl02).isEmpty)
    }

    @Test
    fun `restore without a session does nothing`() {
        val root = tempRoot()
        val s = state(root)
        s.restoreSession()
        awaitIdle(s)
        assertFalse(s.isLoaded)
        assertNull(s.lastError)
    }

    @Test
    fun `undo history that cannot be matched to the applied edits is reset without losing data`() {
        val root = tempRoot()
        val s1 = state(root)
        s1.importFolder(reader())
        awaitIdle(s1)
        s1.setActive(bl01)
        s1.setSelected(bl01, true)
        s1.draftAbility(0, newAbility(s1, bl01, 0))
        s1.draftAbility(1, newAbility(s1, bl01, 1))
        s1.saveChanges()
        awaitIdle(s1)
        assertNull(s1.lastError)
        assertEquals(2, s1.session!!.editsFor(bl01).abilities.size)
        s1.setActive(bl02)
        s1.draftAbility(0, newAbility(s1, bl02, 0))
        awaitIdle(s1)

        // Tamper with the undo stack: keep only one of the two undo steps, so it can no longer
        // be replayed back to the original. Applied edits stay valid.
        val current = File(root, "session13/CURRENT")
        val text = current.readText()
        assertTrue(text.contains("\"undoCount\":2"))
        current.writeText(text.replace("\"undoCount\":2", "\"undoCount\":1"))

        val s2 = state(root)
        s2.restoreSession()
        awaitIdle(s2)
        assertNull(s2.lastError)
        assertTrue(s2.isLoaded)
        assertEquals("applied edits must survive", 2, s2.session!!.editsFor(bl01).abilities.size)
        assertEquals("undo history must be reset", 0, s2.session!!.undoDepth)
        s2.setActive(bl01)
        assertFalse(s2.canUndo)
        assertTrue("banner must explain the undo reset", s2.banner!!.contains("undo history", ignoreCase = true))
        s2.setActive(bl02)
        assertEquals("drafts must survive", newAbility(s2, bl02, 0), s2.abilityDrafts[0])
        assertTrue("draft must not be applied", s2.session!!.editsFor(bl02).isEmpty)
    }

    @Test
    fun `damaged CURRENT falls back to the previous committed generation and keeps recovery files`() {
        val root = tempRoot()
        val s1 = state(root)
        s1.importFolder(reader())
        awaitIdle(s1)
        val generation1 = s1.committedGenerationForTest()!!
        s1.setActive(bl01)
        s1.setSelected(bl01, true)
        s1.draftAbility(0, newAbility(s1, bl01))
        s1.saveChanges()
        awaitIdle(s1)
        assertNull(s1.lastError)
        val generation2 = s1.committedGenerationForTest()!!
        assertTrue(generation2 > generation1!!)

        File(root, "session13/CURRENT").writeText("not a commit record")
        val s2 = state(root)
        s2.restoreSession()
        awaitIdle(s2)
        assertNull(s2.lastError)
        assertTrue(s2.isLoaded)
        assertTrue("previous committed session must be used", s2.banner!!.contains("previous committed session"))
        assertTrue("applied edit of generation 2 is not in generation 1", s2.session!!.editsFor(bl01).isEmpty)
        assertEquals(generation1, s2.committedGenerationForTest())
        assertTrue("damaged CURRENT must be preserved", File(root, "session13/CURRENT").isFile)
        assertTrue(File(root, "session13/CURRENT.previous").isFile)
        assertTrue("recovery generation must not be deleted", File(root, "session13/generations/$generation1").isDirectory)
    }

    @Test
    fun `damaged payload in the newest generation falls back to the previous generation`() {
        val root = tempRoot()
        val s1 = state(root)
        s1.importFolder(reader())
        awaitIdle(s1)
        val generation1 = s1.committedGenerationForTest()!!
        s1.setActive(bl01)
        s1.setSelected(bl01, true)
        s1.draftAbility(0, newAbility(s1, bl01))
        s1.saveChanges()
        awaitIdle(s1)
        val generation2 = s1.committedGenerationForTest()!!

        val payload = File(root, "session13/generations/$generation2/payload-0.bin")
        assertTrue(payload.isFile)
        val bytes = payload.readBytes()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 0x5A).toByte()
        payload.writeBytes(bytes)

        val s2 = state(root)
        s2.restoreSession()
        awaitIdle(s2)
        assertNull(s2.lastError)
        assertTrue(s2.isLoaded)
        assertEquals(generation1, s2.committedGenerationForTest())
        assertTrue(s2.session!!.editsFor(bl01).isEmpty)
        assertTrue("corrupt payload must be preserved", payload.isFile)
        // The original backup still verifies after the fallback.
        val loaded = store(root).load() as Pes13SessionStore.Load.Ok
        assertEquals(BackupStatus.OK, store(root).verifyBackup(loaded.record.folderHash))
    }

    @Test
    fun `when neither generation is valid the restore reports the problem and keeps every recovery file`() {
        val root = tempRoot()
        val s1 = state(root)
        s1.importFolder(reader())
        awaitIdle(s1)
        s1.setActive(bl01)
        s1.setSelected(bl01, true)
        s1.draftAbility(0, newAbility(s1, bl01))
        s1.saveChanges()
        awaitIdle(s1)
        val ok = store(root).load() as Pes13SessionStore.Load.Ok
        val hash = ok.record.folderHash

        // Damage the private backup of one original file; .verified stays in place.
        val original = backupFile(root, hash, bl02)
        original.setWritable(true)
        val bytes = original.readBytes()
        bytes[7] = (bytes[7].toInt() xor 0xFF).toByte()
        original.writeBytes(bytes)
        assertTrue(File(File(root, "backups"), "$hash/.verified").isFile)
        assertEquals(BackupStatus.DAMAGED, store(root).verifyBackup(hash))

        val s2 = state(root)
        s2.restoreSession()
        awaitIdle(s2)
        assertFalse(s2.isLoaded)
        assertNotNull(s2.lastError)
        assertTrue(s2.lastError!!.contains("could not be restored"))
        assertTrue(s2.lastError!!.contains("recovery files were kept"))
        assertTrue(File(root, "session13/CURRENT").isFile)
        assertTrue(File(root, "session13/CURRENT.previous").isFile)
        assertTrue(File(root, "session13/generations/${ok.record.generation}").isDirectory)
        assertTrue(original.isFile)
    }

    @Test
    fun `original backup is immutable and its hash is recalculated instead of trusting verified`() {
        val root = tempRoot()
        val files = folderFiles
        val s = state(root)
        s.importFolder(reader(files))
        awaitIdle(s)
        assertNull(s.lastError)
        val loaded = store(root).load() as Pes13SessionStore.Load.Ok
        val hash = loaded.record.folderHash
        assertEquals(Pes13Session.folderHash(files.associate { it.path to it.bytes }), hash)
        assertEquals(BackupStatus.OK, store(root).verifyBackup(hash))

        // Every original file matches the imported bytes and is read-only.
        for (f in files) {
            val copy = backupFile(root, hash, f.path)
            assertTrue(copy.isFile)
            assertTrue(copy.readBytes().contentEquals(f.bytes))
            assertFalse("backup files are read-only", copy.canWrite())
        }

        // A second import of the same folder reuses the backup and changes nothing.
        val s2 = state(root)
        s2.importFolder(reader(files))
        awaitIdle(s2)
        assertNull(s2.lastError)
        assertEquals(hash, (store(root).load() as Pes13SessionStore.Load.Ok).record.folderHash)
        assertTrue(backupFile(root, hash, ml01).readBytes().contentEquals(files.first { it.path == ml01 }.bytes))

        // Damage one backup file while .verified is still present: the hash test must fail.
        val target = backupFile(root, hash, "Pro Evolution Soccer 2013/settings.dat")
        target.setWritable(true)
        target.writeBytes(byteArrayOf(9, 9, 9, 9))
        assertTrue(File(File(root, "backups"), "$hash/.verified").isFile)
        assertEquals(BackupStatus.DAMAGED, store(root).verifyBackup(hash))
        assertTrue(store(root).readBackupFiles(hash) == null)

        // A new import with the same originals refuses to overwrite the damaged backup.
        val s3 = state(root)
        s3.importFolder(reader(files))
        awaitIdle(s3)
        assertNotNull(s3.lastError)
        assertTrue(s3.lastError!!.contains("damaged"))
        assertTrue("damaged backup must be kept", target.isFile)
        assertEquals(9, target.readBytes()[0].toInt())
    }

    @Test
    fun `uncommitted generations are never adopted`() {
        val root = tempRoot()
        val s = state(root)
        s.importFolder(reader())
        awaitIdle(s)
        val committed = s.committedGenerationForTest()!!

        // Write a plausible-looking generation 99 without any commit record naming it.
        val orphan = File(root, "session13/generations/99").apply { mkdirs() }
        File(orphan, "payload-0.bin").writeBytes(byteArrayOf(1, 2, 3))
        File(orphan, "generation.json").writeText("{\"schema\":1,\"generation\":99}")

        val store = store(root)
        val loaded = store.load() as Pes13SessionStore.Load.Ok
        assertEquals(committed, loaded.generation)
        assertFalse(loaded.previousGeneration)
        val s2 = state(root)
        s2.restoreSession()
        awaitIdle(s2)
        assertEquals(committed, s2.committedGenerationForTest())
        assertTrue("orphan generation is ignored", s2.session!!.editsFor(bl01).isEmpty)
    }
}
