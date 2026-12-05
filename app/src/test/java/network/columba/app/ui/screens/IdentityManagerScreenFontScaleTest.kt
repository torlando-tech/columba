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
 * Layer C, font-scale variant for [IdentityManagerScreen] (issue 076): each card carries a name,
 * a full identity hash and a last-used line, so 2x font roughly doubles card height and pushes
 * the lower identities — and anything the layout thought was "above the bottom navigation" —
 * past the fold. `@GraphicsMode(NATIVE)` gives real text measurement; the legacy renderer stubs
 * glyph widths, so font scale would have no observable effect.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IdentityManagerScreenFontScaleTest : IdentityManagerScreenReachabilityFixture() {
    @Test
    fun largeFont_keepsIdentityManagerScreenReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
                        IdentityManagerScreen(
                            onNavigateBack = {},
                            viewModel = pinnedIdentitiesViewModel(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertActionsReachable()
    }
}
