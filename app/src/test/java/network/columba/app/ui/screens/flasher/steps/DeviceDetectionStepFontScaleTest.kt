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
 * In a modern-phone window the whole step — headings, cards, and the `Continue with Manual Selection`
 * button — must stay inside the window with its real measured size, and the height floors below are
 * placed between the 1x and 2x measurements recorded in
 * [DeviceDetectionStepReachabilityFixture], so they also prove the type scale really was applied.
 * `@GraphicsMode(NATIVE)` gives real text measurement; the legacy renderer stubs glyph widths, so
 * font scale would have no observable effect.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeviceDetectionStepFontScaleTest : DeviceDetectionStepReachabilityFixture() {
    @Test
    fun largeFont_keepsTheFailureBranchAndItsActionWhole() {
        renderInWindow(PHONE_WINDOW_DP, 2f) { ErrorStep() }
        assertWholeInWindow(TITLE, 32f)
        assertWholeInWindow(SUBTITLE, 30f)
        assertWholeInWindow("Detection Failed", 40f)
        assertWholeInWindow("Manual Selection", 40f)
        assertWholeInWindow(MANUAL_BUTTON, 50f)
    }

    @Test
    fun largeFont_keepsTheUnknownBoardBranchAndItsActionWhole() {
        renderInWindow(PHONE_WINDOW_DP, 2f) { UnknownBoardStep() }
        assertWholeInWindow(TITLE, 32f)
        assertWholeInWindow(SUBTITLE, 30f)
        assertWholeInWindow("Device Detected", 40f)
        assertWholeInWindow("Select Board Type", 40f)
        assertWholeInWindow(MANUAL_BUTTON, 50f)
    }

    @Test
    fun largeFont_keepsTheHandshakeLineWhole() {
        renderInWindow(PHONE_WINDOW_DP, 2f) { DetectingStep() }
        assertWholeInWindow(HANDSHAKE_MESSAGE, 30f)
    }

    companion object {
        private const val PHONE_WINDOW_DP = 891
    }
}
