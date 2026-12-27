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
 *    Unbinding releases dependencies on future UI activity, but a reload already
 *    running in the service always holds the announce until it finishes. A now
 *    same-transport replacement inherits any unresolved transport-change reload
 *    requirement from the preceding service request, clearing it when the
 *    matching reload outcome or valid observer skip arrives. Losing the default
 *    network invalidates outstanding requests so the observer's NONE reload
 *    cannot satisfy an obsolete announce. A newer service request cancels an
 *    obsolete wait; reloads and skips for other tokens, including older late
 *    events, do not release it. A skip from the current token (an error skip or
 *    an ordinary same-bucket skip after a service restart) releases the wait and
 *    announces, but only after all unfinished service reload attempts finish so
 *    interfaces are stable. A canceled-reload skip invalidates only the attempt
 *    id it names; events for an older attempt than the token's latest are
 *    ignored, so a late cancellation cannot cancel its replacement and a
 *    returning network must wait for its fresh reload;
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
    private val requirementLock = Any()
    private var unresolvedTransportReloadToken: String? = null

    /**
     * Entry point for the service's network-change callback. Returns immediately;
     * work runs sequentially on [scope] so callbacks never block the system
     * callback thread.
     */
    fun onNetworkChanged(networkToken: String, requiresInterfaceReload: Boolean) {
        val (requestId, reloadToken, effectiveRequiresReload) =
            synchronized(requirementLock) {
                val id = requestCounter.incrementAndGet()
                val inheritedToken = unresolvedTransportReloadToken
                val usableInherited =
                    if (!requiresInterfaceReload &&
                        inheritedToken != null &&
                        !interfaceReloadCoordinator.isCanceledReloadOutcome(inheritedToken)
                    ) {
                        inheritedToken
                    } else {
                        null
                    }
                val token = usableInherited ?: networkToken
                val effective = requiresInterfaceReload || usableInherited != null
                if (requiresInterfaceReload) {
                    unresolvedTransportReloadToken = networkToken
                } else if (usableInherited == null) {
                    unresolvedTransportReloadToken = null
                }
                latestRequestId.value = id
                Triple(id, token, effective)
            }
        scope.launch {
            announce(
                reloadToken,
                effectiveRequiresReload,
                requestId,
                callbackNetworkToken = networkToken,
            )
        }
    }

    /**
     * Invalidate any waiting or suspended network-change announce and clear the
     * unresolved transport reload requirement when the default network is lost.
     * The coordinator also invalidates the lost token's outcome so the observer's
     * NONE reload cannot satisfy a stale wait or a later returning visit.
     */
    fun onNetworkLost(networkToken: String) {
        synchronized(requirementLock) {
            unresolvedTransportReloadToken = null
            latestRequestId.value = requestCounter.incrementAndGet()
        }
        interfaceReloadCoordinator.onNetworkLost(networkToken)
    }

    internal suspend fun announce(
        networkToken: String,
        requiresInterfaceReload: Boolean = true,
        requestId: Long = latestRequestId.value,
        callbackNetworkToken: String = networkToken,
    ) {
        announceMutex.withLock {
            val displayName =
                prepareDisplayNameForAnnounce(
                    networkToken,
                    requiresInterfaceReload,
                    requestId,
                    callbackNetworkToken,
                ) ?: return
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

    /**
     * Wait for observer reload stability, resolve the fresh display name, and
     * revalidate request ownership, backend readiness, and interface stability
     * after the suspending identity lookup before an announce is committed.
     */
    private suspend fun prepareDisplayNameForAnnounce(
        networkToken: String,
        requiresInterfaceReload: Boolean,
        requestId: Long,
        callbackNetworkToken: String,
    ): String? {
        val initialBlockReason = announceBlockedReason(requestId)
        if (initialBlockReason != null) {
            Log.d(TAG, "Skipping network-change announce: $initialBlockReason")
            return null
        }
        awaitInterfaceReloadForNetwork(
            networkToken,
            requiresInterfaceReload,
            requestId,
            callbackNetworkToken,
        )
        val blockedAfterReload = announceBlockedReason(requestId)
        if (blockedAfterReload != null) {
            Log.d(TAG, "Skipping network-change announce: $blockedAfterReload")
            return null
        }
        val displayName = resolveRunningDisplayName()
        if (!interfaceReloadCoordinator.state.value.isStableForAnnounce(
                networkToken,
                requiresInterfaceReload,
                callbackNetworkToken,
            )
        ) {
            awaitInterfaceReloadForNetwork(
                networkToken,
                requiresInterfaceReload,
                requestId,
                callbackNetworkToken,
            )
        }
        val blockedBeforeTrigger = announceBlockedReason(requestId)
        val canCommit =
            blockedBeforeTrigger == null &&
                interfaceReloadCoordinator.settleAnnounce(
                    networkToken,
                    requiresInterfaceReload,
                    callbackNetworkToken,
                )
        return if (canCommit) {
            clearUnresolvedTransportReload(networkToken, requestId)
            displayName
        } else {
            val skipReason = blockedBeforeTrigger ?: "interface reload state changed before announce"
            Log.d(TAG, "Skipping network-change announce: $skipReason")
            null
        }
    }

    private suspend fun awaitInterfaceReloadForNetwork(
        networkToken: String,
        requiresInterfaceReload: Boolean,
        requestId: Long,
        callbackNetworkToken: String,
    ) {
        val state = interfaceReloadCoordinator.state
        combine(state, latestRequestId, rnsBackend.core.networkStatus) {
            snapshot,
            latestId,
            status,
            ->
            Triple(snapshot, latestId, status)
        }.first { (snapshot, latestId, status) ->
            latestId != requestId ||
                status !is NetworkStatus.READY ||
                snapshot.isStableForAnnounce(
                    networkToken,
                    requiresInterfaceReload,
                    callbackNetworkToken,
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

    private fun InterfaceReloadCoordinator.Snapshot.isStableForAnnounce(
        networkToken: String,
        requiresInterfaceReload: Boolean,
        callbackNetworkToken: String,
    ): Boolean {
        if (inFlightReloadAttemptIds.isNotEmpty()) return false
        if (!clientBound) return true
        val futureUiWorkPending = pendingObserverReloadAttemptIds.isNotEmpty()
        return !futureUiWorkPending &&
            (!requiresInterfaceReload ||
                hasCurrentReloadOutcome(networkToken) ||
                hasInheritedReplacementSkipOutcome(networkToken, callbackNetworkToken))
    }

    private fun InterfaceReloadCoordinator.Snapshot.hasInheritedReplacementSkipOutcome(
        reloadToken: String,
        callbackNetworkToken: String,
    ): Boolean {
        if (callbackNetworkToken == reloadToken || currentToken != callbackNetworkToken) return false
        val current = currentReload ?: return false
        return current.isOrdinarySkip() && current.hasSatisfyingOutcome()
    }

    private fun clearUnresolvedTransportReload(reloadToken: String, requestId: Long) {
        synchronized(requirementLock) {
            if (latestRequestId.value == requestId &&
                unresolvedTransportReloadToken == reloadToken
            ) {
                unresolvedTransportReloadToken = null
            }
        }
    }

    private fun InterfaceReloadCoordinator.Snapshot.hasCurrentReloadOutcome(
        networkToken: String,
    ): Boolean {
        if (currentToken != networkToken) return false
        return currentReload?.hasSatisfyingOutcome() == true
    }

    private fun announceBlockedReason(requestId: Long): String? {
        if (latestRequestId.value != requestId) return "superseded by newer switch"
        if (rnsBackend.core.networkStatus.value !is NetworkStatus.READY) return "backend not READY"
        return null
    }
}
