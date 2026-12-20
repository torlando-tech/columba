package network.columba.app.ui.model

import androidx.compose.runtime.Immutable
import network.columba.app.rns.api.model.NetworkRestriction
import network.columba.app.viewmodel.UiMessage

/**
 * State for the interface configuration dialog.
 */
@Immutable
data class InterfaceConfigState(
    val name: String = "",
    val type: String = "AutoInterface",
    val enabled: Boolean = true,
    // AutoInterface fields
    val groupId: String = "",
    val discoveryScope: String = "link",
    val discoveryPort: String = "",
    val dataPort: String = "",
    // TCPClient fields
    val targetHost: String = "",
    val targetPort: String = "4242",
    val networkName: String = "",
    val passphrase: String = "",
    val passphraseVisible: Boolean = false,
    // SOCKS5 proxy fields (for Tor/.onion connectivity)
    val socksProxyEnabled: Boolean = false,
    val socksProxyHost: String = "127.0.0.1",
    val socksProxyPort: String = "9050",
    // AndroidBLE fields
    val deviceName: String = "",
    val maxConnections: String = "7",
    val blePowerPreset: String = "balanced",
    val bleDiscoveryIntervalMs: String = "5000",
    val bleDiscoveryIntervalIdleMs: String = "30000",
    val bleScanDurationMs: String = "10000",
    val bleAdvertisingRefreshIntervalMs: String = "60000",
    // TCPServer fields
    val listenIp: String = "0.0.0.0",
    val listenPort: String = "4242",
    // RNode fields
    val targetDeviceName: String = "",
    // "classic" or "ble"
    val connectionMode: String = "classic",
    // Hz
    val frequency: String = "915000000",
    // Hz
    val bandwidth: String = "125000",
    // dBm
    val txPower: String = "7",
    val spreadingFactor: String = "7",
    val codingRate: String = "5",
    // Short-term airtime limit % (optional)
    val stAlock: String = "",
    // Long-term airtime limit % (optional)
    val ltAlock: String = "",
    // Common fields
    val mode: String = "roaming",
    // Network transport restriction: "any", "wifi_only", or "cellular_only".
    // Stored as a string (matching the JSON wire form) so the existing copy()-based
    // dialog plumbing keeps working without an enum import for every screen.
    // Null is the untouched sentinel. Save resolves it to the active type's default,
    // while edit state and explicit selector choices remain non-null.
    val networkRestriction: String? = null,
    // Validation
    val nameError: UiMessage? = null,
    val targetHostError: UiMessage? = null,
    val targetPortError: UiMessage? = null,
    val discoveryPortError: UiMessage? = null,
    val dataPortError: UiMessage? = null,
    val deviceNameError: UiMessage? = null,
    val maxConnectionsError: UiMessage? = null,
    val targetDeviceNameError: String? = null,
    val frequencyError: String? = null,
    val bandwidthError: String? = null,
    val txPowerError: String? = null,
    val spreadingFactorError: String? = null,
    val codingRateError: String? = null,
    val listenIpError: UiMessage? = null,
    val listenPortError: UiMessage? = null,
    val socksProxyHostError: UiMessage? = null,
    val socksProxyPortError: UiMessage? = null,
) {
    /**
     * Whether the network-restriction selector should render for this state's interface
     * type. False for non-IP transports — `AndroidBLE` is always out-of-band, and `RNode`
     * only rides IP when configured for TCP/Wi-Fi.
     */
    val networkRestrictionApplies: Boolean
        get() = when (type) {
            "AndroidBLE" -> false
            "RNode" -> connectionMode == "tcp"
            else -> true
        }

    /** Restriction shown before the user makes an explicit selection. */
    val effectiveNetworkRestriction: String
        get() = networkRestriction ?: defaultNetworkRestriction(type).value
}

/**
 * The active type's default transport restriction. Shared with
 * `InterfaceManagementViewModel`, which applies the same default on save.
 */
fun defaultNetworkRestriction(type: String): NetworkRestriction =
    if (type == "AutoInterface") NetworkRestriction.WIFI_ONLY else NetworkRestriction.ANY
