package com.typhon.peseditor

import com.typhon.peseditor.save.SessionCoordinator
import com.typhon.peseditor.save.SessionStore
import com.typhon.peseditor.save.StaleOperationException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SessionCoordinatorTest {

    private fun fixture(): Pair<SessionStore, SessionCoordinator> {
        val root = File(kotlin.io.path.createTempDirectory("typhon-coord").toFile().absolutePath)
        val store = SessionStore(root)
        return store to SessionCoordinator(store)
    }

    private fun record(store: SessionStore, applied: Boolean = false, working: ByteArray? = null) =
        SessionStore.Session(
            sourceSha256 = store.snapshotStore.list().single().id,
            sourceSize = 256,
            sourceName = "save.zip",
            sourceUri = null,
            archive = false,
            packagePath = "data.bin",
            payloadSize = 256,
            transfer = 1,
            salaryCap = 2,
            workingSha256 = working?.let { com.typhon.peseditor.core.Hashing.sha256(it) },
            applied = applied,
            updatedAt = 0
        )

    private fun snapshot(store: SessionStore): ByteArray {
        val bytes = ByteArray(256) { it.toByte() }
        store.snapshotStore.save(bytes, "save.zip")
        return bytes
    }

    @Test
    fun `operations run one at a time with increasing generations`() = runTest {
        val (_, coordinator) = fixture()
        val generations = mutableListOf<Long>()

        val jobs = (1..5).map { index ->
            launch {
                val ticket = coordinator.ticket("op$index")
                coordinator.execute(ticket) { generation -> generations.add(generation) }
            }
        }
        jobs.forEach { it.join() }

        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), generations)
    }

    @Test
    fun `stale ticket is rejected before it starts`() = runTest {
        val (_, coordinator) = fixture()
        val old = coordinator.ticket("old")
        coordinator.ticket("new")

        val result = runCatching { coordinator.execute(old) { } }
        assertTrue(result.exceptionOrNull() is StaleOperationException)
    }

    @Test
    fun `a waiting ticket is rejected when a newer ticket is issued`() = runTest {
        val (_, coordinator) = fixture()
        val gate = CompletableDeferred<Unit>()
        val hold = coordinator.ticket("hold")
        val holder = launch { coordinator.execute(hold) { gate.await() } }
        runCurrent()

        var waitingRan = false
        val waiting = coordinator.ticket("waiting")
        val waitingJob = launch {
            runCatching { coordinator.execute(waiting) { waitingRan = true } }
        }
        runCurrent()

        val newest = coordinator.ticket("newest")
        gate.complete(Unit)
        holder.join()
        waitingJob.join()

        assertFalse("a stale waiting operation must not run", waitingRan)

        var newestRan = false
        coordinator.execute(newest) { newestRan = true }
        assertTrue(newestRan)
    }

    @Test
    fun `a cancelled waiting ticket does not run and does not block the queue`() = runTest {
        val (_, coordinator) = fixture()
        val gate = CompletableDeferred<Unit>()
        val hold = coordinator.ticket("hold")
        val holder = launch { coordinator.execute(hold) { gate.await() } }
        runCurrent()

        var ran = false
        val waiting = coordinator.ticket("waiting")
        val waitingJob = launch {
            val result = runCatching { coordinator.execute(waiting) { ran = true } }
            assertTrue(result.exceptionOrNull() is CancellationException)
        }
        runCurrent()
        waiting.cancel()
        gate.complete(Unit)
        holder.join()
        waitingJob.join()

        assertFalse(ran)
        val next = coordinator.ticket("next")
        assertTrue(coordinator.execute(next) { true })
    }

    @Test
    fun `cancellation before the commit point writes nothing`() = runTest {
        val (store, coordinator) = fixture()
        snapshot(store)
        var committed = false
        val ticket = coordinator.ticket("save")

        val result = runCatching {
            coordinator.execute(ticket) { generation ->
                ticket.cancel()
                ticket.throwIfCancelled()
                store.commit(generation, record(store))
                committed = true
            }
        }

        assertTrue(result.exceptionOrNull() is CancellationException)
        assertFalse(committed)
        assertTrue(store.load() is SessionStore.Load.Empty)
    }

    @Test
    fun `cancellation during the commit section still commits and reports the outcome`() = runTest {
        val (store, coordinator) = fixture()
        snapshot(store)
        val gate = CompletableDeferred<Unit>()
        var outcome: SessionStore.Outcome? = null

        val job = launch {
            val ticket = coordinator.ticket("save")
            try {
                coordinator.execute(ticket) { generation ->
                    coordinator.commitSection {
                        gate.await()
                        outcome = store.commit(generation, record(store))
                    }
                }
            } catch (e: CancellationException) {
                // Expected: the coroutine is cancelled after the non-cancellable commit.
            }
        }

        runCurrent()
        job.cancel()
        gate.complete(Unit)
        job.join()

        assertTrue("commit must finish once it started: $outcome", outcome is SessionStore.Outcome.Committed)
        assertTrue(store.load() is SessionStore.Load.Ok)
    }

    @Test
    fun `the mutex is released after a failed operation`() = runTest {
        val (_, coordinator) = fixture()
        val boom = coordinator.ticket("boom")
        val result = runCatching {
            coordinator.execute(boom) { throw IllegalStateException("boom") }
        }
        assertTrue(result.exceptionOrNull() is IllegalStateException)

        val next = coordinator.ticket("next")
        assertEquals(7L, coordinator.execute(next) { 7L })
    }
}
