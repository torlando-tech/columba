package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.core.app.ApplicationProvider
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.data.model.ConnectionType
import network.columba.app.test.BleTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.viewmodel.BleConnectionsUiState
import network.columba.app.viewmodel.BleConnectionsViewModel
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared layer-C fixture for [BleConnectionStatusScreen] (issue 068): renders the
 * real screen over a ViewModel seam pinned to three stacked connection cards,
 * then pins the reachability contract the plan asks of a screen — both primary
 * actions (back, refresh) sit inside the harness window without scrolling, and
 * the last content row (the last card's disconnect action) becomes
 * window-intersecting after a scroll.
 */
abstract class BleConnectionStatusScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    protected fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    protected fun stackedStateViewModel(): BleConnectionsViewModel {
        val connections =
            (0 until 3).map { index ->
                BleTestFixtures.createBleConnectionInfo(
                    peerName = "RNS-ReachPeer$index",
                    currentMac = "AA:BB:CC:DD:EE:0$index",
                    connectionType = if (index % 2 == 0) ConnectionType.CENTRAL else ConnectionType.PERIPHERAL,
                    rssi = -50 - index * 10,
                )
            }
        val state =
            BleConnectionsUiState.Success(
                connections = connections,
                totalConnections = connections.size,
                centralConnections = 2,
                peripheralConnections = 1,
            )
        return mockk<BleConnectionsViewModel>().apply {
            every { this@apply.uiState } returns MutableStateFlow(state)
            every { refresh() } just Runs
            every { disconnectPeer(any()) } just Runs
            every { startPeriodicRefresh() } just Runs
            every { stopPeriodicRefresh() } just Runs
        }
    }

    /**
     * Back and refresh are pinned top-bar actions and must be inside the harness
     * window as rendered; the disconnect action of the last card must become
     * window-intersecting once scrolled to (the screen body is a `LazyColumn`).
     */
    protected fun assertReachability() {
        assertWithinWindow(composeRule.onNodeWithContentDescription(resText(R.string.back)))
        assertWithinWindow(composeRule.onNodeWithContentDescription(resText(R.string.iface_refresh)))
        // Lazy composition: the third connection card (LazyColumn index 3 —
        // 0 is the summary card) is not composed until the list scrolls there.
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(3)
        val lastDisconnect = composeRule.onNodeWithTag("disconnect_button_AA:BB:CC:DD:EE:02")
        lastDisconnect.performScrollTo()
        assertWithinWindow(lastDisconnect)
    }
}
