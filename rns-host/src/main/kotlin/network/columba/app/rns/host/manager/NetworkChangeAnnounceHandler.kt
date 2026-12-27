package network.columba.app.rns.host.manager

import android.util.Log
import java.util.concurrent.atomic.AtomicLong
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
 *    A newer service request cancels an obsolete wait; reloads for other tokens,
 *    including older late reloads, do not release it. A skip from an error or
 *    unchanged transport releases the wait and announces, but only after all
 *    unfinished service reload attempts finish so interfaces are stable. A
 *    canceled-reload skip invalidates only the attempt id it names; events for
 *    an older attempt than the token's latest are ignored, so a late
 *    cancellation cannot cancel its replacement and a returning network must
 *    wait for its fresh reload;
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
    private val requestCounter = AtomicLong(0)
    private val latestRequestId = MutableStateFlow(0L)

    /**
     * Entry point for the service's network-change callback. Returns immediately;
     * work runs sequentially on [scope] so callbacks never block the system
     * callback thread.
     */
    fun onNetworkChanged(networkToken: String, requiresInterfaceReload: Boolean) {
        val requestId = requestCounter.incrementAndGet()
        latestRequestId.value = requestId
        scope.launch { announce(networkToken, requiresInterfaceReload, requestId) }
    }

    internal suspend fun announce(
        networkToken: String,
        requiresInterfaceReload: Boolean = true,
        requestId: Long = latestRequestId.value,
    ) {
        announceMutex.withLock {
            if (rnsBackend.core.networkStatus.value !is NetworkStatus.READY) {
                Log.d(TAG, "Skipping network-change announce: backend not READY")
                return
            }

            awaitInterfaceReloadForNetwork(
                networkToken,
                requiresInterfaceReload,
                requestId,
            )
            val supersededReason = supersededLogReason(requestId)
            if (supersededReason != null) {
                Log.d(TAG, "Skipping network-change announce: $supersededReason")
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
        requestId: Long,
    ) {
        if (!requiresInterfaceReload) return
        val state = interfaceReloadCoordinator.state
        val initial = state.value
        if (!initial.clientBound) {
            Log.d(TAG, "No bound UI client; skipping observer reload wait")
            return
        }
        combine(state, latestRequestId) { snapshot, latestId -> snapshot to latestId }
            .first { (snapshot, latestId) ->
                !snapshot.clientBound ||
                    latestId != requestId ||
                    (snapshot.hasCurrentReloadOutcome(networkToken) &&
                        snapshot.inFlightReloadAttemptIds.isEmpty())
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

    private fun InterfaceReloadCoordinator.Snapshot.hasCurrentReloadOutcome(
        networkToken: String,
    ): Boolean {
        val reload = reloads[networkToken] ?: return false
        if (reload.canceled) return false
        return reload.skipped ||
            (reload.lastCompletedAtMs != null && !reload.inFlight)
    }

    private fun supersededLogReason(requestId: Long): String? {
        if (latestRequestId.value != requestId) return "superseded by newer switch"
        return null
    }
}
