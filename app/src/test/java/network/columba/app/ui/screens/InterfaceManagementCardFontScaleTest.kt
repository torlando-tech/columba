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
 * Row-level reachability, large-font variant, for the rows of `InterfaceManagementScreen.kt`
 * (issue 079): each card carries a name, a type label, a target line and an optional
 * network-restriction chip, so 2x font roughly doubles card height and pushes the enable switch —
 * the row's only primary action — toward the fold of an 800dp frame.
 *
 * `@GraphicsMode(NATIVE)` gives real text measurement; Robolectric's legacy renderer stubs glyph
 * widths, so font scale would have no observable effect (plan §2.1 note 1).
 *
 * This is NOT the screen-level layer-C class: [InterfaceManagementScreen] resolves its import view
 * model with a body-level `hiltViewModel()`, which needs a seeded-`ViewModelStoreOwner` rig above
 * the screen — main's `SettingsScreenHarness` (PR #1432) proves it for the same shape (see
 * [InterfaceManagementCardReachabilityFixture] for the finding); the rig is not built here yet, so
 * the screen-level layer stays open (issue 079).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InterfaceManagementCardFontScaleTest : InterfaceManagementCardReachabilityFixture() {
    @Test
    fun largeFont_keepsInterfaceCardSwitchReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
                        InterfaceCardList()
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertRowsReachable()
    }
}
