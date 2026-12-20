package network.columba.app.ui.screens.rnode

import android.app.Application
import androidx.compose.material3.MaterialTheme
import network.columba.app.test.withWindowHeightDp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, short-landscape variant for [RNodeWizardScreen] (issue 061):
 * Scaffold pins the bottom bar, so unlike the incoming-call screens the wizard
 * action should stay reachable even at 320 dp height — the strict assertions
 * below encode exactly that expectation; if a production change ever lets step
 * content crowd the bar out, this test goes red instead of hiding it.
 * Device shape is pinned via the `@Config` qualifier per the harness helper's
 * Robolectric caveat.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
class RNodeWizardScreenLandscapeTest : RNodeWizardScreenReachabilityFixture() {
    @Test
    fun shortLandscape_keepsWizardActionsOnScreen() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
                    RNodeWizardScreen(
                        onNavigateBack = {},
                        onComplete = {},
                        actions = discoveryViewModel(),
                        state = lastRenderedState,
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertWizardActionsReachable("Select RNode Device")
    }
}
