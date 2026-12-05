package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [DeviceDetectionStep] (issue 108): 2x type inflates every row of
 * the failure and unknown-board branches, whose action already sits at the foot of a stack of cards.
 * In a 411x891dp window — a Pixel-class phone's viewport, drawn by the shared
 * [network.columba.app.test.withPhoneWindow] and certified before any measurement — the whole step,
 * headings, cards and the `Continue with Manual Selection` button, must stay inside the window at its
 * real measured size.
 *
 * Each height floor below sits between the two measurements recorded in
 * [DeviceDetectionStepReachabilityFixture] for the same node in this 411dp frame (for the action:
 * 50.5dp tall at 2x in the unknown-board branch, 91dp where its label wraps, 0-4dp when stranded), so
 * the class also fails if [network.columba.app.test.WithFontScale] ever stops applying the scale rather
 * than only if the layout moves. `@GraphicsMode(NATIVE)` gives real text measurement; the legacy renderer
 * stubs glyph widths, so font scale would have no observable effect.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h947dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeviceDetectionStepFontScaleTest : DeviceDetectionStepReachabilityFixture() {
    @Test
    fun largeFont_keepsTheFailureBranchAndItsActionWhole() {
        renderInWindow(PHONE_WIDTH_DP, PHONE_WINDOW_DP, 2f) { ErrorStep() }
        assertWholeInWindow("Device Detection", 32f)
        assertWholeInWindow("Identifying your RNode device", 30f)
        assertWholeInWindow("Detection Failed", 40f)
        assertWholeInWindow("Manual Selection", 40f)
        assertWholeInWindow("Continue with Manual Selection", 45f)
    }

    @Test
    fun largeFont_keepsTheUnknownBoardBranchAndItsActionWhole() {
        renderInWindow(PHONE_WIDTH_DP, PHONE_WINDOW_DP, 2f) { UnknownBoardStep() }
        assertWholeInWindow("Device Detection", 32f)
        assertWholeInWindow("Identifying your RNode device", 30f)
        assertWholeInWindow("Device Detected", 40f)
        assertWholeInWindow("Select Board Type", 40f)
        assertWholeInWindow("Continue with Manual Selection", 45f)
    }

    @Test
    fun largeFont_keepsTheHandshakeLineWhole() {
        renderInWindow(PHONE_WIDTH_DP, PHONE_WINDOW_DP, 2f) { DetectingStep() }
        assertWholeInWindow("Opening /dev/ttyACM0 at 115200 baud", 30f)
    }

    companion object {
        private const val PHONE_WIDTH_DP = 411
        private const val PHONE_WINDOW_DP = 891
    }
}
