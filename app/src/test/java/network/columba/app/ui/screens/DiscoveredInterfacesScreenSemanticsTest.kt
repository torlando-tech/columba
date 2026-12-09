package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.rns.api.model.DiscoveredInterface
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.viewmodel.DiscoveredInterfaceTypeFilter
import network.columba.app.viewmodel.DiscoveredInterfacesState
import network.columba.app.viewmodel.DiscoveredInterfacesViewModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A of the UI extraction harness for [DiscoveredInterfacesScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1).
 *
 * Three states, recorded over a ViewModel seam (the screen's own DI boundary;
 * nothing is stubbed inside the UI):
 *  - empty + discovery off: settings card in its disabled shape + `EmptyDiscoveredCard`
 *    — the first thing a fresh install sees;
 *  - populated: the settings-card/summary/sort header stack as the rest-viewport
 *    exposes it with two cards queued below the fold; the card grammar itself
 *    (`TcpInterfaceDetails`, `RadioInterfaceDetails`, guarded action split) is pinned
 *    by layer B, their in-window reachability by layer C — asserting their semantics
 *    here would depend on how far the list viewport happens to prefetch;
 * Timestamps: every card pins `lastHeard = 0`, which the relative formatter renders as
 * the terminal "Never" string — any epoch would walk through just-now/min/hours/days and
 * drift the goldens once their bucket flips. `receivedAt`/`discoveredAt` stay 0 so the
 * absolute-formatted rows in the (never-expanded here) all-fields section do not exist
 * in the recorded tree.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DiscoveredInterfacesScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun emptyDiscovery_recordsDisabledSettingsCardAndEmptyCard() {
        render(
            DiscoveredInterfacesState(
                isLoading = false,
                isDiscoveryEnabled = false,
                discoverInterfacesEnabled = false,
            ),
        )

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "DiscoveredInterfacesScreen-emptyDiscoveryDisabled",
            state = "no interfaces discovered, runtime and setting both off",
            tree = tree,
        )
        composeRule.onNodeWithText("No Discovered Interfaces").assertIsDisplayed()
    }

    @Test
    fun populatedList_recordsHeaderStackAndBothCardShapes() {
        render(
            DiscoveredInterfacesState(
                isLoading = false,
                interfaces = listOf(tcpInterface, radioInterface),
                originalInterfaces = listOf(tcpInterface, radioInterface),
                availableCount = 1,
                unknownCount = 1,
                staleCount = 0,
                isDiscoveryEnabled = true,
                discoverInterfacesEnabled = true,
                autoconnectCount = 2,
            ),
        )

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "DiscoveredInterfacesScreen-populated",
            state =
                "settings card enabled + status summary + sort selector + search row, " +
                    "then one TCP card (host:port, IFAC row, transport id) and one radio " +
                    "card (LoRa params, location) ",
            tree = tree,
        )
        // cards sit below the list fold; whether the viewport composes them at all
        // is prefetch-scheduling, not behavior — layer C pins their reachability
    }

    @Test
    fun filterMatchNothing_recordsNoMatchesBranch() {
        render(
            DiscoveredInterfacesState(
                isLoading = false,
                interfaces = emptyList(),
                originalInterfaces = listOf(tcpInterface),
                availableCount = 1,
                searchQuery = "zzz",
                typeFilters = setOf(DiscoveredInterfaceTypeFilter.TCP),
            ),
        )

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "DiscoveredInterfacesScreen-noFilterMatches",
            state =
                "original list has one interface but the search query + TCP chip filter " +
                    "everything out: count row + NoFilterMatchesCard",
            tree = tree,
        )
        // (same rest-viewport rationale as the populated state)
    }

    private fun render(state: DiscoveredInterfacesState) {
        val viewModel = mockk<DiscoveredInterfacesViewModel>()
        every { viewModel.state } returns MutableStateFlow(state)
        every { viewModel.calculateDistance(any()) } returns null
        every { viewModel.isAutoconnected(any()) } returns false
        every { viewModel.setSortMode(any()) } just Runs
        every { viewModel.setSearchQuery(any()) } just Runs
        every { viewModel.toggleTypeFilter(any()) } just Runs
        every { viewModel.toggleIfacOnlyFilter() } just Runs
        composeRule.setContent {
            DiscoveredInterfacesScreen(onNavigateBack = {}, viewModel = viewModel)
        }
        composeRule.waitForIdle()
    }

    private fun assertSemanticsSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = File(semanticsDir(), "$name.txt")
        val rendered = "# $state\n${tree.trim()}\n"
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(rendered)
            throw AssertionError(
                "Recorded new semantics snapshot ${file.path}. Review that it carries the " +
                    "texts, click labels and states you expect, then re-run.",
            )
        }
        assertEquals(
            "Semantics drift in $name (recorded in ${file.path}; re-record only for an " +
                "intentional change):\n$rendered",
            file.readText(),
            rendered,
        )
    }

    private fun semanticsDir(): File {
        var dir = File("").absoluteFile
        while (dir.parentFile != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics")
    }

    private companion object {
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
                ifacNetname = "meshnet",
                ifacNetkey = "k-abc",
                transport = true,
                discoveryHash = "ab12cd34",
            )

        val radioInterface =
            DiscoveredInterface(
                name = "lora-hill",
                type = "RNodeInterface",
                transportId = null,
                networkId = null,
                status = "unknown",
                statusCode = 100,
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
                height = 128.0,
            )
    }
}
