package network.columba.app.rns.host.manager

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.api.util.toHex
import network.columba.app.rns.host.persistence.ServiceSettingsAccessor

/**
 * Service-side owner for LXMF announces triggered by default-network changes.
 *
 * The `:reticulum` service holds the authoritative RnsBackend, readiness state,
 * and running backend identity, so it is the only process that announces on
 * network changes. The callback runs off the ConnectivityManager thread via
 * [CoroutineScope.launch] and:
 * 1. gates on the backend's live [NetworkStatus.READY] state;
 * 2. waits for the service-side interface reload started by the transport
 *    observer for this network switch, with a bounded fallback for headless
 *    services or same-bucket switches where no reload is attempted;
 * 3. resolves a fresh display name for the running backend's LXMF identity
 *    (not the mutable active row, which can already point at the next identity
 *    during an identity switch), falling back to "Anonymous Peer" when
 *    blank/missing;
 * 4. calls [RnsBackend.core]'s `triggerAutoAnnounce` once;
 * 5. records the live reset timestamp and persists the last auto-announce time
 *    only after that announce succeeds. Failures and timeouts record nothing.
 */
class NetworkChangeAnnounceHandler(
    private val rnsBackend: RnsBackend,
    private val identityRepository: IdentityRepository,
    private val settingsAccessor: ServiceSettingsAccessor,
    private val interfaceReloadCoordinator: InterfaceReloadCoordinator,
    private val scope: CoroutineScope,
    private val announceTimeoutMs: Long = 10_000L,
    private val reloadStartGraceMs: Long = 2_000L,
    private val reloadCompletionTimeoutMs: Long = 30_000L,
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
        val networkChangedAtMs = clock()
        scope.launch { announce(networkChangedAtMs) }
    }

    internal suspend fun announce(networkChangedAtMs: Long = clock()) {
        announceMutex.withLock {
            if (rnsBackend.core.networkStatus.value !is NetworkStatus.READY) {
                Log.d(TAG, "Skipping network-change announce: backend not READY")
                return
            }

            awaitInterfaceReloadForNetwork(networkChangedAtMs)
            val displayName = resolveRunningDisplayName()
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

    private suspend fun awaitInterfaceReloadForNetwork(networkChangedAtMs: Long) {
        val state = interfaceReloadCoordinator.state
        val snapshot = state.value
        if (snapshot.hasCompletedReloadStartedAtOrAfter(networkChangedAtMs)) return

        val started =
            withTimeoutOrNull(reloadStartGraceMs) {
                state.first { candidate ->
                    val startedAtMs = candidate.lastStartedAtMs
                    startedAtMs != null && startedAtMs >= networkChangedAtMs
                }
            }
        if (started == null) {
            Log.d(TAG, "No interface reload started for network change; proceeding")
            return
        }

        val reloadStartedAtMs = started.lastStartedAtMs
        if (reloadStartedAtMs == null) {
            Log.w(TAG, "Interface reload state missing start timestamp; proceeding")
            return
        }
        val completed =
            withTimeoutOrNull(reloadCompletionTimeoutMs) {
                state.first { candidate ->
                    val completedAtMs = candidate.lastCompletedAtMs
                    completedAtMs != null &&
                        completedAtMs >= reloadStartedAtMs &&
                        candidate.inFlightCount == 0
                }
            }
        if (completed == null) {
            Log.w(
                TAG,
                "Interface reload did not complete within ${reloadCompletionTimeoutMs}ms; proceeding",
            )
        }
    }

    /**
     * Resolve the fresh display name for the identity the running backend
     * actually owns. During an identity switch the active Room row can point
     * at the next identity while the old service is still broadcasting through
     * the previous delivery destination; reading by the running backend's
     * identity hash avoids linking the two identities.
     */
    private suspend fun resolveRunningDisplayName(): String {
        val runningIdentityResult =
            try {
                rnsBackend.lxmf.getLxmfIdentity()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to read running LXMF identity for network-change announce", e)
                null
            }
        val runningIdentity = runningIdentityResult?.getOrNull()
        val identityHashHex =
            runningIdentity
                ?.hash
                ?.takeIf { it.isNotEmpty() }
                ?.toHex()
        if (identityHashHex == null) {
            if (runningIdentityResult?.isFailure == true) {
                Log.w(
                    TAG,
                    "Running LXMF identity unavailable for network-change announce",
                    runningIdentityResult.exceptionOrNull(),
                )
            } else if (runningIdentityResult != null) {
                Log.w(TAG, "Running LXMF identity hash is empty for network-change announce")
            }
            return ANONYMOUS_FALLBACK
        }

        val identity =
            try {
                identityRepository.getIdentity(identityHashHex)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(
                    TAG,
                    "Failed to read local identity ${identityHashHex.take(8)}… for network-change announce",
                    e,
                )
                null
            }
        return identity?.displayName?.takeIf { it.isNotBlank() } ?: ANONYMOUS_FALLBACK
    }

    private fun InterfaceReloadCoordinator.Snapshot.hasCompletedReloadStartedAtOrAfter(
        networkChangedAtMs: Long,
    ): Boolean {
        val startedAtMs = lastStartedAtMs
        val completedAtMs = lastCompletedAtMs
        return startedAtMs != null &&
            completedAtMs != null &&
            startedAtMs >= networkChangedAtMs &&
            completedAtMs >= startedAtMs
    }
}
