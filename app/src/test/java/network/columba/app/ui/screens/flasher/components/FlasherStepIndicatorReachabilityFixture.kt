package network.columba.app.ui.screens.flasher.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import network.columba.app.test.HARNESS_WINDOW_TAG
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertHarnessWindowFitsViewport
import network.columba.app.test.withPhoneWindow
import network.columba.app.viewmodel.FlasherStep
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [FlasherStepIndicator] (issue 107).
 *
 * The indicator is the one widget of the flasher wizard that has no step content of its own: the screen
 * stacks it above whichever step is active, so the only thing that can strand here is the stepper itself —
 * five `weight(1f)` labels and five numbered circles packed into a `Row` per line, which is exactly the
 * shape that squeezes when the type grows or the window turns sideways.
 *
 * Assertions are unclipped containment plus a size floor, never the shared `assertWithinWindow` overlap
 * test: a label squeezed to zero width still "overlaps" any window, and a weighted label row is precisely
 * the layout that produces zero-width children rather than off-window ones. The window reference is the
 * frame node [withPhoneWindow] establishes ([HARNESS_WINDOW_TAG]), certified against the composition root
 * before any content claim is made.
 *
 * The runners live in `FlasherStepIndicatorFontScaleTest` / `FlasherStepIndicatorLandscapeTest` — one
 * class per file, so CI's filename-based shard discovery selects them.
 *
 * Measured in this harness, unmodified production, unclipped bounds — height × width in dp — which is
 * what the floors in the two runners are chosen against:
 *
 * ```
 *                    411x835 phone window          640x272 short landscape
 *                   scale 1     scale 2           scale 1     scale 2
 * circle digit      h 16 w 8    h 28 w 15.5       h 16 w 8    h 28 w 15.5
 * step label        h 16 w 75.5 h 32 w 75.5       h 16 w 122  h 32 w 122
 * ```
 *
 * Two things that table settles. `weight(1f)` is width-preserving — every label gets exactly 1/5 of the
 * row whatever the type — so a stepper squeezed for height collapses its label row in HEIGHT and the
 * width floors in the runners are squeeze floors, not scale floors. And the type does move this layout
 * (`h 16 → h 28/32` is the ~1.7x curve the helper documents), so the large-type height floors (≥ 20 dp)
 * also fail if [WithFontScale] ever stops scaling, not only if the row moves.
 */
abstract class FlasherStepIndicatorReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** The stepper's five numbered circles and five labels, in wizard order. */
    protected val circleNumbers = listOf("1", "2", "3", "4", "5")
    protected val stepLabels = listOf("Device", "Detect", "Firmware", "Flash", "Done")

    /** Phone-portrait window: the `w411dp-h891dp` qualifier's viewport minus this host's status bar. */
    protected val portraitWindow = 411.dp to 835.dp

    /** Short-landscape window: the `w640dp-h320dp` qualifier's viewport minus this host's system bar. */
    protected val landscapeWindow = 640.dp to 272.dp

    protected fun renderInWindow(
        window: Pair<Dp, Dp>,
        scale: Float,
        currentStep: FlasherStep = FlasherStep.FIRMWARE_SELECTION,
    ) {
        val (width, height) = window
        composeRule.setContent {
            MaterialTheme {
                withPhoneWindow(widthDp = width.value.toInt(), heightDp = height.value.toInt()) {
                    WithFontScale(scale) { FlasherStepIndicator(currentStep = currentStep) }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.assertHarnessWindowFitsViewport(width.value.toInt(), height.value.toInt())
    }

    protected fun nodeWithText(text: String): SemanticsNodeInteraction = composeRule.onNodeWithText(text, substring = false)

    protected fun boundsOf(text: String): DpRect = nodeWithText(text).getUnclippedBoundsInRoot()

    /**
     * Fails unless [text]'s node lies wholly inside the harness window AND still measures at least
     * [minHeightDp] x [minWidthDp]: containment alone blesses a row the layout measured away.
     */
    protected fun assertWholeInWindow(
        text: String,
        minHeightDp: Dp,
        minWidthDp: Dp = 1.dp,
    ) {
        val node = boundsOf(text)
        val window = composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()
        val width = node.right - node.left
        val height = node.bottom - node.top
        val contained =
            node.left >= window.left &&
                node.top >= window.top &&
                node.right <= window.right &&
                node.bottom <= window.bottom
        assertTrue(
            "'$text' measures $node against the window $window — outside the window a user has",
            contained,
        )
        assertTrue(
            "'$text' measures ${height.value}dp tall x ${width.value}dp wide in the " +
                "${(window.bottom - window.top).value}dp window: below the " +
                "${minHeightDp.value}x${minWidthDp.value}dp floor, so the row was measured away.",
            height >= minHeightDp && width >= minWidthDp,
        )
    }

    /**
     * Fails unless [circle]'s horizontal centre falls inside [label]'s column: the circles and the labels
     * are laid out as two separate `Row`s, so re-ordering or re-weighting the circles alone leaves every
     * containment, floor and label-order check green while the captions stop describing the circles above
     * them.
     */
    protected fun assertCircleCentredOverItsLabel(circle: String, label: String) {
        val circleRect = boundsOf(circle)
        val labelRect = boundsOf(label)
        val centre = (circleRect.left + circleRect.right) / 2
        assertTrue(
            "the centre of circle '$circle' ($centre) is outside the column of its label '$label' " +
                "($labelRect)",
            centre >= labelRect.left && centre <= labelRect.right,
        )
    }

    /** Left edges strictly increasing, and no node overlapping its neighbour's column. */
    protected fun assertLeftToRightWithoutOverlap(labels: List<String>) {
        val rects = labels.map { it to boundsOf(it) }
        rects.zipWithNext { (leftLabel, left), (rightLabel, right) ->
            assertTrue(
                "'$leftLabel' ($left) does not start left of '$rightLabel' ($right)",
                left.left < right.left,
            )
            assertTrue(
                "'$leftLabel' ($left) overlaps '$rightLabel' ($right): the label row no longer gives " +
                    "each step its own column",
                left.right <= right.left,
            )
        }
    }
}
