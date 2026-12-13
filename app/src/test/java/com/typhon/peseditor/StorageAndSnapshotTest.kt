package com.typhon.peseditor

import com.typhon.peseditor.save.SessionStore
import com.typhon.peseditor.save.SnapshotStore
import com.typhon.peseditor.save.StoragePlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StorageAndSnapshotTest {

    private fun temp(): File = kotlin.io.path.createTempDirectory("typhon-test").toFile()

    @Test
    fun `snapshot stores once and verifies by hash`() {
        val root = temp()
        val store = SnapshotStore(root)
        val bytes = ByteArray(2_048) { (it % 251).toByte() }
        val first = store.save(bytes, "save.zip")
        assertEquals(64, first.id.length)
        assertEquals(bytes.size.toLong(), first.size)
        assertEquals(SnapshotStore.Status.OK, store.verify(first.id, bytes.size.toLong()))
        assertTrue(bytes.contentEquals(store.bytes(first.id, bytes.size.toLong())))

        val again = store.save(bytes, "copy.zip")
        assertEquals(first.id, again.id)
        assertEquals(1, store.list().size)
    }

    @Test
    fun `damaged snapshot is detected and kept`() {
        val root = temp()
        val store = SnapshotStore(root)
        val info = store.save(byteArrayOf(1, 2, 3, 4), "save.bin")
        val file = store.list().first().file
        file.setWritable(true)
        file.writeBytes(byteArrayOf(9, 9, 9, 9))

        assertEquals(SnapshotStore.Status.DAMAGED, store.verify(info.id, 4))
        assertTrue("damaged file must stay for diagnosis", file.isFile)
        assertNull(runCatching { store.bytes(info.id, 4) }.getOrNull())
    }

    @Test
    fun `active snapshot cannot be deleted`() {
        val root = temp()
        val store = SnapshotStore(root)
        val a = store.save(byteArrayOf(1, 2, 3), "a.bin")
        val b = store.save(byteArrayOf(4, 5, 6), "b.bin")
        assertFalse(store.delete(a.id, activeId = a.id))
        assertTrue(store.delete(b.id, activeId = a.id))
        assertEquals(1, store.list().size)
        assertNotNull(store.info(a.id))
    }

    @Test
    fun `session round trip restores values and working copy`() {
        val root = temp()
        val store = SessionStore(root)
        val original = ByteArray(4_096) { (it % 97).toByte() }
        val snapshot = store.snapshotStore.save(original, "save.zip")
        val working = original.copyOf().also { it[10] = 42 }
        val hash = com.typhon.peseditor.core.Hashing.sha256(working)
        val generation = store.nextGeneration()

        val session = SessionStore.Session(
            sourceSha256 = snapshot.id,
            sourceSize = original.size.toLong(),
            sourceName = "save.zip",
            sourceUri = "content://downloads/1",
            archive = true,
            packagePath = "content/ML/data.bin",
            payloadSize = working.size.toLong(),
            transfer = 67_600_200L,
            salaryCap = 145_883_800L,
            workingSha256 = hash,
            applied = true,
            updatedAt = 123L
        )
        val outcome = store.commit(generation, session, working)

        assertTrue(outcome is SessionStore.Outcome.Committed)
        val loaded = store.load()
        assertTrue(loaded is SessionStore.Load.Ok)
        val ok = loaded as SessionStore.Load.Ok
        assertEquals(session, ok.session)
        assertEquals(generation, ok.generation)
        assertTrue(working.contentEquals(store.loadWorking(generation, hash)!!))
    }

    @Test
    fun `session is rejected when the snapshot is missing or damaged`() {
        val root = temp()
        val store = SessionStore(root)
        store.commit(
            store.nextGeneration(),
            SessionStore.Session(
                sourceSha256 = "0".repeat(64),
                sourceSize = 10,
                sourceName = "x",
                sourceUri = null,
                archive = false,
                packagePath = "x",
                payloadSize = 10,
                transfer = 1,
                salaryCap = 2,
                workingSha256 = null,
                applied = false,
                updatedAt = 0
            )
        )
        assertTrue(store.load() is SessionStore.Load.Rejected)
    }

    @Test
    fun `corrupt session JSON is rejected and not repaired`() {
        val root = temp()
        val store = SessionStore(root)
        val dir = File(root, "session").apply { mkdirs() }
        File(dir, "CURRENT").writeText("{not json")
        assertTrue(store.load() is SessionStore.Load.Rejected)
        assertTrue(File(dir, "CURRENT").isFile)
    }

    @Test
    fun `storage plan enforces the 35 MB floor and the rewrite peak`() {
        val mb = StoragePlan.MB
        val snapshot = 1_520_000L
        val working = 14_000_000L

        assertEquals(StoragePlan.MIN_PRIVATE_BYTES, StoragePlan.required(StoragePlan.Stage.SNAPSHOT, snapshot, 0, 0))
        assertEquals(
            snapshot + 2 * working + 8 * mb,
            StoragePlan.required(StoragePlan.Stage.WORKING_REWRITE, snapshot, working, 0)
        )
        assertFalse(StoragePlan.check(StoragePlan.Stage.WORKING_REWRITE, snapshot, working, 0, 1, 20 * mb).ok)
        assertTrue(StoragePlan.check(StoragePlan.Stage.WORKING_REWRITE, snapshot, working, 0, 1, 40 * mb).ok)
    }
}
