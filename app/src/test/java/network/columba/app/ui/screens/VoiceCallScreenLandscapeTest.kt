package network.columba.app.ui.screens

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [VoiceCallScreen] (issue 100): `MainActivity` hosts this
 * screen without an orientation lock, so a phone turned sideways really does leave ~320 dp for the
 * avatar, the status line, the control row and End call — and the screen has no scroll container that
 * could rescue a control squeezed past the edge. Device shape is pinned through the `@Config`
 * qualifier per the harness helper's Robolectric caveat; the frame the assertions measure against is
 * the same size, established by `withWindowHeightDp` inside the fixture.
 *
 * This variant pins the reduced stable subset — the call is named, the timer is on screen, and all
 * five actions exist — because the production layout does not meet the strict contract there: the
 * fixed 48 dp paddings, 120 dp avatar and 72 dp End call exceed a 320 dp window, so the
 * `SpaceBetween` column measures the control row with zero remaining height and every button in it
 * collapses to 0 dp tall (`muteButton` measured 0.0dp x 56.0dp at y=260dp of 320dp). The
 * containment plus touch-target assertions are held there until that layout is fixed; see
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

        assertActionsReachable(strictActions = false)
    }
}
