package network.columba.app.rns.host.manager

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.api.util.toHex
import network.columba.app.rns.host.persistence.ServiceSettingsAccessor

/**
 * Service-side owner for LXMF announces triggered by default-network changes.
 *
 * The `:reticulum` service holds the authoritative RnsBackend, readiness state,
 * and running delivery identity, so it is the only process that announces on
 * network changes. The callback runs off the ConnectivityManager thread via
 * [CoroutineScope.launch] and:
 * 1. gates on the backend's live [NetworkStatus.READY] state;
 * 2. when the transport class changed, waits for the main-process
 *    `InterfaceTransportObserver` reload keyed by this network token to complete
 *    before announcing. When no AIDL client is bound (headless service) or the
 *    transport filter did not change, there is no observer reload to wait for.
 *    A newer service switch cancels an obsolete token wait, and a replacement
 *    reload started after the announce was queued releases its stale wait;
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
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    companion object {
        private const val TAG = "NetworkChangeAnnounceHandler"
        private const val ANONYMOUS_FALLBACK = "Anonymous Peer"
    }

    private val announceMutex = Mutex()
    private val latestNetworkToken = MutableStateFlow<String?>(null)

    /**
     * Entry point for the service's network-change callback. Returns immediately;
     * work runs sequentially on [scope] so callbacks never block the system
     * callback thread.
     */
    fun onNetworkChanged(networkToken: String, requiresInterfaceReload: Boolean) {
        // Capture coordinator order at callback entry, before launch: a
        // replacement reload may start and finish before this queued announce starts.
        val requestStartSequence =
            interfaceReloadCoordinator.state.value.startSequence
        latestNetworkToken.value = networkToken
        scope.launch {
            announce(networkToken, requiresInterfaceReload, requestStartSequence)
        }
    }

    internal suspend fun announce(
        networkToken: String,
        requiresInterfaceReload: Boolean = true,
        requestStartSequence: Long =
            interfaceReloadCoordinator.state.value.startSequence,
    ) {
        announceMutex.withLock {
            if (rnsBackend.core.networkStatus.value !is NetworkStatus.READY) {
                Log.d(TAG, "Skipping network-change announce: backend not READY")
                return
            }

            awaitInterfaceReloadForNetwork(
                networkToken,
                requiresInterfaceReload,
                requestStartSequence,
            )
            if (latestNetworkToken.value.let { it != null && it != networkToken }) {
                Log.d(TAG, "Skipping network-change announce: superseded by newer switch")
                return
            }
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

    private suspend fun awaitInterfaceReloadForNetwork(
        networkToken: String,
        requiresInterfaceReload: Boolean,
        requestStartSequence: Long,
    ) {
        if (!requiresInterfaceReload) return
        val state = interfaceReloadCoordinator.state
        val initial = state.value
        if (!initial.clientBound) {
            Log.d(TAG, "No bound UI client; skipping observer reload wait")
            return
        }
        combine(state, latestNetworkToken) { snapshot, latest -> snapshot to latest }
            .first { (snapshot, latest) ->
                !snapshot.clientBound ||
                    latest != networkToken ||
                    snapshot.hasCompletedReloadFor(networkToken) ||
                    // A replacement reload that started after this announce was
                    // queued and already finished releases the stale token wait;
                    // an older reload finishing late must not.
                    snapshot.hasCompletedReplacementReloadAfter(requestStartSequence)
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

    private fun InterfaceReloadCoordinator.Snapshot.hasCompletedReloadFor(
        networkToken: String,
    ): Boolean {
        val reload = reloads[networkToken] ?: return false
        return reload.skipped ||
            (reload.lastCompletedAtMs != null && reload.inFlightCount == 0)
    }

    private fun InterfaceReloadCoordinator.Snapshot.hasCompletedReplacementReloadAfter(
        sequence: Long,
    ): Boolean =
        reloads.values.any { reload ->
            reload.lastStartedSequence > sequence &&
                reload.lastCompletedAtMs != null &&
                reload.inFlightCount == 0
        }
}
