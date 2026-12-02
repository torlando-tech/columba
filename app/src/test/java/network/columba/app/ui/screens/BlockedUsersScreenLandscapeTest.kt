package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import network.columba.app.test.withWindowHeightDp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, short-landscape variant for [BlockedUsersScreen] (issue 069): a phone turned
 * sideways leaves ~320dp for the top bar plus the blocked-peer list, so a card that grows
 * past that height leaves its Unblock action unreachable with no scroll that helps. Device
 * shape is pinned via the `@Config` qualifier per the harness helper's Robolectric caveat;
 * the frame the assertions measure against is the same size, established by the helper.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
class BlockedUsersScreenLandscapeTest : BlockedUsersScreenReachabilityFixture() {
    @Test
    fun shortLandscape_keepsBlockedUsersScreenReachable() {
        val viewModel = pinnedPeersViewModel()
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
                    BlockedUsersScreen(
                        onBackClick = {},
                        viewModel = viewModel,
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertActionsReachable()
    }
}
