package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.rns.api.model.DiscoveredInterface
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.viewmodel.DiscoveredInterfacesState
import network.columba.app.viewmodel.DiscoveredInterfacesViewModel
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared layer-C fixture for [DiscoveredInterfacesScreen] (issue 075): renders the
 * real screen over a ViewModel seam pinned to a populated state (settings card
 * enabled, status summary, sort selector, search row, then a radio card and a TCP
 * card last), then pins the reachability contract: the two top-bar actions (back,
 * refresh) sit inside the harness window without scrolling, and the primary action
 * of the last content row — `Add to Config` on the last card — becomes
 * window-intersecting after scrolling there in the `LazyColumn`.
 */
abstract class DiscoveredInterfacesScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    protected fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    protected fun populatedViewModel(): DiscoveredInterfacesViewModel {
        val state =
            DiscoveredInterfacesState(
                isLoading = false,
                interfaces = listOf(radioInterface, tcpInterface),
                originalInterfaces = listOf(radioInterface, tcpInterface),
                availableCount = 2,
                isDiscoveryEnabled = true,
                discoverInterfacesEnabled = true,
                autoconnectCount = 2,
            )
        return mockk<DiscoveredInterfacesViewModel>().apply {
            every { this@apply.state } returns MutableStateFlow(state)
            every { calculateDistance(any()) } returns null
            every { isAutoconnected(any()) } returns false
        }
    }

    protected fun assertReachability() {
        assertWithinWindow(composeRule.onNodeWithContentDescription(resText(R.string.back)))
        assertWithinWindow(
            composeRule.onNodeWithContentDescription(resText(R.string.iface_refresh)),
        )
        // LazyColumn items: 0 settings, 1 summary, 2 sort selector, 3 search row,
        // 4 radio card, 5 TCP card — the last card is not composed until scrolled to.
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(5)
        val addToConfig =
            composeRule.onNodeWithText(resText(R.string.iface_disc_add_to_config))
        addToConfig.performScrollTo()
        assertWithinWindow(addToConfig)
    }

    private companion object {
        val radioInterface =
            DiscoveredInterface(
                name = "lora-hill",
                type = "RNodeInterface",
                transportId = null,
                networkId = null,
                status = "available",
                statusCode = 1000,
                lastHeard = 0,
                heardCount = 2,
                hops = 0,
                stampValue = 0,
                reachableOn = null,
                port = null,
                frequency = 433_775_000L,
                bandwidth = 125_000,
                spreadingFactor = 9,
                codingRate = 8,
                modulation = "LoRa",
                channel = null,
                latitude = 60.12345,
                longitude = -150.54321,
                height = null,
            )

        val tcpInterface =
            DiscoveredInterface(
                name = "edge-gw",
                type = "TCPClientInterface",
                transportId = "aabbccddeeff00112233",
                networkId = "net-edge",
                status = "available",
                statusCode = 1000,
                lastHeard = 0,
                heardCount = 7,
                hops = 2,
                stampValue = 4200,
                reachableOn = "10.0.4.9",
                port = 4242,
                frequency = null,
                bandwidth = null,
                spreadingFactor = null,
                codingRate = null,
                modulation = null,
                channel = null,
                latitude = null,
                longitude = null,
                height = null,
            )
    }
}
