package network.columba.app.ui.screens

import android.app.Application
import network.columba.app.test.WithFontScale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [VoiceCallScreen] (issue 100): at 2x font in a phone-sized window
 * the call is still operable — mute, call mode, audio output, codec and End call each keep a full
 * press target inside the window, and the caption under End call (the deepest row) is not stranded
 * below the fold. Nothing else in the harness renders this screen with enlarged text, so a taller
 * status block that pushed the controls off a large-font phone would ship unnoticed.
 * `@GraphicsMode(NATIVE)` gives real text measurement: the legacy renderer stubs glyph widths, so
 * font scale would have no observable effect (see `ComposeUiHarnessSelfTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceCallScreenFontScaleTest : VoiceCallScreenReachabilityFixture() {
    @Test
    fun largeFont_keepsEveryCallActionReachable() {
        renderActiveCall(windowHeightDp = 800) { content -> WithFontScale(2f) { content() } }

        assertActionsReachable(strictActions = true)
    }
}
