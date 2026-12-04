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
 * This is NOT the screen-level layer-C class: [InterfaceManagementScreen] cannot be composed in a
 * Robolectric test because it calls `hiltViewModel()` for its import view model in the body. See
 * [InterfaceManagementCardReachabilityFixture] and the linked finding for what that leaves
 * uncovered.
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
