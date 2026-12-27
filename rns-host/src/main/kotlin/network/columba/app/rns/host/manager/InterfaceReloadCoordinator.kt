package network.columba.app.rns.host.manager

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Tracks interface reload requests made through the service's AIDL transport
 * admin so network-change announces can wait for the reload triggered by the
 * transport observer before broadcasting on possibly stale interfaces.
 *
 * Timestamps use the same clock as [NetworkChangeAnnounceHandler] so a reload
 * that started before a network callback is not mistaken for that network's
 * reload. Failed or no-op reloads still finish and therefore do not suppress
 * a valid announce forever.
 */
class InterfaceReloadCoordinator(
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    data class Snapshot(
        val lastStartedAtMs: Long? = null,
        val lastCompletedAtMs: Long? = null,
        val inFlightCount: Int = 0,
    )

    private val _state = MutableStateFlow(Snapshot())

    val state: StateFlow<Snapshot> = _state.asStateFlow()

    fun onReloadStarted() {
        val startedAtMs = clock()
        _state.update {
            it.copy(
                lastStartedAtMs = startedAtMs,
                inFlightCount = it.inFlightCount + 1,
            )
        }
    }

    fun onReloadFinished() {
        val completedAtMs = clock()
        _state.update {
            it.copy(
                lastCompletedAtMs = completedAtMs,
                inFlightCount = maxOf(0, it.inFlightCount - 1),
            )
        }
    }
}
