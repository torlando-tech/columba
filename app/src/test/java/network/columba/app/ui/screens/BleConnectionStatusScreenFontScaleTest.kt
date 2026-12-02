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
 * Layer C, font-scale variant for [BleConnectionStatusScreen] (issue 068): at 2x
 * font in a phone-sized window the two pinned top-bar actions and — after one
 * scroll — the disconnect action of the last connection card must all sit inside
 * the harness window. `@GraphicsMode(NATIVE)` gives real text measurement — the
 * legacy renderer stubs glyph widths, so font scale would have no observable
 * effect (see `ComposeUiHarnessSelfTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BleConnectionStatusScreenFontScaleTest : BleConnectionStatusScreenReachabilityFixture() {
    @Test
    fun largeFont_keepsConnectionStatusReachable() {
        val viewModel = stackedStateViewModel()
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
                        BleConnectionStatusScreen(
                            onBackClick = {},
                            viewModel = viewModel,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertReachability()
    }
}
