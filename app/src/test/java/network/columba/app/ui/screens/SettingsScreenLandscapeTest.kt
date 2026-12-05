package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import network.columba.app.test.withWindowHeightDp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, short-landscape variant for [SettingsScreen] (issue 094): at 640x320 the top bar and the
 * first card header stay inside the harness window, the settings column still publishes scrollable
 * range, the About card can be scrolled into it, and the reserved bottom band stays below it. Device
 * shape is pinned via the `@Config` qualifier per the harness helper's Robolectric caveat.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
class SettingsScreenLandscapeTest : SettingsScreenReachabilityFixture() {
    @Test
    fun shortLandscape_keepsSettingsListReachable() {
        val harness = SettingsScreenHarness(composeRule)
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
                    harness.Screen()
                }
            }
        }
        composeRule.waitForIdle()

        assertReachability()
    }
}
