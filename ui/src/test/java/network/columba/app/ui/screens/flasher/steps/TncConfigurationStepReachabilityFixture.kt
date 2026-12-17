package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.data.model.FrequencyRegion
import network.columba.app.data.model.FrequencyRegions
import network.columba.app.data.model.ModemPreset
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [TncConfigurationStep] (issue 113).
 *
 * The step's root is `fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())`
 * (`TncConfigurationStep.kt:89-94`), so a short window never squeezes its tail to zero height — it puts
 * the tail behind a fold. And this step's tail is heavy: heading, note card, six region chips, an
 * eight-card preset stack, a collapsible five-field override form, an optional error card, then the two
 * actions. So the contract here is *reaching*: the required region choice, every preset card, each
 * override field and both actions have to land wholly inside the window once scrolled to, at their real
 * measured size — the Apply action being the one the step cannot be completed without.
 *
 * **The window is the visible host window, not a `requiredSize` frame.**
 * [network.columba.app.test.withWindowHeightDp] builds a `requiredSize` box, which a host viewport of a
 * different shape centres by overflowing it symmetrically (plan §2.1 note 3), so containment against such
 * a frame certifies content the user cannot see. [visibleWindow] tags `fillMaxSize()` instead — exactly
 * the host window the class' `@Config(qualifiers = ...)` produced — and [assertFrameIs] checks three
 * things before any content assertion runs: the width is what the runner claims (the shared helper pins
 * 640dp wide, so a "411dp" claim has to be verified, not assumed), the height lies inside the range that
 * makes the claimed shape true, and the tagged frame really is the composition root. The tag is
 * `columba-ui-harness-window-visible`, deliberately *not* the reserved `columba-ui-harness-window` of
 * the shared helper (plan §2.1 note 5 forbids a test reusing that one).
 *
 * Assertions are unclipped containment (against the frame *and* the composition root) plus a height
 * floor, not the shared `assertWithinWindow` overlap test: a row clipped at the window edge passes an
 * overlap test while being unreadable (finding `assert-within-window-only-requires-overlap.md`), and
 * `ComposeUiHarness.kt` is Phase-0-owned (§0.1), so the strict version lives here. `assertWithinWindow`
 * is still called once per node for what it uniquely proves: that the node's lineage reaches the
 * composition root.
 *
 * Measured in this harness against unmodified production (`@GraphicsMode(NATIVE)`), unclipped bounds in
 * dp with the resulting height in brackets:
 *
 * ```
 * phone window 411 x 835 (the visible window under w411dp-h891dp-xhdpi), scale 2
 *   "Flash Successful"            16    … 61      [45]
 *   subtitle                      61    … 98.5    [37.5]
 *   "Region"                     314.5  … 356.5   [42]
 *   "Modem Preset"               731.5  … 773.5   [42]
 *   "US / Americas" chip         370    … 407.5   [37.5]   (scrolled to)
 *   preset cards, scrolled               … 819     [133.5 … 196 — the selected card carries the
 *                                                   "Recommended" chip, which is why it is tallest]
 *   override fields, scrolled    731    … 819     [88, except "TX Power (dBm)" 104: its label wraps
 *                                                   into two rows at this width]
 *   "Apply Configuration"        765.5  … 819     [53.5]
 *
 * short landscape window 640 x 272 (the visible window under w640dp-h320dp-xhdpi)
 *   scale 1  override fields                     [64]
 *   scale 1  "Apply Configuration"      … 256    [40]     "Skip (configure later)" [40]
 *   scale 1  "US / Americas" chip                [32]     "Long Slow" card         [84]
 *   scale 2  "Flash Successful"           16 … 61  [45]   "Korea" chip             [37.5]
 *   scale 2  "Apply Configuration" 202.5 … 256    [53.5]  "Skip (configure later)" [53.5]
 * ```
 *
 * Every floor a runner passes sits under the measured height of that same node in that window and well
 * above the 0-height a row squeezed against a parent that ran out of space measures; where a measurement
 * is an exact round number (the 40dp actions at normal type) the floor is set below it rather than at it,
 * so one pixel of px→dp rounding cannot red an unchanged layout.
 *
 * The runners are `TncConfigurationStepFontScaleTest` / `TncConfigurationStepLandscapeTest` — one class
 * per file, because CI's shard discovery selects files whose name ends in Test.kt (plan §0.11).
 */
abstract class TncConfigurationStepReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /**
     * How far this variant's window may separate the step's tail action (the `Skip (configure
     * later)` TextButton) from the end of the scrollable content. Each runner states its own,
     * measured by [assertRestsAtTheEndOfTheContent] on unmutated code in that variant plus 8 dp of
     * slack: what legitimately lies under the action is the px→dp rounding of that window's scroll
     * axis alone — the action is the column's last child — and the rounding differs per window.
     * One shared number would have to cover the larger window and would then be loose enough in
     * the smaller to hide a row the smaller window can see.
     */
    protected abstract val maxTailBelowDeepestActionDp: Dp

    /**
     * Renders [step] at [scale] inside the window the class' qualifier describes, then verifies that
     * window before the test asserts anything about content: [windowWidthDp] wide, its height inside
     * `[minVisibleHeightDp, maxVisibleHeightDp]`, and the same rectangle as the composition root — so
     * the containment checks below cannot be measuring an off-screen frame.
     */
    protected fun renderInWindow(
        windowWidthDp: Int,
        minVisibleHeightDp: Float,
        maxVisibleHeightDp: Float,
        scale: Float,
        step: @Composable () -> Unit,
    ) {
        composeRule.setContent {
            MaterialTheme {
                visibleWindow(windowWidthDp) {
                    WithFontScale(scale) { step() }
                }
            }
        }
        composeRule.waitForIdle()
        assertFrameIs(windowWidthDp, minVisibleHeightDp, maxVisibleHeightDp)
    }

    /**
     * The window under test: `fillMaxSize()`, i.e. the whole visible host window the class' screen
     * qualifier produced, tagged so the assertions can name it. [LocalConfiguration] is republished with
     * [widthDp] so a component reading the configuration agrees with the rectangle being measured; the
     * height already is the device's, because this *is* the device window.
     */
    @Composable
    private fun visibleWindow(
        widthDp: Int,
        content: @Composable () -> Unit,
    ) {
        val windowConfiguration =
            Configuration(LocalConfiguration.current).apply { screenWidthDp = widthDp }
        Box(modifier = Modifier.fillMaxSize().testTag(VISIBLE_WINDOW_TAG)) {
            CompositionLocalProvider(LocalConfiguration provides windowConfiguration, content = content)
        }
    }

    /**
     * The window established really is this wide, tall enough to be the shape claimed, and equal to the
     * composition root — so the containment assertions below cannot be measuring an off-screen frame.
     */
    private fun assertFrameIs(
        windowWidthDp: Int,
        minVisibleHeightDp: Float,
        maxVisibleHeightDp: Float,
    ) {
        val frame = frameBounds()
        val root = composeRule.onRoot().getUnclippedBoundsInRoot()
        val width = (frame.right - frame.left).value
        val height = (frame.bottom - frame.top).value
        assertTrue(
            "the window frame measures ${width}x${height}dp, not ${windowWidthDp}dp wide — the " +
                "containment assertions below would be measuring some other frame",
            width in (windowWidthDp - FRAME_TOLERANCE_DP.value)..(windowWidthDp + FRAME_TOLERANCE_DP.value),
        )
        assertTrue(
            "the window frame measures ${width}x${height}dp; this runner characterizes a window " +
                "between ${minVisibleHeightDp}dp and ${maxVisibleHeightDp}dp tall",
            height in minVisibleHeightDp..maxVisibleHeightDp,
        )
        assertTrue(
            "the tagged frame $frame is not the visible host window $root — content inside the frame " +
                "but outside the root is not on the display, so containment would certify a fiction",
            contains(root, frame),
        )
    }

    /** The step as the wizard shows it with the required choice made: Apply is enabled from here on. */
    @Composable
    protected fun ConfiguredStep() {
        TncConfigurationStep(
            frequencyMhz = "915.0",
            bandwidthKhz = "250",
            spreadingFactor = "11",
            codingRate = "5",
            txPower = "17",
            isConfiguring = false,
            configError = null,
            selectedRegion = US_915,
            selectedPreset = ModemPreset.LONG_FAST,
            onRegionSelected = {},
            onPresetSelected = {},
            onFrequencyChanged = {},
            onBandwidthChanged = {},
            onSpreadingFactorChanged = {},
            onCodingRateChanged = {},
            onTxPowerChanged = {},
            onApply = {},
            onSkip = {},
        )
    }

    /** Opens the override form the way a user does; the button is behind the fold at large type. */
    protected fun openAdvanced() {
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Advanced Settings"))
        composeRule.onNodeWithText("Advanced Settings", substring = false).performClick()
        composeRule.waitForIdle()
    }

    /**
     * The step really is scrollable in this window: the published vertical axis has range, so the
     * reachability assertions below are looking past a fold rather than at content that happens to fit.
     * Deleting the step's `verticalScroll` removes this node and fails here first.
     */
    protected fun assertScrollableContentOverflows() {
        val range = scrollRange()
        assertTrue(
            "the step's scroll container reports maxValue=${range?.maxValue()} in the " +
                "${frameLabel()} — with content this long it must overflow, so the reachability " +
                "assertions that follow would not detect a stranded tail",
            range != null && range.maxValue() > 0f,
        )
    }

    /** Scrolls [text] into view inside the step's own column, then asserts it is whole in the window. */
    protected fun scrollToAndAssertWholeInWindow(
        text: String,
        minHeightDp: Float,
    ) {
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(text, substring = false))
        composeRule.waitForIdle()
        assertWholeInWindow(text, minHeightDp)
    }

    /**
     * The node's full measured box, at its full measured size, wholly inside the window and inside the
     * composition root, and at least [minHeightDp] tall.
     *
     * `getUnclippedBoundsInRoot` rather than the clipped `SemanticsNode.boundsInRoot`: clipped bounds
     * report a row that overflows as exactly the band it is visible in, so a row half-cut at the foot of
     * the window satisfies a containment test on clipped bounds. The height floor is the other half: it
     * turns "squeezed against the edge" into a failure, and the floors the runners pass sit under the
     * measured height of the same node in that window and far above what a clipped or collapsed row
     * measures.
     */
    protected fun assertWholeInWindow(
        text: String,
        minHeightDp: Float,
    ) {
        val node = composeRule.onNodeWithText(text, substring = false)
        assertWithinWindow(node)
        val bounds = node.getUnclippedBoundsInRoot()
        val frame = frameBounds()
        val root = composeRule.onRoot().getUnclippedBoundsInRoot()
        val height = (bounds.bottom - bounds.top).value
        assertTrue(
            "'$text' measures ${height}dp tall at $bounds; this control needs at least " +
                "${minHeightDp}dp to be readable and pressable at all",
            height >= minHeightDp,
        )
        assertTrue(
            "'$text' at $bounds is not wholly inside the ${frameLabel()} $frame — it is either still " +
                "scrolled out of reach or clipped by the window edge",
            contains(frame, bounds),
        )
        assertTrue(
            "'$text' at $bounds is not wholly inside the visible host window $root — inside the frame " +
                "is not enough, the part off the display is unreachable either way",
            contains(root, bounds),
        )
    }

    /**
     * The tail action ends the scrollable content: after scrolling to [tailActionLabel], the
     * distance from the action's own bottom edge to the end of the content is the px→dp rounding
     * of this window's scroll axis and nothing else. The previous form was "offset within one
     * viewport of the maximum", which is the audit's Group-B bound: it accepted a hidden row of up
     * to ≈ viewport-height under the actions in both runners — ~750 dp portrait, ~200 dp short
     * landscape — and was satisfied better the more content actually was hidden. See
     * [assertRestsAtTheEndOfTheContent] for the two-term form and why it is scroll-position-
     * independent.
     */
    protected fun assertScrolledToTheTail(tailActionLabel: String) {
        assertRestsAtTheEndOfTheContent(
            composeRule.onNode(hasScrollAction()),
            composeRule.onNodeWithText(tailActionLabel, substring = false),
            "'$tailActionLabel'",
            maxTailBelowDeepestActionDp,
        )
    }

    /**
     * How far [node]'s own bottom edge sits from the end of the scrollable content, which the
     * viewport form cannot see: the part of the reachable band still under it, plus the part the
     * published axis reports as under the viewport. The sum is the same wherever the reveal stopped
     * (finding `tail-check-must-measure-from-control-edge-not-viewport.md`) — the leftover axis
     * alone answers "what is below the fold", not "what is below this control", so anything shorter
     * than the gap between the two reads `0` and hides in the difference, and once the last flick
     * clamps at the end of the range the axis term is identically `0` whatever still lies under the
     * control. That second case is the common one here: this assertion runs right after the tail
     * action has been scrolled to, and with no content under the action the scroll lands at the end
     * of the range.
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
     * Extent is required by the caller: [assertScrollableContentOverflows] runs earlier in this same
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
            requireNotNull(scroller.fetchSemanticsNode("step scroll viewport").config
                .getOrNull(SemanticsProperties.VerticalScrollAxisRange)) {
                "$label: the step's scroll container published no vertical scroll axis, so there " +
                    "is no scroll end to measure this tail claim at"
            }
        val value = axis.value()
        val maxValue = axis.maxValue()
        val hiddenBelow = ((maxValue - value) / density()).dp
        assertTrue(
            "$label ends at $controlBottom inside a band that stops at $bandBottom at the end of " +
                "the scroll: ${inBandBelow.value}dp of the band and ${hiddenBelow.value}dp of " +
                "still-unscrolled content lie below it (axis $value of $maxValue px), where at most " +
                "$maxBelowDp may separate it from the end of the scrollable content in the " +
                "${frameLabel()}",
            inBandBelow + hiddenBelow <= maxBelowDp,
        )
    }

    /**
     * The band scrolled content can actually rest in: the tagged visible host window narrowed to
     * the scroll column's own box. A row that slips behind the column's top edge is neither
     * readable nor pressable, and the window alone cannot see that. The two boxes coincide in this
     * rig — there is no top bar over the step — and the intersection is taken anyway so a future
     * host chrome cannot quietly shrink the band without the tail check seeing it.
     */
    private fun reachableBand(): DpRect {
        val window = frameBounds()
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

    /** True when [outer] wholly encloses [inner], allowing [CONTAINMENT_TOLERANCE_DP] per edge. */
    private fun contains(
        outer: DpRect,
        inner: DpRect,
    ): Boolean =
        inner.left >= outer.left - CONTAINMENT_TOLERANCE_DP &&
            inner.top >= outer.top - CONTAINMENT_TOLERANCE_DP &&
            inner.right <= outer.right + CONTAINMENT_TOLERANCE_DP &&
            inner.bottom <= outer.bottom + CONTAINMENT_TOLERANCE_DP

    private fun scrollRange() =
        composeRule
            .onNode(hasScrollAction())
            .fetchSemanticsNode("step scroll container")
            .config
            .getOrNull(SemanticsProperties.VerticalScrollAxisRange)

    private fun frameLabel(): String {
        val frame = frameBounds()
        return "${(frame.right - frame.left).value}x${(frame.bottom - frame.top).value}dp window"
    }

    private fun frameBounds() = composeRule.onNodeWithTag(VISIBLE_WINDOW_TAG).getUnclippedBoundsInRoot()

    companion object {
        /** The tagged visible host window; no test content may reuse it. */
        private const val VISIBLE_WINDOW_TAG = "columba-ui-harness-window-visible"

        /** Slack for the px→dp rounding of two independently computed edges. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /** Slack for the window helper's own rounding when checking the window size. */
        private val FRAME_TOLERANCE_DP = 1.dp

        /** The region whose selection is what unlocks the primary action (915 MHz, 30 dBm ceiling). */
        private val US_915: FrequencyRegion = FrequencyRegions.regions.first { it.id == "us_915" }
    }
}
