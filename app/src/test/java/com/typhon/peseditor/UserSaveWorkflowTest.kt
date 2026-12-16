package com.typhon.peseditor

import com.typhon.peseditor.core.Hashing
import com.typhon.peseditor.export.ExportArchiveBuilder
import com.typhon.peseditor.pes13.LocalFolder
import com.typhon.peseditor.pes13.Pes13Crypt
import com.typhon.peseditor.pes13.Pes13Detect
import com.typhon.peseditor.pes13.Pes13FolderReader
import com.typhon.peseditor.pes13.Pes13Format
import com.typhon.peseditor.pes13.Pes13Kind
import com.typhon.peseditor.pes13.Pes13Save
import com.typhon.peseditor.pes13.Pes13Session
import com.typhon.peseditor.pes13.Pes13TreeFile
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.Pes13SessionStore
import com.typhon.peseditor.save.PesGame
import com.typhon.peseditor.save.SaveImporter
import com.typhon.peseditor.save.SessionStore
import com.typhon.peseditor.save.SnapshotStore
import com.typhon.peseditor.ui.BudgetState
import com.typhon.peseditor.ui.MemoryCurrencyStorage
import com.typhon.peseditor.ui.Pes13State
import com.typhon.peseditor.ui.ThemeStorage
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
import java.nio.file.Files

/**
 * Real user-save workflows, run against the supplied "Two saves .zip" extraction.
 *
 * The archive is private user data and is not committed. Tests skip when the extraction path is
 * missing. Point `TYPHON_USER_SAVES` (or `-Duser.saves=...`) at the extracted archive root.
 * The extraction root must hold `KONAMI/`, `Pes 2017.zip` and `Pes 2018.zip`.
 */
class UserSaveWorkflowTest {

    private val root: File? = listOf(
        System.getProperty("user.saves"),
        System.getenv("TYPHON_USER_SAVES"),
        "/tmp/usersaves/extracted"
    ).filterNotNull().map(::File).firstOrNull { it.isDirectory }

    private val saveDir = "Pro Evolution Soccer 2013/save"

    private fun requireRoot(): File {
        val dir = root
        assumeTrue("user saves are not present", dir != null)
        return dir!!
    }

    private fun pes13Layout() = Pes13Detect.detect(
        LocalFolder(File(requireRoot(), "KONAMI"), "KONAMI").readAll(),
        "KONAMI"
    )

    private fun writeFolder(files: Map<String, ByteArray>): File {
        val dir = Files.createTempDirectory("typhon-user-export").toFile()
        for ((path, bytes) in files) {
            val target = File(dir, path)
            target.parentFile.mkdirs()
            target.writeBytes(bytes)
        }
        return dir
    }

    // ---------------------------------------------------------------- PES 2013

    @Test
    fun `supplied PES 2013 folder exposes all four real careers and untouched originals`() {
        val layout = pes13Layout()
        assertEquals("Pro Evolution Soccer 2013/save", layout.saveDir)
        // All save-directory files are parsed: 4 careers plus EDIT.bin and OPTION.bin.
        assertEquals(6, layout.saves.size)
        val kinds = layout.saves.entries.associate { it.key.substringAfterLast('/') to it.value.kind }
        assertEquals(
            mapOf(
                "ML01.bin" to Pes13Kind.MASTER_LEAGUE,
                "ML02.bin" to Pes13Kind.MASTER_LEAGUE,
                "BL01.bin" to Pes13Kind.BECOME_A_LEGEND,
                "BL02.bin" to Pes13Kind.BECOME_A_LEGEND,
                "EDIT.bin" to Pes13Kind.EDIT,
                "OPTION.bin" to Pes13Kind.SYSTEM
            ),
            kinds
        )
        assertEquals(4, com.typhon.peseditor.save.CareerCatalog.forPes13(layout).size)
        val ml01 = layout.saves.getValue("$saveDir/ML01.bin")
        val bl01 = layout.saves.getValue("$saveDir/BL01.bin")
        assertEquals(300L, ml01.gp)
        assertEquals(100L, bl01.gp)
        assertNotNull(ml01.moneyTable)
        assertNotNull(ml01.clubValue)
        assertNotNull(bl01.abilityBlock)
        // The raw files on disk must still match the imported bytes.
        for ((path, original) in layout.originals) {
            assertTrue(path, original.contentEquals(File(File(requireRoot(), "KONAMI"), path).readBytes()))
        }
    }

    private fun runPes13Gp(career: String, newGp: Long) {
        val layout = pes13Layout()
        val path = "$saveDir/$career"
        val original = layout.saves.getValue(path)
        val oldGp = original.gp
        assertNotNull(oldGp)
        assertTrue(newGp != oldGp)
        val diskBefore = File(File(requireRoot(), "KONAMI"), path).readBytes().copyOf()

        val session = Pes13Session(layout)
        assertNull(session.setGp(path, newGp))
        val working = session.workingFiles()
        val result = session.verifyExport(working)
        assertTrue(result.issues.joinToString("; "), result.ok)

        val exportedDir = writeFolder(working)
        val exported = LocalFolder(exportedDir, "export")
        val readBack = exported.readAll().associate { it.path to it.bytes }
        val check = session.verifyExport(readBack)
        assertTrue(check.issues.joinToString("; "), check.ok)
        val reimport = Pes13Detect.detect(exported.readAll(), "export")
        assertTrue(session.verifyReimport(reimport).joinToString("; "), session.verifyReimport(reimport).isEmpty())

        val again = reimport.saves.getValue(path)
        assertEquals(newGp, again.gp)
        assertEquals(newGp, Pes13Format.readU32(Pes13Crypt.decrypt(exportedDir.resolve(path).readBytes()), Pes13Format.GP_OFFSET))
        assertEquals(Pes13Kind.of(again.plain[Pes13Format.TYPE_OFFSET].toInt() and 0xFF), again.kind)
        assertEquals(original.kind, again.kind)
        assertTrue(Pes13Crypt.crcsValid(again.plain))
        assertTrue(Pes13Crypt.bodyCrc32Valid(again.plain))

        // Only the GP word and the integrity fields may change in the edited save.
        val allowed = original.allowedRanges(session.editsFor(path))
        val changed = original.plain.indices.filter { original.plain[it] != again.plain[it] }
        assertTrue("changed ${changed.map { "0x%X".format(it) }}", changed.all { i -> allowed.any { i in it } })
        assertTrue(changed.any { it in Pes13Format.GP_OFFSET until Pes13Format.GP_OFFSET + 4 })

        // Every other save, EDIT/OPTION and settings.dat keep their exact hashes.
        for ((other, bytes) in layout.originals) {
            if (other == path) continue
            assertEquals(other, Hashing.sha256(bytes), Hashing.sha256(working.getValue(other)))
        }
        // The user's original folder on disk is untouched.
        assertTrue(diskBefore.contentEquals(File(File(requireRoot(), "KONAMI"), path).readBytes()))
    }

    @Test
    fun `real PES 2013 Master League GP edit survives save export and re-import`() {
        runPes13Gp("ML01.bin", 123_456L)
    }

    @Test
    fun `real PES 2013 Become a Legend GP edit survives save export and re-import`() {
        runPes13Gp("BL01.bin", 654_321L)
    }

    @Test
    fun `real PES 2013 second ML and BAL careers edit independently`() {
        runPes13Gp("ML02.bin", 222_222L)
        runPes13Gp("BL02.bin", 333_333L)
        val layout = pes13Layout()
        val session = Pes13Session(layout)
        val mlA = "$saveDir/ML01.bin"
        val mlB = "$saveDir/ML02.bin"
        val blA = "$saveDir/BL01.bin"
        val blB = "$saveDir/BL02.bin"
        assertNull(session.applyBatch(
            emptyList(), emptyList(),
            listOf(
                com.typhon.peseditor.pes13.Pes13GpOp(mlA, 11_111L),
                com.typhon.peseditor.pes13.Pes13GpOp(blB, 22_222L)
            )
        ))
        val working = session.workingFiles()
        assertTrue(working.getValue(mlB).contentEquals(layout.originals.getValue(mlB)))
        assertTrue(working.getValue(blA).contentEquals(layout.originals.getValue(blA)))
        val again = Pes13Detect.detect(working.map { Pes13TreeFile(it.key, it.value) }, "KONAMI")
        assertEquals(11_111L, again.saves.getValue(mlA).gp)
        assertEquals(22_222L, again.saves.getValue(blB).gp)
        assertEquals(300L, again.saves.getValue(mlB).gp)
        assertEquals(100L, again.saves.getValue(blA).gp)
    }

    private fun pes13State(root: File): Pes13State = Pes13State(
        scope = CoroutineScope(Dispatchers.Unconfined),
        backupRoot = File(root, "backups"),
        currencyStorage = MemoryCurrencyStorage(),
        sessions = Pes13SessionStore(root, File(root, "backups")),
        ioDispatcher = Dispatchers.Unconfined
    )

    private fun awaitPes13(state: Pes13State) {
        val deadline = System.currentTimeMillis() + 30_000
        while (state.busy != null && System.currentTimeMillis() < deadline) Thread.sleep(5)
        assertNull("busy was still ${state.busy}", state.busy)
    }

    private fun runPes13Ui(career: String, newGp: Long) {
        val work = Files.createTempDirectory("typhon-p13-ui").toFile()
        val state = pes13State(work)
        state.importLocalFolder(File(requireRoot(), "KONAMI"))
        awaitPes13(state)
        assertNull("import failed: ${state.lastError}", state.lastError)
        val path = "$saveDir/$career"
        val layout = state.layout!!
        val before = layout.saves.getValue(path).gp!!
        state.setActive(path)
        state.setSelected(path, true)
        state.draftGp(newGp.toString())
        awaitPes13(state)
        state.saveChanges()
        awaitPes13(state)
        assertNull("save failed: ${state.lastError}", state.lastError)
        assertTrue(state.session!!.isGpEdited(path))
        assertEquals(newGp, state.activeGp)
        assertEquals(newGp, Pes13Save.parse(Pes13Crypt.decrypt(state.session!!.workingFiles().getValue(path)), career).gp)

        // Export to a real folder, verify and re-import.
        val out = Files.createTempDirectory("typhon-p13-ui-out").toFile()
        val writer = LocalFolder(out, "Download")
        val reader = object : Pes13FolderReader {
            override val label: String = "Download"
            override fun readAll(subPath: String): List<Pes13TreeFile> = LocalFolder(out, "Download").readAll(subPath)
        }
        state.exportFolder(writer, reader)
        awaitPes13(state)
        assertNull("export failed: ${state.lastError}", state.lastError)
        assertTrue(state.exportResult!!.issues.joinToString("; "), state.exportResult!!.ok)
        assertTrue(state.reimportIssues.isEmpty())
        // exportFolder writes under the imported folder label "KONAMI".
        val exported = LocalFolder(out, "Download").readAll().map {
            Pes13TreeFile(it.path.removePrefix("KONAMI/"), it.bytes)
        }
        val reimported = Pes13Detect.detect(exported, "Download")
        assertEquals(newGp, reimported.saves.getValue(path).gp)
        assertEquals(Pes13Kind.MASTER_LEAGUE.takeIf { career.startsWith("ML") } ?: Pes13Kind.BECOME_A_LEGEND, reimported.saves.getValue(path).kind)
        assertEquals(before, layout.saves.getValue(path).gp)
        assertEquals(before, Pes13Detect.detect(LocalFolder(File(requireRoot(), "KONAMI"), "KONAMI").readAll(), "KONAMI")
            .saves.getValue(path).gp)
    }

    @Test
    fun `real PES 2013 UI state path saves GP for Master League and Become a Legend`() {
        runPes13Ui("ML01.bin", 444_444L)
        runPes13Ui("BL01.bin", 555_555L)
    }

    // ------------------------------------------------------------ PES 2017/2018

    private class MemoryThemes : ThemeStorage {
        private val values = HashMap<String, String>()
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String) {
            values[key] = value
        }
    }

    private fun openNative(game: PesGame, file: File): BudgetState {
        val dir = Files.createTempDirectory("typhon-native-${game.name}").toFile()
        val state = BudgetState(
            store = null,
            scope = CoroutineScope(Dispatchers.Unconfined),
            themeStorage = MemoryThemes(),
            currencyStorage = MemoryCurrencyStorage(),
            snapshots = SnapshotStore(dir),
            sessions = SessionStore(dir),
            exporter = null,
            availableBytes = { Long.MAX_VALUE }
        )
        state.switchGame(game)
        state.openFile(file)
        awaitBudget { state.isLoaded || state.lastError != null }
        awaitBudget { state.busy == null }
        assertNull("open failed: ${state.lastError}", state.lastError)
        assertTrue(state.isLoaded)
        return state
    }

    private fun awaitBudget(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 60_000
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue("timed out", condition())
    }

    private fun saveBudget(state: BudgetState) {
        state.saveChanges()
        awaitBudget {
            state.busy == null &&
                (state.lastError != null || state.modified || state.banner?.contains("Changes applied") == true)
        }
        assertNull("save failed: ${state.lastError}", state.lastError)
    }

    private fun verifyNativeExport(state: BudgetState, cs: com.typhon.peseditor.ui.CareerState, expected: MlBudget.Values) {
        state.clearError()
        state.exportToDownloads()
        awaitBudget { state.busy == null && (state.pendingExport != null || state.lastError != null) }
        assertNull("export failed: ${state.lastError}", state.lastError)
        val pending = state.pendingExport!!
        assertNull("ZIP verification failed", ExportArchiveBuilder.verify(pending.file.bytes, pending.expected))
        val outcome = SaveImporter.import(pending.file.bytes, "export.zip") as ImportOutcome.Native
        val pkg = outcome.backup.packageFor(cs.pkg.dataPath)!!
        assertEquals(cs.game, pkg.save.header.pesGame)
        assertEquals(expected, MlBudget.forGame(cs.game).read(pkg.bytes))
        val fmt = MlBudget.forGame(cs.game)
        val ranges = listOfNotNull(
            fmt.transferOffset until fmt.transferOffset + 4,
            fmt.salaryOffset?.let { it until it + 4 }
        )
        val changed = cs.pkg.bytes.indices.filter { cs.pkg.bytes[it] != pkg.bytes[it] }
        assertTrue("changed outside budget fields: ${changed.filter { i -> ranges.none { i in it } }}",
            changed.all { i -> ranges.any { i in it } })
    }

    private fun runNativeBudget(game: PesGame, archive: File) {
        val backupArchive = archive.readBytes().copyOf()
        val state = openNative(game, archive)
        assertTrue("expected several careers", state.careers.size >= 2)
        val mlCareers = state.careers.filter { it.isMasterLeague }
        assertTrue("no Master League career in ${archive.name}", mlCareers.isNotEmpty())
        val cs = mlCareers.first()
        val start = cs.originalValues
        assertNotNull("budget not read for ${cs.id}", start)

        // Transfer only, independent Apply.
        val transferBefore = start!!.transfer
        val salaryCapBefore = start.salaryCap
        val newTransfer = transferBefore + 5_000_000L
        state.setActiveCareer(cs.id)
        state.transferDraft = state.shown(newTransfer).toString()
        saveBudget(state)
        assertTrue(cs.applied)
        assertEquals(MlBudget.Values(newTransfer, salaryCapBefore), cs.appliedValues)
        assertEquals(newTransfer, MlBudget.forGame(game).read(cs.working!!)!!.transfer)
        assertEquals(salaryCapBefore, MlBudget.forGame(game).read(cs.working!!)!!.salaryCap)
        verifyNativeExport(state, cs, MlBudget.Values(newTransfer, salaryCapBefore))

        // Salary only, independent Apply, after a fresh import.
        val state2 = openNative(game, archive)
        val cs2 = state2.careers.first { it.isMasterLeague }
        val start2 = cs2.originalValues!!
        // The shown salary is the cap minus wages. Use a 20,000,000 wage bill and raise the
        // shown salary by 4,000,000; only the cap word may move by that amount.
        val wages = 20_000_000L
        val delta = 4_000_000L
        val currentShownUnits = start2.salaryCap - wages
        state2.setActiveCareer(cs2.id)
        state2.salaryCurrentDraft = state2.shown(currentShownUnits).toString()
        state2.salaryNewDraft = state2.shown(currentShownUnits + delta).toString()
        saveBudget(state2)
        assertTrue(cs2.applied)
        val after2 = MlBudget.forGame(game).read(cs2.working!!)!!
        assertEquals(start2.transfer, after2.transfer)
        assertEquals(start2.salaryCap + delta, after2.salaryCap)
        assertEquals(wages, MlBudget.forGame(game).wages(after2.salaryCap, currentShownUnits + delta))
        val fmt = MlBudget.forGame(game)
        val changed2 = cs2.pkg.bytes.indices.filter { cs2.pkg.bytes[it] != cs2.working!![it] }
        assertTrue(changed2.all { it in fmt.salaryOffset!! until fmt.salaryOffset!! + 4 })
        verifyNativeExport(state2, cs2, MlBudget.forGame(game).read(cs2.working!!)!!)

        // Both together, and undo/revert.
        val state3 = openNative(game, archive)
        val cs3 = state3.careers.first { it.isMasterLeague }
        val start3 = cs3.originalValues!!
        val originalPayload = cs3.pkg.bytes.copyOf()
        state3.setActiveCareer(cs3.id)
        state3.transferDraft = state3.shown(start3.transfer + 1_000_000L).toString()
        state3.salaryCurrentDraft = state3.shown(start3.salaryCap).toString()
        state3.salaryNewDraft = state3.shown(start3.salaryCap + 2_000_000L).toString()
        saveBudget(state3)
        val both = MlBudget.forGame(game).read(cs3.working!!)!!
        assertEquals(start3.transfer + 1_000_000L, both.transfer)
        assertEquals(start3.salaryCap + 2_000_000L, both.salaryCap)
        verifyNativeExport(state3, cs3, both)
        state3.revertCareer(cs3.id)
        awaitBudget { state3.busy == null }
        assertFalse(cs3.applied)
        assertNull("revert must clear the working copy", cs3.working)
        assertTrue("imported payload must stay immutable", cs3.pkg.bytes.contentEquals(originalPayload))
        // Original archive on disk is untouched.
        assertTrue(backupArchive.contentEquals(archive.readBytes()))
    }

    @Test
    fun `real PES 2017 budget edit transfer salary both and export re-import`() {
        val archive = File(requireRoot(), "Pes 2017.zip")
        assumeTrue("Pes 2017.zip is not present", archive.isFile)
        // Raw read-confirmation of both ML saves.
        val outcome = SaveImporter.import(archive.readBytes(), archive.name) as ImportOutcome.Native
        val mls = outcome.backup.packages.filter { it.saveType == com.typhon.peseditor.save.NativeSaveType.MASTER_LEAGUE && !it.backupCopy }
        assertEquals(2, mls.size)
        assertNotNull(MlBudget.PES2017.read(mls[0].bytes))
        assertNotNull(MlBudget.PES2017.read(mls[1].bytes))
        assertNull(MlBudget.PES2018.read(mls[0].bytes))
        runNativeBudget(PesGame.PES2017, archive)
    }

    @Test
    fun `real PES 2018 budget edit transfer salary both and export re-import`() {
        val archive = File(requireRoot(), "Pes 2018.zip")
        assumeTrue("Pes 2018.zip is not present", archive.isFile)
        val outcome = SaveImporter.import(archive.readBytes(), archive.name) as ImportOutcome.Native
        val mls = outcome.backup.packages.filter { it.saveType == com.typhon.peseditor.save.NativeSaveType.MASTER_LEAGUE && !it.backupCopy }
        assertEquals(2, mls.size)
        assertNotNull(MlBudget.PES2018.read(mls[0].bytes))
        assertNotNull(MlBudget.PES2018.read(mls[1].bytes))
        assertNull(MlBudget.PES2017.read(mls[0].bytes))
        runNativeBudget(PesGame.PES2018, archive)
    }
}
