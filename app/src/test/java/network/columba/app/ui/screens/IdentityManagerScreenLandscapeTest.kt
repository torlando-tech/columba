package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import network.columba.app.test.withWindowHeightDp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, short-landscape variant for [IdentityManagerScreen] (issue 076): sideways a phone
 * leaves ~320dp for the top bar plus the identity list, and the create-identity button is
 * anchored 88dp above the bottom navigation, so a layout change that moves it — or a card that
 * grows past the remaining height — strands the screen's primary action with no scroll that
 * helps. Device shape is pinned via the `@Config` qualifier per the harness helper's Robolectric
 * caveat; the frame the assertions measure against is the same size.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
class IdentityManagerScreenLandscapeTest : IdentityManagerScreenReachabilityFixture() {
    @Test
    fun shortLandscape_keepsIdentityManagerScreenReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
                    IdentityManagerScreen(
                        onNavigateBack = {},
                        viewModel = pinnedIdentitiesViewModel(),
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertActionsReachable()
    }
}
