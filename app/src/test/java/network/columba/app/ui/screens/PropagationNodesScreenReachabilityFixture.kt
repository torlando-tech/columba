package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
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
 * and the scroll offset ends within one viewport of the maximum (so the assertion really
 * looked at the tail of the list rather than at its top).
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

        val afterScroll = scroller.fetchSemanticsNode("node list scroller").scrollRange()
        val viewportHeight = scroller.fetchSemanticsNode("node list scroller").boundsInRoot.height
        assertTrue(
            "After scrolling to the last node's Remove the list reports offset=${afterScroll?.first} " +
                "of max=${afterScroll?.second} with a ${viewportHeight}px viewport; the scroll must " +
                "finish within one screenful of the end, so this really is the tail of the list.",
            afterScroll != null &&
                afterScroll.first > 0f &&
                afterScroll.second - afterScroll.first <= viewportHeight,
        )
    }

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
