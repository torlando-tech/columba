package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import network.columba.app.test.WithFontScale
import network.columba.app.test.withWindowHeightDp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [SettingsScreen] (issue 094): at 2x font in a phone-height window
 * the top bar and the first card header stay inside the harness window, the settings column still
 * reports scrollable range, the About card can be scrolled into it, and the reserved bottom band stays
 * below it. `@GraphicsMode(NATIVE)` gives real text measurement — the legacy renderer stubs glyph
 * widths, so font scale would have no observable effect (see `ComposeUiHarnessSelfTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsScreenFontScaleTest : SettingsScreenReachabilityFixture() {
    @Test
    fun largeFont_keepsSettingsListReachable() {
        val harness = SettingsScreenHarness(composeRule)
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
                        harness.Screen()
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertReachability()
    }
}
