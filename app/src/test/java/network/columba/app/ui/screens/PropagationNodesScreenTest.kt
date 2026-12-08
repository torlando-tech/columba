package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.components.PropagationNodeRow
import network.columba.app.viewmodel.PropagationNodesUiState
import network.columba.app.viewmodel.PropagationNodesViewModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [PropagationNodesScreen] (issue 092): the screen is a pure render of
 * `viewModel.state` and only *sets* intent, so the contract pinned here is that every
 * affordance it renders reaches the ViewModel with exactly the right node key, and that the
 * affordances a state must not offer are absent.
 *
 * Covered: the back action; the active-relay card (name + 12-char hash prefix, and the
 * "None — auto-selecting" label when no relay is active); one row per preferred node with
 * "Set active now" and the short-hash line only on the inactive row; remove /
 * restriction-cycle / set-active-now routed to that one node and never to its neighbour; the
 * empty state's one-time import offer fired, and withheld when `canImportCurrent` is false.
 *
 * Drag-to-reorder is the row component's own gesture contract, pinned by
 * `PropagationNodeReorderListTest` (its synthetic-drag caveat applies here too); the add
 * dialog and its guarded hash entry live in [PropagationNodesScreenAddDialogTest].
 *
 * The ViewModel is the seam and only the methods this screen reaches are stubbed — no relaxed
 * mocks, so a call the screen has no business making fails the test that made it.
 */
@RunWith(RobolectricTestRunner::class)
// Robolectric's default 320dp screen leaves the bottom row's trailing Remove under the Scaffold
// FAB and the empty state's import button below the window — where a tap silently no-ops — and
// this class pins the interaction contract. The short-window shapes are layer C's contract.
@Config(
    sdk = [34],
    qualifiers = "w411dp-h891dp",
    application = Application::class,
)
class PropagationNodesScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun backAction_click_firesOnBackClickOnce() {
        var backClicks = 0
        render(POPULATED, onBackClick = { backClicks++ })

        composeRule.onNodeWithContentDescription(resText(R.string.back)).performClick()

        assertEquals(1, backClicks)
    }

    @Test
    fun activeRelay_cardNamesTheRelayAndShowsItsHashPrefix() {
        render(POPULATED)

        composeRule.onNodeWithTag(ACTIVE_HEADER_TAG).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.propagation_currently_active)).assertIsDisplayed()
        composeRule.onNodeWithText(ACTIVE_RELAY_NAME).assertIsDisplayed()
        composeRule.onNodeWithText(ALPHA_HASH.take(12)).assertIsDisplayed()
    }

    @Test
    fun noActiveRelay_cardLabelsItAutoSelectingWithoutAHashLine() {
        render(NO_ACTIVE_RELAY)

        composeRule.onNodeWithTag(ACTIVE_HEADER_TAG).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.propagation_none_auto_selecting)).assertIsDisplayed()
        composeRule.onNodeWithText(BETA_HASH.take(12)).assertDoesNotExist()
    }

    @Test
    fun twoPreferredNodes_rendersOneRemovePerNodeAndSetActiveOnlyOnTheInactiveOne() {
        render(POPULATED)

        composeRule.onNodeWithText(ALPHA_ROW.displayName).assertIsDisplayed()
        composeRule.onNodeWithText(BETA_ROW.displayName).assertIsDisplayed()
        composeRule
            .onAllNodesWithText(resText(R.string.prop_reorder_remove))
            .assertCountEquals(2)
        composeRule.onNodeWithTag("prop_node_setactive_$ALPHA_HASH").assertDoesNotExist()
        composeRule.onNodeWithTag("prop_node_setactive_$BETA_HASH").assertIsDisplayed()
        // the short-hash line belongs to the inactive row only; the active row shows the
        // "Current relay" indicator instead
        composeRule.onNodeWithText(ALPHA_HASH.take(8)).assertDoesNotExist()
        composeRule.onNodeWithText(BETA_HASH.take(8)).assertIsDisplayed()
    }

    @Test
    fun removeAction_click_removesThatNodeOnly() {
        val viewModel = render(POPULATED)

        composeRule.onNodeWithTag("prop_node_remove_$BETA_HASH").performClick()

        verify(exactly = 1) { viewModel.remove(BETA_HASH) }
        verify(exactly = 0) { viewModel.remove(ALPHA_HASH) }
        // the list is the repository's to change: with `state` pinned the tapped row must still
        // render, so the screen cannot be quietly dropping rows itself
        composeRule.onNodeWithText(BETA_ROW.displayName).assertIsDisplayed()
    }

    @Test
    fun restrictionChip_onAnyNode_click_cyclesThatNodeToWifiOnly() {
        val viewModel = render(POPULATED)

        composeRule.onNodeWithTag("prop_node_chip_$ALPHA_HASH").performClick()

        verify(exactly = 1) { viewModel.setRestriction(ALPHA_HASH, "WIFI_ONLY") }
        verify(exactly = 0) { viewModel.setRestriction(BETA_HASH, any()) }
        // no optimistic chip flip: the label is a function of state, which the pinned flow has
        // not republished
        composeRule.onNodeWithText(resText(R.string.prop_reorder_restriction_any)).assertIsDisplayed()
    }

    @Test
    fun restrictionChip_onWifiOnlyNode_click_cyclesThatNodeToCellularOnly() {
        val viewModel = render(POPULATED)

        composeRule.onNodeWithTag("prop_node_chip_$BETA_HASH").performClick()

        verify(exactly = 1) { viewModel.setRestriction(BETA_HASH, "CELLULAR_ONLY") }
        verify(exactly = 0) { viewModel.setRestriction(ALPHA_HASH, any()) }
        // the same guard on the other starting restriction: still the persisted label
        composeRule.onNodeWithText(resText(R.string.interface_restriction_wifi_only)).assertIsDisplayed()
    }

    @Test
    fun setActiveNow_click_onInactiveNode_forcesThatNodeActive() {
        val viewModel = render(POPULATED)

        composeRule.onNodeWithTag("prop_node_setactive_$BETA_HASH").performClick()

        verify(exactly = 1) { viewModel.setActiveNow(BETA_HASH) }
        verify(exactly = 0) { viewModel.setActiveNow(ALPHA_HASH) }
        // the row never paints itself active: the flag arrives with the next state emission
        composeRule.onNodeWithTag("prop_node_setactive_$BETA_HASH").assertIsDisplayed()
    }

    @Test
    fun emptyListWithImportOffer_importTap_importsTheCurrentRelay() {
        val viewModel = render(EMPTY_WITH_IMPORT_OFFER)

        composeRule.onNodeWithText(resText(R.string.propagation_empty_title)).assertIsDisplayed()
        composeRule.onNodeWithTag(IMPORT_CURRENT_TAG).performClick()

        verify(exactly = 1) { viewModel.importCurrentRelay() }
    }

    @Test
    fun emptyListWithoutImportOffer_offersNoImportAndStaysEmpty() {
        val viewModel = render(EMPTY_WITHOUT_IMPORT_OFFER)

        composeRule.onNodeWithText(resText(R.string.propagation_empty_title)).assertIsDisplayed()
        composeRule.onNodeWithTag(IMPORT_CURRENT_TAG).assertDoesNotExist()
        verify(exactly = 0) { viewModel.importCurrentRelay() }
    }

    private fun render(
        state: PropagationNodesUiState,
        onBackClick: () -> Unit = {},
    ): PropagationNodesViewModel {
        val viewModel = mockk<PropagationNodesViewModel>()
        every { viewModel.state } returns MutableStateFlow(state)
        every { viewModel.remove(any()) } just Runs
        every { viewModel.reorder(any()) } just Runs
        every { viewModel.setRestriction(any(), any()) } just Runs
        every { viewModel.setActiveNow(any()) } just Runs
        every { viewModel.importCurrentRelay() } just Runs
        composeRule.setContent {
            MaterialTheme {
                PropagationNodesScreen(
                    onBackClick = onBackClick,
                    viewModel = viewModel,
                )
            }
        }
        composeRule.waitForIdle()
        return viewModel
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    companion object {
        private const val ALPHA_HASH = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        private const val BETA_HASH = "0fedcba9876543210fedcba987654321"
        private const val ACTIVE_HEADER_TAG = "prop_node_active_header"
        private const val IMPORT_CURRENT_TAG = "prop_node_import_current"
        private const val ACTIVE_RELAY_NAME = "Alpine Gateway"

        val ALPHA_ROW =
            PropagationNodeRow(
                destinationHash = ALPHA_HASH,
                displayName = "Alpha Gateway",
                networkRestriction = "ANY",
                isActive = true,
            )

        val BETA_ROW =
            PropagationNodeRow(
                destinationHash = BETA_HASH,
                displayName = "Beta Hills",
                networkRestriction = "WIFI_ONLY",
            )

        val POPULATED =
            PropagationNodesUiState(
                list = listOf(ALPHA_ROW, BETA_ROW),
                activeHash = ALPHA_HASH,
                activeName = ACTIVE_RELAY_NAME,
            )

        /** Preferred nodes exist but the router has resolved no active relay. */
        val NO_ACTIVE_RELAY =
            PropagationNodesUiState(
                list = listOf(BETA_ROW),
                activeHash = null,
                activeName = null,
            )

        val EMPTY_WITH_IMPORT_OFFER =
            PropagationNodesUiState(
                list = emptyList(),
                activeHash = ALPHA_HASH,
                activeName = ACTIVE_RELAY_NAME,
                canImportCurrent = true,
            )

        /** The offer was already made (or no relay exists): the affordance must not reappear. */
        val EMPTY_WITHOUT_IMPORT_OFFER =
            PropagationNodesUiState(
                list = emptyList(),
                activeHash = null,
                activeName = null,
                canImportCurrent = false,
            )
    }
}
