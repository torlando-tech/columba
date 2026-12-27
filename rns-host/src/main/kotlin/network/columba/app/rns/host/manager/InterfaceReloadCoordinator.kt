package network.columba.app.rns.host.manager

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Tracks interface reload attempts issued by the main-process transport observer
 * (or reported as skipped on an observer error) keyed by the default-network
 * token so a service-side announce can wait for the current reload attempt that
 * belongs to that network transition.
 *
 * Attempts carry monotonically increasing observer ids. Only events for a token's
 * latest attempt id affect its outcome; late events naming an older attempt id
 * (including a late canceled skip) are ignored, so canceling an old attempt
 * cannot cancel its replacement:
 * - a reload already in flight when the service handler starts still completes
 *   and releases the handler;
 * - a reload completed before the service callback already satisfies it;
 * - a skip notification from an observer error or unchanged transport releases
 *   the wait so the announce proceeds;
 * - a canceled-reload skip invalidates only the attempt it names and never
 *   releases a wait or suppresses a later request, so a returning network must
 *   wait for its fresh reload attempt before announcing;
 * - unfinished service reload attempt ids are tracked globally so the handler
 *   does not announce while any older reload could still change interfaces;
 * - reloads for other tokens, including older late reloads, do not release a
 *   token wait; a newer service request cancels obsolete waits in the handler.
 */
class InterfaceReloadCoordinator(
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    data class Reload(
        val attemptId: Long = 0L,
        val lastStartedAtMs: Long? = null,
        val lastCompletedAtMs: Long? = null,
        val inFlight: Boolean = false,
        val skipped: Boolean = false,
        val canceled: Boolean = false,
    )

    data class Snapshot(
        val clientBound: Boolean = false,
        val reloads: Map<String, Reload> = emptyMap(),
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
            val prior = snapshot.reloads[networkToken]
            val inFlight = snapshot.inFlightReloadAttemptIds + attemptId
            if (prior != null && attemptId < prior.attemptId) {
                snapshot.copy(inFlightReloadAttemptIds = inFlight)
            } else {
                val base =
                    if (prior != null && attemptId == prior.attemptId) prior else Reload(attemptId)
                val updated =
                    base.copy(
                        attemptId = attemptId,
                        lastStartedAtMs = startedAtMs,
                        lastCompletedAtMs = null,
                        inFlight = true,
                        skipped = false,
                    )
                snapshot.copy(
                    reloads = snapshot.reloads + (networkToken to updated),
                    inFlightReloadAttemptIds = inFlight,
                )
            }
        }
    }

    fun onReloadFinished(networkToken: String, attemptId: Long) {
        val completedAtMs = clock()
        _state.update { snapshot ->
            val prior = snapshot.reloads[networkToken]
            val remaining = snapshot.inFlightReloadAttemptIds - attemptId
            if (prior != null && attemptId < prior.attemptId) {
                snapshot.copy(inFlightReloadAttemptIds = remaining)
            } else {
                val base =
                    if (prior != null && attemptId == prior.attemptId) prior else Reload(attemptId)
                val updated =
                    base.copy(
                        attemptId = attemptId,
                        lastCompletedAtMs = completedAtMs,
                        inFlight = false,
                        skipped = false,
                    )
                snapshot.copy(
                    reloads = snapshot.reloads + (networkToken to updated),
                    inFlightReloadAttemptIds = remaining,
                )
            }
        }
    }

    fun onReloadSkipped(
        networkToken: String,
        attemptId: Long,
        canceled: Boolean = false,
    ) {
        _state.update { snapshot ->
            val prior = snapshot.reloads[networkToken]
            if (prior != null && attemptId < prior.attemptId) {
                snapshot
            } else {
                val base =
                    if (prior != null && attemptId == prior.attemptId) prior else Reload(attemptId)
                val updated =
                    base.copy(
                        attemptId = attemptId,
                        skipped = true,
                        canceled = base.canceled || canceled,
                    )
                snapshot.copy(reloads = snapshot.reloads + (networkToken to updated))
            }
        }
    }
}
