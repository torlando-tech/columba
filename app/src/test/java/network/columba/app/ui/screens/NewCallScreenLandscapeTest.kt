package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import network.columba.app.test.withWindowHeightDp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, short-landscape variant for [NewCallScreen] (issue 088): in a 640x320dp window the back
 * action stays put, the recent-destination column overflows the window, and both mode buttons —
 * including the last content row — stay scroll-reachable inside it.
 *
 * The device shape is pinned with the `@Config` qualifier per the harness helper's Robolectric
 * caveat; `withWindowHeightDp` supplies the per-test frame that `assertWithinWindow` measures
 * against.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
class NewCallScreenLandscapeTest : NewCallScreenReachabilityFixture() {
    @Test
    fun shortLandscape_keepsModeSelectionReachable() {
        val viewModel = stackedRecentsViewModel()
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(WINDOW_HEIGHT_DP) {
                    NewCallScreen(
                        onBackClick = {},
                        onModeSelected = {},
                        onRecentSelected = {},
                        viewModel = viewModel,
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertReachability()
    }

    private companion object {
        const val WINDOW_HEIGHT_DP = 320
    }
}
