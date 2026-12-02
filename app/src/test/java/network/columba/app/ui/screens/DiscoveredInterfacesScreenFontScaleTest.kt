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
 * Layer C, font-scale variant for [DiscoveredInterfacesScreen] (issue 075): at 2x
 * font in a phone-sized window the two pinned top-bar actions and — after one
 * scroll — the `Add to Config` action of the last interface card must all sit
 * inside the harness window. `@GraphicsMode(NATIVE)` gives real text measurement —
 * the legacy renderer stubs glyph widths, so font scale would have no observable
 * effect (see `ComposeUiHarnessSelfTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DiscoveredInterfacesScreenFontScaleTest : DiscoveredInterfacesScreenReachabilityFixture() {
    @Test
    fun largeFont_keepsDiscoveredInterfaceActionsReachable() {
        val viewModel = populatedViewModel()
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
                        DiscoveredInterfacesScreen(
                            onNavigateBack = {},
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
