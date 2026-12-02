package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, short-landscape variant for [MyIdentityScreen] (issue 086): in a 640x320dp window the
 * vertical budget roughly halves, so the back arrow must stay inside the window and `View QR
 * Code` plus the last row's advanced-section toggle must still become reachable with one scroll.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w640dp-h320dp", application = Application::class)
class MyIdentityScreenLandscapeTest : MyIdentityScreenReachabilityFixture() {
    @Test
    fun shortLandscape_keepsIdentityActionsReachable() {
        val (settingsViewModel, debugViewModel) = viewModelPair()
        composeRule.setContent {
            MaterialTheme {
                MyIdentityScreen(
                    onNavigateBack = {},
                    settingsViewModel = settingsViewModel,
                    debugViewModel = debugViewModel,
                )
            }
        }
        composeRule.waitForIdle()
        assertReachability()
    }
}
