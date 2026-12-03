package network.columba.app.ui.screens.flasher.steps

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import network.columba.app.rns.host.flasher.FirmwarePackage
import network.columba.app.rns.host.flasher.FirmwareSource
import network.columba.app.rns.host.flasher.FrequencyBand
import network.columba.app.rns.host.flasher.RNodeBoard
import network.columba.app.rns.host.flasher.RNodePlatform
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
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
 * Measured in this harness against unmodified production (`@GraphicsMode(NATIVE)`), unclipped bounds in
 * dp with the resulting height in brackets:
 *
 * ```
 * frame 411x891 (its top edge sits at y=-28, a tall frame centred in the host viewport), scale 2
 *   "Firmware Selection"      -12   … 33     [45]
 *   subtitle                   33   … 70.5   [37.5]
 *   "Firmware Source"          110.5 … 152.5 [42]
 *   "RNode Official" chip      170   … 207.5 [37.5]
 *   band chips, scrolled       706   … 743.5 [37.5]   (both chips share the row)
 *   provision button, scrolled 756   … 847   [91]     (label wraps at this width)
 *
 * frame 640x320 (the shared helper's window)
 *   scale 1  provision button, unscrolled  1170 … 1210 [40]   — three screens below the fold
 *   scale 1  provision button, scrolled     264 … 304  [40]
 *   scale 1  "Pick .zip file", scrolled      264 … 304  [40]
 *   scale 2  "Firmware Selection"             16 … 61   [45]
 *   scale 2  band chips, scrolled            266.5 … 304 [37.5]
 * ```
 *
 * Every floor a runner passes sits under the measured height of that same node in that window and well
 * above the 0-height a row squeezed by a parent that ran out of space measures. The two buttons measure
 * exactly 40dp in the 320dp frame, so their floor is 32dp there — an equality floor would break on one
 * pixel of rounding rather than on a real regression.
 *
 * Non-vacuity is asserted, not assumed: [assertScrollableContentOverflows] fails if the published
 * `VerticalScrollAxisRange` says the content fits, which is what a green scroll assertion would
 * otherwise quietly mean, and [assertScrolledToTheTail] requires the last action to end the content
 * rather than float a screenful above newly appended rows. `performScrollToNode` on this plain
 * (non-lazy) column is proven by mutation, per `findings/robolectric-verticalscroll-scroll-execution.md`.
 *
 * Assertions are unclipped containment plus a height floor, not the shared `assertWithinWindow`
 * overlap test: a row clipped at the window edge passes an overlap test while being unreadable
 * (finding `assert-within-window-only-requires-overlap.md`), and `ComposeUiHarness.kt` is
 * Phase-0-owned (§0.1), so the strict version lives here. Its window reference is the frame node the
 * runner asked for — the harness helper's frame, whose private `HARNESS_WINDOW_TAG` is mirrored here
 * because it is not exported, or [phoneWindow]'s own tag.
 *
 * The runners live in `FirmwareSelectionStepFontScaleTest` / `FirmwareSelectionStepLandscapeTest` —
 * one class per file so CI's filename-based test-shard discovery selects them.
 */
abstract class FirmwareSelectionStepReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Which frame node the window established for the current test; set by [renderInWindow]. */
    private var frameTag: String = HARNESS_WINDOW_TAG

    protected fun renderInWindow(
        windowWidthDp: Int,
        windowHeightDp: Int,
        scale: Float,
        step: @Composable () -> Unit,
    ) {
        val useHarnessFrame = windowWidthDp == HARNESS_WINDOW_WIDTH_DP
        frameTag = if (useHarnessFrame) HARNESS_WINDOW_TAG else PHONE_WINDOW_TAG
        composeRule.setContent {
            MaterialTheme {
                if (useHarnessFrame) {
                    withWindowHeightDp(windowHeightDp) {
                        WithFontScale(scale) { step() }
                    }
                } else {
                    phoneWindow(windowWidthDp, windowHeightDp) {
                        WithFontScale(scale) { step() }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertFrameIs(windowWidthDp, windowHeightDp)
    }

    /**
     * The frame [withWindowHeightDp] builds, with an explicit width. The shared helper pins 640dp
     * because the window the plan characterizes is "short *and* wide"; a modern phone is neither, so
     * the font-scale runner needs its own. Same mechanism, and the same caveat documented there — this
     * is a `requiredSize` layout frame plus a matching [LocalConfiguration], not a resized display, so
     * the device shape still comes from the class' `@Config(qualifiers = ...)`.
     */
    @Composable
    private fun phoneWindow(
        widthDp: Int,
        heightDp: Int,
        content: @Composable () -> Unit,
    ) {
        val windowConfiguration =
            Configuration(LocalConfiguration.current).apply {
                screenWidthDp = widthDp
                screenHeightDp = heightDp
            }
        Box(
            modifier =
                Modifier
                    .requiredSize(DpSize(widthDp.dp, heightDp.dp))
                    .testTag(PHONE_WINDOW_TAG),
        ) {
            CompositionLocalProvider(LocalConfiguration provides windowConfiguration, content = content)
        }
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
     * The node's full measured box, at its full measured size, wholly inside the window, and at least
     * [minHeightDp] tall.
     *
     * `getUnclippedBoundsInRoot` rather than the clipped `SemanticsNode.boundsInRoot`: clipped bounds
     * report a row that overflows as exactly the band it is visible in, so a row half-cut at the foot
     * of the window satisfies a containment test on clipped bounds. The height floor is the other half:
     * it is what turns "squeezed against the edge" into a failure rather than a pass, and the floors the
     * runners pass sit below the measured height of the same node in that window and far above what a
     * clipped or collapsed row measures.
     *
     * The shared `assertWithinWindow` accepts any overlap, which is weaker still (finding
     * `assert-within-window-only-requires-overlap.md`), so it is only used here for the one thing it
     * adds: that the node's own lineage really does sit in the harness window.
     */
    protected fun assertWholeInWindow(
        text: String,
        minHeightDp: Float,
    ) {
        val node = composeRule.onNodeWithText(text, substring = false)
        assertWithinWindow(node)
        val bounds = node.getUnclippedBoundsInRoot()
        val frame = frameBounds()
        val height = (bounds.bottom - bounds.top).value
        assertTrue(
            "'$text' measures ${height}dp tall at $bounds; this control needs at least " +
                "${minHeightDp}dp to be readable and pressable at all",
            height >= minHeightDp,
        )
        assertTrue(
            "'$text' at $bounds is not wholly inside the ${frameLabel()} $frame — it is either still " +
                "scrolled out of reach or clipped by the window edge",
            bounds.left >= frame.left - CONTAINMENT_TOLERANCE_DP &&
                bounds.top >= frame.top - CONTAINMENT_TOLERANCE_DP &&
                bounds.right <= frame.right + CONTAINMENT_TOLERANCE_DP &&
                bounds.bottom <= frame.bottom + CONTAINMENT_TOLERANCE_DP,
        )
    }

    /**
     * The last action ends the scrollable content: after scrolling to it the offset sits within one
     * viewport of the maximum. Without this, appending a screenful of rows below the provision button —
     * or leaving it a screenful above the end — would still pass the containment assertions above while
     * the user's "last thing on the screen" is something else entirely.
     */
    protected fun assertScrolledToTheTail() {
        val viewport = composeRule.onNode(hasScrollAction()).fetchSemanticsNode("step scroll viewport")
        val range = viewport.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
        val offset = range?.value()
        val max = range?.maxValue()
        val viewportHeight = viewport.boundsInRoot.height
        assertTrue(
            "after scrolling to the last action the scroll container reports offset=$offset of max=$max " +
                "with a ${viewportHeight}px viewport; the action must sit within one screenful of the end " +
                "of the step, otherwise the in-window assertion above is not looking at the tail",
            max != null && max > 0f && offset != null && max - offset <= viewportHeight,
        )
    }

    /** The window established really is this wide and tall, so containment is not vacuous. */
    private fun assertFrameIs(
        windowWidthDp: Int,
        windowHeightDp: Int,
    ) {
        val frame = frameBounds()
        val width = (frame.right - frame.left).value
        val height = (frame.bottom - frame.top).value
        val widthOk =
            width in (windowWidthDp - FRAME_TOLERANCE_DP.value)..(windowWidthDp + FRAME_TOLERANCE_DP.value)
        val heightOk =
            height in (windowHeightDp - FRAME_TOLERANCE_DP.value)..(windowHeightDp + FRAME_TOLERANCE_DP.value)
        assertTrue(
            "the window frame measures ${width}x${height}dp, not ${windowWidthDp}x${windowHeightDp}dp — " +
                "the containment assertions below would be measuring some other frame",
            widthOk && heightOk,
        )
    }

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

    private fun frameBounds() = composeRule.onNodeWithTag(frameTag).getUnclippedBoundsInRoot()

    companion object {
        /** Mirrors the private `HARNESS_WINDOW_TAG` in `ComposeUiHarness.kt`, which is not exported. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"

        /** This fixture's own frame node, for windows the shared helper cannot express. */
        private const val PHONE_WINDOW_TAG = "columba-ui-harness-window-phone"

        /** The width [withWindowHeightDp] forces, which is why [phoneWindow] exists. */
        private const val HARNESS_WINDOW_WIDTH_DP = 640

        /** Slack for the px→dp rounding of two independently computed edges. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /** Slack for the frame helper's own rounding when checking the window size. */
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
