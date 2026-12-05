package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import network.columba.app.test.withWindowHeightDp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [ThreadSheet] (issue 097): a phone turned sideways
 * leaves ~320dp for header + search + list + snackbar + two pinned footers, so the row list
 * is squeezed to a sliver and only the weighted list may give way. Device shape is pinned via
 * the `@Config` qualifier per the harness helper's Robolectric caveat; `@GraphicsMode(NATIVE)`
 * makes the row heights real, which is what decides whether the footers fit.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThreadSheetLandscapeTest : ThreadSheetReachabilityFixture() {
    @Test
    fun shortLandscape_keepsThreadSheetReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
                    ReachableThreadSheet()
                }
            }
        }
        composeRule.waitForIdle()

        assertSheetReachable()
    }
}
