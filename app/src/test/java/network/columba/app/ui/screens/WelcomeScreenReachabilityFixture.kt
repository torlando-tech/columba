package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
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
 *  - after the last of those scrolls the footer's own bottom edge rests at the end of the scrollable
 *    content within [maxTailBelowLastRowDp] (see [assertRestsAtTheEndOfTheContent]), which proves
 *    the checks looked at the bottom of the body rather than at an already-visible prefix and that
 *    nothing has grown under the footer to displace it.
 *
 * Coordinates: containment is compared in dp via `getUnclippedBoundsInRoot` (both sides from the same
 * API); the scroll axis is in root px, so the tail bound divides it by the display density before
 * comparing it with a dp number.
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

    /**
     * How far this variant's window may separate the body's last row (the `Change Later` footer)
     * from the end of the scrollable content. Each runner states its own, measured by
     * [assertRestsAtTheEndOfTheContent] on unmutated code in that variant plus 8 dp of slack: what
     * legitimately lies under the footer is the body's own 16 dp trailing spacer, the column's
     * `padding(24.dp)`, the navigation-bar inset the column adds, and the px→dp rounding of that
     * window's scroll axis. One shared number would have to cover the larger window and would then
     * be loose enough in the smaller to hide a row the smaller window can see.
     */
    protected abstract val maxTailBelowLastRowDp: Dp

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

    /**
     * [assertExitReachable] plus the tail bound, for the last row of the body. The bound measures
     * from the footer's own bottom edge, not from the viewport, so it still sees a row appended
     * under the footer once the reveal has clamped at the end of the range — which is exactly where
     * a `performScrollToNode` of the last visible item leaves the scroll (finding
     * `tail-check-must-measure-from-control-edge-not-viewport.md`, 130/131 datum).
     */
    protected fun assertLastRowReachable(label: String) {
        assertExitReachable(label)
        assertRestsAtTheEndOfTheContent(
            composeRule.onNode(hasScrollAction()),
            composeRule.onNodeWithText(label, substring = false),
            "the '$label' footer",
            maxTailBelowLastRowDp,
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

    /**
     * How far [node]'s own bottom edge sits from the end of the scrollable content, which the
     * one-screenful viewport form cannot see: the part of the reachable band still under it, plus
     * the part the published axis reports as under the viewport. The sum is the same wherever the
     * reveal stopped (finding `tail-check-must-measure-from-control-edge-not-viewport.md`) — the
     * leftover axis alone answers "what is below the fold", not "what is below this control", so
     * anything shorter than the gap between the two reads `0` and hides in the difference, and once
     * the last flick clamps at the end of the range the axis term is identically `0` whatever still
     * lies under the control. That second case is the common one here: this assertion runs right
     * after the footer has been brought into view, and with the footer at the body's tail the scroll
     * lands at the end of the range.
     *
     * Both terms print separately, because they fail for different reasons: a non-zero axis term
     * means the reveal never reached the end of the range, so the control was measured mid-content;
     * an in-band term over the bound with the axis clamped at `value == maxValue` — which is where
     * this check measures — means content really does lie between the control's bottom edge and the
     * end of the scrollable content.
     *
     * The in-band term is deliberately not clamped at zero (137 datum (c), `review-configure-step`):
     * a control taller than the band overhangs the foot on its own account, and collapsing that
     * overhang to `0` would push the whole complaint onto the axis term and redden correct code
     * instead of degrading the measurement the way the layout does.
     *
     * Extent is required by the caller: [assertBodyOverflowsThisWindow] runs earlier in this same
     * test and demands `maxValue > 0`, which is the branch this makes — on the extent, never on the
     * axis's mere presence, because a column that fits its band publishes an axis with zero extent
     * and then measures a foot that is all empty band (finding
     * `settings-card-may-fit-its-band-so-no-scroll-axis-is-published.md`, 130 datum).
     */
    private fun assertRestsAtTheEndOfTheContent(
        scroller: SemanticsNodeInteraction,
        node: SemanticsNodeInteraction,
        label: String,
        maxBelowDp: Dp,
    ) {
        val bandBottom = reachableBand().bottom
        val controlBottom = node.getUnclippedBoundsInRoot().bottom
        val inBandBelow = bandBottom - controlBottom
        val axis =
            requireNotNull(
                scroller
                    .fetchSemanticsNode("welcome body")
                    .config
                    .getOrNull(SemanticsProperties.VerticalScrollAxisRange),
            ) {
                "$label: the welcome body published no vertical scroll axis, so there is no scroll " +
                    "end to measure this tail claim at"
            }
        val value = axis.value()
        val maxValue = axis.maxValue()
        val hiddenBelow = ((maxValue - value) / density()).dp
        assertTrue(
            "$label ends at $controlBottom inside a band that stops at $bandBottom at the end of " +
                "the scroll: ${inBandBelow.value}dp of the band and ${hiddenBelow.value}dp of " +
                "still-unscrolled content lie below it (axis $value of $maxValue px), where at most " +
                "$maxBelowDp may separate it from the end of the scrollable content",
            inBandBelow + hiddenBelow <= maxBelowDp,
        )
    }

    /**
     * The band scrolled content can actually rest in: the window the harness helper tagged
     * narrowed to the scroll column's own box. The two coincide here — there is no top bar — and
     * the intersection is taken anyway so a future top-level chrome cannot quietly shrink the band
     * without the tail check seeing it.
     */
    private fun reachableBand(): DpRect {
        val window = composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()
        val scroller = composeRule.onNode(hasScrollAction()).getUnclippedBoundsInRoot()
        return DpRect(
            left = maxOf(window.left, scroller.left),
            top = maxOf(window.top, scroller.top),
            right = minOf(window.right, scroller.right),
            bottom = minOf(window.bottom, scroller.bottom),
        )
    }

    /** Display density, for reading the pixel-valued scroll axis beside dp bounds. */
    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources.displayMetrics.density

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

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"
    }
}
