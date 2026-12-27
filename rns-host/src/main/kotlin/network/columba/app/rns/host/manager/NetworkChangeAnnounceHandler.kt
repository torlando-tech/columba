package network.columba.app.rns.host.manager

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.host.persistence.ServiceSettingsAccessor

/**
 * Service-side owner for LXMF announces triggered by default-network changes.
 *
 * The `:reticulum` service holds the authoritative RnsBackend, readiness state,
 * and active identity row, so it is the only process that announces on network
 * changes. The callback runs off the ConnectivityManager thread via
 * [CoroutineScope.launch] and:
 * 1. gates on the backend's live [NetworkStatus.READY] state;
 * 2. resolves a fresh display name from the active identity row, falling back
 *    to "Anonymous Peer" when blank/missing;
 * 3. calls [RnsBackend.core]'s `triggerAutoAnnounce` once;
 * 4. records the live reset timestamp and persists the last auto-announce time
 *    only after that announce succeeds. Failures and timeouts record nothing.
 */
class NetworkChangeAnnounceHandler(
    private val rnsBackend: RnsBackend,
    private val identityRepository: IdentityRepository,
    private val settingsAccessor: ServiceSettingsAccessor,
    private val scope: CoroutineScope,
    private val announceTimeoutMs: Long = 10_000L,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    companion object {
        private const val TAG = "NetworkChangeAnnounceHandler"
        private const val ANONYMOUS_FALLBACK = "Anonymous Peer"
    }

    private val announceMutex = Mutex()

    /**
     * Entry point for ConnectivityManager's network-change callback. Returns
     * immediately; work runs sequentially on [scope] so callbacks never block
     * the system callback thread.
     */
    fun onNetworkChanged() {
        scope.launch { announce() }
    }

    internal suspend fun announce() {
        announceMutex.withLock {
            if (rnsBackend.core.networkStatus.value !is NetworkStatus.READY) {
                Log.d(TAG, "Skipping network-change announce: backend not READY")
                return
            }

            val displayName = resolveActiveDisplayName()
            val result =
                try {
                    withTimeout(announceTimeoutMs) {
                        rnsBackend.core.triggerAutoAnnounce(displayName)
                    }
                } catch (e: TimeoutCancellationException) {
                    Log.w(TAG, "Network-change announce timed out after ${announceTimeoutMs}ms", e)
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Network-change announce threw before completion", e)
                    null
                }

            if (result == null || result.isFailure) {
                if (result != null) {
                    Log.w(TAG, "Network-change announce failed", result.exceptionOrNull())
                }
                return
            }

            val now = clock()
            rnsBackend.core.recordNetworkChangeAnnounce(now)
            try {
                settingsAccessor.saveLastAutoAnnounceTime(now)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to persist last auto-announce timestamp", e)
            }
            Log.d(TAG, "Network-change announce completed")
        }
    }

    private suspend fun resolveActiveDisplayName(): String {
        val identity =
            try {
                identityRepository.getActiveIdentitySync()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to read active identity for network-change announce", e)
                null
            }
        return identity?.displayName?.takeIf { it.isNotBlank() } ?: ANONYMOUS_FALLBACK
    }
}
