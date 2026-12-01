package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import network.columba.app.test.WithFontScale
import network.columba.app.test.withWindowHeightDp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, font-scale variant for [IncomingCallActivityScreen] (issue 048): at
 * 2x font in a phone-sized window both call actions must stay
 * window-intersecting and displayed. The caption labels are deliberately not
 * asserted: at 2x they are clipped by the fixed bottom padding while the
 * production layout defect stands (see `findings/incoming-call-screen.md`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IncomingCallActivityScreenFontScaleTest : IncomingCallActivityScreenReachabilityFixture() {
    @Test
    fun largeFont_keepsCallActionsOnScreen() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
                        IncomingCallActivityRinging()
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertActionsReachable("Alice", strictButtons = true)
    }
}
