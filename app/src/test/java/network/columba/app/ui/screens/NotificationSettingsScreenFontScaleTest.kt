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
 * Layer C, font-scale variant for [NotificationSettingsScreen] (issue 091): at 2x font in a
 * phone-sized window the pinned back action and the master switch stay inside the harness window, the
 * preference column still reports scrollable range, and the last content row can be scrolled into it.
 * `@GraphicsMode(NATIVE)` gives real text measurement — the legacy renderer stubs glyph widths, so
 * font scale would have no observable effect (see `ComposeUiHarnessSelfTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NotificationSettingsScreenFontScaleTest : NotificationSettingsScreenReachabilityFixture() {
    @Test
    fun largeFont_keepsNotificationPreferencesReachable() {
        val viewModel = allPreferencesOnViewModel()
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
                        NotificationSettingsScreen(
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
