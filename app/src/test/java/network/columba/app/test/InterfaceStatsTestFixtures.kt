package network.columba.app.test

import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.data.database.entity.InterfaceEntity
import network.columba.app.viewmodel.InterfaceStatsState
import network.columba.app.viewmodel.InterfaceStatsViewModel

/**
 * Shared fixtures for the `InterfaceStatsScreen` harness classes (layers A, B and C of
 * `.scratch/ui-extraction-harness/plan-harness.md`), so the semantics goldens, the interaction
 * contract and the reachability classes all render the same screen from one description of its
 * ViewModel seam.
 *
 * [viewModel] hands back the [MutableStateFlow] it pinned rather than a fixed state: the screen is
 * a pure render of `state`, so a test that clicks something can advance that flow in the command's
 * stub and assert the resulting UI instead of only the call — the observable outcome the repo's
 * detekt rule asks for.
 */
object InterfaceStatsTestFixtures {
    /** The id and type a tap on `Edit Configuration` must be routed with. */
    const val INTERFACE_ID = 7L

    /** A type the screen treats as editable (`TCPClient`, `TCPServer`, `RNode`). */
    const val EDITABLE_TYPE = "TCPClient"

    /** A type outside that set: the screen must not offer the editor for it. */
    const val NON_EDITABLE_TYPE = "Interface"

    fun entity(
        name: String = "RNode 1",
        type: String = "RNode",
        enabled: Boolean = true,
    ): InterfaceEntity =
        InterfaceEntity(
            id = INTERFACE_ID,
            name = name,
            type = type,
            enabled = enabled,
            configJson = "{}",
            displayOrder = 0,
        )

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

    fun viewModel(
        stateFlow: MutableStateFlow<InterfaceStatsState>,
    ): InterfaceStatsViewModel {
        val viewModel = mockk<InterfaceStatsViewModel>()
        every { viewModel.state } returns stateFlow
        every { viewModel.toggleEnabled() } just Runs
        every { viewModel.requestUsbPermission() } just Runs
        return viewModel
    }

    fun viewModel(
        state: InterfaceStatsState,
    ): InterfaceStatsViewModel = viewModel(MutableStateFlow(state))
}
