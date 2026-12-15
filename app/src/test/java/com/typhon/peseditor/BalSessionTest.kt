package com.typhon.peseditor

import com.typhon.peseditor.core.Hashing
import com.typhon.peseditor.save.BalFocus
import com.typhon.peseditor.save.BalSession
import com.typhon.peseditor.save.ImportOutcome
import com.typhon.peseditor.save.NativeBackup
import com.typhon.peseditor.save.NativeSaveType
import com.typhon.peseditor.save.SaveException
import com.typhon.peseditor.save.SaveImporter
import com.typhon.peseditor.save.SessionStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Become a Legend session persistence, on the two real saves supplied for this work.
 *
 * Each test writes a session with one [SessionStore] and then reads it back with a second store
 * on the same directory. That second store is what a new process builds, so the tests cover a
 * process death without an emulator. They do not prove Android file-system or power-loss
 * behaviour, and the game was not used to load an exported save.
 */
class BalSessionTest {

    private fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream("/bal/$name")?.readBytes()
            ?: throw AssertionError("test resource /bal/$name is missing")

    private fun backup(name: String): NativeBackup {
        val outcome = SaveImporter.import(resource(name), name)
        assertTrue("$name was not recognised", outcome is ImportOutcome.Native)
        return (outcome as ImportOutcome.Native).backup
    }

    private fun legend(backup: NativeBackup) =
        backup.packages.firstOrNull {
            it.saveType == NativeSaveType.BECOME_A_LEGEND && !it.backupCopy
        } ?: throw AssertionError("no Become a Legend package")

    private fun temp(): File = kotlin.io.path.createTempDirectory("typhon-bal-session").toFile()

    /** A record for a Become a Legend package, as BudgetState writes it. */
    private fun session(
        snapshotId: String,
        archiveSize: Long,
        packagePath: String,
        original: Int?,
        applied: Int?,
        working: ByteArray?
    ) = SessionStore.Session(
        sourceSha256 = snapshotId,
        sourceSize = archiveSize,
        sourceName = "focus-0.zip",
        sourceUri = null,
        archive = true,
        packagePath = "",
        payloadSize = 0L,
        transfer = 0L,
        salaryCap = 0L,
        workingSha256 = null,
        applied = false,
        updatedAt = 1L,
        focusPackagePath = packagePath,
        focusOriginal = original,
        focusApplied = applied,
        focusPayloadSize = working?.size?.toLong() ?: 0L,
        focusWorkingSha256 = working?.let { Hashing.sha256(it) }
    )

    private fun edited(payload: ByteArray, value: Int): ByteArray =
        payload.copyOf().also { assertTrue(BalFocus.write(it, value)) }

    // ------------------------------------------------------- persistence of a session

    @Test
    fun `a Become a Legend session survives a new process`() {
        val dir = temp()
        val archive = resource("focus-0.zip")
        val pkg = legend(backup("focus-0.zip"))
        val original = BalFocus.read(pkg.bytes)!!.focusPoints
        assertEquals(0, original)
        val working = edited(pkg.bytes, 21)

        val before = SessionStore(dir)
        val snapshot = before.snapshotStore.save(archive, "focus-0.zip")
        val first = before.commit(
            before.nextGeneration(),
            session(snapshot.id, archive.size.toLong(), pkg.dataPath, original, 21, working),
            focusWorking = working
        )
        assertTrue("commit was $first", first is SessionStore.Outcome.Committed)

        // A new process builds a new store on the same directory.
        val after = SessionStore(dir)
        val loaded = after.load()
        assertTrue("load was $loaded", loaded is SessionStore.Load.Ok)
        loaded as SessionStore.Load.Ok
        assertEquals(original, loaded.session.focusOriginal)
        assertEquals(21, loaded.session.focusApplied)
        assertEquals(pkg.dataPath, loaded.session.focusPackagePath)
        assertEquals(pkg.bytes.size.toLong(), loaded.session.focusPayloadSize)
        val copy = after.loadFocusWorking(loaded.generation, loaded.session.focusWorkingSha256!!)
        assertNotNull("the stored focus copy must survive the restart", copy)
        assertArrayEquals(working, copy)
        assertEquals(21, BalFocus.read(copy!!)!!.focusPoints)
        // The record is written as schema 3.
        assertTrue(File(dir, "session/CURRENT").readText().contains("\"schema\":3"))
        // The Master League part of this record carries nothing.
        assertNull(loaded.session.workingSha256)
        assertFalse(loaded.session.applied)
    }

    @Test
    fun `the original draft and applied values are restored`() {
        val dir = temp()
        val archive = resource("focus-0.zip")
        val pkg = legend(backup("focus-0.zip"))
        val original = BalFocus.read(pkg.bytes)!!.focusPoints
        val working = edited(pkg.bytes, 6)

        val before = SessionStore(dir)
        val snapshot = before.snapshotStore.save(archive, "focus-0.zip")
        before.commit(
            before.nextGeneration(),
            session(snapshot.id, archive.size.toLong(), pkg.dataPath, original, 6, working),
            focusWorking = working
        )

        val after = SessionStore(dir)
        val loaded = after.load() as SessionStore.Load.Ok
        val stored = after.loadFocusWorking(loaded.generation, loaded.session.focusWorkingSha256!!)
        val restored = BalSession.restore(
            original = loaded.session.focusOriginal,
            applied = loaded.session.focusApplied,
            workingSha256 = loaded.session.focusWorkingSha256,
            storedWorking = stored
        )
        assertNull(restored.warning)
        assertEquals(0, restored.original)
        assertEquals(6, restored.applied)
        // The screen shows the imported value, the applied value and this draft.
        assertEquals("6", (restored.applied ?: restored.original).toString())
        assertArrayEquals(working, restored.working)
    }

    @Test
    fun `the restored working copy keeps the exact edited value and every other byte`() {
        val dir = temp()
        val archive = resource("focus-0.zip")
        val pkg = legend(backup("focus-0.zip"))
        val original = BalFocus.read(pkg.bytes)!!.focusPoints
        val working = edited(pkg.bytes, 9)

        val before = SessionStore(dir)
        val snapshot = before.snapshotStore.save(archive, "focus-0.zip")
        before.commit(
            before.nextGeneration(),
            session(snapshot.id, archive.size.toLong(), pkg.dataPath, original, 9, working),
            focusWorking = working
        )

        val after = SessionStore(dir)
        val loaded = after.load() as SessionStore.Load.Ok
        val copy = after.loadFocusWorking(loaded.generation, loaded.session.focusWorkingSha256!!)!!
        // The focus byte differs, and the pool byte with it because 9 left plus 21 spent needs 30.
        val changed = pkg.bytes.indices.filter { pkg.bytes[it] != copy[it] }
        assertEquals(listOf(BalFocus.OFFSET, BalFocus.TOTAL_OFFSET), changed)
        assertEquals(9, BalFocus.read(copy)!!.focusPoints)
        // The restored copy still rebuilds a valid archive that re-imports with the same value.
        val rebuilt = (SaveImporter.import(
            backup("focus-0.zip").rebuild(mapOf(pkg.dataPath to copy)),
            "export.zip"
        ) as ImportOutcome.Native).backup.packageFor(pkg.dataPath)!!
        assertEquals(9, BalFocus.read(rebuilt.bytes)!!.focusPoints)
        assertArrayEquals(copy, rebuilt.bytes)
    }

    // ------------------------------------------------------- undo and revert after restore

    @Test
    fun `undo after restoration returns to the applied value`() {
        val dir = temp()
        val archive = resource("focus-21.zip")
        val pkg = legend(backup("focus-21.zip"))
        val original = BalFocus.read(pkg.bytes)!!.focusPoints
        assertEquals(21, original)
        val working = edited(pkg.bytes, 4)

        val before = SessionStore(dir)
        val snapshot = before.snapshotStore.save(archive, "focus-21.zip")
        before.commit(
            before.nextGeneration(),
            session(snapshot.id, archive.size.toLong(), pkg.dataPath, original, 4, working),
            focusWorking = working
        )

        val after = SessionStore(dir)
        val loaded = after.load() as SessionStore.Load.Ok
        val restored = BalSession.restore(
            original = loaded.session.focusOriginal,
            applied = loaded.session.focusApplied,
            workingSha256 = loaded.session.focusWorkingSha256,
            storedWorking = after.loadFocusWorking(
                loaded.generation,
                loaded.session.focusWorkingSha256!!
            )
        )
        // Undo puts the draft back to the applied value, not to the imported value.
        assertEquals(4, restored.applied)
        assertEquals(21, restored.original)
        assertEquals("4", (restored.applied ?: restored.original).toString())
        // The applied copy is unchanged by undo.
        assertEquals(4, BalFocus.read(restored.working!!)!!.focusPoints)
        // A further edit keeps the same working copy, because undo never rewrites the file.
        assertArrayEquals(working, restored.working)
    }

    @Test
    fun `revert after restoration drops the applied value and keeps the original`() {
        val dir = temp()
        val archive = resource("focus-0.zip")
        val pkg = legend(backup("focus-0.zip"))
        val original = BalFocus.read(pkg.bytes)!!.focusPoints
        val working = edited(pkg.bytes, 15)

        val before = SessionStore(dir)
        val snapshot = before.snapshotStore.save(archive, "focus-0.zip")
        before.commit(
            before.nextGeneration(),
            session(snapshot.id, archive.size.toLong(), pkg.dataPath, original, 15, working),
            focusWorking = working
        )

        // Revert commits the imported value with no working copy, as BudgetState.revert does.
        before.commit(
            before.nextGeneration(),
            session(snapshot.id, archive.size.toLong(), pkg.dataPath, original, null, null)
        )

        val after = SessionStore(dir)
        val loaded = after.load() as SessionStore.Load.Ok
        assertNull(loaded.session.focusApplied)
        assertNull(loaded.session.focusWorkingSha256)
        assertEquals(0, loaded.session.focusOriginal)
        val restored = BalSession.restore(
            original = loaded.session.focusOriginal,
            applied = loaded.session.focusApplied,
            workingSha256 = loaded.session.focusWorkingSha256,
            storedWorking = null
        )
        assertNull(restored.warning)
        assertNull(restored.applied)
        assertNull(restored.working)
        assertEquals(0, restored.original)
        // The stored original was never touched and still reads the imported value.
        val kept = after.snapshotStore.bytes(snapshot.id, archive.size.toLong())
        assertArrayEquals(archive, kept)
        val fromOriginal = (SaveImporter.import(kept, "focus-0.zip") as ImportOutcome.Native)
            .backup.packageFor(pkg.dataPath)!!
        assertEquals(0, BalFocus.read(fromOriginal.bytes)!!.focusPoints)
    }

    // ------------------------------------------------------- damaged and refused records

    @Test
    fun `a damaged focus working copy is refused and never shows a wrong value`() {
        val dir = temp()
        val archive = resource("focus-0.zip")
        val pkg = legend(backup("focus-0.zip"))
        val working = edited(pkg.bytes, 8)

        val before = SessionStore(dir)
        val snapshot = before.snapshotStore.save(archive, "focus-0.zip")
        val committed = before.commit(
            before.nextGeneration(),
            session(
                snapshot.id,
                archive.size.toLong(),
                pkg.dataPath,
                BalFocus.read(pkg.bytes)!!.focusPoints,
                8,
                working
            ),
            focusWorking = working
        ) as SessionStore.Outcome.Committed

        val copyFile = File(dir, "session/generations/${committed.generation}/focus-working.bin")
        assertTrue(copyFile.isFile)
        val bytes = copyFile.readBytes()
        bytes[BalFocus.OFFSET] = 21
        copyFile.writeBytes(bytes)

        val after = SessionStore(dir)
        // The hash no longer matches, so the record is not in charge.
        assertTrue("load was ${after.load()}", after.load() is SessionStore.Load.Rejected)
        // And the store hands out no copy for that hash.
        assertNull(after.loadFocusWorking(committed.generation, Hashing.sha256(working)))
    }

    @Test
    fun `a commit whose focus hash does not match is refused`() {
        val dir = temp()
        val archive = resource("focus-0.zip")
        val pkg = legend(backup("focus-0.zip"))
        val working = edited(pkg.bytes, 5)
        val other = edited(pkg.bytes, 19)

        val store = SessionStore(dir)
        val snapshot = store.snapshotStore.save(archive, "focus-0.zip")
        val record = session(
            snapshot.id,
            archive.size.toLong(),
            pkg.dataPath,
            BalFocus.read(pkg.bytes)!!.focusPoints,
            5,
            working
        )
        assertThrows(SaveException::class.java) {
            // The hash in the record belongs to `working`, but `other` is written.
            store.commit(store.nextGeneration(), record, focusWorking = other)
        }
        assertTrue("nothing may be committed", store.load() is SessionStore.Load.Empty)

        // A missing copy is refused too.
        assertThrows(SaveException::class.java) {
            store.commit(store.nextGeneration(), record)
        }
        assertTrue(store.load() is SessionStore.Load.Empty)
    }

    @Test
    fun `a record and a copy that disagree on the value are not restored`() {
        val pkg = legend(backup("focus-0.zip"))
        val working = edited(pkg.bytes, 3)
        val restored = BalSession.restore(
            original = 0,
            applied = 6,
            workingSha256 = Hashing.sha256(working),
            storedWorking = working
        )
        assertNotNull(restored.warning)
        assertNull(restored.applied)
        assertNull(restored.working)
        assertEquals(0, restored.original)

        // A missing copy for an applied value is dropped the same way.
        assertNotNull(BalSession.restore(0, 6, Hashing.sha256(working), null).warning)
        assertNotNull(BalSession.restore(0, 6, null, working).warning)
        // Without an applied value the imported value is enough.
        assertNull(BalSession.restore(0, null, null, null).applied)
        assertNull(BalSession.restore(0, null, null, null).warning)
    }

    // ------------------------------------------------------- Master League regression

    @Test
    fun `a Master League record still persists and a schema 2 record still loads`() {
        val dir = temp()
        val archive = resource("focus-0.zip")
        val pkg = legend(backup("focus-0.zip"))
        val payload = pkg.bytes.copyOf()

        val store = SessionStore(dir)
        val snapshot = store.snapshotStore.save(archive, "focus-0.zip")
        val record = SessionStore.Session(
            sourceSha256 = snapshot.id,
            sourceSize = archive.size.toLong(),
            sourceName = "focus-0.zip",
            sourceUri = "content://downloads/7",
            archive = true,
            packagePath = pkg.dataPath,
            payloadSize = payload.size.toLong(),
            transfer = 67_600_200L,
            salaryCap = 145_883_800L,
            workingSha256 = Hashing.sha256(payload),
            applied = true,
            updatedAt = 2L
        )
        val generation = store.nextGeneration()
        assertTrue(
            store.commit(generation, record, payload) is SessionStore.Outcome.Committed
        )

        val after = SessionStore(dir)
        val loaded = after.load() as SessionStore.Load.Ok
        assertEquals(record, loaded.session)
        assertArrayEquals(payload, after.loadWorking(loaded.generation, record.workingSha256!!))
        // A Master League record carries no focus points.
        assertNull(loaded.session.focusPackagePath)
        assertNull(loaded.session.focusOriginal)
        assertNull(loaded.session.focusApplied)
        assertNull(loaded.session.focusWorkingSha256)

        // Records written by the earlier app version (schema 2) still load.
        val current = File(dir, "session/CURRENT")
        val text = current.readText()
            .replace("\"schema\":3", "\"schema\":2")
            .replace("\"focusPackagePath\":\"${pkg.dataPath}\",", "\"focusPackagePath\":null,")
        current.writeText(text)
        val legacy = SessionStore(dir).load()
        assertTrue("load was $legacy", legacy is SessionStore.Load.Ok)
        legacy as SessionStore.Load.Ok
        assertEquals(generation, legacy.generation)
        assertEquals(67_600_200L, legacy.session.transfer)
        assertEquals(145_883_800L, legacy.session.salaryCap)
        assertTrue(legacy.session.applied)
        assertNull(legacy.session.focusPackagePath)
    }
}
