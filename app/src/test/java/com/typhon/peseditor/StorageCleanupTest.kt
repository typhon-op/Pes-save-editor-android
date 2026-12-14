package com.typhon.peseditor

import com.typhon.peseditor.save.CleanupPlan
import com.typhon.peseditor.save.SessionStore
import com.typhon.peseditor.save.SnapshotStore
import com.typhon.peseditor.save.StoredSnapshot
import com.typhon.peseditor.save.StorageCleanup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StorageCleanupTest {

    private fun temp(): File = kotlin.io.path.createTempDirectory("typhon-cleanup").toFile()

    private fun id(c: Char): String = c.toString().repeat(64)

    private fun snapshot(c: Char, bytes: Long, modified: Long) =
        StoredSnapshot(id(c), bytes, modified)

    @Test
    fun `active and newest snapshot are kept, the rest is removed`() {
        val plan = StorageCleanup.plan(
            snapshots = listOf(
                snapshot('a', 100, 1),
                snapshot('b', 200, 2),
                snapshot('c', 300, 3)
            ),
            activeId = id('a'),
            keepNewest = 1
        )
        assertEquals(listOf(id('a'), id('c')), plan.keep)
        assertEquals(listOf(id('b')), plan.remove)
        assertEquals(200, plan.freedBytes)
        assertEquals(1, plan.removedCount)
    }

    @Test
    fun `newest snapshot is kept when no save is active`() {
        val plan = StorageCleanup.plan(
            snapshots = listOf(snapshot('a', 10, 5), snapshot('b', 20, 9)),
            activeId = null,
            keepNewest = 1
        )
        assertEquals(listOf(id('b')), plan.keep)
        assertEquals(listOf(id('a')), plan.remove)
        assertEquals(10, plan.freedBytes)
    }

    @Test
    fun `active snapshot is kept even when it is the oldest`() {
        val plan = StorageCleanup.plan(
            snapshots = listOf(snapshot('a', 10, 1), snapshot('b', 20, 9)),
            activeId = id('a'),
            keepNewest = 1
        )
        assertTrue(id('a') in plan.keep)
        assertTrue(id('b') in plan.keep)
        assertTrue(plan.remove.isEmpty())
    }

    @Test
    fun `a name that is not a snapshot id is never removed`() {
        val plan = StorageCleanup.plan(
            snapshots = listOf(
                StoredSnapshot("notes.txt", 50, 99),
                StoredSnapshot("ABCDEF", 60, 99),
                snapshot('a', 10, 1)
            ),
            activeId = null,
            keepNewest = 0
        )
        assertEquals(listOf(id('a')), plan.remove)
        assertEquals(10, plan.freedBytes)
    }

    @Test
    fun `a repeated id is counted once`() {
        val plan = StorageCleanup.plan(
            snapshots = listOf(snapshot('a', 10, 1), snapshot('a', 10, 2)),
            activeId = null,
            keepNewest = 0
        )
        assertEquals(listOf(id('a')), plan.remove)
        assertEquals(10, plan.freedBytes)
    }

    @Test
    fun `snapshot store removes the old original and keeps the newest`() {
        val root = temp()
        val store = SnapshotStore(root)
        val older = store.save(byteArrayOf(1, 2, 3, 4), "older.zip")
        val newer = store.save(byteArrayOf(5, 6, 7, 8, 9), "newer.zip")
        assertTrue(older.file.setLastModified(1_000_000))
        assertTrue(newer.file.setLastModified(2_000_000))

        val freed = store.removeUnused(activeId = null, keepNewest = 1)

        assertEquals(older.size, freed)
        assertFalse(older.file.exists())
        assertTrue(newer.file.exists())
        assertEquals(SnapshotStore.Status.OK, store.verify(newer.id, newer.size))
        assertEquals(1, store.list().size)
    }

    @Test
    fun `snapshot store never removes the active original`() {
        val root = temp()
        val store = SnapshotStore(root)
        val active = store.save(byteArrayOf(1), "active.zip")
        val other = store.save(byteArrayOf(2), "other.zip")
        assertTrue(active.file.setLastModified(1_000_000))
        assertTrue(other.file.setLastModified(2_000_000))

        val freed = store.removeUnused(activeId = active.id, keepNewest = 1)

        assertEquals(0, freed)
        assertTrue(active.file.exists())
        assertTrue(other.file.exists())
        assertEquals(2, store.list().size)
    }

    @Test
    fun `session prune removes orphan generations and temp files only`() {
        val root = temp()
        val store = SessionStore(root)
        val session = File(root, "session")
        val generations = File(session, "generations")
        File(generations, "7").mkdirs()
        File(generations, "7/working.bin").writeBytes(ByteArray(100))
        File(generations, "9").mkdirs()
        File(generations, "9/working.bin").writeBytes(ByteArray(50))
        File(session, "CURRENT.tmp").writeBytes(ByteArray(10))
        File(session, "CURRENT").writeText(
            "{\"schema\":3,\"generation\":7,\"sourceSha256\":\"${id('a')}\"," +
                "\"sourceSize\":10,\"packagePath\":\"x\",\"payloadSize\":10," +
                "\"transfer\":0,\"salaryCap\":0,\"applied\":false}"
        )

        val before = store.sessionBytes()
        val freed = store.pruneOrphans()

        assertEquals(60, freed)
        assertTrue(File(generations, "7/working.bin").exists())
        assertFalse(File(generations, "9").exists())
        assertFalse(File(session, "CURRENT.tmp").exists())
        assertEquals(before - 60, store.sessionBytes())
    }

    @Test
    fun `an unknown snapshot store has nothing to remove`() {
        val store = SnapshotStore(temp())
        val plan: CleanupPlan = store.cleanupPlan(activeId = null)
        assertTrue(plan.keep.isEmpty())
        assertTrue(plan.remove.isEmpty())
        assertEquals(0, store.removeUnused(activeId = null))
    }
}
