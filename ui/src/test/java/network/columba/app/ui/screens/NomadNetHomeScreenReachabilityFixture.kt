package network.columba.app.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.flowOf
import network.columba.app.nomadnet.NomadNetSavedSite
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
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
 *  - and it must come to rest *above the app's bottom navigation bar*, not merely inside the
 *    window. Since the bottom-edge single-owner fix, that inset is applied by MainActivity's
 *    `NavHost` (`max(ime, navClearance)`), not by the screen — so the rig wraps the screen in
 *    [NavHostOwnerInset], the same padding the owner applies, and measures the bar band from
 *    the window edge. `assertWithinWindow` only requires overlap with the window, so it cannot
 *    see an occlusion by the bar — which is the recurring tab-screen bug this rig closes off.
 *
 * Known limit of the JVM window: the band is asserted as the bar's own 80dp content height.
 * The system navigation strip the owner adds on top of it reads `WindowInsets.systemBars`,
 * which Compose fills from the view's insets dispatch, and Robolectric's test window never
 * sends one — `test/publishRootWindowInsets` reaches `ViewCompat` readers (what
 * `bottomBarClearance` uses) but not Compose's, so publishing it here would measure an inset
 * the rig cannot see. The inset term is characterized for the shared helper in
 * `BottomBarClearanceSemanticsTest`.
 *
 * Named without a `Test` suffix on purpose (plan §0.11): CI derives shard membership from the
 * `*Test.kt` filename pattern, so a shared rig living in such a file would never run there.
 */
abstract class NomadNetHomeScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /**
     * The screen fully parameterized in the shape where the fold bites: a Continue row plus two
     * saved pages, none announcing a name. Subclasses wrap it (font scale, window shape).
     */
    @Composable
    protected fun HomeScreenUnderFold() {
        NomadNetHomeScreen(
            lastPageNodeHash = NODE_CONTINUE,
            lastPagePath = "/page/forum/thread.mu",
            savedSites = listOf(SITE_THREAD, SITE_HOME),
            nodeSummary = { flowOf(null) },
            onRemoveSaved = {},
            onRestoreSaved = {},
            onPinShortcut = { true },
            identiconBytes = { hash -> hash.take(8).map { it.code.toByte() }.toByteArray() },
            onOpenPage = { _, _, _ -> },
            onContinuePage = { _, _ -> },
            onOpenConversation = {},
        )
    }

    /**
     * Simulates MainActivity's bottom-edge ownership: the `NavHost` pads every destination by
     * `max(ime, navClearance)`, which for a nav-visible tab is the 80dp bar height (the system
     * strip term reads 0 in this JVM window — see the class KDoc). Screens must not re-reserve
     * the bar themselves; wrapping in this is what puts the bar band just below the screen.
     */
    @Composable
    protected fun NavHostOwnerInset(content: @Composable () -> Unit) =
        Box(
            modifier =
                Modifier
                    .testTag("navHostOwnerInset")
                    .padding(bottom = APP_BOTTOM_BAR_HEIGHT_DP.dp),
        ) { content() }

    protected fun assertReachability() {
        assertWithinWindow(composeRule.onNodeWithContentDescription("Go"))
        assertWithinWindow(composeRule.onNodeWithText(SHORT_CONTINUE))

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(SHORT_HOME))
        assertWithinWindow(composeRule.onNodeWithText(SHORT_HOME))
    }

    /**
     * The last content row and every saved row's `Menu` button must come to rest above the band the
     * activity's navigation bar occupies, and the last row must rest there at the end of the list's
     * content — the band is measured from the list's own bottom edge, which is the edge that padding is
     * reserved against.
     *
     * The scroll is driven here rather than inherited from [assertReachability]: `performScrollToNode`
     * stops as soon as its target is visible, so content added below the row it scrolls to would leave
     * this method measuring a mid-list position and calling it the end. Driving the scroll here is also
     * what makes the numeric bound below independent of the order the claims run in.
     */
    protected fun assertClearOfBottomBar() {
        val scroller = composeRule.onNode(hasScrollAction())
        val axis = scrollListToEnd(scroller)
        assertTrue(
            "the saved-sites list publishes no scroll extent in this window (ScrollAxisRange " +
                "value=${axis.value()} maxValue=${axis.maxValue()}): the rig composes a Continue row and " +
                "two saved pages so that the list overflows the frame, and with nothing to scroll the " +
                "measurements below would read wherever first paint left the last row, not where the " +
                "screen's content padding puts it",
            axis.maxValue() > SCROLL_END_TOLERANCE_PX,
        )
        assertTrue(
            "the saved-sites list stopped at ${axis.value()} of ${axis.maxValue()} px, so the last row was " +
                "measured somewhere inside the content rather than at its end",
            axis.value() >= axis.maxValue() - SCROLL_END_TOLERANCE_PX,
        )

        // The bar band starts at the owner inset's inner edge — the tagged [NavHostOwnerInset]
        // box's bottom. It cannot be derived from the root: the harness frame may overflow the
        // viewport (centered), so the root's height is not the window's height.
        val barTop = composeRule.onNodeWithTag("navHostOwnerInset").fetchSemanticsNode().boundsInRoot.bottom
        val row = composeRule.onNodeWithText(SHORT_HOME).fetchSemanticsNode()
        val rowBottom = row.boundsInRoot.bottom
        assertTrue(
            "the last saved row ends at y=$rowBottom, inside the app's bottom navigation bar " +
                "band that starts at y=$barTop: a tap there belongs to the bar, not to the page",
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

        val listBottom = scroller.getUnclippedBoundsInRoot().bottom
        // With the owner inset applied by [NavHostOwnerInset], the list's bottom edge IS the
        // bar's top edge, so the tail below the last row is measured against it directly.
        val foot = listBottom
        val lastRowBottom = composeRule.onNodeWithText(SHORT_HOME).getUnclippedBoundsInRoot().bottom
        val inBandBelow = foot - lastRowBottom
        val hiddenBelow = ((axis.maxValue() - axis.value()) / density()).dp
        assertTrue(
            "at the end of the scroll the last saved row ends at $lastRowBottom, with ${inBandBelow.value}dp " +
                "of the list between it and the bar's top edge at $foot and ${hiddenBelow.value}dp of list " +
                "still under the viewport (axis ${axis.value()} of ${axis.maxValue()}px): at most " +
                "$MAX_TAIL_BELOW_LAST_ROW_DP of the screen's own bottom content padding may separate the " +
                "last saved row from the end of the content, so anything added below the saved list shows " +
                "here instead of hiding behind the containment above",
            inBandBelow + hiddenBelow <= MAX_TAIL_BELOW_LAST_ROW_DP,
        )
    }

    /**
     * Flick [list] to the end of its range and return the axis measured there. Progress is judged by the
     * axis and never by movement: at the start of a scroll a step pointed the wrong way moves nothing at
     * all, which looks exactly like the end (finding
     * `scrollby-delta-sign-at-scroll-start-looks-like-the-end.md`), so the delta's sign is calibrated on
     * the first flick that moves the axis. Two steps that move nothing end the loop, and the caller's
     * axis assertion then reports where the list really stopped.
     */
    private fun scrollListToEnd(list: SemanticsNodeInteraction): ScrollAxisRange {
        val stepPx = SCROLL_STEP_DP * density()
        var steps = 0
        var stalled = 0
        var advanceSign = -1f
        var axis = requireScrollAxis(list)
        while (steps < MAX_SCROLL_STEPS && stalled < 2 && axis.maxValue() - axis.value() > SCROLL_END_TOLERANCE_PX) {
            val before = axis.value()
            list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, advanceSign * stepPx) }
            composeRule.waitForIdle()
            steps++
            axis = requireScrollAxis(list)
            if (axis.value() - before > 0f) {
                stalled = 0
            } else {
                if (axis.maxValue() - axis.value() > SCROLL_END_TOLERANCE_PX) {
                    advanceSign = -advanceSign
                }
                stalled++
            }
        }
        return axis
    }

    /** The list's published vertical scroll axis, or a failure naming the list. */
    private fun requireScrollAxis(list: SemanticsNodeInteraction): ScrollAxisRange =
        requireNotNull(
            list
                .fetchSemanticsNode("saved-sites list")
                .config
                .getOrNull(SemanticsProperties.VerticalScrollAxisRange),
        ) {
            "the saved-sites list publishes no VerticalScrollAxisRange, so there is no scroll end to " +
                "measure the bottom-bar clearance at"
        }

    private fun density(): Float = composeRule.activity.resources.displayMetrics.density

    companion object {
        const val NODE_CONTINUE = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        const val NODE_THREAD = "0fedcab9876543210fedcab987654321"
        const val NODE_HOME = "9e8d7c6b5a4938271605f4e3d2c1b0af"

        /** `NodeRow`'s fallback headline: first 8 characters of the hash. */
        const val SHORT_CONTINUE = "a1b2c3d4"
        const val SHORT_HOME = "9e8d7c6b"

        /** Material 3 `NavigationBar`'s content height — what the screen reserves for the bar. */
        const val APP_BOTTOM_BAR_HEIGHT_DP = 80f

        /** One flick's distance, in dp of the runner's density. */
        private const val SCROLL_STEP_DP = 48f

        /** How far above its own offset the loop still treats the list as able to advance. */
        private const val SCROLL_END_TOLERANCE_PX = 1f

        /**
         * Cap on the flick loop: several times more than either runner needs, so the loop ends once the axis
         * stalls rather than on the cap.
         */
        private const val MAX_SCROLL_STEPS = 120

        /**
         * Measured on this rig by a probe run that printed both terms of the tail claim with the
         * bound at `0.dp`: exactly 16.0dp below the last saved row in both runners — the screen's
         * own `PaddingValues(bottom = 16.dp)` (`NomadNetHomeScreen.kt`), the only bottom spacing
         * left now that the bar term is owned by MainActivity's NavHost inset — with the axis
         * clamped at `value == maxValue`. Bound: that padding plus 8dp, so a page saved below the
         * ones this rig seeds cannot pass for content padding.
         */
        private val MAX_TAIL_BELOW_LAST_ROW_DP = 16.dp + 8.dp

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
