package network.columba.app.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Shared signal for interface reconnection events.
 * MainActivity triggers this when a configured USB RNode is reattached, and the
 * InterfaceStatsViewModel observes it to show the connecting spinner for that
 * interface only.
 */
object InterfaceReconnectSignal {
    /**
     * A reconnect request keyed to the interface it belongs to.
     */
    data class ReconnectRequest(
        val interfaceId: Long,
        val timestamp: Long,
    )

    private val _reconnectRequest = MutableStateFlow<ReconnectRequest?>(null)
    val reconnectRequest: StateFlow<ReconnectRequest?> = _reconnectRequest.asStateFlow()

    /**
     * Signal that a reconnection is starting for [interfaceId].
     * Observers must ignore requests for other interfaces so an unrelated USB
     * attachment cannot put a different link into the connecting state.
     */
    fun triggerReconnect(interfaceId: Long) {
        _reconnectRequest.value = ReconnectRequest(interfaceId, System.currentTimeMillis())
    }
}
