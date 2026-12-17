package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [DeviceDetectionStep] (issue 108): sideways a phone leaves a
 * 320dp-tall frame, and this step has no scroll container anywhere, so the class asserts exactly the
 * part of the contract that holds there — every heading keeps its real measured height and stays
 * whole inside the frame, and the detecting branch, short enough to centre itself, is asserted in
 * full at 2x type.
 *
 * It deliberately stops before the `Continue with Manual Selection` button. Measured in this window
 * on unmodified production (the table in [DeviceDetectionStepReachabilityFixture]), that button is
 * not sitting below a fold a user could scroll: the enclosing `Column` hands it zero remaining height,
 * so it measures 4dp tall after a failed handshake and 0dp in the unknown-board branch — at scale 1,
 * not only at large type. Asserting that the only way out of these branches is unreachable would pin
 * the bug as expected behaviour, so the measurements go to
 * `.scratch/ui-extraction-harness/findings/device-detection-step-strands-its-action-in-short-windows.md`
 * instead, following the `DeviceDiscoveryStep` and `QrScannerScreen` precedent, and the extraction is
 * expected to arrive with a scroll container so this class gains the assertion back.
 *
 * Device shape is pinned via the `@Config` qualifier per the harness helper's Robolectric caveat; the
 * frame the assertions measure against is the helper's 640x320dp window, and `renderInWindow` checks
 * both of those numbers before any content assertion runs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h368dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeviceDetectionStepLandscapeTest : DeviceDetectionStepReachabilityFixture() {
    @Test
    fun shortLandscape_keepsTheFailureHeadingsWhole() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, SHORT_WINDOW_DP, 1f) { ErrorStep() }
        assertWholeInWindow("Device Detection", 25f)
        assertWholeInWindow("Identifying your RNode device", 18f)
        assertWholeInWindow("Detection Failed", 22f)
        assertWholeInWindow("Manual Selection", 22f)
    }

    @Test
    fun shortLandscape_keepsTheUnknownBoardWarningWhole() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, SHORT_WINDOW_DP, 1f) { UnknownBoardStep() }
        assertWholeInWindow("Device Detection", 25f)
        assertWholeInWindow("Identifying your RNode device", 18f)
        assertWholeInWindow("Device Detected", 22f)
    }

    @Test
    fun shortLandscape_keepsTheHandshakeLineWholeAtLargeType() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, SHORT_WINDOW_DP, 2f) { DetectingStep() }
        assertWholeInWindow("Opening /dev/ttyACM0 at 115200 baud", 30f)
    }

    companion object {
        private const val SHORT_WINDOW_WIDTH_DP = 640
        private const val SHORT_WINDOW_DP = 320
    }
}
