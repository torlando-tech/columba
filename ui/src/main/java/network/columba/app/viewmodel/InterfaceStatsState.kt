package network.columba.app.viewmodel

import tech.torlando.rns.stats.data.InterfaceHistoryPoint

/**
 * Pure UI state for the interface statistics screen. Carries the entity's
 * display fields rather than the Room entity itself, so it can live in :ui.
 */
@androidx.compose.runtime.Immutable
data class InterfaceStatsState(
    val interfaceId: Long? = null,
    val interfaceName: String? = null,
    val interfaceType: String? = null,
    val interfaceEnabled: Boolean = false,
    val isLoading: Boolean = true,
    val errorMessage: UiMessage? = null,
    // Runtime status
    val isOnline: Boolean = false,
    val isConnecting: Boolean = false,
    // RNode-specific stats (from live connection)
    val rssi: Int? = null,
    val snr: Float? = null,
    val rnodeBattery: Int? = null,
    // Traffic stats (from Python/RNS)
    val rxBytes: Long = 0,
    val txBytes: Long = 0,
    val trafficHistory: List<InterfaceHistoryPoint> = emptyList(),
    // Parsed config fields for display
    val connectionMode: String? = null,
    val targetDeviceName: String? = null,
    val tcpHost: String? = null,
    val tcpPort: Int? = null,
    val usbDeviceId: Int? = null,
    val frequency: Long? = null,
    val bandwidth: Int? = null,
    val spreadingFactor: Int? = null,
    val txPower: Int? = null,
    val codingRate: Int? = null,
    val interfaceMode: String? = null,
    // USB permission state
    val needsUsbPermission: Boolean = false,
)
