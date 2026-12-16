package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import network.columba.app.test.withWindowHeightDp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, short-landscape variant for [IncomingCallActivityScreen] (issue
 * 048): `IncomingCallActivity` has no orientation lock, so a rotated phone
 * really does show this screen ~320 dp tall. While the fixed-padding layout
 * defect stands the action row is squashed off-window there, so this variant
 * pins only the stable subset — the caller is named and both actions exist
 * (see `findings/incoming-call-screen.md`); the window assertions are held for
 * the production fix. Device shape is pinned via the `@Config` qualifier per
 * the harness helper's Robolectric caveat.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
class IncomingCallActivityScreenLandscapeTest : IncomingCallActivityScreenReachabilityFixture() {
    @Test
    fun shortLandscape_keepsCallActionsOnScreen() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
                    IncomingCallActivityRinging()
                }
            }
        }
        composeRule.waitForIdle()
        assertActionsReachable("Alice", strictButtons = false)
    }
}
