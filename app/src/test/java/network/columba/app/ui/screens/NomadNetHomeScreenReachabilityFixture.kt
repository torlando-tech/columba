package network.columba.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import network.columba.app.nomadnet.NomadNetSavedSite
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.publishRootWindowInsets
import network.columba.app.test.readRootNavigationInset
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.NomadNetSitesViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared layer-C rig for [NomadNetHomeScreen] (issue 090): the tab home over a strict-mocked
 * [NomadNetSitesViewModel] in the shape where the fold bites — a Continue row plus two saved
 * pages, none of which announces a name (so every row is hash-named and identifiable).
 *
 * The reachability contract, pinned identically at 2x font and in the short landscape window:
 *  - the address field's `Go` button — the screen's primary action — sits inside the window
 *    without any scrolling, because a user who cannot submit an address cannot use the tab;
 *  - the `Continue` row, the item directly under the header, is likewise visible;
 *  - the last content row (the second saved page) may start below the fold but must come
 *    inside the window once scrolled to;
 *  - and it must come inside the window *above the app's bottom navigation bar*, not merely
 *    inside it: this tab has no `Scaffold` of its own, the activity draws the bar over its
 *    content, and the screen therefore reserves `16.dp + 80dp + systemBars` as bottom content
 *    padding. `assertWithinWindow` only requires overlap with the window, so it cannot see an
 *    occlusion by the bar — which is the recurring tab-screen bug this rig closes off.
 *
 * Named without a `Test` suffix on purpose (plan §0.11): CI derives shard membership from the
 * `*Test.kt` filename pattern, so a shared rig living in such a file would never run there.
 */
abstract class NomadNetHomeScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Strict mock: the two reads the home makes, nothing relaxed. */
    protected fun stubViewModel(): NomadNetSitesViewModel {
        val viewModel = mockk<NomadNetSitesViewModel>()
        every { viewModel.savedSites } returns MutableStateFlow(listOf(SITE_THREAD, SITE_HOME))
        every { viewModel.nodeSummary(any()) } returns flowOf(null)
        return viewModel
    }

    /**
     * Gives the host window a navigation strip of [NAVIGATION_BAR_INSET_DP], because the
     * clearance the screen must reserve is the bar *plus* the inset, and asserts the window
     * really reports it — otherwise the test would measure the inset-free case under a name
     * that claims otherwise. Returns the inset in pixels, for [assertClearOfBottomBar].
     */
    protected fun publishNavigationInset(): Int {
        val insetPx = (NAVIGATION_BAR_INSET_DP * density()).toInt()
        composeRule.activity.publishRootWindowInsets(navigationBarsPx = insetPx)
        assertEquals(
            "the published navigation inset must be the one the window reports",
            insetPx,
            composeRule.activity.readRootNavigationInset(),
        )
        return insetPx
    }

    protected fun assertReachability() {
        assertWithinWindow(composeRule.onNodeWithContentDescription("Go"))
        assertWithinWindow(composeRule.onNodeWithText(SHORT_CONTINUE))

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(SHORT_HOME))
        assertWithinWindow(composeRule.onNodeWithText(SHORT_HOME))
    }

    /**
     * The last content row and every saved row's `Menu` button must rest above the band the
     * activity's navigation bar occupies. Requires the list to be scrolled to its end first,
     * so what is measured is the resting position the screen's own bottom padding defines
     * rather than wherever a partial scroll happened to stop.
     */
    protected fun assertClearOfBottomBar(navigationInsetPx: Int) {
        val tree = composeRule.onAllNodes(isRoot())[0].snapshotTree()
        val range =
            Regex("""VerticalScrollAxisRange = 'ScrollAxisRange\(value=([0-9.]+), maxValue=([0-9.]+)""")
                .find(tree)
                ?: throw AssertionError("the saved-sites list publishes no scroll range:\n$tree")
        val value = range.groupValues[1].toFloat()
        val maxValue = range.groupValues[2].toFloat()
        assertTrue(
            "the list must be scrolled to its end to measure where the last row rests " +
                "(ScrollAxisRange value=$value maxValue=$maxValue)",
            value >= maxValue - 1f,
        )

        val barTop = rootBottom() - (APP_BOTTOM_BAR_HEIGHT_DP * density() + navigationInsetPx)
        val rowBottom = composeRule.onNodeWithText(SHORT_HOME).fetchSemanticsNode().boundsInRoot.bottom
        assertTrue(
            "the last saved row ends at y=$rowBottom, inside the app's bottom navigation bar " +
                "band that starts at y=$barTop (root bottom ${rootBottom()}, bar " +
                "$APP_BOTTOM_BAR_HEIGHT_DP dp + ${navigationInsetPx}px of system inset): a tap " +
                "there belongs to the bar, not to the page",
            rowBottom <= barTop,
        )
        val menuButtons = composeRule.onAllNodesWithContentDescription("Menu").fetchSemanticsNodes()
        assertTrue("no row menu button was rendered to check", menuButtons.isNotEmpty())
        val occluded = menuButtons.filter { it.boundsInRoot.bottom > barTop }
        assertTrue(
            "row menu buttons at ${occluded.map { it.boundsInRoot.bottom }} lie below y=$barTop, " +
                "behind the app's bottom navigation bar",
            occluded.isEmpty(),
        )
    }

    private fun density(): Float = composeRule.activity.resources.displayMetrics.density

    private fun rootBottom(): Float = composeRule.onAllNodes(isRoot())[0].fetchSemanticsNode().boundsInRoot.bottom

    companion object {
        const val NODE_CONTINUE = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        const val NODE_THREAD = "0fedcab9876543210fedcab987654321"
        const val NODE_HOME = "9e8d7c6b5a4938271605f4e3d2c1b0af"

        /** `NodeRow`'s fallback headline: first 8 characters of the hash. */
        const val SHORT_CONTINUE = "a1b2c3d4"
        const val SHORT_HOME = "9e8d7c6b"

        /** Material 3 `NavigationBar`'s content height, as the screen's own reservation uses it. */
        const val APP_BOTTOM_BAR_HEIGHT_DP = 80f

        /** A real device's navigation strip; the screen must reserve it on top of the bar. */
        const val NAVIGATION_BAR_INSET_DP = 24f

        val SITE_THREAD =
            NomadNetSavedSite(
                nodeHash = NODE_THREAD,
                persistPath = "/page/forum/thread.mu",
                label = "Thread One",
                savedAt = 1_700_000_000_000,
            )
        val SITE_HOME =
            NomadNetSavedSite(
                nodeHash = NODE_HOME,
                persistPath = "/page/index.mu",
                label = "Home Page",
                savedAt = 1_700_000_001_000,
                requestData = "{\"q\":\"columba\"}",
            )
    }
}
