package network.columba.app.test

import network.columba.app.viewmodel.InterfaceStatsState

/**
 * MIGRATED-COPY of the :app `InterfaceStatsTestFixtures` state builders for the moved
 * `InterfaceStatsScreen` harness classes (layers A, B and C of
 * `.scratch/ui-extraction-harness/plan-harness.md`). The Room-entity and ViewModel-stub
 * helpers stay :app-test-only; :ui tests render from state alone.
 */
object InterfaceStatsTestFixtures {
    /** The id and type a tap on `Edit Configuration` must be routed with. */
    const val INTERFACE_ID = 7L

    /** A type the screen treats as editable (`TCPClient`, `TCPServer`, `RNode`). */
    const val EDITABLE_TYPE = "TCPClient"

    /** A type outside that set: the screen must not offer the editor for it. */
    const val NON_EDITABLE_TYPE = "Interface"

    /** A live RNode with every optional reading present — the fullest render of the screen. */
    fun rnodeState(enabled: Boolean = true): InterfaceStatsState =
        InterfaceStatsState(
            interfaceId = INTERFACE_ID,
            interfaceName = "RNode 1",
            interfaceType = "RNode",
            interfaceEnabled = enabled,
            isLoading = false,
            isOnline = enabled,
            rssi = -73,
            snr = 9.4f,
            rnodeBattery = 82,
            rxBytes = 1_048_576L,
            txBytes = 2048L,
            usbDeviceId = 12,
            frequency = 433_000_000L,
            bandwidth = 125_000,
            spreadingFactor = 11,
            txPower = 14,
            codingRate = 8,
            interfaceMode = "auto",
        )

    /** A TCP client mid-connection: connection card with host:port, no radio card. */
    fun tcpState(
        enabled: Boolean = true,
        isOnline: Boolean = false,
        isConnecting: Boolean = true,
        needsUsbPermission: Boolean = false,
        type: String = EDITABLE_TYPE,
    ): InterfaceStatsState =
        InterfaceStatsState(
            interfaceId = INTERFACE_ID,
            interfaceName = "Hub Client",
            interfaceType = type,
            interfaceEnabled = enabled,
            isLoading = false,
            isOnline = isOnline,
            isConnecting = isConnecting,
            connectionMode = "tcp",
            tcpHost = "hub.example",
            tcpPort = 4242,
            rxBytes = 512L,
            txBytes = 256L,
            needsUsbPermission = needsUsbPermission,
        )
}
