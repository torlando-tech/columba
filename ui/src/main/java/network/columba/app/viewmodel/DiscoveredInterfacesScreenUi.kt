package network.columba.app.viewmodel

import network.columba.app.rns.api.model.DiscoveredInterface

/**
 * Coarse-grained bucket for filtering discovered interfaces by type. Maps from
 * the fine-grained type strings RNS reports (e.g. "TCPServerInterface",
 * "BackboneInterface", "RNodeInterface") to UI-friendly buckets.
 */
enum class DiscoveredInterfaceTypeFilter {
    TCP,
    RADIO,
    I2P,
    OTHER,
    ;

    companion object {
        /** Classify a DiscoveredInterface into a filter bucket. */
        fun classify(iface: DiscoveredInterface): DiscoveredInterfaceTypeFilter =
            when {
                iface.isTcpInterface -> TCP
                iface.isRadioInterface -> RADIO
                iface.type.contains("I2P", ignoreCase = true) -> I2P
                else -> OTHER
            }
    }
}

/**
 * State for the discovered interfaces screen.
 */
@androidx.compose.runtime.Immutable
data class DiscoveredInterfacesState(
    val interfaces: List<DiscoveredInterface> = emptyList(),
    // Original list from Python, sorted by availability/quality - used to restore when switching back
    val originalInterfaces: List<DiscoveredInterface> = emptyList(),
    val isLoading: Boolean = true,
    val errorMessage: UiMessage? = null,
    val availableCount: Int = 0,
    val unknownCount: Int = 0,
    val staleCount: Int = 0,
    // User's location for distance calculation (nullable)
    val userLatitude: Double? = null,
    val userLongitude: Double? = null,
    // Sort mode for the interface list
    val sortMode: DiscoveredInterfacesSortMode = DiscoveredInterfacesSortMode.AVAILABILITY_AND_QUALITY,
    // Discovery settings (from DataStore - user preference)
    val discoverInterfacesEnabled: Boolean = false,
    val autoconnectCount: Int = 0,
    /** When true, auto-connect only accepts interfaces that announced IFAC. */
    val autoconnectIfacOnly: Boolean = false,
    /** Interface mode for auto-connected discovered interfaces. null = RNS default. */
    val autoconnectInterfaceMode: String? = null,
    // Runtime status (from RNS - current state)
    val isDiscoveryEnabled: Boolean = false,
    // Bootstrap interfaces that enable discovery
    val bootstrapInterfaceNames: List<String> = emptyList(),
    // Service is currently restarting
    val isRestarting: Boolean = false,
    // A discovery-settings change (autoconnect count and/or interface mode)
    // has been made that requires a Reticulum restart to take effect, but the
    // user has not yet tapped Apply. Only ever true on the restart-only
    // (Python) backend; the hot-reload backend applies these changes live.
    val pendingDiscoveryRestart: Boolean = false,
    // Currently auto-connected interface endpoints (e.g., "host:port")
    val autoconnectedEndpoints: Set<String> = emptySet(),
    // Free-form search filter, matched against interface name + reachableOn + type.
    val searchQuery: String = "",
    // Multi-select type filter. Empty set = no filtering (all types shown).
    val typeFilters: Set<DiscoveredInterfaceTypeFilter> = emptySet(),
    // When true, only show interfaces that announced an IFAC network name.
    val ifacOnly: Boolean = false,
)
