package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import network.columba.app.test.withWindowHeightDp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, short-landscape variant for [BleConnectionStatusScreen] (issue 068):
 * at 640x320 the pinned top-bar actions stay in the harness window and the
 * disconnect action of the last connection card must be scrollable into it.
 * Device shape is pinned via the `@Config` qualifier per the harness helper's
 * Robolectric caveat.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
class BleConnectionStatusScreenLandscapeTest : BleConnectionStatusScreenReachabilityFixture() {
    @Test
    fun shortLandscape_keepsConnectionStatusReachable() {
        val viewModel = stackedStateViewModel()
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
                    BleConnectionStatusScreen(
                        onBackClick = {},
                        viewModel = viewModel,
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertReachability()
    }
}
