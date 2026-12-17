package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import network.columba.app.ui.R
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.screens.WelcomeScreenFixtures.namedForm
import network.columba.app.ui.screens.WelcomeScreenFixtures.resText
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C (short landscape) of the UI extraction harness for [WelcomeScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 103).
 *
 * A 640x320dp window leaves the scrolling body barely more than the height of the name card, so the
 * three exits and the footer start out below the fold — the shape in which a missing
 * `verticalScroll`, or a button pushed past the end by an arrangement change, means the user cannot
 * finish onboarding at all. `@Config(qualifiers = "w640dp-h320dp")` makes the device report that
 * short screen and `withWindowHeightDp` pins the frame `assertWithinWindow` measures against, per
 * plan §2.1(3): either alone would let a layout that only survives a tall viewport pass.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w640dp-h320dp", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WelcomeScreenLandscapeTest : WelcomeScreenReachabilityFixture() {

    /** Measured in this window by the tail-bound probe (issue 146): 40.0dp below the footer. */
    override val maxTailBelowLastRowDp = 40.dp + 8.dp

    @Test
    fun shortLandscape_keepsTitleVisibleAndEveryWelcomeExitReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(SHORT_WINDOW_DP) {
                    WelcomeScreen(
                        state = namedForm,
                        onImportData = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertBrandingVisibleUnscrolled()
        assertBodyOverflowsThisWindow()
        assertExitReachable(resText(R.string.welcome_continue))
        assertExitReachable(resText(R.string.welcome_skip))
        assertExitReachable(resText(R.string.welcome_restore_backup))
        assertLastRowReachable(resText(R.string.welcome_change_later))

        // Reaching the bottom of the form must not have cost an exit: restore stays operable.
        composeRule
            .onNodeWithText(resText(R.string.welcome_restore_backup), substring = false)
            .assertIsEnabled()
    }

    private companion object {
        /** Matches the `h320dp` of the qualifier, so frame and device report one window. */
        const val SHORT_WINDOW_DP = 320
    }
}
