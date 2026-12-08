package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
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
 * window, with the tail of the error text finally legible. "Legible" is then pinned as a tail
 * claim: the body is driven to the end of its own scroll and `Done`'s bottom edge must rest within
 * [maxTailBelowActionsDp] of the foot there, so what the in-window assertions looked at is the end
 * of the failure rather than a row a screenful above whatever was appended after it
 * ([assertActionsRestAtTheEndOfTheFailureText]).
 *
 * The runners live in `FlashCompleteStepFontScaleTest` / `FlashCompleteStepLandscapeTest` — one
 * class per file so CI's filename-based test-shard discovery selects them.
 */
abstract class FlashCompleteStepReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /**
     * How far this variant's window may separate the tail action's bottom edge from the foot of the
     * scrolled body at the end of the scroll: what [assertActionsRestAtTheEndOfTheFailureText]
     * measures there on unmutated code — 16.0dp at 2x type in the phone window, 20.0dp in the short
     * landscape one: the body's own `padding(bottom = 16.dp)` under the actions, which the reveal cannot
     * scroll past, plus the rounding of the two edges — plus 8dp of slack. Each variant declares its own
     * number, the way the merged settings-card fixtures do, so a change in one window stays that
     * variant's measurement.
     */
    protected abstract val maxTailBelowActionsDp: Dp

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
        assertActionsRestAtTheEndOfTheFailureText()
    }

    /**
     * `Done` really is the tail of the failure text, measured at the END of the scroll:
     * [driveBodyToEnd] flicks the body until its axis stops moving, the axis must then report that
     * end, and the distance from `Done`'s own bottom edge to the foot of the scrolled viewport is
     * bounded by [maxTailBelowActionsDp]. Without it, anything appended below the two actions — a
     * support link, a longer recovery-tips card — passed every assertion above, because containment
     * is true of a control wherever the scroll happens to leave it.
     *
     * This host is the plain, non-lazy `verticalScroll` column, so unlike the `LazyColumn` hosts of
     * [DeviceSelectionStepReachabilityFixture] and
     * [network.columba.app.ui.screens.offlinemaps.OfflineMapsScreenReachabilityFixture] its axis
     * extent is measured rather than extrapolated and the settings-card two-term sum (`foot −
     * control.bottom` plus `maxValue − value`) would be sound here. The scroll-end form is used
     * anyway, and is the cheaper of the two by one term: at the end of the scroll the axis says
     * nothing — it has clamped — so the whole claim lives in the measured distance, and the axis's
     * only job is to prove that distance was taken at the end rather than mid-content. Same shape in
     * all three fixtures of this batch, which is what makes the pair of numbers in a red run
     * comparable between them.
     *
     * What this replaces is `maxValue − value <= viewportHeight` (issue 148, sweep Group B): a bound
     * of one screenful — the whole body, in this window — on the distance between the actions and the
     * end of the text.
     */
    private fun assertActionsRestAtTheEndOfTheFailureText() {
        val (value, max) = driveBodyToEnd()
        val viewport = failureScrollViewport()
        val actionsBottom = composeRule.onNodeWithText(DONE_LABEL).getUnclippedBoundsInRoot().bottom
        val belowActionsDp = viewport.bottom - actionsBottom
        assertTrue(
            "at the end of the scroll (axis $value of $max px) '$DONE_LABEL' ends at y=" +
                "${actionsBottom.value} while the failure body's viewport spans y=${viewport.top.value} " +
                "to y=${viewport.bottom.value}: ${belowActionsDp.value}dp of the failure text lies below " +
                "the actions, where at most $maxTailBelowActionsDp may separate them from the end of the " +
                "body — content appended under the buttons is what the old one-screenful bound hid there",
            belowActionsDp <= maxTailBelowActionsDp,
        )
    }

    /**
     * Flick the scrolled body to the end of its content and return its published axis as
     * `(value, maxValue)` in px. The end is recognised the only way compose-ui-test 1.11.2 allows —
     * the axis refusing to move — because `performScrollTo` stops as soon as the target is visible and
     * there is no `performScroll(DpOffset)` in this version (finding
     * `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`). The axis is returned
     * rather than ignored: a tail claim measured before the scroll finished is no tail claim at all.
     *
     * The sign of a `ScrollBy` delta is learned inside the loop instead of by the two-way probe the
     * settings-card fixtures use: this loop starts wherever the reveal stopped, and a container already
     * at the end of its range answers a forward flick with `0` — which is also exactly what a wrong
     * sign looks like there, so a probe cannot tell the two apart from this position. A flick that moves
     * the axis the wrong way flips the working direction instead, and a loop that ends short of
     * `maxValue` fails on the gate below rather than reporting a mid-content position as the end.
     */
    private fun driveBodyToEnd(): Pair<Float, Float> {
        val body = composeRule.onNode(hasScrollAction())
        val stepPx = SCROLL_STEP_DP.value * density()
        var steps = 0
        var stalled = 0
        while (steps < MAX_SCROLL_STEPS && stalled < STALLS_AT_SCROLL_END) {
            val axis = requireScrollAxis()
            if (axis.maxValue() - axis.value() <= AT_SCROLL_END_TOLERANCE_PX) {
                break
            }
            val before = axis.value()
            body.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, advanceSign * stepPx) }
            composeRule.waitForIdle()
            steps++
            val after = scrollAxis()?.value() ?: before
            when {
                after > before -> stalled = 0
                after < before -> {
                    advanceSign = -advanceSign
                    stalled = 0
                }
                else -> stalled++
            }
        }
        val axis = requireScrollAxis()
        val max = axis.maxValue()
        assertTrue(
            "the failure body's axis reads maxValue=$max at the end of the flick loop: with zero extent " +
                "the viewport foot is all empty band and a control-edge measurement against it reddens " +
                "correct code (130 datum), so this claim needs a failure long enough to overflow the " +
                "window — which the assertions above already depend on",
            max > 0f,
        )
        val value = axis.value()
        assertTrue(
            "the flick loop stopped at $value of $max px instead of the end of the failure text, so the " +
                "measurements below were taken somewhere in the middle of the error rather than at its " +
                "tail — this harness drives a scroll with the ScrollBy semantics action only, never with " +
                "injected swipes (finding `robolectric-verticalscroll-scroll-execution.md`)",
            max - value <= AT_SCROLL_END_TOLERANCE_PX,
        )
        return value to max
    }

    /** The failure body's published `VerticalScrollAxisRange`, or null when it publishes none. */
    private fun scrollAxis() =
        composeRule
            .onNode(hasScrollAction())
            .fetchSemanticsNode("failure scroll viewport")
            .config
            .getOrNull(SemanticsProperties.VerticalScrollAxisRange)

    /** [scrollAxis] or a failure naming the missing property: the flick loop cannot run without it. */
    private fun requireScrollAxis() =
        requireNotNull(scrollAxis()) {
            "the failure body publishes no vertical scroll axis, so there is no scroll end to measure " +
                "this tail claim at"
        }

    /**
     * The viewport the failure body scrolls in: the scroll container's own box, whose foot is where
     * content stops being on the display — the window alone is not the right foot, because the body is
     * inset inside it.
     */
    private fun failureScrollViewport(): DpRect = composeRule.onNode(hasScrollAction()).getUnclippedBoundsInRoot()

    /**
     * `+1` when a positive `ScrollBy` delta advances the body toward its end, `-1` when this version
     * reads the delta as the gesture instead. Flipped by [driveBodyToEnd] on the first flick that moves
     * the axis the wrong way, never assumed: a layer-C failure must mean "this layout strands an
     * action", never "compose-ui-test changed a sign convention".
     */
    private var advanceSign = -1f

    /** Screen density: the axis and the `ScrollBy` delta are px, the bounds helper returns dp. */
    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources
            .displayMetrics
            .density

    companion object {
        const val DONE_LABEL = "Done"

        val LONG_ERROR_LINES: List<String> =
            (1..16).map { index -> "failure line $index: serial port handshake timeout after 1500 ms" }

        val LONG_ERROR: String = LONG_ERROR_LINES.joinToString("\n")

        /** One flick of the reveal loop, in dp of the runner's density: the step the tail claim is expressed in. */
        private val SCROLL_STEP_DP = 48.dp

        /** Cap on the flick loop: far more than this body needs at any tested window size. */
        private const val MAX_SCROLL_STEPS = 60

        /** The flick loop stops once the axis has failed to move across this many flicks in a row. */
        private const val STALLS_AT_SCROLL_END = 2

        /**
         * A scroll counts as finished once the axis `value` is within this many px of its maximum: the
         * axis is pixel-quantised, so a fraction of a pixel is rounding rather than content nobody can
         * reach.
         */
        private const val AT_SCROLL_END_TOLERANCE_PX = 2f
    }
}
