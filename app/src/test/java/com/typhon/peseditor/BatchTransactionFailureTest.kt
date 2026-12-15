package com.typhon.peseditor

import com.typhon.peseditor.core.Hashing
import com.typhon.peseditor.save.BalFocus
import com.typhon.peseditor.save.CareerSession
import com.typhon.peseditor.save.FileSyncEngine
import com.typhon.peseditor.save.MlBudget
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.NativePackage
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.PesGame
import com.typhon.peseditor.save.SaveException
import com.typhon.peseditor.save.SaveImporter
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.SessionStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Schema 4 batch transaction failure injection.
 *
 * Each test injects a failure at one exact file operation of [SessionStore.commitBatch] and
 * proves that an incomplete batch is never adopted and that the previous generation, the new
 * committed generation or the recovery files behave as required.
 */
class BatchTransactionFailureTest {

    private val mlId = "PES2017:MASTER_LEAGUE:ML00000000"
    private val balId = "PES2017:BECOME_A_LEGEND:BL00000000"

    private fun resource(path: String): ByteArray =
        javaClass.getResourceAsStream(path)?.readBytes()
            ?: throw AssertionError("test resource $path is missing")

    private fun open(bytes: ByteArray, name: String): NativeBackup {
        val outcome = SaveImporter.import(bytes, name)
        assertTrue("$name was not recognised", outcome is ImportOutcome.Native)
        return (outcome as ImportOutcome.Native).backup
    }

    private fun tempRoot(): File = kotlin.io.path.createTempDirectory("typhon-batch-fail").toFile()

    private fun realPackages(): Triple<NativePackage, NativePackage, PesGame> {
        val ml = open(resource("/pes17/ml-s1.zip"), "ml-s1.zip")
            .packages.first { it.saveType == NativeSaveType.MASTER_LEAGUE && !it.backupCopy }
        val bal = open(resource("/pes17/bal-f1.zip"), "bal-f1.zip")
            .packages.first { it.saveType == NativeSaveType.BECOME_A_LEGEND && !it.backupCopy }
        return Triple(ml, bal, PesGame.PES2017)
    }

    private fun session(
        snapshotId: String,
        sourceSize: Long,
        ml: NativePackage,
        bal: NativePackage,
        mlWorking: ByteArray?,
        balWorking: ByteArray?
    ): SessionStore.Session {
        val budget = MlBudget.PES2017
        val focus = BalFocus.PES2017
        val mlStart = budget.read(ml.bytes)!!
        val balStart = focus.read(bal.bytes)!!
        val mlValues = mlWorking?.let { budget.read(it)!! } ?: mlStart
        val balApplied = balWorking?.let { focus.read(it)!!.focusPoints }
        return SessionStore.Session(
            sourceSha256 = snapshotId,
            sourceSize = sourceSize,
            sourceName = "batch.zip",
            sourceUri = null,
            archive = true,
            packagePath = "",
            payloadSize = 0L,
            transfer = 0L,
            salaryCap = 0L,
            workingSha256 = null,
            applied = false,
            updatedAt = 42L,
            careers = listOf(
                CareerSession(
                    slotId = mlId,
                    game = "PES2017",
                    mode = "MASTER_LEAGUE",
                    packagePath = ml.dataPath,
                    payloadSize = (mlWorking ?: ml.bytes).size.toLong(),
                    originalTransfer = mlStart.transfer,
                    originalSalaryCap = mlStart.salaryCap,
                    selected = true,
                    applied = mlWorking != null,
                    transfer = mlValues.transfer,
                    salaryCap = mlValues.salaryCap,
                    workingSha256 = mlWorking?.let { Hashing.sha256(it) }
                ),
                CareerSession(
                    slotId = balId,
                    game = "PES2017",
                    mode = "BECOME_A_LEGEND",
                    packagePath = bal.dataPath,
                    payloadSize = (balWorking ?: bal.bytes).size.toLong(),
                    originalFocus = balStart.focusPoints,
                    selected = true,
                    applied = balWorking != null,
                    focusApplied = balApplied,
                    workingSha256 = balWorking?.let { Hashing.sha256(it) }
                )
            )
        )
    }

    private class Fixture(
        val root: File,
        val sync: FakeFileSync,
        val store: SessionStore,
        val original: ByteArray,
        val snapshotId: String,
        val ml: NativePackage,
        val bal: NativePackage,
        val mlOld: ByteArray,
        val balOld: ByteArray,
        val mlNew: ByteArray,
        val balNew: ByteArray,
        val baseGeneration: Long,
        val baseSession: SessionStore.Session
    ) {
        val mlNewTransfer: Long = MlBudget.PES2017.read(mlNew)!!.transfer
        val mlOldTransfer: Long = MlBudget.PES2017.read(mlOld)!!.transfer
        val balNewFocus: Int = BalFocus.PES2017.read(balNew)!!.focusPoints
        val balOldFocus: Int = BalFocus.PES2017.read(balOld)!!.focusPoints
    }

    private fun fixture(applyBase: Boolean = true): Fixture {
        val root = tempRoot()
        val sync = FakeFileSync()
        val store = SessionStore(root, sync)
        val original = ByteArray(4096) { (it % 251).toByte() }
        val snapshot = store.snapshotStore.save(original, "batch.zip")
        val (ml, bal, _) = realPackages()
        val budget = MlBudget.PES2017
        val focus = BalFocus.PES2017

        val mlStart = budget.read(ml.bytes)!!
        val balStart = focus.read(bal.bytes)!!
        val mlBase = ml.bytes.copyOf()
        assertTrue(budget.write(mlBase, mlStart.transfer + 1_000_000L, mlStart.salaryCap))
        val balBase = bal.bytes.copyOf()
        assertTrue(focus.write(balBase, if (balStart.focusPoints == 21) 11 else 21))

        val mlNew = ml.bytes.copyOf()
        assertTrue(budget.write(mlNew, mlStart.transfer + 2_500_000L, mlStart.salaryCap))
        val balNew = bal.bytes.copyOf()
        assertTrue(focus.write(balNew, if (balStart.focusPoints == 21) 5 else 21))

        val baseWorking = mapOf(mlId to mlBase, balId to balBase)
        val baseSession = session(snapshot.id, original.size.toLong(), ml, bal, mlBase, balBase)
        val baseGeneration: Long
        if (applyBase) {
            baseGeneration = store.nextGeneration()
            val outcome = store.commitBatch(baseGeneration, baseSession, baseWorking)
            assertTrue("base commit failed: $outcome", outcome is SessionStore.Outcome.Committed)
        } else {
            baseGeneration = 0L
        }
        return Fixture(
            root, sync, store, original, snapshot.id, ml, bal,
            mlBase, balBase, mlNew, balNew, baseGeneration, baseSession
        )
    }

    private fun attempt(f: Fixture, block: (Long) -> SessionStore.Session? = { null }): Long {
        val generation = f.store.nextGeneration()
        val s = session(
            f.snapshotId, f.original.size.toLong(), f.ml, f.bal, f.mlNew, f.balNew
        )
        assertThrows(SaveException::class.java) {
            f.store.commitBatch(
                generation,
                s,
                mapOf(mlId to f.mlNew, balId to f.balNew)
            )
        }
        return generation
    }

    private fun assertPreviousCommitIntact(f: Fixture) {
        val loaded = f.store.load()
        assertTrue("load was $loaded", loaded is SessionStore.Load.Ok)
        loaded as SessionStore.Load.Ok
        assertEquals("previous generation must stay authoritative", f.baseGeneration, loaded.generation)
        assertFalse(loaded.previousGeneration)
        val ml = loaded.session.careers.first { it.slotId == mlId }
        val bal = loaded.session.careers.first { it.slotId == balId }
        assertEquals(f.mlOldTransfer, ml.transfer)
        assertEquals(f.balOldFocus, bal.focusApplied)
        assertNotNull(f.store.loadCareerWorking(loaded.generation, 0, ml.workingSha256!!))
        assertNotNull(f.store.loadCareerWorking(loaded.generation, 1, bal.workingSha256!!))
        // Original snapshot hash is unchanged.
        assertEquals(SnapshotStoreStatus.OK, verifySnapshot(f))
    }

    private enum class SnapshotStoreStatus { OK, BAD }

    private fun verifySnapshot(f: Fixture): SnapshotStoreStatus {
        val onDisk = File(f.root, "originals/${f.snapshotId}.bin")
        if (!onDisk.isFile) return SnapshotStoreStatus.BAD
        val bytes = onDisk.readBytes()
        return if (bytes.contentEquals(f.original) && Hashing.sha256(bytes) == f.snapshotId) {
            SnapshotStoreStatus.OK
        } else {
            SnapshotStoreStatus.BAD
        }
    }

    @Test
    fun `failure writing the first career working file keeps the previous commit`() {
        val f = fixture()
        f.sync.failWrite = { it.name == "career-0.bin.tmp" }
        val generation = attempt(f)
        assertPreviousCommitIntact(f)
        assertFalse(
            "the first working file must not exist",
            File(f.root, "session/generations/$generation/career-0.bin").exists()
        )
    }

    @Test
    fun `failure writing a later career after an earlier file was written keeps the previous commit`() {
        val f = fixture()
        f.sync.failWrite = { it.name == "career-1.bin.tmp" }
        val generation = attempt(f)
        assertTrue(
            "career-0 was written before the failure",
            File(f.root, "session/generations/$generation/career-0.bin").isFile
        )
        assertFalse(File(f.root, "session/generations/$generation/career-1.bin").exists())
        assertPreviousCommitIntact(f)
    }

    @Test
    fun `failure replacing a later career working file keeps the previous commit`() {
        val f = fixture()
        f.sync.failReplace = { source, target ->
            target.name == "career-1.bin" && source.name == "career-1.bin.tmp"
        }
        val generation = attempt(f)
        assertTrue(File(f.root, "session/generations/$generation/career-0.bin").isFile)
        assertFalse(File(f.root, "session/generations/$generation/career-1.bin").exists())
        assertPreviousCommitIntact(f)
    }

    @Test
    fun `failure during generation directory sync keeps the previous commit`() {
        val f = fixture()
        val next = f.store.nextGeneration()
        f.sync.failSyncDirectory = { dir -> dir.name == next.toString() }
        val s = session(f.snapshotId, f.original.size.toLong(), f.ml, f.bal, f.mlNew, f.balNew)
        assertThrows(SaveException::class.java) {
            f.store.commitBatch(next, s, mapOf(mlId to f.mlNew, balId to f.balNew))
        }
        assertPreviousCommitIntact(f)
    }

    @Test
    fun `failure writing the temporary CURRENT record keeps the previous commit`() {
        val f = fixture()
        val next = f.store.nextGeneration()
        f.sync.failWrite = { it.name == "CURRENT.$next.tmp" }
        attempt(f)
        assertTrue(
            "both working files were written before the record failed",
            File(f.root, "session/generations/$next/career-0.bin").isFile &&
                File(f.root, "session/generations/$next/career-1.bin").isFile
        )
        assertPreviousCommitIntact(f)
    }

    @Test
    fun `failure replacing CURRENT keeps the previous commit in charge`() {
        val f = fixture()
        val next = f.store.nextGeneration()
        f.sync.failReplace = { source, target ->
            source.name == "CURRENT.$next.tmp" && target.name == "CURRENT"
        }
        attempt(f)
        assertTrue("CURRENT must still exist", File(f.root, "session/CURRENT").isFile)
        assertPreviousCommitIntact(f)
    }

    @Test
    fun `directory sync failure after CURRENT replacement is unconfirmed but loads the new generation`() {
        val f = fixture()
        f.sync.failSyncDirectory = { dir -> dir.name == "session" }
        val next = f.store.nextGeneration()
        val s = session(f.snapshotId, f.original.size.toLong(), f.ml, f.bal, f.mlNew, f.balNew)
        val outcome = f.store.commitBatch(next, s, mapOf(mlId to f.mlNew, balId to f.balNew))
        assertTrue("outcome was $outcome", outcome is SessionStore.Outcome.Unconfirmed)
        f.sync.failSyncDirectory = null

        val loaded = f.store.load() as SessionStore.Load.Ok
        assertEquals(next, loaded.generation)
        assertFalse(loaded.previousGeneration)
        assertEquals(f.mlNewTransfer, loaded.session.careers.first { it.slotId == mlId }.transfer)
        assertEquals(f.balNewFocus, loaded.session.careers.first { it.slotId == balId }.focusApplied)
        assertTrue("CURRENT.previous must be kept", File(f.root, "session/CURRENT.previous").isFile)
        assertTrue(
            "previous generation must be kept",
            File(f.root, "session/generations/${f.baseGeneration}/career-0.bin").isFile
        )
        val mlBytes = f.store.loadCareerWorking(loaded.generation, 0, loaded.session.careers[0].workingSha256!!)
        val balBytes = f.store.loadCareerWorking(loaded.generation, 1, loaded.session.careers[1].workingSha256!!)
        assertTrue(mlBytes!!.contentEquals(f.mlNew))
        assertTrue(balBytes!!.contentEquals(f.balNew))
        assertEquals(SnapshotStoreStatus.OK, verifySnapshot(f))
    }

    @Test
    fun `mixed ML and BAL batch failure after the earlier career was written keeps the previous commit`() {
        val f = fixture()
        f.sync.failReplace = { source, target ->
            target.name == "career-1.bin" && source.name == "career-1.bin.tmp"
        }
        val next = attempt(f)
        // career-0 is the ML working copy and was written; career-1 is BAL and failed.
        assertTrue(File(f.root, "session/generations/$next/career-0.bin").isFile)
        assertFalse(File(f.root, "session/generations/$next/career-1.bin").exists())
        assertPreviousCommitIntact(f)
    }

    @Test
    fun `process death before commit recovers the previous generation`() {
        val f = fixture()
        val next = f.store.nextGeneration()
        // Simulate process death before CURRENT is published: valid working files exist in the
        // new generation directory, but CURRENT still names the base generation.
        f.sync.failWrite = { it.name == "CURRENT.$next.tmp" }
        attempt(f)
        f.sync.failWrite = null

        // A new store instance on the same directory stands for a restarted process.
        val restarted = SessionStore(f.root)
        val loaded = restarted.load()
        assertTrue("load was $loaded", loaded is SessionStore.Load.Ok)
        loaded as SessionStore.Load.Ok
        assertEquals(f.baseGeneration, loaded.generation)
        assertFalse(loaded.previousGeneration)
        assertEquals(f.mlOldTransfer, loaded.session.careers.first { it.slotId == mlId }.transfer)
        assertEquals(SnapshotStoreStatus.OK, verifySnapshot(f))
    }

    @Test
    fun `process death immediately after commit recovers the new committed generation`() {
        val f = fixture()
        val next = f.store.nextGeneration()
        val s = session(f.snapshotId, f.original.size.toLong(), f.ml, f.bal, f.mlNew, f.balNew)
        val outcome = f.store.commitBatch(next, s, mapOf(mlId to f.mlNew, balId to f.balNew))
        assertTrue("outcome was $outcome", outcome is SessionStore.Outcome.Committed)

        val restarted = SessionStore(f.root)
        val loaded = restarted.load() as SessionStore.Load.Ok
        assertEquals(next, loaded.generation)
        assertFalse(loaded.previousGeneration)
        assertEquals(f.mlNewTransfer, loaded.session.careers.first { it.slotId == mlId }.transfer)
        assertEquals(f.balNewFocus, loaded.session.careers.first { it.slotId == balId }.focusApplied)
        val ml = restarted.loadCareerWorking(next, 0, loaded.session.careers[0].workingSha256!!)
        val bal = restarted.loadCareerWorking(next, 1, loaded.session.careers[1].workingSha256!!)
        assertTrue(ml!!.contentEquals(f.mlNew))
        assertTrue(bal!!.contentEquals(f.balNew))
        assertEquals(SnapshotStoreStatus.OK, verifySnapshot(f))
    }

    @Test
    fun `recovery uses the previous generation when the new committed generation is damaged`() {
        val f = fixture()
        val next = f.store.nextGeneration()
        val s = session(f.snapshotId, f.original.size.toLong(), f.ml, f.bal, f.mlNew, f.balNew)
        f.store.commitBatch(next, s, mapOf(mlId to f.mlNew, balId to f.balNew))

        // Damage one working copy of the newest generation.
        val damaged = File(f.root, "session/generations/$next/career-1.bin")
        val bytes = damaged.readBytes()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 0x5A).toByte()
        damaged.writeBytes(bytes)

        val loaded = f.store.load()
        assertTrue("load was $loaded", loaded is SessionStore.Load.Ok)
        loaded as SessionStore.Load.Ok
        assertEquals(f.baseGeneration, loaded.generation)
        assertTrue(loaded.previousGeneration)
        assertEquals(f.mlOldTransfer, loaded.session.careers.first { it.slotId == mlId }.transfer)
        assertEquals(f.balOldFocus, loaded.session.careers.first { it.slotId == balId }.focusApplied)
        assertTrue("damaged recovery file must be kept", damaged.isFile)
        assertEquals(SnapshotStoreStatus.OK, verifySnapshot(f))
    }

    @Test
    fun `recovery uses the new committed generation when it is valid`() {
        val f = fixture()
        val next = f.store.nextGeneration()
        val s = session(f.snapshotId, f.original.size.toLong(), f.ml, f.bal, f.mlNew, f.balNew)
        val outcome = f.store.commitBatch(next, s, mapOf(mlId to f.mlNew, balId to f.balNew)) as SessionStore.Outcome.Committed

        val loaded = f.store.load() as SessionStore.Load.Ok
        assertEquals(next, loaded.generation)
        assertFalse(loaded.previousGeneration)
        assertEquals(f.mlNewTransfer, loaded.session.careers.first { it.slotId == mlId }.transfer)
        assertEquals(f.balNewFocus, loaded.session.careers.first { it.slotId == balId }.focusApplied)
        val ml = f.store.loadCareerWorking(next, 0, loaded.session.careers[0].workingSha256!!)
        val bal = f.store.loadCareerWorking(next, 1, loaded.session.careers[1].workingSha256!!)
        assertTrue(ml!!.contentEquals(f.mlNew))
        assertTrue(bal!!.contentEquals(f.balNew))
        assertEquals(SnapshotStoreStatus.OK, verifySnapshot(f))
        // Only the current and previous generations remain after cleanup.
        val dirs = File(f.root, "session/generations").listFiles()!!.map { it.name.toLong() }.sorted()
        assertEquals(listOf(f.baseGeneration, next), dirs)
    }

    @Test
    fun `corrupt CURRENT and corrupt previous are rejected without deleting recovery data`() {
        val f = fixture()
        val next = f.store.nextGeneration()
        val s = session(f.snapshotId, f.original.size.toLong(), f.ml, f.bal, f.mlNew, f.balNew)
        f.store.commitBatch(next, s, mapOf(mlId to f.mlNew, balId to f.balNew))

        // Damage CURRENT, CURRENT.previous and one working copy of each generation.
        val current = File(f.root, "session/CURRENT")
        val previous = File(f.root, "session/CURRENT.previous")
        val currentText = current.readText()
        val previousText = previous.readText()
        current.writeText(currentText.dropLast(5))
        previous.writeText(previousText.dropLast(5))
        val genCurrent = File(f.root, "session/generations/$next/career-0.bin")
        val genPrevious = File(f.root, "session/generations/${f.baseGeneration}/career-0.bin")
        genCurrent.delete()
        genPrevious.delete()

        val loaded = f.store.load()
        assertTrue("load must be rejected, was $loaded", loaded is SessionStore.Load.Rejected)
        // Recovery files are still there, untouched by the rejected load.
        assertTrue(current.isFile)
        assertTrue(previous.isFile)
        assertTrue(File(f.root, "session/generations/$next").isDirectory)
        assertTrue(File(f.root, "session/generations/${f.baseGeneration}").isDirectory)
        assertEquals(currentText.dropLast(5), current.readText())
        assertEquals(previousText.dropLast(5), previous.readText())
        assertEquals(SnapshotStoreStatus.OK, verifySnapshot(f))

        // An ambiguous record that names a generation directory which does not exist is rejected.
        File(f.root, "session/generations/$next").deleteRecursively()
        assertTrue(f.store.load() is SessionStore.Load.Rejected)
        assertTrue("previous record kept", previous.isFile)
    }

    @Test
    fun `incomplete batch is never reported as applied by commitBatch`() {
        val f = fixture(applyBase = false)
        f.sync.failReplace = { source, target ->
            target.name == "career-1.bin" && source.name == "career-1.bin.tmp"
        }
        val generation = f.store.nextGeneration()
        val s = session(f.snapshotId, f.original.size.toLong(), f.ml, f.bal, f.mlNew, f.balNew)
        assertThrows(SaveException::class.java) {
            f.store.commitBatch(generation, s, mapOf(mlId to f.mlNew, balId to f.balNew))
        }
        assertTrue("no commit was made", f.store.load() is SessionStore.Load.Empty)
        assertFalse(File(f.root, "session/CURRENT").exists())
        assertTrue(File(f.root, "session/generations/$generation/career-0.bin").isFile)
    }
}
