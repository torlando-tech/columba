package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.ui.components.PropagationNodeRow
import network.columba.app.viewmodel.PropagationNodesUiState
import network.columba.app.viewmodel.PropagationNodesViewModel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [PropagationNodesScreen] (issue 092).
 *
 * The screen splits into chrome and a scrolling body: the top bar's back action, the add FAB
 * and the active-relay card are pinned by the `Scaffold`/`Column`, while the priority list
 * owns the remaining space inside a `verticalScroll` (`PropagationNodesScreen.kt:166`), so
 * with a handful of nodes on screen the lower rows and their actions are only reachable by
 * scrolling. That makes two contracts worth pinning: the chrome survives any layout change,
 * and the last node's actions remain reachable — which is exactly what a lost `weight(1f)`
 * (an unbounded column) or a taller row strands.
 *
 * Reachability contract, asserted with eight nodes so the list genuinely overflows both the
 * large-font and the short-landscape window: back, FAB and the active-relay card sit inside
 * the harness window unscrolled; the body reports a real scroll range; after scrolling the
 * last node's Remove into view that action sits inside the window, the FAB is still inside it,
 * and at most [maxTailBelowLastActionDp] separates that action's own bottom edge from the end of the
 * list. The distance is measured from the action, not from the bottom of the viewport: the leftover
 * scroll range alone reads `0` the moment the reveal clamps at the end of the range, so bounding it —
 * the one-screenful form this fixture carried until the tail-bound sweep (issue 147) — stays green
 * with a screenful of rows appended under the last node.

 * The same distance is also bounded from below ([MIN_TAIL_BELOW_LAST_ACTION_DP]): a max bound alone
 * stays green with the clearance spacer removed, because removing it only shrinks the distance, and
 * the spacer is what keeps the last action off the FAB at the list's resting end.
 *
 * The runners live in `PropagationNodesScreenFontScaleTest` /
 * `PropagationNodesScreenLandscapeTest` — one class per file so CI's filename-based
 * test-shard discovery selects them.
 */
abstract class PropagationNodesScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /**
     * How far this variant's window may separate the last node's Remove action from the end of the
     * scrolling list: what [assertRestsAtTheEndOfTheContent] measures there on unmutated code — 4.0dp
     * at an enlarged font, 8.0dp in the short landscape window, the last row's own trailing space —
     * plus the 88dp FAB-clearance spacer that now terminates the list, plus 8dp of slack. That
     * distance is this window's row geometry, so each variant declares its own, the way the merged
     * settings-card fixtures do, rather than one worst case that would be loose enough in the
     * tighter window to hide a node under the measured action.
     */
    protected abstract val maxTailBelowLastActionDp: Dp

    protected fun pinnedNodesViewModel(): PropagationNodesViewModel {
        val viewModel = mockk<PropagationNodesViewModel>()
        val pinned =
            PropagationNodesUiState(
                list = NODES,
                activeHash = NODES.first().destinationHash,
                activeName = ACTIVE_RELAY_NAME,
            )
        every { viewModel.state } returns MutableStateFlow(pinned)
        return viewModel
    }

    protected fun assertScreenReachable() {
        assertWithinWindow(composeRule.onNodeWithContentDescription(resText(R.string.back)))
        assertWithinWindow(composeRule.onNodeWithTag(ADD_FAB_TAG))
        assertWithinWindow(composeRule.onNodeWithTag(ACTIVE_HEADER_TAG))

        val scroller = composeRule.onNode(hasScrollAction())
        val beforeScroll = scroller.fetchSemanticsNode("node list scroller").scrollRange()
        assertTrue(
            "The priority list reports scroll range $beforeScroll; eight nodes must overflow the " +
                "harness window, otherwise the reachability assertions below are vacuous.",
            beforeScroll != null && beforeScroll.second > 0f,
        )

        val lastRemove = composeRule.onNodeWithTag(removeTag(LAST_HASH))
        lastRemove.performScrollTo()

        lastRemove.assertExists()
        assertWithinWindow(lastRemove)
        assertWithinWindow(composeRule.onNodeWithTag(chipTag(LAST_HASH)))
        assertWithinWindow(composeRule.onNodeWithTag(ADD_FAB_TAG))

        assertRestsAtTheEndOfTheContent(
            scroller,
            lastRemove,
            "the last node's Remove action",
            maxTailBelowLastActionDp,
        )
    }

    /**
     * How far [control]'s own bottom edge sits from the end of [scroller]'s content, which no
     * containment check at wherever the scroll happened to stop can see: the part of the list's
     * visible foot still under the control, plus the part of the content the published axis reports as
     * still unscrolled. The sum is the same wherever the reveal stopped (finding
     * `tail-check-must-measure-from-control-edge-not-viewport.md`), and that is what makes it a bound
     * on what lies *under the control*. The axis term alone — which is what this fixture bounded, by
     * one viewport height, until the tail-bound sweep (issue 147, Group B: the widest holes in the
     * audit, ~750dp portrait) — reads `0` as soon as the last flick clamps at the end of the range, so
     * a node appended under the measured action was invisible there.
     *
     * Both terms print separately, because which of them carries the distance says where the reveal
     * stopped. `performScrollTo` leaves the control's bottom edge on the foot of the viewport, so a
     * measured run prints `0` in-band and carries the whole distance in the **axis** term — content
     * under the action that the reveal has not scrolled through, which is exactly what the one-viewport
     * bound discarded. Where the range clamps at its end the roles swap: the axis term goes to `0` and
     * the **in-band** term carries it, as empty band between the action and the foot. The sum is the
     * same distance at either stop, so one bound covers both, and a red run reads off the pair.
     *
     * The precondition is the axis's extent (`maxValue > 0`), never its mere presence: a list that fits
     * its viewport publishes an axis with zero extent (finding
     * `settings-card-may-fit-its-band-so-no-scroll-axis-is-published.md`, 130 datum), and measuring to
     * the viewport foot there counts empty band and reddens correct code.
     * [assertScreenReachable] requires a real scroll range in this same test before scrolling, so this
     * states that requirement at the measurement rather than assuming it.
     */
    private fun assertRestsAtTheEndOfTheContent(
        scroller: SemanticsNodeInteraction,
        control: SemanticsNodeInteraction,
        label: String,
        maxBelowDp: Dp,
    ) {
        val container = scroller.fetchSemanticsNode("$label: node list scroll container")
        val axis =
            requireNotNull(container.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)) {
                "$label: the priority list publishes no vertical scroll axis, so there is no scroll end " +
                    "to measure this tail claim at"
            }
        val offset = axis.value()
        val max = axis.maxValue()
        assertTrue(
            "$label: the priority list's axis reads max=$max px at offset $offset. With zero extent the " +
                "viewport foot is all empty band and a control-edge measurement against it reddens " +
                "correct code (130 datum), so this claim needs the scroll range that " +
                "assertScreenReachable requires before scrolling",
            max > 0f,
        )
        val viewportBottom = (container.boundsInRoot.bottom / density()).dp
        val controlBottom = control.getUnclippedBoundsInRoot().bottom
        val inBandBelow = viewportBottom - controlBottom
        val hiddenBelow = ((max - offset) / density()).dp
        assertTrue(
            "$label ends at y=${controlBottom.value} while the list's visible foot is " +
                "y=${viewportBottom.value} and its axis reads $offset of $max px: ${inBandBelow.value}dp " +
                "of the foot and ${hiddenBelow.value}dp of still-unscrolled content lie below it, where " +
                "at most $maxBelowDp of row content and list padding may separate the last node from the " +
                "end of the scrolling list in this window",
            inBandBelow + hiddenBelow <= maxBelowDp,
        )
        assertTrue(
            "$label must keep the clearance spacer between it and the end of the list: the distance " +
                "measured above is ${inBandBelow + hiddenBelow}, and with the spacer removed it collapses " +
                "to the last row's own trailing space (single-digit dp), which still satisfies the " +
                "$maxBelowDp max bound — this min bound is what reddens a removed spacer",
            inBandBelow + hiddenBelow >= MIN_TAIL_BELOW_LAST_ACTION_DP,
        )
    }

    /** Screen density: the axis and the clipped container rect are px, the bounds helper returns dp. */
    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources.displayMetrics.density

    /** The scroll container's `(offset, max)` in px, or null when it exposes no scroll range. */
    private fun SemanticsNode.scrollRange(): Pair<Float, Float>? {
        val range = config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) ?: return null
        return range.value() to range.maxValue()
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    companion object {
        private const val ADD_FAB_TAG = "prop_node_add_fab"
        private const val ACTIVE_HEADER_TAG = "prop_node_active_header"
        private const val ACTIVE_RELAY_NAME = "Alpine Gateway"

        /**
         * The tail's floor: the 88dp clearance spacer must exist between the last row and the end of
         * the list. The max bound alone stays green with the spacer removed (removing it only shrinks
         * the distance), so this floor is what reddens a removed spacer in both runners. 80dp
         * tolerates the row's trailing-space rounding and still reddens anything shorter than the
         * FAB's 72dp footprint plus a row's tail.
         */
        private val MIN_TAIL_BELOW_LAST_ACTION_DP: Dp = 80.dp

        /** Eight nodes: enough to overflow a 2x-font 800dp frame and a 320dp landscape window. */
        val NODES: List<PropagationNodeRow> =
            (1..8).map { index ->
                PropagationNodeRow(
                    destinationHash = "%032x".format(index),
                    displayName = "Relay $index",
                    networkRestriction = if (index % 2 == 0) "WIFI_ONLY" else "ANY",
                    isActive = index == 1,
                )
            }

        val LAST_HASH: String = NODES.last().destinationHash

        fun removeTag(hash: String): String = "prop_node_remove_$hash"

        fun chipTag(hash: String): String = "prop_node_chip_$hash"
    }
}
