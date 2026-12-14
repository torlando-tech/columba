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
 * Layer C (short landscape) of the UI extraction harness for [ThemeManagementScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 096).
 *
 * A 640x320dp window leaves the list about 256dp of its own height — three theme rows at most —
 * so four more sit behind the fold, and the floating create-theme button now claims a bigger share
 * of what is visible. `@Config(qualifiers = "w640dp-h320dp")` makes the device report that short
 * screen and `withWindowHeightDp` pins the frame `assertWithinWindow` measures against, per plan
 * §2.1(3): either alone would let a layout that only survives a tall viewport pass.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w640dp-h320dp", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemeManagementScreenLandscapeTest : ThemeManagementScreenReachabilityFixture() {
    @Test
    fun shortLandscape_keepsCreateActionAndLastThemeRowReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(SHORT_WINDOW_DP) {
                    ThemeManagementScreen(
                        onBackClick = {},
                        onCreateTheme = {},
                        onEditTheme = {},
                        onApplyTheme = {},
                        themes = themesForRender(),
                        onDeleteTheme = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertPrimaryActionsAndFirstRowReachable()
        assertListStartsBelowTopBar()
        assertListOverflowsThisWindow()
        assertLastRowAndItsActionReachable()
    }

    private companion object {
        /** Matches the `h320dp` of the qualifier, so frame and device report one window. */
        const val SHORT_WINDOW_DP = 320
    }
}
