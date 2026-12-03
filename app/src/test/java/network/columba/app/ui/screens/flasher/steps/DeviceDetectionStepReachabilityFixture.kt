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
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import network.columba.app.rns.host.flasher.RNodeBoard
import network.columba.app.rns.host.flasher.RNodeDeviceInfo
import network.columba.app.rns.host.flasher.RNodeMcu
import network.columba.app.rns.host.flasher.RNodePlatform
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [DeviceDetectionStep] (issue 108).
 *
 * Nothing in this step scrolls: its root is `fillMaxSize().padding(16.dp)` and every branch below it
 * is a plain `Column` (`DeviceDetectionStep.kt:53-88`), so a window shorter than the content does not
 * push the tail below a fold — it measures the tail against zero remaining height. Measured in this
 * harness, unmodified production, `withWindowHeightDp(320)` under `w640dp-h320dp-xhdpi`, unclipped
 * bounds in dp:
 *
 * ```
 *                       scale 1                    scale 2 (effective ~1.7x)
 * frame                 -24 … 296                  -24 … 296
 * "Detection Failed"    80 … 104  (h 24)           114.5 … 156.5  (h 42)
 * "Manual Selection"    172 … 196 (h 24)           279.5 … 279.5  (h 0)   squeezed away
 * manual button         260 … 264 (h 4!)           279.5 … 279.5  (h 0)   squeezed away
 * "Device Detected"     80 … 104  (h 24)           114.5 … 156.5  (h 42)
 * unknown-board button  296 … 296 (h 0)            296 … 296      (h 0)   squeezed away
 * Status row (detected) 264 … 264 (h 0)            —
 * handshake line        —                          208.5 … 250.5 (h 42)  fits
 * ```
 *
 * The same step in the 411x891dp phone frame [phoneWindow] builds — the width the runner's
 * `w411dp-h891dp-xhdpi` qualifier describes, which [withWindowHeightDp] cannot express because it pins
 * 640dp. Everything, including the action, is whole there at 2x type; unclipped bounds in dp:
 *
 * ```
 * frame                 -28 … 863, width 411
 * "Device Detection"    -12 … 33        (h 45)
 * subtitle              33 … 70.5       (h 37.5)
 * "Detection Failed"    110.5 … 152.5   (h 42)
 * "Manual Selection"    313 … 355       (h 42)
 * manual button         529 … 620       (h 91 — the label wraps to two lines at this width)
 * "Device Detected"     110.5 … 152.5   (h 42)
 * "Select Board Type"   564.5 … 606.5   (h 42)
 * manual button (unkn.) 780.5 … 831     (h 50.5, 32dp of frame left)
 * handshake line        469 … 553       (h 84, wraps)
 * ```
 *
 * Narrower width means taller wrapped rows: the same buttons measured h 53.5 and the handshake line
 * h 42 in the 640dp frame. The action floors in the runner sit below the narrow frame's smallest
 * measured action height (50.5dp) and far above the 0-4dp a stranded row measures in the short frame.
 *
 * So the contract is split by window, exactly as the `DeviceDiscoveryStep` and `QrScannerScreen`
 * findings split theirs (`harness-wave2-device-discovery-step-fontscale-unreachable-action.md`,
 * `qr-scanner-permission-action-stranded-in-short-windows.md`): the large-type runner asserts the
 * whole step including its action, while the short-window runner asserts the part that genuinely
 * holds — every heading, and the detecting branch in full — and stops before the squeezed action
 * rather than asserting that a stranded button is unreachable, which would bless the bug. The
 * measurements above are the record that carries it to the extraction; the fix it should carry
 * (`verticalScroll` around the step's `Column`) is written up in
 * `device-detection-step-strands-its-action-in-short-windows.md`.
 *
 * Assertions are unclipped containment plus a height floor, not the shared `assertWithinWindow`
 * overlap test: a row squeezed to zero height sits "inside" any window by overlap, which is exactly
 * the failure mode here. `ComposeUiHarness.kt` is Phase-0-owned (§0.1), so the strict version lives
 * here, and its window reference is the frame node the runner asked for — the harness helper's frame,
 * whose private `HARNESS_WINDOW_TAG` is mirrored here because it is not exported, or [phoneWindow]'s.
 *
 * The runners live in `DeviceDetectionStepFontScaleTest` / `DeviceDetectionStepLandscapeTest` — one
 * class per file so CI's filename-based test-shard discovery selects them.
 */
abstract class DeviceDetectionStepReachabilityFixture {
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

    /** A failed handshake: error card plus the manual-selection card with the step's only action. */
    @Composable
    protected fun ErrorStep() {
        DeviceDetectionStep(
            isDetecting = false,
            detectedInfo = null,
            detectionError = DETECTION_ERROR,
            detectionMessage = "",
            onManualSelection = {},
        )
    }

    /** A device found on the port but not classifiable: warning, details, and the action. */
    @Composable
    protected fun UnknownBoardStep() {
        DeviceDetectionStep(
            isDetecting = false,
            detectedInfo = T_BEAM_SUPREME.copy(board = RNodeBoard.UNKNOWN),
            detectionError = null,
            detectionMessage = "",
            onManualSelection = {},
        )
    }

    /** The handshake running: spinner plus the current handshake line, centred in the step. */
    @Composable
    protected fun DetectingStep() {
        DeviceDetectionStep(
            isDetecting = true,
            detectedInfo = null,
            detectionError = null,
            detectionMessage = HANDSHAKE_MESSAGE,
            onManualSelection = {},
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

    /**
     * The node's full measured box, at its full measured size, wholly inside the harness window, and
     * at least [minHeightDp] tall.
     *
     * `getUnclippedBoundsInRoot` rather than the clipped `SemanticsNode.boundsInRoot`: clipped bounds
     * report a row that overflows as exactly the band it is visible in, so a button squeezed to 4dp
     * at the foot of a short window — measured here, see the class KDoc — would satisfy a containment
     * test on clipped bounds. The height floor is the other half: it is what turns "measured against
     * zero remaining height" into a failure rather than a pass, and the floors below all sit between
     * the 1x and 2x measurements quoted above, so a `WithFontScale` that ignored its argument trips
     * every one of them.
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
            "'$text' measures ${height}dp tall at $bounds; this content needs at least " +
                "${minHeightDp}dp to be readable and pressable at all",
            height >= minHeightDp,
        )
        assertTrue(
            "'$text' at $bounds is not wholly inside the ${frameLabel()} $frame — it is either " +
                "scrolled out of reach (nothing on this screen scrolls) or clipped by the window edge",
            bounds.left >= frame.left - CONTAINMENT_TOLERANCE_DP &&
                bounds.top >= frame.top - CONTAINMENT_TOLERANCE_DP &&
                bounds.right <= frame.right + CONTAINMENT_TOLERANCE_DP &&
                bounds.bottom <= frame.bottom + CONTAINMENT_TOLERANCE_DP,
        )
    }

    private fun frameLabel(): String {
        val frame = frameBounds()
        return "${(frame.right - frame.left).value}x${(frame.bottom - frame.top).value}dp window"
    }

    private fun frameBounds() = composeRule.onNodeWithTag(frameTag).getUnclippedBoundsInRoot()

    companion object {
        private const val DETECTION_ERROR = "No RNode device responded on /dev/ttyACM0"
        private const val HANDSHAKE_MESSAGE = "Opening /dev/ttyACM0 at 115200 baud"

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

        /** A device the handshake read completely; only its board matters to these layouts. */
        private val T_BEAM_SUPREME =
            RNodeDeviceInfo(
                platform = RNodePlatform.ESP32,
                mcu = RNodeMcu.ESP32,
                board = RNodeBoard.TBEAM_S,
                firmwareVersion = "1.8.5",
                isProvisioned = true,
                isConfigured = true,
                serialNumber = 1234,
                hardwareRevision = 1,
                product = 0x0D,
                model = 0xDB.toByte(),
            )
    }
}
