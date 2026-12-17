package com.typhon.peseditor

import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.PesGame
import com.typhon.peseditor.save.SaveImporter
import com.typhon.peseditor.save.SessionStore
import com.typhon.peseditor.save.SnapshotStore
import com.typhon.peseditor.ui.BudgetState
import com.typhon.peseditor.ui.MemoryCurrencyStorage
import com.typhon.peseditor.ui.ThemeStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * A save archive with 20 Master League and 20 Become a Legend files (40 payloads).
 *
 * The archive is written to disk one entry at a time and never expanded as a whole into the
 * heap. Import, rebuild, export verification, re-import, the career list and Save Changes must
 * all work and the retained heap must stay well under the 256 MB phone limit.
 */
class ManySaveFilesTest {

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

    private fun payloadOf(zip: ByteArray, prefix: String): ByteArray {
        ZipInputStream(zip.inputStream()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                if (!entry.isDirectory && entry.name.endsWith("data.bin") && entry.name.contains(prefix)) {
                    return input.readBytes()
                }
                input.closeEntry()
            }
        }
        throw AssertionError("no data.bin under $prefix")
    }

    private fun heapUsed(): Long {
        System.gc()
        Thread.sleep(80)
        System.gc()
        Thread.sleep(80)
        val runtime = Runtime.getRuntime()
        return runtime.totalMemory() - runtime.freeMemory()
    }

    /** Writes the 40-file archive to disk, one entry at a time. */
    private fun buildArchive(): File {
        val root = kotlin.io.path.createTempDirectory("typhon-many").toFile()
        val mlPayload = payloadOf(resource("/pes17/ml-s1.zip"), "ML00000000")
        val blPayload = payloadOf(resource("/pes17/bal-f1.zip"), "BL00000000")
        val archiveFile = File(root, "many.zip")
        ZipOutputStream(BufferedOutputStream(FileOutputStream(archiveFile))).use { zip ->
            for (i in 0 until 20) {
                zip.putNextEntry(ZipEntry("saves/ML%08d/data.bin".format(i)))
                zip.write(mlPayload)
                zip.closeEntry()
            }
            for (i in 0 until 20) {
                zip.putNextEntry(ZipEntry("saves/BL%08d/data.bin".format(i)))
                zip.write(blPayload)
                zip.closeEntry()
            }
        }
        return archiveFile
    }

    /** Direct import, edit, rebuild, verify and re-import. Its large locals die on return. */
    private fun directRoundTrip(archiveFile: File) {
        val zipBytes = archiveFile.readBytes()
        val outcome = SaveImporter.import(zipBytes, "many.zip")
        assertTrue("40-file archive must import as native", outcome is ImportOutcome.Native)
        val backup = (outcome as ImportOutcome.Native).backup
        assertEquals(40, backup.packages.size)
        assertEquals(20, backup.packages.count { it.saveType == NativeSaveType.MASTER_LEAGUE })
        assertEquals(20, backup.packages.count { it.saveType == NativeSaveType.BECOME_A_LEGEND })
        assertEquals(40, backup.entries.size)
        val afterImport = heapUsed()
        assertTrue(
            "import kept ${afterImport / (1024 * 1024)} MB heap",
            afterImport < 256L * 1024 * 1024
        )

        val target = backup.packages.first { it.saveType == NativeSaveType.MASTER_LEAGUE }
        val edited = target.bytes.copyOf()
        val before = MlBudget.PES2017.read(edited)!!
        val wanted = before.transfer + 5_000_000L
        assertTrue(MlBudget.PES2017.write(edited, wanted, before.salaryCap))
        val exported = backup.rebuild(mapOf(target.dataPath to edited))
        assertEquals(40, backup.packages.size)
        assertNull("export verification failed", backup.verifyArchive(exported, mapOf(target.dataPath to edited)))
        assertTrue(
            "40-file backup verified with ${heapUsed() / (1024 * 1024)} MB heap",
            heapUsed() < 256L * 1024 * 1024
        )

        val again = (SaveImporter.import(exported, "export.zip") as ImportOutcome.Native).backup
        assertEquals(40, again.packages.size)
        assertEquals(20, again.packages.count { it.saveType == NativeSaveType.MASTER_LEAGUE })
        assertEquals(20, again.packages.count { it.saveType == NativeSaveType.BECOME_A_LEGEND })
        val rebuilt = again.packageFor(target.dataPath)!!.bytes
        assertEquals(wanted, MlBudget.PES2017.read(rebuilt)!!.transfer)
        val untouched = again.packages.first {
            it.dataPath != target.dataPath && it.saveType == NativeSaveType.MASTER_LEAGUE
        }
        val untouchedBefore = backup.packageFor(untouched.dataPath)!!.bytes
        assertTrue("an untouched ML file changed", untouchedBefore.contentEquals(untouched.bytes))
        assertTrue(
            "re-import kept ${heapUsed() / (1024 * 1024)} MB heap",
            heapUsed() < 256L * 1024 * 1024
        )
    }

    @Test
    fun `20 ML and 20 BL files import, edit, export, verify and re-import under 256 MB`() {
        val archiveFile = buildArchive()
        // The archive builder holds two template payloads and the compressed ZIP; drop them.
        directRoundTrip(archiveFile)

        val stateRoot = File(archiveFile.parentFile, "state")
        val state = BudgetState(
            store = null,
            scope = CoroutineScope(Dispatchers.Unconfined),
            themeStorage = MemoryThemes(),
            currencyStorage = MemoryCurrencyStorage(),
            snapshots = SnapshotStore(stateRoot),
            sessions = SessionStore(stateRoot),
            exporter = null,
            availableBytes = { Long.MAX_VALUE }
        )
        state.switchGame(PesGame.PES2017)
        state.openFile(archiveFile)
        val deadline = System.currentTimeMillis() + 60_000
        while (!state.isLoaded && state.lastError == null && System.currentTimeMillis() < deadline) Thread.sleep(10)
        while (state.busy != null && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertNull("open many-file archive failed: ${state.lastError}", state.lastError)
        assertEquals(40, state.careers.size)
        assertEquals(20, state.careers.count { it.isMasterLeague })
        assertEquals(20, state.careers.count { !it.isMasterLeague })

        val career = state.careers.first { it.isMasterLeague }
        state.setActiveCareer(career.id)
        val start = career.originalValues!!
        val newTransfer = start.transfer + 5_000_000L
        state.transferDraft = state.shown(newTransfer).toString()
        state.saveChanges()
        val saveDeadline = System.currentTimeMillis() + 60_000
        while (state.busy != null && System.currentTimeMillis() < saveDeadline) Thread.sleep(10)
        while (!career.applied && state.lastError == null && System.currentTimeMillis() < saveDeadline) Thread.sleep(10)
        assertNull("Save Changes failed: ${state.lastError}", state.lastError)
        assertTrue(career.applied)
        assertEquals(MlBudget.Values(newTransfer, start.salaryCap), career.appliedValues)

        state.exportToDownloads()
        val exportDeadline = System.currentTimeMillis() + 120_000
        while (state.busy != null && System.currentTimeMillis() < exportDeadline) Thread.sleep(10)
        while (state.pendingExport == null && state.lastError == null && System.currentTimeMillis() < exportDeadline) Thread.sleep(10)
        assertNull("export failed: ${state.lastError}", state.lastError)
        assertNotNull("export did not produce a ZIP", state.pendingExport)
        val stateHeap = heapUsed()
        assertTrue(
            "state export kept ${stateHeap / (1024 * 1024)} MB heap",
            stateHeap < 256L * 1024 * 1024
        )
    }
}
