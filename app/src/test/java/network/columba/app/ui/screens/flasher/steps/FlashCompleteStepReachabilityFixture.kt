package network.columba.app.ui.screens.flasher.steps

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import network.columba.app.rns.host.flasher.FlashText
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.viewmodel.FlashResult
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [FlashCompleteStep] (issue 111).
 *
 * Only one outcome scrolls: the failure branch wraps its body in `verticalScroll`, because a
 * real flash failure carries a wall of serial-port text plus the recovery-tips card, and its two
 * actions — Try Again and Done — sit underneath all of it. Success and cancellation are
 * non-scrolling columns short enough to fit any phone, so the failure outcome is the one whose
 * actions a layout change can strand.
 *
 * Reachability contract, asserted against a failure carrying a realistic wall of serial-port
 * text: the heading and the error-details card sit inside the harness window unscrolled, and
 * after scrolling the body out of the way both actions — Try Again and Done — land inside that
 * window, with the tail of the error text finally legible.
 *
 * The runners live in `FlashCompleteStepFontScaleTest` / `FlashCompleteStepLandscapeTest` — one
 * class per file so CI's filename-based test-shard discovery selects them.
 */
abstract class FlashCompleteStepReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** The scrolled failure outcome, ready to be wrapped in whatever window the runner pins. */
    @Composable
    protected fun FailureStep() {
        FlashCompleteStep(
            result = FlashResult.Failure(FlashText.Raw(LONG_ERROR)),
            onFlashAnother = {},
            onConfigureRNode = {},
            onDone = {},
        )
    }

    protected fun assertActionsReachable() {
        assertWithinWindow(composeRule.onNodeWithText("Flash Failed"))
        assertWithinWindow(composeRule.onNodeWithText("Error Details"))
        assertWithinWindow(composeRule.onNode(hasText(LONG_ERROR_LINES.first(), substring = true)))

        // Both actions sit under the whole error body. `performScrollTo` walks up to the ancestor
        // with the Scroll semantics action — which plain `verticalScroll` provides — and scrolls
        // until the target is in view; requiring both actions inside the window afterwards is the
        // whole contract for a user who has scrolled to the bottom of a failure.
        composeRule.onNodeWithText(DONE_LABEL).performScrollTo()

        assertWithinWindow(composeRule.onNodeWithText("Try Again"))
        assertWithinWindow(composeRule.onNodeWithText(DONE_LABEL))
        assertScrolledToEndOfFailureText()
    }

    /**
     * Reaching the actions must put the reader at the end of the failure text. Asserting the last
     * line merely *exists* proves nothing — the body is a single `Text` node, so that match holds
     * unscrolled — and this environment reports that node with zero semantics bounds, so its lines
     * cannot be located on screen at all. The scroll container is the node that carries the truth:
     * after scrolling to the last action its offset must sit within one viewport of the maximum, so
     * the in-window assertions above really are looking at the tail of the error text rather than at
     * a bottom-pinned row. It is a one-screenful bound, not a pixel claim: `performScrollTo` stops
     * as soon as the target is visible (16-40px above the true end here), and anything appended past
     * the actions that is larger than a screenful trips it.
     */
    private fun assertScrolledToEndOfFailureText() {
        val viewport =
            composeRule.onNode(hasScrollAction()).fetchSemanticsNode("failure scroll viewport")
        val range = viewport.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
        val offset = range?.value()
        val max = range?.maxValue()
        val viewportHeight = viewport.boundsInRoot.height
        assertTrue(
            "After scrolling to '$DONE_LABEL' the failure scroll container reports offset=$offset of " +
                "max=$max with a ${viewportHeight}px viewport; the actions must sit within one " +
                "screenful of the end of the error text, otherwise the in-window assertions above no " +
                "longer show that the tail of a real failure is readable.",
            max != null && max > 0f && offset != null && max - offset <= viewportHeight,
        )
    }

    companion object {
        const val DONE_LABEL = "Done"

        val LONG_ERROR_LINES: List<String> =
            (1..16).map { index -> "failure line $index: serial port handshake timeout after 1500 ms" }

        val LONG_ERROR: String = LONG_ERROR_LINES.joinToString("\n")
    }
}
