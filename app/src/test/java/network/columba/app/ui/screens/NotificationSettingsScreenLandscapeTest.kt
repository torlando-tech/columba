package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import network.columba.app.test.withWindowHeightDp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, short-landscape variant for [NotificationSettingsScreen] (issue 091): at 640x320 the
 * pinned back action and the master switch stay inside the harness window, the preference column
 * still publishes scrollable range, and the last content row can be scrolled into it. Device shape is
 * pinned via the `@Config` qualifier per the harness helper's Robolectric caveat.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
class NotificationSettingsScreenLandscapeTest : NotificationSettingsScreenReachabilityFixture() {
    @Test
    fun shortLandscape_keepsNotificationPreferencesReachable() {
        val viewModel = allPreferencesOnViewModel()
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
                    NotificationSettingsScreen(
                        onNavigateBack = {},
                        viewModel = viewModel,
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertReachability()
    }
}
