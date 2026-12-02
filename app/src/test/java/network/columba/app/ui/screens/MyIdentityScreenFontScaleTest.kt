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
 * Layer C, font-scale variant for [MyIdentityScreen] (issue 086): at 2x font in a phone-sized
 * window the back arrow must stay inside the harness window, and `View QR Code` plus the last
 * row's advanced-section toggle must become window-intersecting after scrolling to them.
 * `@GraphicsMode(NATIVE)` gives real text measurement — the legacy renderer stubs glyph widths,
 * so font scale would have no observable effect.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MyIdentityScreenFontScaleTest : MyIdentityScreenReachabilityFixture() {
    @Test
    fun largeFont_keepsIdentityActionsReachable() {
        val (settingsViewModel, debugViewModel) = viewModelPair()
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
                        MyIdentityScreen(
                            onNavigateBack = {},
                            settingsViewModel = settingsViewModel,
                            debugViewModel = debugViewModel,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertReachability()
    }
}
