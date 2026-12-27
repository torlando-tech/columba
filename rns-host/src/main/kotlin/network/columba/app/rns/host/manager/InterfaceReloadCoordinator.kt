package network.columba.app.rns.host.manager

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Tracks interface reloads issued by the main-process transport observer (or
 * reported as skipped on an observer error) keyed by the default-network token
 * so a service-side announce can wait for the exact reload that belongs to that
 * network transition.
 *
 * The observer reads the same Android default-network Parcelable the service
 * sees, so either process callback may observe the reload lifecycle first
 * without losing the coordination:
 * - a reload already in flight when the service handler starts still completes
 *   and releases the handler;
 * - a reload completed before the service callback already satisfies it;
 * - a token-keyed reload cannot be confused with a UI-triggered reload or a
 *   reload for a previous network;
 * - a skip notification from an observer error or unchanged transport releases
 *   the wait so the announce proceeds;
 * - a canceled-reload skip invalidates that token's old reload attempt until a
 *   fresh reload starts or a normal skip arrives; it never releases a wait or
 *   suppresses a later request, so a returning network must wait for its fresh
 *   reload before announcing;
 * - reloads for other tokens, including older late reloads, do not release a
 *   token wait; a newer service switch cancels obsolete waits in the handler.
 */
class InterfaceReloadCoordinator(
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    data class Reload(
        val lastStartedAtMs: Long? = null,
        val lastCompletedAtMs: Long? = null,
        val inFlightCount: Int = 0,
        val skipped: Boolean = false,
        val canceledSkip: Boolean = false,
    )

    data class Snapshot(
        val clientBound: Boolean = false,
        val reloads: Map<String, Reload> = emptyMap(),
    )

    private val _state = MutableStateFlow(Snapshot())

    val state: StateFlow<Snapshot> = _state.asStateFlow()

    fun onClientBound() {
        _state.update { it.copy(clientBound = true) }
    }

    fun onClientUnbound() {
        _state.update { it.copy(clientBound = false) }
    }

    fun onReloadStarted(networkToken: String) {
        val startedAtMs = clock()
        _state.update { snapshot ->
            val prior = snapshot.reloads[networkToken] ?: Reload()
            val updated =
                prior.copy(
                    lastStartedAtMs = startedAtMs,
                    lastCompletedAtMs = null,
                    inFlightCount = prior.inFlightCount + 1,
                    skipped = false,
                    canceledSkip = false,
                )
            snapshot.copy(reloads = snapshot.reloads + (networkToken to updated))
        }
    }

    fun onReloadFinished(networkToken: String) {
        val completedAtMs = clock()
        _state.update { snapshot ->
            val prior = snapshot.reloads[networkToken] ?: Reload()
            val updated =
                prior.copy(
                    lastCompletedAtMs = completedAtMs,
                    inFlightCount = maxOf(0, prior.inFlightCount - 1),
                    skipped = false,
                )
            snapshot.copy(reloads = snapshot.reloads + (networkToken to updated))
        }
    }

    fun onReloadSkipped(networkToken: String, canceled: Boolean = false) {
        _state.update { snapshot ->
            val prior = snapshot.reloads[networkToken] ?: Reload()
            snapshot.copy(
                reloads =
                    snapshot.reloads +
                        (networkToken to prior.copy(skipped = true, canceledSkip = canceled)),
            )
        }
    }
}
