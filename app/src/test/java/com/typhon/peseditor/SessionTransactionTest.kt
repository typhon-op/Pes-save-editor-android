package com.typhon.peseditor

import com.typhon.peseditor.core.Hashing
import com.typhon.peseditor.save.FileSyncEngine
import com.typhon.peseditor.save.SaveException
import com.typhon.peseditor.save.SessionStore
import com.typhon.peseditor.save.SyncFailureException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Generation commits, uncertain commits and recovery.
 *
 * A fake [FileSyncEngine] injects failures at exact steps. This proves the ordering of the
 * source logic on the JVM. It does not prove Android filesystem or power-loss behaviour.
 */
class SessionTransactionTest {

    private class FakeSync : FileSyncEngine {
        var failDirSyncName: String? = null
        var failWriteSuffix: String? = null
        var failReplaceSourceSuffix: String? = null
        val syncedDirs = mutableListOf<String>()

        override fun writeDurable(file: File, bytes: ByteArray) {
            if (failWriteSuffix != null && file.name.endsWith(failWriteSuffix!!)) {
                throw SaveException("injected write failure")
            }
            file.parentFile?.mkdirs()
            file.writeBytes(bytes)
        }

        override fun syncDirectory(dir: File): Boolean {
            if (failDirSyncName != null && dir.name == failDirSyncName) {
                throw SyncFailureException("injected directory sync failure")
            }
            syncedDirs.add(dir.absolutePath)
            return true
        }

        override fun replace(source: File, target: File): Boolean {
            if (failReplaceSourceSuffix != null && source.name.endsWith(failReplaceSourceSuffix!!)) {
                throw SaveException("injected replace failure")
            }
            if (target.exists()) target.delete()
            if (!source.renameTo(target)) throw SaveException("rename failed")
            return true
        }
    }

    private fun temp(): File = kotlin.io.path.createTempDirectory("typhon-session").toFile()

    private fun session(
        snapshotId: String,
        size: Long,
        working: ByteArray?,
        applied: Boolean
    ) = SessionStore.Session(
        sourceSha256 = snapshotId,
        sourceSize = size,
        sourceName = "save.zip",
        sourceUri = "content://downloads/1",
        archive = true,
        packagePath = "content/ML/data.bin",
        payloadSize = working?.size?.toLong() ?: size,
        transfer = 67_600_200L,
        salaryCap = 145_883_800L,
        workingSha256 = working?.let { Hashing.sha256(it) },
        applied = applied,
        updatedAt = 1L
    )

    private fun fixture(): Triple<File, FakeSync, SessionStore> {
        val root = temp()
        val sync = FakeSync()
        return Triple(root, sync, SessionStore(root, sync))
    }

    private fun snapshotOf(store: SessionStore): ByteArray {
        val original = ByteArray(512) { (it % 251).toByte() }
        store.snapshotStore.save(original, "save.zip")
        return original
    }

    @Test
    fun `commit and load keep the generation and working copy`() {
        val (root, _, store) = fixture()
        val original = snapshotOf(store)
        val id = store.snapshotStore.list().single().id
        val working = original.copyOf().also { it[9] = 42 }
        val generation = store.nextGeneration()

        val outcome = store.commit(generation, session(id, original.size.toLong(), working, true), working)

        assertTrue("outcome was $outcome", outcome is SessionStore.Outcome.Committed)
        val loaded = store.load()
        assertTrue("load was $loaded", loaded is SessionStore.Load.Ok)
        loaded as SessionStore.Load.Ok
        assertEquals(generation, loaded.generation)
        assertEquals(generation, (outcome as SessionStore.Outcome.Committed).generation)
        assertTrue(working.contentEquals(store.loadWorking(generation, Hashing.sha256(working))))
        assertFalse("previous commit must not exist yet", File(root, "session/CURRENT.previous").exists())
    }

    @Test
    fun `committed snapshot bytes are never changed`() {
        val (root, _, store) = fixture()
        val original = snapshotOf(store)
        val id = store.snapshotStore.list().single().id
        val working = original.copyOf().also { it[1] = 7 }
        store.commit(store.nextGeneration(), session(id, original.size.toLong(), working, true), working)

        val onDisk = File(root, "originals/$id.bin").readBytes()
        assertArrayEquals(original, onDisk)
    }

    @Test
    fun `directory sync failure after CURRENT replacement is an unconfirmed commit that loads`() {
        val (root, sync, store) = fixture()
        val original = snapshotOf(store)
        val id = store.snapshotStore.list().single().id
        val firstWorking = original.copyOf().also { it[2] = 5 }
        val first = store.commit(
            store.nextGeneration(),
            session(id, original.size.toLong(), firstWorking, true),
            firstWorking
        ) as SessionStore.Outcome.Committed

        val working = original.copyOf().also { it[3] = 9 }
        sync.failDirSyncName = "session"
        val outcome = store.commit(
            store.nextGeneration(),
            session(id, original.size.toLong(), working, true),
            working
        )

        assertTrue("outcome was $outcome", outcome is SessionStore.Outcome.Unconfirmed)
        val unconfirmed = outcome as SessionStore.Outcome.Unconfirmed
        sync.failDirSyncName = null

        val loaded = store.load() as SessionStore.Load.Ok
        assertEquals(unconfirmed.generation, loaded.generation)
        assertFalse("CURRENT was valid, not a fallback", loaded.previousGeneration)
        assertTrue(File(root, "session/CURRENT.previous").isFile)
        assertTrue(
            "the previous committed generation must be kept",
            File(root, "session/generations/${first.generation}/working.bin").isFile
        )
    }

    @Test
    fun `damaged CURRENT falls back to the previous committed generation`() {
        val (root, _, store) = fixture()
        val original = snapshotOf(store)
        val id = store.snapshotStore.list().single().id
        val first = store.commit(
            store.nextGeneration(),
            session(id, original.size.toLong(), null, false)
        ) as SessionStore.Outcome.Committed
        val working = original.copyOf().also { it[4] = 1 }
        store.commit(store.nextGeneration(), session(id, original.size.toLong(), working, true), working)

        // Simulate damage to the newest generation only.
        File(root, "session/generations/${first.generation + 1}/working.bin").delete()

        val loaded = store.load()
        assertTrue("load was $loaded", loaded is SessionStore.Load.Ok)
        loaded as SessionStore.Load.Ok
        assertEquals(first.generation, loaded.generation)
        assertTrue(loaded.previousGeneration)
        assertFalse(loaded.session.applied)
    }

    @Test
    fun `orphan generations are never adopted`() {
        val (root, _, store) = fixture()
        val orphan = File(root, "session/generations/77").apply { mkdirs() }
        File(orphan, "working.bin").writeBytes(byteArrayOf(1, 2, 3))

        assertTrue(store.load() is SessionStore.Load.Empty)
    }

    @Test
    fun `a failed CURRENT replacement keeps the previous commit in charge`() {
        val (root, sync, store) = fixture()
        val original = snapshotOf(store)
        val id = store.snapshotStore.list().single().id
        val first = store.commit(
            store.nextGeneration(),
            session(id, original.size.toLong(), null, false)
        ) as SessionStore.Outcome.Committed

        val working = original.copyOf().also { it[6] = 3 }
        sync.failReplaceSourceSuffix = "CURRENT.${first.generation + 1}.tmp"
        assertThrows(SaveException::class.java) {
            store.commit(store.nextGeneration(), session(id, original.size.toLong(), working, true), working)
        }

        val loaded = store.load() as SessionStore.Load.Ok
        assertEquals(first.generation, loaded.generation)
        assertFalse(loaded.previousGeneration)
    }

    @Test
    fun `a failed commit record write is reported and changes nothing`() {
        val (root, sync, store) = fixture()
        val original = snapshotOf(store)
        val id = store.snapshotStore.list().single().id
        val first = store.commit(
            store.nextGeneration(),
            session(id, original.size.toLong(), null, false)
        ) as SessionStore.Outcome.Committed

        sync.failWriteSuffix = "CURRENT.${first.generation + 1}.tmp"
        assertThrows(SaveException::class.java) {
            store.commit(
                store.nextGeneration(),
                session(id, original.size.toLong(), null, false)
            )
        }

        val loaded = store.load() as SessionStore.Load.Ok
        assertEquals(first.generation, loaded.generation)
    }

    @Test
    fun `an applied commit without a working copy is refused`() {
        val (_, _, store) = fixture()
        val original = snapshotOf(store)
        val id = store.snapshotStore.list().single().id

        assertThrows(SaveException::class.java) {
            store.commit(store.nextGeneration(), session(id, original.size.toLong(), null, true))
        }
        assertTrue(store.load() is SessionStore.Load.Empty)
    }

    @Test
    fun `cleanup keeps the current and the previous generation only`() {
        val (root, _, store) = fixture()
        val original = snapshotOf(store)
        val id = store.snapshotStore.list().single().id

        repeat(3) { index ->
            val working = original.copyOf().also { it[0] = index.toByte() }
            store.commit(
                store.nextGeneration(),
                session(id, original.size.toLong(), working, true),
                working
            )
        }

        val remaining = File(root, "session/generations").listFiles()!!
            .map { it.name.toLong() }
            .sorted()
        assertEquals(listOf(2L, 3L), remaining)
        assertNotNull(store.load() as? SessionStore.Load.Ok)
    }
}
