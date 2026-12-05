package network.columba.app.ui.screens

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [VoiceCallScreen] (issue 100): `MainActivity` hosts this
 * screen without an orientation lock, so a phone turned sideways leaves ~320 dp for the status
 * line, the control row and End call. Device shape is pinned through the `@Config` qualifier per
 * the harness helper's Robolectric caveat; the frame the assertions measure against is the same
 * size, established by `withWindowHeightDp` inside the fixture.
 *
 * The fixture publishes the real [LocalWindowSize] for this frame, so the screen's short-window
 * branch runs — the decorative avatar and the PTT center block drop, the top block absorbs the
 * space the controls leave, and the controls pin to the bottom edge at their natural height. The
 * strict contract holds there: the call is named, the timer is on screen, and all five actions
 * sit wholly inside the window at their full measured size — see
 * `.scratch/ui-extraction-harness/findings/voice-call-screen.md`, and
 * `VoiceCallScreenFontScaleTest` for the same geometry asserted strictly at 2x font.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceCallScreenLandscapeTest : VoiceCallScreenReachabilityFixture() {
    @Test
    fun shortLandscape_keepsEveryCallActionReachable() {
        renderActiveCall(windowHeightDp = 320)

        assertActionsReachable()
    }
}
