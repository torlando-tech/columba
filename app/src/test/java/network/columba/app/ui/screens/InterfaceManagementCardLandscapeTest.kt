package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import network.columba.app.test.withWindowHeightDp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Row-level reachability, short-landscape variant, for the rows of `InterfaceManagementScreen.kt`
 * (issue 079): sideways a phone leaves about 320dp for the whole list, so roughly three interface
 * cards fit at once and every row below them needs a scroll that actually lands the enable switch
 * inside the window. A card that grows — an added line, a taller chip — strands that control.
 *
 * The device shape is pinned with the `@Config` qualifier per the harness helper's Robolectric
 * caveat; the frame the assertions measure against is the same size.
 *
 * This is NOT the screen-level layer-C class: [InterfaceManagementScreen] resolves its import view
 * model with a body-level `hiltViewModel()`, which needs a seeded-`ViewModelStoreOwner` rig above
 * the screen — main's `SettingsScreenHarness` (PR #1432) proves it for the same shape (see
 * [InterfaceManagementCardReachabilityFixture] for the finding); the rig is not built here yet, so
 * the screen-level layer stays open (issue 079).
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
class InterfaceManagementCardLandscapeTest : InterfaceManagementCardReachabilityFixture() {
    @Test
    fun shortLandscape_keepsInterfaceCardSwitchReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
                    InterfaceCardList()
                }
            }
        }
        composeRule.waitForIdle()
        assertRowsReachable()
    }
}
