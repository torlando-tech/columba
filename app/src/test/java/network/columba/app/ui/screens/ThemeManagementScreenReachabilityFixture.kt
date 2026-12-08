package network.columba.app.ui.screens

import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.DpRect
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.snapshotTree
import network.columba.app.ui.screens.ThemeManagementScreenFixtures.resText
import network.columba.app.viewmodel.ThemeManagementViewModel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared layer-C rig for [ThemeManagementScreen] (issue 096): the real screen over a strict-mocked
 * [ThemeManagementViewModel] with enough themes that its list genuinely overflows the window, which
 * is the shape where reachability breaks.
 *
 * The contract, pinned identically at 2x font and in the short landscape window:
 *  - the two primary actions — the top bar's back action and the create-theme floating button —
 *    sit inside the window as rendered, and the create button survives scrolling to the last row
 *    (it is the only way to reach the editor for a new theme);
 *  - the list really does overflow this window: `ScrollAxisRange.maxValue` must be non-zero, or the
 *    reachability checks below would be asserting nothing;
 *  - the list starts below the pinned top bar, i.e. it still consumes the `Scaffold` padding —
 *    dropping that padding slides every row under the bar and steals the first row's actions;
 *  - the last content row and that row's only action (its overflow menu button) can be brought
 *    fully inside the list's own viewport, not merely into the window — compared with unclipped
 *    bounds, because `boundsInRoot` is clipped and would make that containment hold by construction.
 *
 * Bands are measured from the scroll container's own edges and from the floating button's measured
 * bounds, never from window insets: published root insets reach `ViewCompat` readers but not
 * Compose's `WindowInsets.systemBars` under Robolectric, so an inset-based band would measure
 * something the screen cannot see. Coordinates are root pixels, which on Robolectric's default mdpi
 * display are numerically dp.
 *
 * One production gap this rig measures and records instead of asserting (rule 8: a harness PR
 * characterizes, it does not fix, and a red test cannot ship): the create-theme button floats over
 * the list while the list reserves only its 16dp content padding for it, so a row's menu button can
 * come to rest under the button — at font scale 2 in a 600dp window the action occupied x 404..444
 * y 418..458 while the button occupied x 408..464 y 435..491, and the short landscape window showed
 * the same straddle. `IdentityManagerScreen` is the in-app counter-example: it reserves 160dp of
 * bottom content padding so its rows clear its own button. Geometry, reproduction and suggested fix:
 * `.scratch/ui-extraction-harness/findings/theme-management-fab-over-last-row-action.md`.
 *
 * Named without a `Test` suffix on purpose (plan §0.11): CI derives shard membership from the
 * `*Test.kt` filename pattern, so a shared rig living in such a file would never run there. The
 * runners are `ThemeManagementScreenFontScaleTest` / `ThemeManagementScreenLandscapeTest`.
 */
abstract class ThemeManagementScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Strict mock: the one read and the one side effect the screen makes, nothing relaxed. */
    protected fun viewModelWithThemes(): ThemeManagementViewModel {
        val viewModel = mockk<ThemeManagementViewModel>()
        every { viewModel.themes } returns MutableStateFlow(ThemeManagementScreenFixtures.reachabilityThemes)
        every { viewModel.deleteTheme(any()) } just Runs
        return viewModel
    }

    protected fun assertPrimaryActionsAndFirstRowReachable() {
        assertWithinWindow(composeRule.onNodeWithContentDescription(resText(R.string.back)))
        assertWithinWindow(composeRule.onNodeWithContentDescription(resText(R.string.theme_create_title)))
        assertWithinWindow(composeRule.onNodeWithText(ThemeManagementScreenFixtures.FIRST_REACHABILITY_NAME))
    }

    /**
     * The list's content region must begin under the pinned top bar: `ThemeManagementScreen` hands
     * the `Scaffold` padding values to the list, and a layout that ignores them slides the rows —
     * and their menu buttons — under a bar that keeps its own taps.
     */
    protected fun assertListStartsBelowTopBar() {
        val list = composeRule.onNode(hasScrollAction()).fetchSemanticsNode("the theme list")
        val backAction =
            composeRule.onNodeWithContentDescription(resText(R.string.back)).fetchSemanticsNode("the back action")
        assertTrue(
            "the theme list starts at y=${px(list.boundsInRoot.top)} while the pinned back action ends at " +
                "y=${px(backAction.boundsInRoot.bottom)}: rows are laid out under the top bar",
            list.boundsInRoot.top >= backAction.boundsInRoot.bottom,
        )
    }

    protected fun assertListOverflowsThisWindow() {
        val maxValue = publishedScrollMaxValue()
        assertTrue(
            "the theme list must overflow this window so its lower rows are scroll-reachable; published " +
                "VerticalScrollAxisRange maxValue = ${px(maxValue)}",
            maxValue > 0f,
        )
    }

    /**
     * Scrolls to the last theme and pins where the row and its action come to rest: fully inside
     * the list's own viewport. `assertWithinWindow` alone would accept a row whose lower half —
     * including its menu button — is hanging below the fold, which is the failure this screen
     * produces in a short window when its content padding is dropped.
     */
    protected fun assertLastRowAndItsActionReachable() {
        val list = composeRule.onNode(hasScrollAction())
        list.performScrollToNode(hasText(ThemeManagementScreenFixtures.LAST_REACHABILITY_NAME))
        composeRule.waitForIdle()

        // `SemanticsNode.boundsInRoot` is clipped at every ancestor clip boundary — measured here: a
        // row hanging below the viewport reported bottom=507 (the viewport's own edge) while its true
        // bottom was 565 — so containment against the viewport would hold by construction. Compare the
        // row's and the button's UNCLIPPED bounds against the list's unclipped bounds (the list has no
        // clipping ancestor, so that rect is its viewport): both sides are DpRects from the same API.
        val listBounds = list.getUnclippedBoundsInRoot()
        val row = composeRule.onNodeWithText(ThemeManagementScreenFixtures.LAST_REACHABILITY_NAME)
        row.assertExists()
        assertWithinWindow(row)
        val rowBounds = row.getUnclippedBoundsInRoot()
        assertTrue(
            "the last theme row spans y=${px(rowBounds.top.value)}..${px(rowBounds.bottom.value)} " +
                "but the list's viewport is y=${px(listBounds.top.value)}..${px(listBounds.bottom.value)} " +
                "(ScrollAxisRange ${scrollRangeSummary()}): the row cannot be brought fully into view, so its " +
                "lower half is unreachable",
            rowBounds.top.value >= listBounds.top.value - VIEWPORT_EDGE_TOLERANCE_PX &&
                rowBounds.bottom.value <= listBounds.bottom.value + VIEWPORT_EDGE_TOLERANCE_PX,
        )

        val (menuActionInteraction, menuActionBounds) = lastRowMenuAction()
        assertTrue(
            "the last row's menu action spans y=${px(menuActionBounds.top.value)}.." +
                "${px(menuActionBounds.bottom.value)} outside that row " +
                "(y=${px(rowBounds.top.value)}..${px(rowBounds.bottom.value)})",
            menuActionBounds.top.value >= rowBounds.top.value &&
                menuActionBounds.bottom.value <= rowBounds.bottom.value,
        )
        assertWithinWindow(menuActionInteraction)
        assertWithinWindow(composeRule.onNodeWithContentDescription(resText(R.string.theme_create_title)))
    }

    /** The overflow action nearest the bottom edge — the last row's, once its row is in view. */
    private fun lastRowMenuAction(): Pair<SemanticsNodeInteraction, DpRect> {
        val interaction = composeRule.onAllNodesWithContentDescription(resText(R.string.theme_more_options))
        val bounds = interaction.fetchSemanticsNodes().indices.map { interaction[it].getUnclippedBoundsInRoot() }
        assertTrue("no theme row action was rendered to measure", bounds.isNotEmpty())
        val index = bounds.indices.maxBy { bounds[it].top.value }
        return interaction[index] to bounds[index]
    }

    private fun rootTree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun publishedScrollMaxValue(): Float =
        ScrollRange.parse(rootTree())?.maxValue ?: error("the rendered tree publishes no VerticalScrollAxisRange:\n${rootTree()}")

    private fun scrollRangeSummary(): String =
        ScrollRange.parse(rootTree())?.let { range -> "value=${px(range.value)} maxValue=${px(range.maxValue)}" } ?: "none"

    /** Root coordinates as reported by the semantics tree; no density conversion applied. */
    private fun px(value: Float): String = "${value.toInt()}"

    private companion object {
        /** Rounding allowance for a row aligned exactly with the viewport edge. */
        const val VIEWPORT_EDGE_TOLERANCE_PX = 1f
    }

    private data class ScrollRange(
        val value: Float,
        val maxValue: Float,
    ) {
        companion object {
            private val PATTERN =
                Regex("""VerticalScrollAxisRange = 'ScrollAxisRange\(value=([0-9.Ee+-]+), maxValue=([0-9.Ee+-]+)""")

            fun parse(tree: String): ScrollRange? =
                PATTERN.find(tree)?.let { match ->
                    ScrollRange(match.groupValues[1].toFloat(), match.groupValues[2].toFloat())
                }
        }
    }
}
