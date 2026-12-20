package network.columba.app.ui.screens

import android.bluetooth.BluetoothAdapter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import network.columba.app.data.database.entity.InterfaceEntity
import network.columba.app.rns.host.manager.CurrentTransport
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the reachability variants of the `InterfaceManagementScreen.kt` rows
 * (issue 079).
 *
 * **This is the row-level layer, not the screen-level one.** [InterfaceManagementScreen] resolves
 * its import view model with a body-level `hiltViewModel<InterfaceImportViewModel>()`; mounting it
 * needs a seeded-`ViewModelStoreOwner` rig above the screen — the one main's `SettingsScreenHarness`
 * (PR #1432, merged after this branch's base) proves for the same shape, documented in
 * `.scratch/ui-extraction-harness/findings/harness-wave3-hiltviewmodel-in-body-and-capability-gates.md`.
 * The rig is not built here yet — issue 079 records the screen-level layer as the follow-up.
 * The screen's Scaffold (its top bar back action and the + FAB) is therefore NOT characterized
 * here. What is characterized is the row the screen repeats: [InterfaceCard], which carries the
 * per-interface enable switch — the screen's only row-level primary action — under the two
 * conditions the plan pins (2x font, short landscape window).
 *
 * Reachability contract, asserted against the harness window the runner establishes:
 * - the first card's switch sits inside the window with no scrolling at all, so a card that grows
 *   strands its enable/disable control below the fold instead of failing here;
 * - the last card of a list that genuinely overflows the window is reachable by
 *   `performScrollToIndex`, lands inside the window, and is still an interactive row.
 *
 * The switch is looked up in the **unmerged** tree: the card is `combinedClickable`, which merges
 * its descendants' semantics into the card node, so a toggleable lookup in the merged tree cannot
 * reliably name the switch. Rows are addressed by a substring matcher on the display name for the
 * same reason: an exact-text lookup of the row's own `Text` is not a stable handle on the row.
 */
abstract class InterfaceManagementCardReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** The list as `InterfaceManagementScreen` builds it: same content padding, spacing and row wiring. */
    @Composable
    protected fun InterfaceCardList() {
        LazyColumn(
            modifier = Modifier.testTag(VIEWPORT_TAG),
            contentPadding =
                PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = 88.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(CARDS, key = { it.id }) { entity ->
                InterfaceCard(
                    interfaceEntity = entity,
                    onClick = {},
                    onClickLabel = "View interface details",
                    onLongClick = {},
                    onLongClickLabel = "Interface actions",
                    onToggle = {},
                    bluetoothState = BluetoothAdapter.STATE_ON,
                    blePermissionsGranted = true,
                    currentTransport = CurrentTransport.WIFI_LIKE,
                    isOnline = true,
                )
            }
        }
    }

    protected fun rowNode(label: String) =
        composeRule
            .onAllNodes(hasText(label, substring = true))
            .onFirst()

    protected fun assertRowsReachable() {
        // The frame has to be tight, or the scroll below proves nothing: the last row must start out
        // of reach. Composed is not the same as visible — a lazy list composes past its viewport — so
        // this compares the last row's bounds with the list's viewport instead of counting nodes.
        val viewport =
            composeRule.onNode(hasTestTag(VIEWPORT_TAG)).fetchSemanticsNode("viewport").boundsInRoot
        val lastRowBeforeScroll =
            composeRule.onAllNodes(hasText(LAST_CARD, substring = true)).fetchSemanticsNodes()
        assertTrue(
            "the last row overlapped the viewport at $viewport before any scrolling, so this " +
                "characterization never has to scroll and its reachability claims would be vacuous",
            lastRowBeforeScroll.none { it.boundsInRoot.overlaps(viewport) },
        )
        // the first row's primary action must already be on screen
        assertWithinWindow(toggles()[0])

        composeRule.onNode(hasScrollAction()).performScrollToIndex(CARD_COUNT - 1)

        rowNode(LAST_CARD).assertExists()
        assertWithinWindow(rowNode(LAST_CARD))
        // the scrolled-to row must still be an interactive row, not just visible text
        val composed = toggles()
        val nodes = composed.fetchSemanticsNodes()
        assertTrue(
            "no toggleable row was composed after scrolling to index ${CARD_COUNT - 1}",
            nodes.isNotEmpty(),
        )
        assertWithinWindow(composed[nodes.size - 1])
    }

    /** Every composed row's switch, in row order; a row that is not composed has no node. */
    private fun toggles() = composeRule.onAllNodes(isToggleable(), useUnmergedTree = true)

    companion object {
        /** Tag on the list itself: its bounds are the viewport the reachability contract measures. */
        private const val VIEWPORT_TAG = "interface-management-card-reachability-viewport"

        /**
         * Enough cards that the list overflows both frames with margin: at 1x a card is ~90dp, so
         * the 320dp landscape frame shows three, and the 800dp large-font frame — where the same
         * card measures roughly 125dp — still has to scroll.
         */
        const val CARD_COUNT = 8

        /** The row that must start out of reach: derived, so it cannot drift from [CARD_COUNT]. */
        val LAST_CARD = "Interface $CARD_COUNT"

        val CARDS: List<InterfaceEntity> =
            (1..CARD_COUNT).map { index ->
                InterfaceEntity(
                    id = index.toLong(),
                    name = "Interface $index",
                    type = "TCPClient",
                    enabled = true,
                    configJson = """{"target_host":"10.0.0.$index","target_port":4242}""",
                )
            }
    }
}
