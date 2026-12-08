package network.columba.app.ui.screens

import android.app.Application
import android.bluetooth.BluetoothAdapter
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.data.database.entity.InterfaceEntity
import network.columba.app.rns.host.manager.CurrentTransport
import network.columba.app.test.HARNESS_WINDOW_TAG
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertHarnessWindowFitsViewport
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withPhoneWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared layer-C wiring for the rows of `InterfaceManagementScreen.kt` — the enable switch of
 * [InterfaceCard], the only primary action a row owns (issue 182; issue 079 shipped the same pair as
 * `InterfaceManagementCard*`, a name no composable answers to, so nothing in the definition-of-done
 * audit could match it: `.scratch/ui-extraction-harness/capstone/PRE-STATE.md` §1).
 *
 * **Row level, not screen level.** [InterfaceManagementScreen] calls `hiltViewModel<InterfaceImportViewModel>()`
 * in its body (`InterfaceManagementScreen.kt:133`), so it cannot be composed outside a Hilt graph and
 * the screen's own Scaffold — its back action and its `+` FAB — stays uncharacterized (issue 079
 * records the same limit). The row is what the screen repeats and what carries the per-interface
 * enable switch, so that is what these classes measure under the two conditions layer C pins.
 *
 * The contract, asserted against the harness window the runner establishes:
 * 1. the list genuinely overflows that window — fewer of its rows are composed than the data has, so
 *    the scroll below is not decoration;
 * 2. the first row's switch is inside the window with no scrolling at all, i.e. a card that grows
 *    strands its control here rather than silently;
 * 3. after `performScrollToIndex` the last row and its switch are wholly inside the window, and
 *    tapping that switch still reaches `onToggle` — visible-but-dead is not reachable.
 *
 * Both measured rows carry a network-restriction chip — row 1 an allowed one (its `wifi_only`
 * restriction matches the fixture's [CurrentTransport.WIFI_LIKE] transport), the last row a paused one
 * (`cellular_only`, which that transport excludes) — because the chip line is the growth an interface
 * card picks up with no change to its status text. Each chip's own label is asserted to sit inside its
 * row and inside the window, so the class cannot quietly regress to measuring chip-less cards.
 *
 * Measured on unmodified production in these two frames (xhdpi, `@GraphicsMode(NATIVE)`, unclipped dp):
 *
 * ```
 *                     411x891 phone frame          640x320 landscape band
 * card at 1x          8 … 104 (h 96)               8 … 104 (h 96)
 *  … with chip line   8 … 124 (h 116)              8 … 124 (h 116)
 * card at 2x          8 … 146 (h 138)              8 … 146 (h 138)
 *  … with chip line   8 … 190 (h 182)              8 … 190 (h 182)
 * rows composed at 1x all 8 — nothing to reach     3 of 8
 * rows composed at 2x 6 of 8                       2 of 8
 * switch (row 1) at 2x  y  99 … 131                y  99 … 131
 * chip   (row 1) at 2x  y 138 … 170                y 138 … 170
 * ```
 *
 * The 1x phone frame is why [MIN_COMPOSED_ROWS] and the count in [assertListOverflowsTheFrame] exist:
 * the six plain cards, the two carrying a chip line, and their 8dp spacing end at 872dp inside an 891dp
 * window, so a reachability claim there would be about a list that never scrolls.
 *
 * Containment is unclipped and strict, not the shared `assertWithinWindow` overlap test, which a node
 * sharing one pixel with the frame satisfies (finding
 * `assert-within-window-only-requires-overlap.md`); the shared helper still runs first, because it is
 * what proves the node belongs to the harness window rather than to another composition. Bounds are
 * unclipped so a row hanging past the window edge cannot report itself as exactly the band it is
 * visible in.
 *
 * The runners are `InterfaceCardFontScaleTest` / `InterfaceCardLandscapeTest` — one class per file,
 * because CI's shard discovery selects files by their `Test.kt` suffix (plan §0.11).
 */
abstract class InterfaceCardReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every `onToggle` argument, in call order — the row's only observable effect. */
    protected val toggleCalls = mutableListOf<Boolean>()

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
                    onToggle = { enabled -> toggleCalls += enabled },
                    bluetoothState = BluetoothAdapter.STATE_ON,
                    blePermissionsGranted = true,
                    currentTransport = CurrentTransport.WIFI_LIKE,
                    isOnline = true,
                )
            }
        }
    }

    /** Render [InterfaceCardList] in a [widthDp]x[heightDp] window whose sp sizes resolve at [scale]. */
    protected fun renderInWindow(
        widthDp: Int,
        heightDp: Int,
        scale: Float,
    ) {
        composeRule.setContent {
            MaterialTheme {
                withPhoneWindow(widthDp, heightDp) {
                    WithFontScale(scale) {
                        InterfaceCardList()
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.assertHarnessWindowFitsViewport(widthDp, heightDp)
    }

    /** The reachability contract, in order: overflow proof, both ends of the list, live control. */
    protected fun assertRowsReachable() {
        assertListOverflowsTheFrame()
        assertWhollyInWindow(
            chipInRow(FIRST_CARD, resText(R.string.interface_restriction_wifi_only)),
            "the first row's restriction chip, unscrolled",
        )
        assertWhollyInWindow(switchInRow(FIRST_CARD), "the first row's enable switch, unscrolled")
        composeRule.onNode(hasScrollAction()).performScrollToIndex(CARD_COUNT - 1)
        assertWhollyInWindow(rowNode(LAST_CARD), "the last row after scrolling to it")
        assertWhollyInWindow(
            chipInRow(LAST_CARD, resText(R.string.interface_restriction_cellular_only_paused)),
            "the last row's restriction chip, after scrolling to it",
        )
        val lastSwitch = switchInRow(LAST_CARD)
        assertWhollyInWindow(lastSwitch, "the last row's enable switch after scrolling to it")
        // A switch that is merely inside the window but cannot be hit is not reachable.
        lastSwitch.performClick()
        assertEquals(
            "tapping the enable switch of the scrolled-to row must reach `onToggle` once with the " +
                "negated state (the card's entity is enabled)",
            listOf(false),
            toggleCalls,
        )
    }

    /**
     * The list has to overflow the frame the runner set, or every "reachable after scrolling" claim below
     * is vacuous. Rows are counted in the merged tree, where one node is one card: a `LazyColumn`
     * composes from the top of its viewport and stops when the frame is full, so fewer composed rows than
     * the data has means the tail is below the fold. The list's own box is checked against the harness
     * window first, so "inside the list" and "inside the window" are the same statement.
     */
    protected fun assertListOverflowsTheFrame() {
        val list = composeRule.onNode(hasTestTag(VIEWPORT_TAG)).getUnclippedBoundsInRoot()
        val frame = composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()
        assertTrue(
            "the list occupies $list, not the harness window $frame: the reachability claims below " +
                "would be measured against a scroll container the user does not have",
            list.left >= frame.left - CONTAINMENT_TOLERANCE_DP &&
                list.top >= frame.top - CONTAINMENT_TOLERANCE_DP &&
                list.right <= frame.right + CONTAINMENT_TOLERANCE_DP &&
                list.bottom <= frame.bottom + CONTAINMENT_TOLERANCE_DP,
        )
        val composed = composeRule.onAllNodes(hasText(ROW_PREFIX, substring = true)).fetchSemanticsNodes()
        assertTrue(
            "no interface row rendered in this window: the list did not lay out, so there is no " +
                "reachability here to characterise",
            composed.size >= MIN_COMPOSED_ROWS,
        )
        assertTrue(
            "all $CARD_COUNT interface rows are composed in this window, so nothing has to scroll and " +
                "the reachability claims below would be vacuous",
            composed.size < CARD_COUNT,
        )
    }

    /** A node's whole measured box inside the harness window, plus the shared overlap/lineage check. */
    protected fun assertWhollyInWindow(
        node: SemanticsNodeInteraction,
        what: String,
    ) {
        assertWithinWindow(node)
        val bounds = node.getUnclippedBoundsInRoot()
        val frame = composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()
        assertTrue(
            "$what at $bounds is not wholly inside the harness window $frame — the control is " +
                "partly outside the window a user has, which the shared overlap check alone would pass",
            bounds.left >= frame.left - CONTAINMENT_TOLERANCE_DP &&
                bounds.top >= frame.top - CONTAINMENT_TOLERANCE_DP &&
                bounds.right <= frame.right + CONTAINMENT_TOLERANCE_DP &&
                bounds.bottom <= frame.bottom + CONTAINMENT_TOLERANCE_DP,
        )
    }

    /**
     * The row carrying [rowLabel]. [InterfaceCard] is `combinedClickable`, which merges its descendants
     * into the card node, so the row itself is the addressable handle and the switch inside it has to be
     * found in the unmerged tree — by the band it sits in, because the list composes only part of itself
     * and node indices drift with the scroll position.
     */
    protected fun rowNode(rowLabel: String) =
        composeRule
            .onAllNodes(hasText(rowLabel, substring = true))
            .onFirst()

    private fun switchInRow(rowLabel: String): SemanticsNodeInteraction {
        val band = rowNode(rowLabel).fetchSemanticsNode("row $rowLabel").boundsInRoot
        val switches = composeRule.onAllNodes(isToggleable(), useUnmergedTree = true)
        val index =
            switches
                .fetchSemanticsNodes()
                .indexOfFirst { it.boundsInRoot.top >= band.top && it.boundsInRoot.bottom <= band.bottom }
        assertTrue(
            "no switch was composed inside row '$rowLabel' ($band): the row rendered without its " +
                "enable control, or the row lookup matched something that is not a card",
            index >= 0,
        )
        return switches[index]
    }

    /**
     * The restriction chip carrying [label] inside row [rowLabel], found in the unmerged tree for the
     * same reason as the switch — and asserted to exist, because the chip line is the growth that
     * strands an enable switch: measuring plain chip-less cards here would characterize a card shape
     * these classes do not describe.
     */
    private fun chipInRow(
        rowLabel: String,
        label: String,
    ): SemanticsNodeInteraction {
        val band = rowNode(rowLabel).fetchSemanticsNode("row $rowLabel").boundsInRoot
        val chips = composeRule.onAllNodes(hasText(label, substring = false), useUnmergedTree = true)
        val index =
            chips
                .fetchSemanticsNodes()
                .indexOfFirst { it.boundsInRoot.top >= band.top && it.boundsInRoot.bottom <= band.bottom }
        assertTrue(
            "no '$label' chip rendered inside row '$rowLabel' ($band): the reachability numbers below " +
                "would be measured on a card without the restriction line",
            index >= 0,
        )
        return chips[index]
    }

    protected fun resText(
        @StringRes id: Int,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    companion object {
        /** Tag on the list itself: its bounds are the viewport the overflow check measures. */
        private const val VIEWPORT_TAG = "interface-card-reachability-viewport"

        /**
         * Enough cards that both frames overflow with margin: the 320dp landscape band shows three of
         * them at 1x, and the 891dp large-font phone frame — where the same card measures roughly 1.7x
         * taller — still has to scroll to reach the last. [MIN_COMPOSED_ROWS] and the composed-row count
         * in [assertListOverflowsTheFrame] are what prove that, not this number.
         */
        const val CARD_COUNT = 8

        /** The row that must start out of reach: derived, so it cannot drift from [CARD_COUNT]. */
        val LAST_CARD = "Interface $CARD_COUNT"

        /** The row whose switch must already be on screen. */
        const val FIRST_CARD = "Interface 1"

        /** Every row name starts with this, so one merged-tree lookup counts the composed cards. */
        private const val ROW_PREFIX = "Interface "

        /** Below this nothing rendered at all, which is a broken test rather than a short window. */
        private const val MIN_COMPOSED_ROWS = 1

        /** Slack for the px→dp rounding of two independently computed edges. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /**
         * The two rows the contract measures — first and last — carry a network-restriction chip, so the
         * shape being characterized is the taller one: row 1's restriction matches the fixture's
         * [CurrentTransport.WIFI_LIKE] transport and renders the info-tone chip, row [CARD_COUNT]'s is
         * excluded by it and renders the `… · paused` chip. The rest stay unrestricted, which is what
         * the composed-row count reads as ordinary card height.
         */
        val CARDS: List<InterfaceEntity> =
            (1..CARD_COUNT).map { index ->
                // Allowed for a Wi-Fi transport / Blocked by it, in the values `NetworkRestriction` stores.
                val restriction =
                    when (index) {
                        1 -> """"network_restriction":"wifi_only","""
                        CARD_COUNT -> """"network_restriction":"cellular_only","""
                        else -> ""
                    }
                InterfaceEntity(
                    id = index.toLong(),
                    name = "Interface $index",
                    type = "TCPClient",
                    enabled = true,
                    configJson = "{$restriction\"target_host\":\"10.0.0.$index\",\"target_port\":4242}",
                )
            }
    }
}
