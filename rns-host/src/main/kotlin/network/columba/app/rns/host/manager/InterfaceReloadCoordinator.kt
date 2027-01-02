package network.columba.app.rns.host.manager

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Tracks interface reload work for the current network transition so the
 * service-side announce waits for the reload owned by that transition.
 *
 * Only the current transition's reload outcome is retained: a reload event for
 * a newer attempt replaces the current token/outcome, and an outcome is used
 * only for its own token. A previously consumed outcome
 * cannot satisfy a later visit to the same token; an unconsumed outcome recorded
 * after the transition starts still satisfies the callback when it arrives
 * (observer reload completed before the service callback).
 *
 * Attempts carry monotonically increasing observer ids. Late events naming an
 * older attempt id are ignored for transition/outcome state, while started
 * attempts still contribute to the global unfinished set. A canceled skip
 * invalidates the named attempt, and cancellation is preserved if that same
 * attempt starts late. A skip for the current token (an ordinary same-bucket
 * skip or an error skip) releases a transport-change wait after unfinished
 * reloads finish; it never discards pending reload work and never releases a
 * wait for another token. The observer also reports reload attempts as pending
 * before its config read reaches the service, so ordinary skips and
 * same-transport callbacks wait for that work to start and finish rather than
 * treating an empty started-reload set as stability. Pending notifications that
 * arrive after the attempt was started, finished, canceled, or failed are
 * ignored as stale. Pending observer reload work belongs to the app observer
 * client lifetime, so binding or unbinding retires abandoned pending attempts;
 * reloads already running in the service stay unfinished until they finish.
 * Losing the default network invalidates the current outcome for the lost
 * network token so the observer's NONE reload cannot satisfy a stale wait.
 */
class InterfaceReloadCoordinator(
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    data class Reload(
        val attemptId: Long = 0L,
        val startedAtMs: Long? = null,
        val completedAtMs: Long? = null,
        val inFlight: Boolean = false,
        val skipped: Boolean = false,
        val canceled: Boolean = false,
        val consumed: Boolean = false,
    ) {
        fun hasSatisfyingOutcome(): Boolean {
            if (canceled || consumed) return false
            if (skipped) return true
            return completedAtMs != null && !inFlight
        }
    }

    data class Snapshot(
        val clientBound: Boolean = false,
        val currentToken: String? = null,
        val currentReload: Reload? = null,
        val latestAttemptId: Long = Long.MIN_VALUE,
        val inFlightReloadAttemptIds: Set<Long> = emptySet(),
        val pendingObserverReloadAttemptIds: Set<Long> = emptySet(),
        val latestRetiredAttemptId: Long = Long.MIN_VALUE,
    )

    private val _state = MutableStateFlow(Snapshot())

    val state: StateFlow<Snapshot> = _state.asStateFlow()

    fun onClientBound() {
        _state.update { it.copy(clientBound = true).retirePendingObserverReloads() }
    }

    fun onClientUnbound() {
        _state.update { it.copy(clientBound = false).retirePendingObserverReloads() }
    }

    fun onNetworkLost(networkToken: String) {
        _state.update { snapshot ->
            val current = snapshot.currentReload
            if (snapshot.currentToken == networkToken && current != null && !current.consumed) {
                snapshot.copy(
                    currentReload = current.copy(canceled = true, consumed = true),
                )
            } else {
                snapshot
            }
        }
    }

    /**
     * Whether the current outcome for this token is a canceled reload. A
     * canceled observer skip invalidates the unresolved transport-change
     * requirement rather than supplying a valid acknowledgement.
     */
    fun isCanceledReloadOutcome(networkToken: String): Boolean {
        val snapshot = _state.value
        return snapshot.currentToken == networkToken &&
            snapshot.currentReload?.canceled == true
    }

    private fun Snapshot.retirePendingObserverReloads(): Snapshot {
        if (pendingObserverReloadAttemptIds.isEmpty()) return this
        val retiredUntil = pendingObserverReloadAttemptIds.maxOrNull() ?: latestRetiredAttemptId
        return copy(
            pendingObserverReloadAttemptIds = emptySet(),
            latestRetiredAttemptId = maxOf(latestRetiredAttemptId, retiredUntil),
        )
    }

    fun onObserverReloadPending(attemptId: Long) {
        _state.update { snapshot ->
            if (attemptId <= snapshot.latestRetiredAttemptId) {
                snapshot
            } else {
                snapshot.copy(
                    pendingObserverReloadAttemptIds =
                        snapshot.pendingObserverReloadAttemptIds + attemptId,
                )
            }
        }
    }

    fun onReloadStarted(networkToken: String, attemptId: Long) {
        val startedAtMs = clock()
        _state.update { snapshot ->
            val pending = snapshot.pendingObserverReloadAttemptIds - attemptId
            val retired = maxOf(snapshot.latestRetiredAttemptId, attemptId)
            val inFlight = snapshot.inFlightReloadAttemptIds + attemptId
            if (attemptId < snapshot.latestAttemptId) {
                snapshot.copy(
                    pendingObserverReloadAttemptIds = pending,
                    latestRetiredAttemptId = retired,
                    inFlightReloadAttemptIds = inFlight,
                )
            } else {
                val base =
                    snapshot.currentReload?.takeIf {
                        snapshot.currentToken == networkToken && it.attemptId == attemptId
                    } ?: Reload(attemptId = attemptId)
                snapshot.copy(
                    currentToken = networkToken,
                    currentReload =
                        base.copy(
                            attemptId = attemptId,
                            startedAtMs = startedAtMs,
                            completedAtMs = null,
                            inFlight = true,
                            skipped = false,
                            consumed = false,
                        ),
                    latestAttemptId = attemptId,
                    pendingObserverReloadAttemptIds = pending,
                    latestRetiredAttemptId = retired,
                    inFlightReloadAttemptIds = inFlight,
                )
            }
        }
    }

    fun onReloadFinished(networkToken: String, attemptId: Long) {
        val completedAtMs = clock()
        _state.update { snapshot ->
            val pending = snapshot.pendingObserverReloadAttemptIds - attemptId
            val retired = maxOf(snapshot.latestRetiredAttemptId, attemptId)
            val remaining = snapshot.inFlightReloadAttemptIds - attemptId
            val current = snapshot.currentReload
            if (snapshot.currentToken == networkToken &&
                current?.attemptId == attemptId &&
                attemptId >= snapshot.latestAttemptId
            ) {
                snapshot.copy(
                    currentReload =
                        current.copy(
                            completedAtMs = completedAtMs,
                            inFlight = false,
                            skipped = false,
                            consumed = false,
                        ),
                    pendingObserverReloadAttemptIds = pending,
                    latestRetiredAttemptId = retired,
                    inFlightReloadAttemptIds = remaining,
                )
            } else {
                snapshot.copy(
                    pendingObserverReloadAttemptIds = pending,
                    latestRetiredAttemptId = retired,
                    inFlightReloadAttemptIds = remaining,
                )
            }
        }
    }

    fun onReloadSkipped(
        networkToken: String,
        attemptId: Long,
        canceled: Boolean = false,
        error: Boolean = false,
    ) {
        _state.update { snapshot ->
            val pending = snapshot.pendingObserverReloadAttemptIds - attemptId
            val retired =
                if (canceled || error) {
                    maxOf(snapshot.latestRetiredAttemptId, attemptId)
                } else {
                    snapshot.latestRetiredAttemptId
                }
            val current = snapshot.currentReload
            if (attemptId < snapshot.latestAttemptId) {
                snapshot.copy(
                    pendingObserverReloadAttemptIds = pending,
                    latestRetiredAttemptId = retired,
                )
            } else if (snapshot.currentToken == networkToken && current?.attemptId == attemptId) {
                snapshot.copy(
                    currentReload =
                        current.copy(
                            skipped = true,
                            canceled = current.canceled || canceled,
                            consumed = false,
                        ),
                    pendingObserverReloadAttemptIds = pending,
                    latestRetiredAttemptId = retired,
                )
            } else {
                val preserveUnconsumed =
                    !canceled &&
                        !error &&
                        snapshot.currentToken == networkToken &&
                        current != null &&
                        current.hasSatisfyingOutcome()
                if (preserveUnconsumed) {
                    snapshot.copy(
                        latestAttemptId = attemptId,
                        pendingObserverReloadAttemptIds = pending,
                        latestRetiredAttemptId = retired,
                    )
                } else {
                    snapshot.copy(
                        currentToken = networkToken,
                        currentReload =
                            Reload(
                                attemptId = attemptId,
                                skipped = true,
                                canceled = canceled,
                            ),
                        latestAttemptId = attemptId,
                        pendingObserverReloadAttemptIds = pending,
                        latestRetiredAttemptId = retired,
                    )
                }
            }
        }
    }

    /**
     * Atomically confirm the current reload state permits the announce and
     * consume the matching outcome when this request relied on it. A
     * same-transport request uses no observer outcome and therefore consumes
     * nothing, even when another token has an unconsumed reload outcome waiting
     * for its own callback.
     *
     * A same-transport replacement that inherited a preceding transport-change
     * reload dependency may consume any fresh satisfying outcome for its own
     * callback token once pending and running reloads finish: a completed
     * replacement reload or its ordinary skip. Canceled, consumed, stale, or
     * unfinished outcomes still cannot satisfy it.
     */
    fun settleAnnounce(
        networkToken: String,
        requiresInterfaceReload: Boolean,
        callbackNetworkToken: String = networkToken,
    ): Boolean {
        var snapshot = _state.value
        var settled = false
        while (!settled) {
            val outcomeToConsume =
                if (snapshot.clientBound && requiresInterfaceReload) snapshot.currentReload else null
            val inheritedReplacementOutcome =
                requiresInterfaceReload &&
                    callbackNetworkToken != networkToken &&
                    snapshot.currentToken == callbackNetworkToken &&
                    outcomeToConsume?.hasSatisfyingOutcome() == true
            val outcomeOwnedByRequest =
                snapshot.currentToken == networkToken || inheritedReplacementOutcome
            val canCommit =
                snapshot.inFlightReloadAttemptIds.isEmpty() &&
                    (!snapshot.clientBound ||
                        (snapshot.pendingObserverReloadAttemptIds.isEmpty() &&
                            (!requiresInterfaceReload ||
                                (outcomeOwnedByRequest &&
                                    outcomeToConsume?.hasSatisfyingOutcome() == true))))
            if (!canCommit) break
            if (outcomeToConsume == null) {
                settled = true
            } else {
                val updated = snapshot.copy(currentReload = outcomeToConsume.copy(consumed = true))
                if (_state.compareAndSet(snapshot, updated)) {
                    settled = true
                } else {
                    snapshot = _state.value
                }
            }
        }
        return settled
    }
}
