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
 * Layer C, font-scale variant for [AnnounceFilterScreen] (issue 046): at 2x
 * font in a phone-sized window the navigation action, the first toggle, and —
 * after one scroll — the last content row must all sit inside the harness
 * window. `@GraphicsMode(NATIVE)` gives real text measurement — the legacy
 * renderer stubs glyph widths, so font scale would have no observable effect
 * (see `ComposeUiHarnessSelfTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AnnounceFilterScreenFontScaleTest : AnnounceFilterScreenReachabilityFixture() {
    @Test
    fun largeFont_keepsFilterScreenReachable() {
        val viewModel = pinnedStateViewModel()
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
                        AnnounceFilterScreen(
                            viewModel = viewModel,
                            onNavigateBack = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertRowsReachable()
    }
}
