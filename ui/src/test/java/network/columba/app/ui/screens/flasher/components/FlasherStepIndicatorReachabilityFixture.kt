package network.columba.app.ui.screens.flasher.components

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared layer-C rig for [FlasherStepIndicator] (issue 182b): the five-step flasher stepper laid out in a
 * window, plus the reachability contract the flasher wizard depends on.
 *
 * The stepper is a `Column` of two `Row`s (`FlasherStepIndicator.kt:61-123`): five 28dp circles joined by
 * four weighted connectors, then five labels each in a `Modifier.weight(1f)` slot with `maxLines = 1` and
 * `fontSize = 10.sp`. It has no scroll container and no click target, so the plan §6 layer-C contract
 * ("scroll to the last row; every primary action inside the window") reduces to three things that are still
 * real, and each is measured rather than assumed:
 *
 *  - every step — circle digit and label — lies wholly inside the window, and no box has collapsed;
 *  - every label keeps at least [MIN_LABEL_WIDTH_DP] of width. The floor is deliberately low: it must fail a
 *    label squeezed toward nothing without freezing today's comfortable slot width as the contract — the
 *    discipline `BottomNavigationCardReachabilityFixture` records for issue 120; and
 *  - the labels run left-to-right in wizard order, which is the arrangement's only observable consequence.
 *
 * [assertLabelsRemainLegible] is the sharpest of the three and is offered separately, because it is the only
 * check here that reads text metrics: a `maxLines = 1` label in a weighted slot never fails bounds when the
 * font outgrows the slot — the slot is whatever the row hands out — so it reads the laid-out line end from
 * the text's own `GetTextLayoutResult`. Robolectric's legacy renderer stubs glyph widths, so that is only
 * meaningful under `@GraphicsMode(NATIVE)` (plan §2.1 item 1): the font-scale runner sets it and calls the
 * check, the landscape runner leaves it to the runner that measures text. It is also where this rig met a
 * production defect, named in the method's own comment. The font-scale runner runs the text checks at both
 * scales: 2x against the reduced floor [assertLabelsRemainLegible] allows while that defect stands, and 1x
 * against [assertLabelsLayOutWholeWords], which pins the baseline the defect report says is intact.
 *
 * The runners are `FlasherStepIndicatorFontScaleTest` / `FlasherStepIndicatorLandscapeTest` — one class per
 * file, because CI's shard discovery selects by `*Test.kt` filename (plan §0.11).
 */
abstract class FlasherStepIndicatorReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    protected fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    /** The five wizard labels, in the order [FlasherStepIndicator] draws them. */
    protected fun stepLabels(): List<String> = STEP_LABEL_RESOURCES.map(::resText)

    /** Five circles and five labels, wholly inside [window], non-degenerate, and in wizard order. */
    protected fun assertStepsInsideWindow(window: DpRect) {
        val labels = stepLabels()
        val measurements =
            labels.joinToString(", ") { "'$it'=${widthOf(composeRule.onNodeWithText(it, substring = false)).value}dp" }
        labels.forEachIndexed { index, label ->
            assertLabelInsideWindow(composeRule.onNodeWithText(label, substring = false), label, window, measurements)
            assertCircleInsideWindow(
                composeRule.onNodeWithText((index + 1).toString(), substring = false),
                "step circle '${index + 1}'",
                window,
            )
        }
        assertLabelsRunLeftToRight(labels)
    }

    /**
     * No step name is hidden by the squeeze: at least half of every label is laid out on its visible line.
     *
     * The strict contract is the whole word, and unmodified production does not meet it: at `fontScale 2` in a
     * 411dp window `Firmware` lays out 6 of its 8 characters, so the third step reads "Firmwa" — filed as
     * `.scratch/ui-extraction-harness/findings/flasher-step-indicator-firmware-label-truncates-at-large-font.md`
     * instead of fixed, because this PR is test-only (plan §0.8). Demanding the whole word would redden the
     * harness on untouched production code, and asserting today's `6` would freeze the truncation as the
     * contract, so this pins the weaker half: it still fails a change that hides most of a step name, and the
     * finding keeps the exact defect in view. Same discipline as [MIN_LABEL_WIDTH_DP] and issue 120.
     *
     * Call this only from a `@GraphicsMode(NATIVE)` runner — see the class comment.
     */
    protected fun assertLabelsRemainLegible() {
        stepLabels().forEach { label ->
            val lineEnd = composeRule.onNodeWithText(label, substring = false).laidOutLineEnd()
            assertTrue(
                "label '$label' lays out $lineEnd of ${label.length} characters on its visible line: under half " +
                    "the word is left, so the stepper no longer names this step (the whole word is the target; " +
                    "see the finding named above)",
                lineEnd * 2 >= label.length,
            )
        }
    }

    /**
     * Every step name laid out whole on its visible line. This is the 1x baseline: the slot is wide enough for
     * `Firmware` at the default scale, so a stepper that starts cutting a name off there has lost width it
     * used to have. Read from the same `GetTextLayoutResult` as the 2x check, for the same reason.
     */
    protected fun assertLabelsLayOutWholeWords() {
        stepLabels().forEach { label ->
            val lineEnd = composeRule.onNodeWithText(label, substring = false).laidOutLineEnd()
            assertTrue(
                "label '$label' lays out $lineEnd of ${label.length} characters on its visible line at the " +
                    "default font scale: the step name is cut off where it used to fit",
                lineEnd == label.length,
            )
        }
    }

    private fun assertLabelInsideWindow(
        node: SemanticsNodeInteraction,
        label: String,
        window: DpRect,
        measurements: String,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val width = bounds.right - bounds.left
        val height = bounds.bottom - bounds.top
        assertTrue(
            "'$label' measures ${width.value}x${height.value}dp at $bounds (all labels: $measurements): under " +
                "${MIN_LABEL_WIDTH_DP.value}dp wide or ${MIN_LABEL_HEIGHT_DP.value}dp tall the step is not " +
                "readable, even though a squeezed box can still sit wholly inside the window",
            width >= MIN_LABEL_WIDTH_DP && height >= MIN_LABEL_HEIGHT_DP,
        )
        assertContained(bounds, window, "label '$label'")
    }

    /**
     * The step circle: its digit's box inside the window and not collapsed, and the circle's own box inside the
     * window. There is no width floor on the digit — `1` is a narrow glyph, so a width claim there would pin
     * the glyph rather than the layout.
     *
     * The digit is not the circle. `StepCircle` centers it in a [CIRCLE_SIZE_DP] box
     * (`FlasherStepIndicator.kt:177-191`, `contentAlignment = Alignment.Center`), so a circle can cross an edge
     * with its digit still comfortably inside, which a digit-only check would pass. The circle's box is
     * therefore reconstructed from the digit's centre (the component guarantees they coincide) and checked on its
     * own terms. Scope note for anyone hunting a mutation that reddens only this assertion: today the circle row
     * and the label row are both `fillMaxWidth` inside the same padding, so their bounds coincide and any
     * widening that puts a circle past the edge puts a label past it first — measured at a 680dp stepper: first
     * label left edge -4dp, last circle right edge 644dp. The assertion earns its keep when the two rows
     * diverge (fewer labels, an ellipsized label, a circle offset inside its node), which is what it specifies.
     */
    private fun assertCircleInsideWindow(
        node: SemanticsNodeInteraction,
        label: String,
        window: DpRect,
    ) {
        val digit = node.getUnclippedBoundsInRoot()
        assertTrue(
            "'$label' measures ${(digit.right - digit.left).value}x${(digit.bottom - digit.top).value}dp at " +
                "$digit: a circle that collapsed to nothing carries no step number, whatever its bounds say " +
                "about sitting inside the window",
            digit.right > digit.left && digit.bottom > digit.top,
        )
        val centerX = (digit.left + digit.right) / 2f
        val centerY = (digit.top + digit.bottom) / 2f
        val circle =
            DpRect(
                centerX - CIRCLE_RADIUS_DP,
                centerY - CIRCLE_RADIUS_DP,
                centerX + CIRCLE_RADIUS_DP,
                centerY + CIRCLE_RADIUS_DP,
            )
        assertContained(circle, window, "$label's ${CIRCLE_SIZE_DP.value}dp circle")
        assertContained(digit, window, label)
    }

    private fun assertContained(
        bounds: DpRect,
        window: DpRect,
        label: String,
    ) {
        assertTrue(
            "'$label' at $bounds is not wholly inside the ${(window.right - window.left).value}x" +
                "${(window.bottom - window.top).value}dp window $window: the user has to scroll or resize to " +
                "read this step",
            bounds.left >= window.left - CONTAINMENT_TOLERANCE_DP &&
                bounds.top >= window.top - CONTAINMENT_TOLERANCE_DP &&
                bounds.right <= window.right + CONTAINMENT_TOLERANCE_DP &&
                bounds.bottom <= window.bottom + CONTAINMENT_TOLERANCE_DP,
        )
    }

    private fun assertLabelsRunLeftToRight(labels: List<String>) {
        val edges = labels.map { composeRule.onNodeWithText(it, substring = false).getUnclippedBoundsInRoot().left }
        edges.forEachIndexed { index, left ->
            val next = edges.getOrNull(index + 1) ?: return@forEachIndexed
            assertTrue(
                "step ${index + 1} ('${labels[index]}') starts at ${left.value}dp and step ${index + 2} " +
                    "('${labels[index + 1]}') at ${next.value}dp: the stepper no longer reads in wizard order " +
                    "left-to-right",
                left < next,
            )
        }
    }

    private fun widthOf(node: SemanticsNodeInteraction): Dp {
        val bounds = node.getUnclippedBoundsInRoot()
        return bounds.right - bounds.left
    }

    /** The index just past the last character laid out on this label's visible line. */
    private fun SemanticsNodeInteraction.laidOutLineEnd(): Int {
        val semantics = fetchSemanticsNode("label for its text layout result")
        val action =
            requireNotNull(semantics.config[SemanticsActions.GetTextLayoutResult]) {
                "the step label publishes no GetTextLayoutResult, so truncation cannot be observed at all"
            }
        val results = mutableListOf<TextLayoutResult>()
        action.action?.invoke(results)
        val layout =
            requireNotNull(results.firstOrNull()) {
                "GetTextLayoutResult delivered no layout, so truncation cannot be observed"
            }
        return layout.getLineEnd(0)
    }

    private companion object {
        val STEP_LABEL_RESOURCES =
            listOf(
                R.string.flasher_step_indicator_device,
                R.string.flasher_step_indicator_detect,
                R.string.flasher_step_indicator_firmware,
                R.string.flasher_step_indicator_flash,
                R.string.flasher_step_indicator_done,
            )

        /**
         * Below this a step label has no readable word left. Low on purpose: a floor at today's measured slot
         * width would freeze the layout as the contract and stop failing a squeeze that has become worse.
         */
        val MIN_LABEL_WIDTH_DP = 24.dp

        /** Well under one line of 10sp text; a label below this is a stack of glyphs, not a word. */
        val MIN_LABEL_HEIGHT_DP = 8.dp

        /** Two edges of one rect converted to dp independently can disagree by a pixel (0.5dp at xhdpi). */
        val CONTAINMENT_TOLERANCE_DP = 1.dp

        /** `FlasherStepIndicator.kt:180` — `Box(Modifier.size(28.dp))`, the visible ring around each digit. */
        val CIRCLE_SIZE_DP = 28.dp

        /** Half of [CIRCLE_SIZE_DP]; the digit is centered, so the circle is the digit's centre +/- this. */
        val CIRCLE_RADIUS_DP = 14.dp
    }
}
