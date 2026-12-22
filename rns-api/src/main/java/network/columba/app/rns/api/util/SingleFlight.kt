package network.columba.app.rns.api.util

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Shares one in-flight read among simultaneous callers for the same key.
 *
 * Only overlapping reads coalesce; once the leader completes, the entry is
 * removed so a later call performs a fresh read. Different keys never share a
 * result. A leader failure propagates to all waiters, and cancellation of the
 * leader completes the shared deferred exceptionally rather than leaving it
 * suspended. Backend generations own their own instance, so a rebind never
 * reuses an older generation's sample.
 */
class SingleFlight<K, V>(
    private val lock: Mutex = Mutex(),
) {
    private val inFlight = mutableMapOf<K, CompletableDeferred<V>>()

    suspend fun run(
        key: K,
        block: suspend () -> V,
    ): V {
        val existingOrFresh =
            lock.withLock {
                inFlight[key]?.let { existing -> existing to null } ?: run {
                    val fresh = CompletableDeferred<V>()
                    inFlight[key] = fresh
                    null to fresh
                }
            }
        existingOrFresh.first?.let { return it.await() }
        val deferred = existingOrFresh.second ?: error("single-flight deferred missing")
        try {
            val value = block()
            deferred.complete(value)
            return value
        } catch (e: Exception) {
            deferred.completeExceptionally(e)
            throw e
        } finally {
            withContext(NonCancellable) {
                lock.withLock {
                    if (inFlight[key] === deferred) inFlight.remove(key)
                }
            }
        }
    }
}
