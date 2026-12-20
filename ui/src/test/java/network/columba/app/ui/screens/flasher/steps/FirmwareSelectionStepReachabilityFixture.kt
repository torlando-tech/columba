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
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.rns.host.flasher.FirmwarePackage
import network.columba.app.rns.host.flasher.FirmwareSource
import network.columba.app.rns.host.flasher.FrequencyBand
import network.columba.app.rns.host.flasher.RNodeBoard
import network.columba.app.rns.host.flasher.RNodePlatform
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain
import java.io.File

/**
 * Shared wiring for the layer-C variants of [FirmwareSelectionStep] (issue 110).
 *
 * Unlike its siblings in the flasher wizard, this step does scroll: its root is
 * `fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())`
 * (`FirmwareSelectionStep.kt:88-93`), so a short window does not squeeze the tail to zero height — it
 * puts the tail behind a fold the user has to discover. That makes the contract here about *reaching*
 * things rather than about them surviving: the frequency-band chips (the step's one required choice,
 * `FirmwareSelectionStep.kt:376-398`) and the two buttons that end each branch — `Provision Only
 * (Skip Flashing)` after the recap card (`FirmwareSelectionStep.kt:212-245`) and `Pick .zip file`
 * inside the custom card (`FirmwareSelectionStep.kt:782-787`) — have to land wholly inside the window
 * once scrolled to, at their real measured size.
 *
 * **The window is the visible host window, not a `requiredSize` frame.** The shared
 * [network.columba.app.test.withWindowHeightDp] builds a `requiredSize` box of the requested size, which
 * a host viewport of a different shape centres by overflowing it symmetrically (plan §2.1 note 3):
 * measured here with an earlier version of this fixture, a 411×891dp `requiredSize` frame under
 * `w411dp-h891dp-xhdpi` landed at `y = -28 … 863` inside a composition root that ends at `y = 835`, so
 * 28dp of it — including the top of the step's own heading, which measured `y = -12` — was not on the
 * display at all. Containment against such a frame certifies content the user cannot see, so
 * [visibleWindow] tags `fillMaxSize()` instead, which is exactly the host window, and [assertFrameIs]
 * checks three things before any content assertion runs: the width is what the runner claims, the height
 * is inside the range that makes the runner's shape claim true (a tall phone vs a short landscape), and
 * the tagged frame's rectangle really is the composition root's. The width of the device shape still
 * comes from the class' `@Config(qualifiers = ...)`; [LocalConfiguration] is republished with that width
 * so anything reading it agrees with the frame being measured.
 *
 * Measured in this harness against unmodified production (`@GraphicsMode(NATIVE)`), unclipped bounds in
 * dp with the resulting height in brackets:
 *
 * ```
 * phone window 411 x 835 (the visible window under w411dp-h891dp-xhdpi), scale 2
 *   "Firmware Selection"         16    … 61     [45]
 *   subtitle                     61    … 98.5   [37.5]
 *   "Firmware Source"           138.5  … 180.5  [42]
 *   "RNode Official" chip       198    … 235.5  [37.5]
 *   band chips, scrolled        734    … 771.5  [37.5]   (both chips share the row)
 *   provision button, scrolled  728    … 819    [91]     (label wraps at this width)
 *
 * short landscape window 640 x 272 (the visible window under w640dp-h320dp-xhdpi)
 *   scale 1  provision button, unscrolled  1170 … 1210 [40]   — over four screens below the fold
 *   scale 1  provision button, scrolled    216  … 256  [40]
 *   scale 1  "Pick .zip file", scrolled    216  … 256  [40]
 *   scale 2  "Firmware Selection"           16   … 61   [45]
 *   scale 2  band chips, scrolled         218.5  … 256 [37.5]
 * ```
 *
 * Every floor a runner passes sits under the measured height of that same node in that window and well
 * above the 0-height a row squeezed by a parent that ran out of space measures. The two buttons measure
 * exactly 40dp in the short window, so their floor is 32dp there — an equality floor would break on one
 * pixel of rounding rather than on a real regression.
 *
 * Non-vacuity is asserted, not assumed: [assertScrollableContentOverflows] fails if the published
 * `VerticalScrollAxisRange` says the content fits, which is what a green scroll assertion would
 * otherwise quietly mean, and [assertScrolledToTheTail] measures, from the last action's own bottom edge,
 * that at most [maxTailBelowActionDp] separates it from the end of the scrolled content: the step's
 * visible foot under the action plus the axis's unscrolled remainder, the two-term sum of
 * `tail-check-must-measure-from-control-edge-not-viewport.md`. `performScrollToNode` on this plain
 * (non-lazy) column is proven by mutation, per `findings/robolectric-verticalscroll-scroll-execution.md`.
 *
 * Assertions are unclipped containment (against the frame *and* the composition root) plus a height
 * floor, not the shared `assertWithinWindow` overlap test: a row clipped at the window edge passes an
 * overlap test while being unreadable (finding `assert-within-window-only-requires-overlap.md`), and
 * `ComposeUiHarness.kt` is Phase-0-owned (§0.1), so the strict version lives here.
 *
 * The runners live in `FirmwareSelectionStepFontScaleTest` / `FirmwareSelectionStepLandscapeTest` —
 * one class per file so CI's filename-based test-shard discovery selects them.
 */
abstract class FirmwareSelectionStepReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /**
     * How far this variant's window may separate the step's last action from the end of the scrolled
     * content: what [assertRestsAtTheEndOfTheContent] measures there on unmutated code — 16.0dp in the
     * phone window, 20.0dp in the short landscape one, the button's bottom padding inside the card plus
     * the card's padding inside the step, which tracks how far the label's box falls short of the
     * button's foot — plus 8dp of slack. Each variant declares its own number, the way the merged
     * settings-card fixtures do, so a change in one window stays that variant's measurement.
     */
    protected abstract val maxTailBelowActionDp: Dp

    /**
     * Renders [step] at [scale] inside the window the class' qualifier describes, then verifies that
     * window before the test asserts anything about content: [windowWidthDp] wide, its height inside
     * `[minVisibleHeightDp, maxVisibleHeightDp]`, and the same rectangle as the composition root, so
     * containment below measures what a user can actually see.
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
     * [widthDp] so a component that reads the configuration agrees with the rectangle being measured;
     * its height is already the device's, because this *is* the device window.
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
            frame.left >= root.left - CONTAINMENT_TOLERANCE_DP &&
                frame.top >= root.top - CONTAINMENT_TOLERANCE_DP &&
                frame.right <= root.right + CONTAINMENT_TOLERANCE_DP &&
                frame.bottom <= root.bottom + CONTAINMENT_TOLERANCE_DP,
        )
    }

    /**
     * The step as the wizard shows it once a board is known: source chips, manual board dropdown, band
     * chips, two cached packages plus a downloadable version, the selected-firmware recap and the
     * provision-only card. This is the branch whose tail is deepest, so it carries the scroll contract.
     */
    @Composable
    protected fun PopulatedStep() {
        FirmwareSelectionStep(
            availableFirmwareSources = null,
            selectedFirmwareSource = FirmwareSource.Official,
            customFirmwareUri = null,
            customFirmwareUrl = "",
            selectedBoard = RNodeBoard.TBEAM_S,
            selectedBand = FrequencyBand.BAND_433,
            bandExplicitlySelected = true,
            availableFirmware = listOf(CACHED_185, CACHED_170),
            selectedFirmware = CACHED_185,
            availableVersions = listOf("1.9.0"),
            selectedVersion = null,
            isDownloading = false,
            downloadProgress = 0,
            downloadError = null,
            useManualSelection = true,
            onFirmwareSourceSelected = {},
            onCustomUrlChanged = {},
            onPickFile = {},
            onBoardSelected = {},
            onBandSelected = {},
            onFirmwareSelected = {},
            onDownloadFirmware = {},
            onProvisionOnly = {},
        )
    }

    /** The custom-source branch: URL field, picked-file button, and no version card at all. */
    @Composable
    protected fun CustomStep() {
        FirmwareSelectionStep(
            availableFirmwareSources = null,
            selectedFirmwareSource = FirmwareSource.Custom,
            customFirmwareUri = null,
            customFirmwareUrl = "https://downloads.example.com/rnode-firmware.zip",
            selectedBoard = RNodeBoard.TBEAM_S,
            selectedBand = FrequencyBand.BAND_433,
            bandExplicitlySelected = true,
            availableFirmware = listOf(CACHED_185),
            selectedFirmware = CACHED_185,
            availableVersions = listOf("1.9.0"),
            selectedVersion = null,
            isDownloading = false,
            downloadProgress = 0,
            downloadError = null,
            useManualSelection = true,
            onFirmwareSourceSelected = {},
            onCustomUrlChanged = {},
            onPickFile = {},
            onBoardSelected = {},
            onBandSelected = {},
            onFirmwareSelected = {},
            onDownloadFirmware = {},
            onProvisionOnly = {},
        )
    }

    /**
     * The step really is scrollable in this window: the published vertical axis has range, so the
     * reachability assertions below are looking past a fold rather than at a list that happens to fit.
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
     * is what turns "squeezed against the edge" into a failure rather than a pass, and the floors the
     * runners pass sit below the measured height of the same node in that window and far above what a
     * clipped or collapsed row measures.
     *
     * Both rectangles are compared, not just the tagged frame: an off-screen frame would otherwise make
     * "inside the window" true for content that never reaches the display.
     *
     * The shared `assertWithinWindow` accepts any overlap, which is weaker still (finding
     * `assert-within-window-only-requires-overlap.md`), so it is only used here for the one thing it
     * adds: that the node's own lineage really does reach the composition root.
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
     * The action the caller scrolled to really is the tail of the step: [assertRestsAtTheEndOfTheContent]
     * measures from [controlText]'s own bottom edge. Without it, appending rows below the provision
     * button — or leaving that button a screenful above the end of the step — passed every containment
     * assertion above, because those assertions are true of a control wherever it happens to sit.
     */
    protected fun assertScrolledToTheTail(controlText: String) {
        assertRestsAtTheEndOfTheContent(
            composeRule.onNode(hasScrollAction()),
            composeRule.onNodeWithText(controlText, substring = false),
            "'$controlText'",
            maxTailBelowActionDp,
        )
    }

    /**
     * How far [control]'s own bottom edge sits from the end of [scroller]'s content, which no containment
     * check at wherever the scroll happened to stop can see: the part of the step's visible foot still
     * under the control, plus the part of the content the published axis reports as still unscrolled. The
     * sum is the same wherever the reveal stopped (finding
     * `tail-check-must-measure-from-control-edge-not-viewport.md`), and that is what makes it a bound on
     * what lies *under the control*. The axis term alone — which is what this fixture bounded, by one
     * viewport height, until the tail-bound sweep (issue 147, Group B: the widest holes in the audit,
     * ~750dp portrait and ~200dp short landscape) — reads `0` as soon as the reveal clamps at the end of
     * the range, so a row appended under the provision button was invisible there.
     *
     * Both terms print separately, because which of them carries the distance says where the reveal
     * stopped. `performScrollToNode` leaves the control's bottom edge on the foot of the viewport, so a
     * measured run prints `0` in-band and carries the whole distance in the **axis** term — content
     * under the action that the reveal has not scrolled through, which is exactly what the one-viewport
     * bound discarded. Where the range clamps at its end the roles swap: the axis term goes to `0` and
     * the **in-band** term carries it, as empty band between the action and the foot. The sum is the
     * same distance at either stop, so one bound covers both, and a red run reads off the pair.
     *
     * The precondition is the axis's extent (`maxValue > 0`), never its mere presence: a step whose
     * content fits its viewport publishes an axis with zero extent (finding
     * `settings-card-may-fit-its-band-so-no-scroll-axis-is-published.md`, 130 datum), and measuring to
     * the viewport foot there counts empty band and reddens correct code. Every caller has just required
     * a real scroll range through [assertScrollableContentOverflows], so this states that requirement at
     * the measurement rather than assuming it.
     */
    private fun assertRestsAtTheEndOfTheContent(
        scroller: SemanticsNodeInteraction,
        control: SemanticsNodeInteraction,
        label: String,
        maxBelowDp: Dp,
    ) {
        val container = scroller.fetchSemanticsNode("step scroll viewport")
        val axis =
            requireNotNull(container.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)) {
                "$label: the step publishes no vertical scroll axis, so there is no scroll end to measure " +
                    "this tail claim at"
            }
        val offset = axis.value()
        val max = axis.maxValue()
        assertTrue(
            "$label: the step's axis reads max=$max px at offset $offset. With zero extent the viewport " +
                "foot is all empty band and a control-edge measurement against it reddens correct code " +
                "(130 datum), so this claim needs the scroll range assertScrollableContentOverflows " +
                "requires before scrolling",
            max > 0f,
        )
        val viewportBottom = (container.boundsInRoot.bottom / density()).dp
        val controlBottom = control.getUnclippedBoundsInRoot().bottom
        val inBandBelow = viewportBottom - controlBottom
        val hiddenBelow = ((max - offset) / density()).dp
        assertTrue(
            "$label ends at y=${controlBottom.value} while the step's visible foot is " +
                "y=${viewportBottom.value} and its axis reads $offset of $max px: ${inBandBelow.value}dp " +
                "of the foot and ${hiddenBelow.value}dp of still-unscrolled content lie below it, where at " +
                "most $maxBelowDp of button and card chrome may separate the step's last action from the " +
                "end of the scrolled content in this ${frameLabel()}",
            inBandBelow + hiddenBelow <= maxBelowDp,
        )
    }

    /** True when [outer] wholly encloses [inner], allowing [CONTAINMENT_TOLERANCE_DP] per edge. */
    private fun contains(
        outer: DpRect,
        inner: DpRect,
    ): Boolean =
        inner.left >= outer.left - CONTAINMENT_TOLERANCE_DP &&
            inner.top >= outer.top - CONTAINMENT_TOLERANCE_DP &&
            inner.right <= outer.right + CONTAINMENT_TOLERANCE_DP &&
            inner.bottom <= outer.bottom + CONTAINMENT_TOLERANCE_DP

    /** Screen density: the axis and the clipped container rect are px, the bounds helper returns dp. */
    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources.displayMetrics.density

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

        /** A cached package on disk; the step only reads `board`, `version`, `frequencyBand` and `platform`. */
        private val CACHED_185 =
            FirmwarePackage(
                board = RNodeBoard.TBEAM_S,
                version = "1.8.5",
                frequencyBand = FrequencyBand.BAND_433,
                platform = RNodePlatform.ESP32,
                zipFile = File("/sdcard/firmware/official/rnode_firmware_tbeam_supreme_1.8.5.zip"),
                sha256 = null,
                releaseDate = null,
            )

        private val CACHED_170 = CACHED_185.copy(version = "1.7.0")
    }
}
