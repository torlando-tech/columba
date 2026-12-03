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
 * whole inside the frame, and the detecting branch, which is short enough to centre itself, is
 * asserted in full at 2x type.
 *
 * It deliberately stops before the `Continue with Manual Selection` button. Measured in this window
 * on unmodified production (fixture KDoc has the table), that button is not "below a fold" — the
 * enclosing `Column` hands it zero remaining height, so it measures 4dp tall after a failed handshake
 * and 0dp in the unknown-board branch, at scale 1 as well as at 2x. Asserting that the only way out
 * of these branches is unreachable would pin the bug as expected behaviour, so the numbers go into
 * `.scratch/ui-extraction-harness/findings/device-detection-step-strands-its-action-in-short-windows.md`
 * instead, per the `DeviceDiscoveryStep` and `QrScannerScreen` precedent, and the extraction is
 * expected to arrive with a scroll container so this class can gain the assertion back.
 *
 * Device shape is pinned via the `@Config` qualifier per the harness helper's Robolectric caveat; the
 * frame the assertions measure against is the same size, checked in `renderInWindow`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeviceDetectionStepLandscapeTest : DeviceDetectionStepReachabilityFixture() {
    @Test
    fun shortLandscape_keepsTheFailureHeadingsWhole() {
        renderInWindow(SHORT_WINDOW_DP, 1f) { ErrorStep() }
        assertWholeInWindow(TITLE, 25f)
        assertWholeInWindow(SUBTITLE, 18f)
        assertWholeInWindow("Detection Failed", 22f)
        assertWholeInWindow("Manual Selection", 22f)
    }

    @Test
    fun shortLandscape_keepsTheUnknownBoardWarningWhole() {
        renderInWindow(SHORT_WINDOW_DP, 1f) { UnknownBoardStep() }
        assertWholeInWindow(TITLE, 25f)
        assertWholeInWindow(SUBTITLE, 18f)
        assertWholeInWindow("Device Detected", 22f)
    }

    @Test
    fun shortLandscape_keepsTheHandshakeLineWholeAtLargeType() {
        renderInWindow(SHORT_WINDOW_DP, 2f) { DetectingStep() }
        assertWholeInWindow(HANDSHAKE_MESSAGE, 30f)
    }

    companion object {
        private const val SHORT_WINDOW_DP = 320
    }
}
