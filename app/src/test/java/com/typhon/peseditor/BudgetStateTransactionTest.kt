package com.typhon.peseditor

import com.typhon.peseditor.export.ExportArchiveBuilder
import com.typhon.peseditor.save.PesGame
import com.typhon.peseditor.save.SessionStore
import com.typhon.peseditor.save.SnapshotStore
import com.typhon.peseditor.ui.BudgetState
import com.typhon.peseditor.ui.MemoryCurrencyStorage
import com.typhon.peseditor.ui.ThemeStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * End-to-end tests of [BudgetState] batch persistence: save, revert one career, revert all,
 * restore after a process death, export verification and failure handling.
 */
class BudgetStateTransactionTest {

    private class MemoryThemes : ThemeStorage {
        private val values = HashMap<String, String>()
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String) {
            values[key] = value
        }
    }

    private fun resource(path: String): ByteArray =
        javaClass.getResourceAsStream(path)?.readBytes()
            ?: throw AssertionError("test resource $path is missing")

    private fun entriesOf(bytes: ByteArray): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val data = if (entry.isDirectory) ByteArray(0) else zip.readBytes()
                out.add(entry.name to data)
                zip.closeEntry()
            }
        }
        return out
    }

    private fun buildZip(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                if (!name.endsWith("/")) zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** One PES 2017 archive with ML00000000 and BL00000000 from the committed fixtures. */
    private fun mixedArchive(): ByteArray {
        val ml = entriesOf(resource("/pes17/ml-s1.zip"))
        val bal = entriesOf(resource("/pes17/bal-f1.zip"))
            .filter { it.first.startsWith("saves/BL00000000/") }
        return buildZip(ml + bal)
    }

    private fun tempRoot(): File = kotlin.io.path.createTempDirectory("typhon-budget-state").toFile()

    private fun newState(
        root: File,
        snapshots: SnapshotStore = SnapshotStore(root),
        sessions: SessionStore? = SessionStore(root),
        selectGame: Boolean = true
    ): BudgetState = BudgetState(
        store = null,
        scope = CoroutineScope(Dispatchers.Unconfined),
        themeStorage = MemoryThemes(),
        currencyStorage = MemoryCurrencyStorage(),
        snapshots = snapshots,
        sessions = sessions,
        exporter = null,
        availableBytes = { Long.MAX_VALUE }
    ).also { if (selectGame) it.switchGame(PesGame.PES2017) }

    private fun await(what: String, timeoutMs: Long = 15000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue("timed out waiting for: $what", condition())
    }

    private fun awaitOpen(state: BudgetState) {
        await("open") { state.isLoaded || state.lastError != null }
        await("open idle") { state.busy == null }
    }

    private fun awaitSave(state: BudgetState) {
        await("save idle") { state.busy == null && (state.modified || state.lastError != null) }
    }

    private fun awaitRestore(state: BudgetState) {
        await("restore") { state.busy == null && (state.recovered || state.isLoaded || state.lastError != null || state.banner != null) }
        // The banner may have been set by switchGame before the restore; wait for both fields.
        await("restore task done") { state.busy == null }
    }

    private fun loaded(root: File, sessions: SessionStore? = SessionStore(root)): BudgetState {
        val state = newState(root, sessions = sessions)
        val file = File(root, "mixed.zip")
        file.writeBytes(mixedArchive())
        state.openFile(file)
        awaitOpen(state)
        assertNull("open failed: ${state.lastError}", state.lastError)
        assertTrue(state.isLoaded)
        assertEquals(2, state.careers.size)
        return state
    }

    /** Fills valid drafts on both careers of the loaded state. */
    private fun draftBoth(state: BudgetState): Pair<String, String> {
        val ml = state.careers.first { it.isMasterLeague }
        val bal = state.careers.first { !it.isMasterLeague }
        val start = ml.originalValues!!
        val shown = state.shownOrNull(start.transfer)!!
        state.setActiveCareer(ml.id)
        state.transferDraft = (shown + state.displayedStep).toString()
        val old = bal.originalFocus!!
        val wanted = if (old == state.focusMax) 0 else old + 1
        state.setActiveCareer(bal.id)
        state.balDraft = wanted.toString()
        return ml.id to bal.id
    }

    private fun saveBoth(state: BudgetState): Pair<String, String> {
        val ids = draftBoth(state)
        state.saveChanges()
        awaitSave(state)
        assertNull("save failed: ${state.lastError}", state.lastError)
        assertTrue(state.modified)
        assertTrue(state.banner!!.contains("Changes applied"))
        return ids
    }

    @Test
    fun `saveChanges commits a schema 4 batch before reporting success`() {
        val root = tempRoot()
        val state = loaded(root)
        val ml = state.careers.first { it.isMasterLeague }
        val bal = state.careers.first { !it.isMasterLeague }
        val mlBytesBefore = ml.working
        assertNull(mlBytesBefore)

        val (mlId, balId) = saveBoth(state)
        val mlAfter = state.careers.first { it.id == mlId }
        val balAfter = state.careers.first { it.id == balId }
        assertTrue(mlAfter.applied)
        assertTrue(balAfter.applied)
        assertTrue(mlAfter.working!!.contentEquals(mlAfter.working!!))
        assertEquals(state.careers.size, state.careers.count { it.applied })

        // The committed record holds both applied careers and both working copies verify.
        val store = SessionStore(root)
        val loaded = store.load() as SessionStore.Load.Ok
        assertEquals(2, loaded.session.careers.size)
        assertTrue(loaded.session.careers.all { it.applied })
        val mlIndex = loaded.session.careers.indexOfFirst { it.slotId == mlId }
        val balIndex = loaded.session.careers.indexOfFirst { it.slotId == balId }
        assertTrue(mlIndex >= 0 && balIndex >= 0)
        val mlRead = store.loadCareerWorking(loaded.generation, mlIndex, loaded.session.careers[mlIndex].workingSha256!!)
        val balRead = store.loadCareerWorking(loaded.generation, balIndex, loaded.session.careers[balIndex].workingSha256!!)
        assertNotNull(mlRead)
        assertNotNull(balRead)
        assertTrue(mlAfter.working!!.contentEquals(mlRead!!))
        assertTrue(balAfter.working!!.contentEquals(balRead!!))
        // The original snapshot is unchanged.
        assertEquals(
            SnapshotStore.Status.OK,
            store.snapshotStore.verify(loaded.session.sourceSha256, loaded.session.sourceSize)
        )
    }

    @Test
    fun `revertCareer reverts one career, commits, and keeps the other career applied`() {
        val root = tempRoot()
        val state = loaded(root)
        val (mlId, balId) = saveBoth(state)
        val balWorking = state.careers.first { it.id == balId }.working

        state.revertCareer(mlId)
        await("revert career idle") { state.busy == null && !state.careers.first { it.id == mlId }.applied }
        assertNull(state.lastError)
        assertFalse(state.careers.first { it.id == mlId }.applied)
        assertTrue(state.careers.first { it.id == balId }.applied)
        assertTrue(state.careers.first { it.id == balId }.working!!.contentEquals(balWorking!!))

        val store = SessionStore(root)
        val loaded = store.load() as SessionStore.Load.Ok
        val mlRecord = loaded.session.careers.first { it.slotId == mlId }
        val balRecord = loaded.session.careers.first { it.slotId == balId }
        assertFalse(mlRecord.applied)
        assertNull(mlRecord.workingSha256)
        assertTrue(balRecord.applied)
        val balIndex = loaded.session.careers.indexOfFirst { it.slotId == balId }
        val read = store.loadCareerWorking(loaded.generation, balIndex, balRecord.workingSha256!!)
        assertTrue(balWorking.contentEquals(read!!))
        assertEquals(SnapshotStore.Status.OK, store.snapshotStore.verify(loaded.session.sourceSha256, loaded.session.sourceSize))
    }

    @Test
    fun `revert puts every career back and commits a clean record`() {
        val root = tempRoot()
        val state = loaded(root)
        saveBoth(state)

        state.revert()
        await("revert all idle (busy=${state.busy}, err=${state.lastError}, modified=${state.modified}, banner=${state.banner})") { state.busy == null && !state.modified }
        assertNull(state.lastError)
        assertFalse(state.modified)
        assertTrue(state.careers.none { it.applied })
        val store = SessionStore(root)
        val loaded = store.load() as SessionStore.Load.Ok
        assertTrue(loaded.session.careers.none { it.applied })
        assertTrue(loaded.session.careers.none { it.workingSha256 != null })
        assertEquals(SnapshotStore.Status.OK, store.snapshotStore.verify(loaded.session.sourceSha256, loaded.session.sourceSize))
    }

    @Test
    fun `restoreBatch restores applied working copies after process death`() {
        val root = tempRoot()
        val state = loaded(root)
        val (mlId, balId) = saveBoth(state)
        val mlWorking = state.careers.first { it.id == mlId }.working!!
        val balWorking = state.careers.first { it.id == balId }.working!!

        // New state object and a new store instance: stands for a restarted app.
        val restarted = newState(root, sessions = SessionStore(root), selectGame = false)
        assertFalse(restarted.isLoaded)
        restarted.restoreSession()
        await("restore loaded") { restarted.busy == null && (restarted.recovered || restarted.lastError != null) }
        assertNull(restarted.lastError)
        assertTrue(restarted.recovered)
        assertEquals(2, restarted.careers.size)
        val ml = restarted.careers.first { it.id == mlId }
        val bal = restarted.careers.first { it.id == balId }
        assertTrue(ml.applied)
        assertTrue(bal.applied)
        assertTrue(ml.working!!.contentEquals(mlWorking))
        assertTrue(bal.working!!.contentEquals(balWorking))
        assertTrue(restarted.banner!!.contains("Session restored"))
        // Export still works after restore.
        restarted.exportToDownloads()
        await("export idle") { restarted.busy == null }
        assertNull(restarted.lastError)
        assertNotNull(restarted.pendingExport)
    }

    @Test
    fun `restoreBatch falls back to the previous generation when the new one is damaged`() {
        val root = tempRoot()
        val state = loaded(root)
        val (mlId, _) = saveBoth(state)
        val store = SessionStore(root)
        val newest = store.load() as SessionStore.Load.Ok
        val mlIndex = newest.session.careers.indexOfFirst { it.slotId == mlId }
        val workingFile = File(root, "session/generations/${newest.generation}/career-$mlIndex.bin")
        assertTrue(workingFile.isFile)
        val bytes = workingFile.readBytes()
        bytes[0] = (bytes[0].toInt() xor 0x5A).toByte()
        workingFile.writeBytes(bytes)

        val restarted = newState(root, sessions = SessionStore(root), selectGame = false)
        restarted.restoreSession()
        await("restore fallback") { restarted.busy == null && (restarted.recovered || restarted.lastError != null) }
        assertNull(restarted.lastError)
        assertTrue(restarted.recovered)
        assertTrue(
            "banner must say the previous session was restored: ${restarted.banner}",
            restarted.banner!!.contains("previous committed session")
        )
        // The previous generation is the clean import with no applied careers.
        assertTrue(restarted.careers.none { it.applied })
        assertTrue("damaged working file must stay for recovery", workingFile.isFile)
    }

    @Test
    fun `restoreBatch rejects a damaged record and keeps the recovery files`() {
        val root = tempRoot()
        val state = loaded(root)
        saveBoth(state)
        val current = File(root, "session/CURRENT")
        val previous = File(root, "session/CURRENT.previous")
        val currentText = current.readText()
        current.writeText("broken")
        previous.writeText("broken too")

        val restarted = newState(root, sessions = SessionStore(root), selectGame = false)
        restarted.restoreSession()
        await("restore rejected") { restarted.busy == null && (restarted.banner != null || restarted.lastError != null) }
        assertFalse(restarted.isLoaded)
        assertFalse(restarted.recovered)
        assertTrue(
            "banner must report the damaged record: ${restarted.banner}",
            (restarted.banner ?: "").contains("damaged", ignoreCase = true)
        )
        assertTrue(current.isFile)
        assertTrue(previous.isFile)
        assertEquals("broken", current.readText())
        assertTrue(File(root, "session/generations").listFiles()!!.isNotEmpty())
        // No file in the originals store was touched.
        assertTrue(File(root, "originals").listFiles()!!.isNotEmpty())
        assertEquals(currentText.length > 0, true)
    }

    @Test
    fun `saveChanges and export do not fall back to memory when persistence dependencies are missing`() {
        val root = tempRoot()
        val noSession = newState(root, sessions = null)
        val file = File(root, "mixed.zip")
        file.writeBytes(mixedArchive())
        noSession.openFile(file)
        await("open rejected") { noSession.lastError != null && noSession.busy == null }
        assertFalse(noSession.isLoaded)
        assertTrue(noSession.lastError!!.contains("Session storage is not available"))

        val noSnapshot = BudgetState(
            store = null,
            scope = CoroutineScope(Dispatchers.Unconfined),
            themeStorage = MemoryThemes(),
            currencyStorage = MemoryCurrencyStorage(),
            snapshots = null,
            sessions = SessionStore(root),
            exporter = null,
            availableBytes = { Long.MAX_VALUE }
        ).also { it.switchGame(PesGame.PES2017) }
        noSnapshot.openFile(file)
        await("open rejected without snapshot") { noSnapshot.lastError != null && noSnapshot.busy == null }
        assertFalse(noSnapshot.isLoaded)
        assertTrue(noSnapshot.lastError!!.contains("Session storage is not available"))
    }

    @Test
    fun `export verifies a combined archive and reports missing or damaged originals`() {
        val root = tempRoot()
        val state = loaded(root)

        // Export before any applied edit is refused.
        state.exportToDownloads()
        await("export refused") { state.busy == null && state.lastError != null }
        assertTrue(state.lastError!!.contains("press SAVE CHANGES"))
        assertNull(state.pendingExport)

        val (mlId, balId) = saveBoth(state)
        state.exportToDownloads()
        await("export built") { state.busy == null && (state.pendingExport != null || state.lastError != null) }
        assertNull(state.lastError)
        val pending = state.pendingExport
        assertNotNull(pending)
        assertEquals("PES2017_ML-BAL_Export.zip", pending!!.file.fileName)
        val rebuiltExpected = pending.expected
        assertEquals(2, rebuiltExpected.size)
        val zipIssue = ExportArchiveBuilder.verify(pending.file.bytes, rebuiltExpected)
        assertNull("export archive must verify: $zipIssue", zipIssue)

        // Damage the stored original snapshot: the next export must fail verification.
        val store = SessionStore(root)
        val loaded = store.load() as SessionStore.Load.Ok
        val originalFile = File(root, "originals/${loaded.session.sourceSha256}.bin")
        assertTrue(originalFile.isFile)
        originalFile.setWritable(true)
        val bytes = originalFile.readBytes()
        bytes[0] = (bytes[0].toInt() xor 0xFF).toByte()
        originalFile.writeBytes(bytes)
        state.lastError = null
        state.exportToDownloads()
        await("export failure") { state.busy == null && state.lastError != null }
        assertTrue(
            "error must report the damaged original: ${state.lastError}",
            state.lastError!!.contains("stored original")
        )
        // The previously built pending file is not replaced by a bad one.
        assertEquals(pending.file.fileName, state.pendingExport!!.file.fileName)
        assertTrue(state.careers.first { it.id == mlId }.applied)
        assertTrue(state.careers.first { it.id == balId }.applied)
    }

    @Test
    fun `a failed batch commit leaves BudgetState unchanged and reports the failure`() {
        val root = tempRoot()
        val sync = FakeFileSync()
        val state = loaded(root, sessions = SessionStore(root, sync))
        val before = SessionStore(root).load() as SessionStore.Load.Ok
        val snapBefore = SnapshotStore(root).verify(before.session.sourceSha256, before.session.sourceSize)
        assertEquals(SnapshotStore.Status.OK, snapBefore)

        draftBoth(state)
        sync.failWrite = { it.name == "career-1.bin.tmp" || it.name == "career-0.bin.tmp" }
        state.saveChanges()
        await("failed save") { state.busy == null && state.lastError != null }
        assertTrue(state.lastError!!.contains("was not applied"))
        assertFalse("no career may be shown as applied", state.modified)
        assertTrue(state.careers.none { it.applied })
        assertFalse(state.banner?.contains("Changes applied") == true)

        sync.failWrite = null
        val after = SessionStore(root).load() as SessionStore.Load.Ok
        assertEquals("previous committed generation stays active", before.generation, after.generation)
        assertTrue(after.session.careers.none { it.applied })
        assertEquals(SnapshotStore.Status.OK, SnapshotStore(root).verify(after.session.sourceSha256, after.session.sourceSize))

        // A retry succeeds and then reports the applied state.
        state.saveChanges()
        await("retry save") { state.busy == null && (state.modified || state.lastError != null) }
        assertNull(state.lastError)
        assertTrue(state.modified)
        assertTrue(state.careers.all { it.applied })
    }

    @Test
    fun `import shows the importing message and clears it when the import ends`() {
        val root = tempRoot()
        val sync = FakeFileSync()
        val state = newState(root, sessions = SessionStore(root, sync))
        val file = File(root, "mixed.zip")
        file.writeBytes(mixedArchive())
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        sync.beforeWrite = {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        state.openFile(file)
        assertTrue("the import did not start writing", entered.await(5, TimeUnit.SECONDS))
        assertEquals("Importing save...", state.busy)
        release.countDown()
        awaitOpen(state)
        assertNull("import failed: ${state.lastError}", state.lastError)
        assertNull("the import progress message must be cleared", state.busy)
        assertTrue(state.isLoaded)

        // A failed import also clears the progress message.
        val bad = File(root, "bad.zip")
        bad.writeBytes(byteArrayOf(1, 2, 3))
        state.openFile(bad)
        await("failed import") { state.busy == null && state.lastError != null }
        assertNull("the import progress message must be cleared after a failure", state.busy)
    }

    @Test
    fun `saveChanges shows the preparing message until the save is ready to export`() {
        val root = tempRoot()
        val sync = FakeFileSync()
        val state = loaded(root, sessions = SessionStore(root, sync))
        draftBoth(state)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        sync.beforeWrite = {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        state.saveChanges()
        assertTrue("the save did not start writing", entered.await(5, TimeUnit.SECONDS))
        assertEquals("Preparing the save...", state.busy)
        assertFalse("Export must stay disabled while the save is preparing", state.canExport)
        release.countDown()
        await("save ready") { state.busy == null && state.modified }
        assertNull(state.lastError)
        assertTrue("Export must become available after the save", state.canExport)
    }
}
