package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import network.columba.app.test.withWindowHeightDp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, short-landscape variant for [AnnounceFilterScreen] (issue 046):
 * at 640x320 the pinned navigation action and first toggle stay in the
 * harness window, and the last content row must be scrollable into it. Device
 * shape is pinned via the `@Config` qualifier per the harness helper's
 * Robolectric caveat.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
class AnnounceFilterScreenLandscapeTest : AnnounceFilterScreenReachabilityFixture() {
    @Test
    fun shortLandscape_keepsFilterScreenReachable() {
        val viewModel = pinnedStateViewModel()
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
                    AnnounceFilterScreen(
                        viewModel = viewModel,
                        onNavigateBack = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertRowsReachable()
    }
}
