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
 * Layer C, font-scale variant for [BlockedUsersScreen] (issue 069): at 2x font in a
 * phone-sized window the pinned back action and the first card's Unblock must stay inside
 * the harness window, and the last blocked peer must still scroll into it. Nothing else in
 * the harness renders this screen under an enlarged font, so a taller card or a lost
 * clearance that strands the first Unblock below the fold would ship unnoticed.
 * `@GraphicsMode(NATIVE)` gives real text measurement — the legacy renderer stubs glyph
 * widths, so font scale would have no observable effect (see `ComposeUiHarnessSelfTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BlockedUsersScreenFontScaleTest : BlockedUsersScreenReachabilityFixture() {
    @Test
    fun largeFont_keepsBlockedUsersScreenReachable() {
        val viewModel = pinnedPeersViewModel()
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
                        BlockedUsersScreen(
                            onBackClick = {},
                            viewModel = viewModel,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertActionsReachable()
    }
}
