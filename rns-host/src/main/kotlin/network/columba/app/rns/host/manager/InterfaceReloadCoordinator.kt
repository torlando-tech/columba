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
 * invalidates the named attempt; an error skip releases a transport-change wait
 * after unfinished reloads finish; an ordinary same-bucket skip never satisfies
 * a required reload wait, and never discards pending reload work.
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
        val errorSkip: Boolean = false,
        val consumed: Boolean = false,
    ) {
        fun hasSatisfyingOutcome(): Boolean {
            if (canceled || consumed) return false
            if (skipped) return errorSkip
            return completedAtMs != null && !inFlight
        }
    }

    data class Snapshot(
        val clientBound: Boolean = false,
        val currentToken: String? = null,
        val currentReload: Reload? = null,
        val latestAttemptId: Long = Long.MIN_VALUE,
        val inFlightReloadAttemptIds: Set<Long> = emptySet(),
    )

    private val _state = MutableStateFlow(Snapshot())

    val state: StateFlow<Snapshot> = _state.asStateFlow()

    fun onClientBound() {
        _state.update { it.copy(clientBound = true) }
    }

    fun onClientUnbound() {
        _state.update { it.copy(clientBound = false) }
    }

    fun onReloadStarted(networkToken: String, attemptId: Long) {
        val startedAtMs = clock()
        _state.update { snapshot ->
            val inFlight = snapshot.inFlightReloadAttemptIds + attemptId
            if (attemptId < snapshot.latestAttemptId) {
                snapshot.copy(inFlightReloadAttemptIds = inFlight)
            } else {
                snapshot.copy(
                    currentToken = networkToken,
                    currentReload =
                        Reload(
                            attemptId = attemptId,
                            startedAtMs = startedAtMs,
                            inFlight = true,
                        ),
                    latestAttemptId = attemptId,
                    inFlightReloadAttemptIds = inFlight,
                )
            }
        }
    }

    fun onReloadFinished(networkToken: String, attemptId: Long) {
        val completedAtMs = clock()
        _state.update { snapshot ->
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
                            errorSkip = false,
                            consumed = false,
                        ),
                    inFlightReloadAttemptIds = remaining,
                )
            } else {
                snapshot.copy(inFlightReloadAttemptIds = remaining)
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
            val current = snapshot.currentReload
            if (attemptId < snapshot.latestAttemptId) {
                snapshot
            } else if (snapshot.currentToken == networkToken && current?.attemptId == attemptId) {
                snapshot.copy(
                    currentReload =
                        current.copy(
                            skipped = true,
                            canceled = current.canceled || canceled,
                            errorSkip = error && !canceled,
                            consumed = false,
                        ),
                )
            } else {
                val preserveUnconsumed =
                    !canceled &&
                        !error &&
                        snapshot.currentToken == networkToken &&
                        current != null &&
                        current.hasSatisfyingOutcome()
                if (preserveUnconsumed) {
                    snapshot.copy(latestAttemptId = attemptId)
                } else {
                    snapshot.copy(
                        currentToken = networkToken,
                        currentReload =
                            Reload(
                                attemptId = attemptId,
                                skipped = true,
                                canceled = canceled,
                                errorSkip = error && !canceled,
                            ),
                        latestAttemptId = attemptId,
                    )
                }
            }
        }
    }

    /**
     * Consume the observer outcome that was current when an announce settled.
     * A later visit cannot reuse it, even when the settled service callback
     * named a different token than the latest observer transition.
     */
    fun consumeReloadOutcome() {
        _state.update { snapshot ->
            val current = snapshot.currentReload
            if (current != null && current.hasSatisfyingOutcome()) {
                snapshot.copy(currentReload = current.copy(consumed = true))
            } else {
                snapshot
            }
        }
    }
}
