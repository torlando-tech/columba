package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, short-landscape variant for [DiscoveredInterfacesScreen] (issue 075): in
 * a 640x320dp window the vertical budget roughly halves, so the pinned top-bar
 * actions must stay inside the window and the last card's `Add to Config` action
 * must still become reachable with one scroll.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w640dp-h320dp", application = Application::class)
class DiscoveredInterfacesScreenLandscapeTest : DiscoveredInterfacesScreenReachabilityFixture() {
    @Test
    fun shortLandscape_keepsDiscoveredInterfaceActionsReachable() {
        val viewModel = populatedViewModel()
        composeRule.setContent {
            MaterialTheme {
                DiscoveredInterfacesScreen(
                    onNavigateBack = {},
                    viewModel = viewModel,
                )
            }
        }
        composeRule.waitForIdle()
        assertReachability()
    }
}
