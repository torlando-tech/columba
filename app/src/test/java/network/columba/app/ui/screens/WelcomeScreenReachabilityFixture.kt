package network.columba.app.ui.screens

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.ui.screens.WelcomeScreenFixtures.namedForm
import network.columba.app.ui.screens.WelcomeScreenFixtures.resText
import network.columba.app.ui.screens.WelcomeScreenFixtures.strictViewModel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared layer-C rig for [WelcomeScreen] (issue 103): the real screen over a strict-mocked
 * [network.columba.app.viewmodel.OnboardingViewModel] showing [namedForm], which is the shape where
 * reachability breaks — a body that does not fit the window, with every way out of it inside that
 * body.
 *
 * Unlike most screens in this app, `WelcomeScreen` pins nothing: there is no top bar and no floating
 * action button. The branding, the name card and all three exits (Continue, Skip, Restore from
 * backup) sit in a single `Column(Modifier.verticalScroll(...))`, so the contract is not "the action
 * survives scrolling" but "every action can be scrolled to at all", plus the one thing that must be
 * true without touching anything: the first thing the user reads — the title — is on screen when the
 * form appears.
 *
 * The contract, asserted identically at 2x font and in the short landscape window:
 *  - the title is inside the window unscrolled. A body that grew a top gap, or a layout that anchored
 *    the content below the fold, strands the whole form;
 *  - the body really does overflow this window (`VerticalScrollAxisRange.maxValue > 0`), otherwise
 *    every reachability assertion below would be vacuous;
 *  - each of Continue, Skip, Restore from backup and the footer can be brought fully inside the
 *    scrolling column's own viewport. `assertWithinWindow` alone would accept a button whose lower
 *    half hangs below the fold — the click would land on its top edge while its label and most of
 *    its touch target are unreachable. Containment compares UNCLIPPED bounds, because
 *    `SemanticsNode.boundsInRoot` is clipped at every ancestor clip boundary and would make that
 *    containment hold by construction;
 *  - after the last of those scrolls the axis is at the tail (offset > 0 and no more than one
 *    viewport from the maximum), which proves the checks looked at the bottom of the body rather
 *    than at an already-visible prefix.
 *
 * Coordinates: containment is compared in dp via `getUnclippedBoundsInRoot` (both sides from the same
 * API); the scroll axis is in root px, so the tail check measures its viewport with
 * `boundsInRoot.height` instead of mixing units.
 *
 * Named without a `Test` suffix on purpose (plan §0.11): CI derives shard membership from the
 * `*Test.kt` filename pattern. The runners are `WelcomeScreenFontScaleTest` /
 * `WelcomeScreenLandscapeTest`.
 */
abstract class WelcomeScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    protected fun namedFormViewModel() = strictViewModel(namedForm)

    protected fun assertBrandingVisibleUnscrolled() {
        assertWithinWindow(composeRule.onNodeWithText(resText(R.string.welcome_title), substring = false))
        assertWithinWindow(composeRule.onNodeWithText(resText(R.string.welcome_choose_name), substring = false))
    }

    protected fun assertBodyOverflowsThisWindow() {
        val range = scrollRange()
        assertTrue(
            "the welcome body reports $range; the branding, name card, three exits and footer must " +
                "overflow this window, otherwise every reachability assertion below is vacuous",
            range != null && range.maxValue > 0f,
        )
    }

    protected fun assertExitReachable(label: String) {
        val scroller = composeRule.onNode(hasScrollAction())
        val matcher = hasText(label, substring = false)
        scroller.performScrollToNode(matcher)
        composeRule.waitForIdle()

        val target = composeRule.onNode(matcher)
        target.assertExists()
        assertWithinWindow(target)
        assertFullyInsideScrollViewport(target)
    }

    /** [assertExitReachable] plus the tail check, for the last row of the body. */
    protected fun assertLastRowReachable(label: String) {
        assertExitReachable(label)
        val range = scrollRange() ?: error("the welcome body published no scroll range")
        val viewportHeight =
            composeRule
                .onNode(hasScrollAction())
                .fetchSemanticsNode("welcome body")
                .boundsInRoot
                .height
        assertTrue(
            "after scrolling to the footer the body reports offset=${range.value} of max=${range.maxValue} " +
                "with a ${viewportHeight}px viewport: the scroll must finish within one screenful of the " +
                "end, or these checks never looked at the bottom of the body",
            range.value > 0f && range.maxValue - range.value <= viewportHeight,
        )
    }

    private fun assertFullyInsideScrollViewport(target: SemanticsNodeInteraction) {
        val viewport = composeRule.onNode(hasScrollAction()).getUnclippedBoundsInRoot()
        val bounds = target.getUnclippedBoundsInRoot()
        assertTrue(
            "this control spans y=${whole(bounds.top.value)}..${whole(bounds.bottom.value)} " +
                "(height ${whole(bounds.bottom.value - bounds.top.value)}) but the body's viewport is " +
                "y=${whole(viewport.top.value)}..${whole(viewport.bottom.value)}: it cannot be brought " +
                "fully into view, so part of its touch target stays unreachable",
            bounds.top.value >= viewport.top.value - VIEWPORT_EDGE_TOLERANCE_DP &&
                bounds.bottom.value <= viewport.bottom.value + VIEWPORT_EDGE_TOLERANCE_DP,
        )
    }

    private fun scrollRange(): ScrollRange? {
        val node = composeRule.onNode(hasScrollAction()).fetchSemanticsNode("welcome body")
        val range = node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) ?: return null
        return ScrollRange(range.value(), range.maxValue())
    }

    private fun whole(value: Float): String = "${value.toInt()}"

    private data class ScrollRange(
        val value: Float,
        val maxValue: Float,
    ) {
        override fun toString(): String = "value=$value maxValue=$maxValue"
    }

    private companion object {
        /** Rounding allowance for a row aligned exactly with the viewport edge. */
        const val VIEWPORT_EDGE_TOLERANCE_DP = 1f
    }
}
