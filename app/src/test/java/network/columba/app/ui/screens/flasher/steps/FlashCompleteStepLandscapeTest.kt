package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.dp
import network.columba.app.test.withWindowHeightDp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, short-landscape variant for [FlashCompleteStep] (issue 111): sideways a phone leaves
 * ~320dp for a failure screen whose body is already taller than that, so the only thing standing
 * between the user and "Done" is the scroll they must discover. Device shape is pinned via the
 * `@Config` qualifier per the harness helper's Robolectric caveat; the frame the assertions
 * measure against is the same size.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
class FlashCompleteStepLandscapeTest : FlashCompleteStepReachabilityFixture() {
    /** Sized from the probe run of this class, plus 8dp of slack; see the fixture's `maxTailBelowActionsDp`. */
    override val maxTailBelowActionsDp = 0.dp

    @Test
    fun shortLandscape_keepsFailureActionsReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
                    FailureStep()
                }
            }
        }
        composeRule.waitForIdle()
        assertActionsReachable()
    }
}
