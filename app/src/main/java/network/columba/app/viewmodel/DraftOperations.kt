package network.columba.app.viewmodel

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import network.columba.app.rns.api.util.toHex

/** A chat can reopen in another ViewModel before the application-scoped flush completes. */
internal object DraftOperations {
    private data class Target(
        val owner: String?,
        val peer: String,
        val thread: String,
    )

    private class Queue {
        val mutex = Mutex()
        var users = 0
    }

    private val queues = mutableMapOf<Target, Queue>()

    suspend fun <T> ordered(
        owner: String?,
        peer: String,
        thread: ByteArray?,
        operation: suspend () -> T,
    ): T {
        val target = Target(owner, peer, thread?.toHex().orEmpty())
        // Count waiters too. Keep the registry lock out of Room and release cancelled waiters.
        val queue = synchronized(queues) { queues.getOrPut(target, ::Queue).also { it.users++ } }
        try {
            return queue.mutex.withLock { operation() }
        } finally {
            synchronized(queues) {
                if (--queue.users == 0) queues.remove(target)
            }
        }
    }
}
