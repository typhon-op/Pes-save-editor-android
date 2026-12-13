package com.typhon.peseditor.save

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/** Thrown when a newer session operation was requested before this one could start. */
class StaleOperationException(ticket: Long, label: String) :
    Exception("A newer session operation replaced $label ($ticket).")

/**
 * Serializes every production operation that touches the active session.
 *
 * Each request gets a ticket. Only the newest ticket may run; an older ticket that is still
 * waiting is rejected instead of overwriting newer state. Generation numbers are allocated
 * while the mutex is held, so two commits can never share one generation.
 *
 * Operations that are already running are not preempted by a newer ticket: the newer operation
 * waits for the mutex and runs afterwards.
 */
class SessionCoordinator(private val sessions: SessionStore?) {

    private val mutex = Mutex()
    private val ticketLock = Any()
    private var issued = 0L
    private var lastGeneration = 0L

    class Ticket internal constructor(val id: Long, val label: String) {
        @Volatile
        private var cancelled = false

        val isCancelled: Boolean get() = cancelled

        /** Cancellation before the commit point. The operation must not commit. */
        fun cancel() {
            cancelled = true
        }

        fun throwIfCancelled() {
            if (cancelled) throw CancellationException("The $label was cancelled.")
        }
    }

    fun ticket(label: String): Ticket = synchronized(ticketLock) {
        Ticket(++issued, label)
    }

    /**
     * Runs [block] with the next generation number after all earlier operations finished.
     *
     * Throws [StaleOperationException] when a newer ticket exists, and
     * [CancellationException] when this ticket, or the calling coroutine, is cancelled while
     * waiting for the mutex. The mutex is always released.
     */
    suspend fun <T> execute(ticket: Ticket, block: suspend (generation: Long) -> T): T {
        ticket.throwIfCancelled()
        mutex.lock()
        try {
            if (!isLatest(ticket)) throw StaleOperationException(ticket.id, ticket.label)
            ticket.throwIfCancelled()
            // The disk counter covers restarts; the in-memory counter keeps read-only
            // operations from reusing a number while the mutex is held.
            val diskNext = sessions?.nextGeneration() ?: 1L
            val generation = maxOf(diskNext, lastGeneration + 1)
            lastGeneration = generation
            return block(generation)
        } finally {
            mutex.unlock()
        }
    }

    /**
     * Runs the commit and its state publication with cancellation disabled.
     *
     * Once the commit record is replaced, a cancelled coroutine must not leave the caller
     * believing that nothing happened. Callers put exactly the commit and the in-memory
     * publication in this section.
     */
    suspend fun <T> commitSection(block: suspend () -> T): T = withContext(NonCancellable) {
        block()
    }

    private fun isLatest(ticket: Ticket): Boolean = synchronized(ticketLock) {
        ticket.id == issued
    }
}
