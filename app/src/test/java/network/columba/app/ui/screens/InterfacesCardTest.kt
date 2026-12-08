package network.columba.app.ui.screens

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.InterfaceInfo
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [InterfacesCard]: Robolectric over the real production composable
 * (`IdentityScreen.kt:349-497`), with recorders for the two navigation callbacks and a real list of
 * [InterfaceInfo] values in. The card owns one piece of state - `selectedInterface`, which drives the per-row
 * detail dialog - and each row's `onClick` is derived from that interface's state at `:411-429`, so the
 * derivation is what this file pins.
 *
 * The derivation has three arms and all three are user-visible: an RNode interface *with* a `DebugViewModel`
 * navigates to stats, an offline or failing interface opens the explanation dialog, and anything else gets
 * `onClick = null`. The `viewModel != null` guard (`:414`) is characterized from the other side - the card is
 * rendered with the argument omitted, its `null` default (`:351`) being the only way to exercise it without a
 * Hilt graph - and it proves the guard is load-bearing: an online RNode row still renders its chevron, but
 * the card gains no click target, so the chevron is not a promise the card can keep while the stats route is
 * unreachable.
 *
 * The dialog half is pinned both ways: offline and failed interfaces pick different titles and different body
 * copy (`:450-487`), the failed dialog carries the interface's own error string through (`:466`), and `OK`
 * clears the selection (`:491`) so the next row opens with its own problem. Names are counted rather than
 * looked up while a dialog is open, because the row and the dialog show the same string at the same time.
 *
 * `InterfacesCardLogicTest.kt` pins the underlying `InterfaceInfo` predicates
 * (`isClickable`/`getDialogTitleRes`/`getIconType`) without a composition; this is the render side.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class InterfacesCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val context: Context = ApplicationProvider.getApplicationContext()

    private class Recorder {
        var manageCalls = 0
        val statsIds = mutableListOf<Long>()
    }

    // ========== Header ==========

    /** The header count comes from the list's size, and every entry in the list is rendered. */
    @Test
    fun headerCountsTheInterfacesItRenders() {
        renderCard(listOf(ONLINE_RNODE, OFFLINE_TCP), Recorder())

        composeRule.onNodeWithText(context.getString(R.string.identity_network_interfaces_count, 2)).assertIsDisplayed()
        composeRule.onNodeWithText(ONLINE_RNODE.name).assertIsDisplayed()
        composeRule.onNodeWithText(OFFLINE_TCP.name).assertIsDisplayed()
    }

    /** Empty list: the placeholder takes the body, the header still says zero, and no row appears. */
    @Test
    fun emptyListShowsThePlaceholderInsteadOfRows() {
        renderCard(emptyList(), Recorder())

        composeRule.onNodeWithText(context.getString(R.string.identity_network_interfaces_count, 0)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.identity_no_interfaces_configured)).assertIsDisplayed()
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
    }

    // ========== Manage route ==========

    /**
     * The header's settings icon is the card's only route into interface management, and it must not also
     * raise a per-interface dialog on the way.
     */
    @Test
    fun manageButtonRaisesTheManagementRouteOnceAndOpensNoDialog() {
        val recorder = Recorder()
        renderCard(listOf(OFFLINE_TCP), recorder)

        composeRule.onNodeWithContentDescription(context.getString(R.string.identity_manage_interfaces)).performClick()

        assertEquals(1, recorder.manageCalls)
        composeRule.onNodeWithText(context.getString(R.string.identity_interface_offline)).assertDoesNotExist()
    }

    // ========== Row derivation ==========

    /**
     * An online non-RNode interface takes the `else -> null` arm (`:428`), leaving the manage icon as the
     * card's only click target.
     */
    @Test
    fun onlineNonRNodeRowAddsNoClickTarget() {
        renderCard(listOf(ONLINE_TCP), Recorder())

        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
    }

    /**
     * With `viewModel` left at its default the RNode arm cannot be taken, so an online RNode gets `null` too:
     * the chevron from `showChevron = isRNode` (`:430`) still renders, but the card has no second click target
     * and the stats sink stays silent. An extraction that drops the guard and always navigates fails here
     * rather than shipping a tap into a nonexistent route.
     */
    @Test
    fun onlineRNodeWithoutTheViewModelShowsItsChevronButOffersNoClickTarget() {
        val recorder = Recorder()
        renderCard(listOf(ONLINE_RNODE), recorder)

        composeRule.onNodeWithContentDescription(context.getString(R.string.identity_view_details)).assertIsDisplayed()
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
        assertEquals(emptyList<Long>(), recorder.statsIds)
    }

    /**
     * The offline branch is checked before `else`, so it also wins for an RNode (which would otherwise be a
     * navigation candidate): tapping an offline RNode explains it instead of doing nothing.
     */
    @Test
    fun offlineRNodeRowOpensTheExplanationEvenThoughRNodesNormallyNavigate() {
        renderCard(listOf(OFFLINE_RNODE), Recorder())

        composeRule.onNodeWithText(OFFLINE_RNODE.name).performClick()

        composeRule.onNodeWithText(context.getString(R.string.identity_interface_offline)).assertIsDisplayed()
    }

    // ========== Dialog ==========

    /**
     * Offline row tap: offline title plus both offline lines, and none of the failure copy. The name appears
     * twice - once as the row, once in the dialog (`:454`) - which is what the counts pin.
     */
    @Test
    fun offlineInterfaceRowOpensTheOfflineExplanationDialog() {
        renderCard(listOf(OFFLINE_TCP, ONLINE_TCP), Recorder())

        composeRule.onNodeWithText(OFFLINE_TCP.name).performClick()

        composeRule.onNodeWithText(context.getString(R.string.identity_interface_offline)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.identity_interface_offline_desc)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.identity_interface_offline_hint)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.identity_interface_failed_to_start)).assertDoesNotExist()
    }

    /**
     * A failed interface gets the failure dialog with the interface's own error string carried through
     * (`:466`) - the one line that says which problem the user has - and not the offline body, whose advice
     * contradicts it.
     */
    @Test
    fun failedInterfaceDialogCarriesTheErrorAndTheConflictHint() {
        renderCard(listOf(FAILED_RNODE), Recorder())

        composeRule.onNodeWithText(FAILED_RNODE.name).performClick()

        composeRule.onNodeWithText(context.getString(R.string.identity_interface_failed)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.identity_interface_failed_to_start)).assertIsDisplayed()
        composeRule.onNodeWithText(FAILED_ERROR).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.identity_interface_conflict)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.identity_interface_offline_desc)).assertDoesNotExist()
    }

    /**
     * `OK` clears `selectedInterface` (`:491`), so the next row opens with its own explanation rather than the
     * previous interface's. Counted by name: the selected interface's name reads twice while its dialog is up
     * (row + dialog line) and once otherwise.
     */
    @Test
    fun okClearsTheSelectionAndTheNextRowOpensItsOwnDialog() {
        renderCard(listOf(OFFLINE_TCP, FAILED_RNODE), Recorder())

        composeRule.onNodeWithText(OFFLINE_TCP.name).performClick()
        composeRule.onAllNodesWithText(OFFLINE_TCP.name).assertCountEquals(2)
        composeRule.onAllNodesWithText(FAILED_RNODE.name).assertCountEquals(1)

        composeRule.onNodeWithText(context.getString(R.string.identity_ok)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.identity_interface_offline)).assertDoesNotExist()

        composeRule.onNodeWithText(FAILED_RNODE.name).performClick()
        composeRule.onAllNodesWithText(FAILED_RNODE.name).assertCountEquals(2)
        composeRule.onAllNodesWithText(OFFLINE_TCP.name).assertCountEquals(1)
        composeRule.onNodeWithText(context.getString(R.string.identity_interface_failed)).assertIsDisplayed()
    }

    // ========== Rig ==========

    private fun renderCard(
        interfaces: List<InterfaceInfo>,
        recorder: Recorder,
    ) {
        composeRule.setContent {
            MaterialTheme {
                InterfacesCard(
                    interfaces = interfaces,
                    onNavigateToInterfaceStats = { recorder.statsIds += it },
                    onNavigateToInterfaceManagement = { recorder.manageCalls++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    companion object {
        private val ONLINE_RNODE = InterfaceInfo(name = "RNode E517", type = "RNodeInterface", online = true)

        private val OFFLINE_RNODE = ONLINE_RNODE.copy(online = false)

        private val ONLINE_TCP = InterfaceInfo(name = "Laptop Tunnel", type = "TCPClientInterface", online = true)

        private val OFFLINE_TCP = InterfaceInfo(name = "Gateway Link", type = "TCPClientInterface", online = false)

        private const val FAILED_ERROR = "OSError: [Errno 98] Address already in use"

        private val FAILED_RNODE =
            InterfaceInfo(name = "Serial Radio", type = "RNodeInterface", online = false, error = FAILED_ERROR)
    }
}
