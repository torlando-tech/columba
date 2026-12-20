package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import network.columba.app.ui.R
import network.columba.app.test.WithFontScale
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.screens.WelcomeScreenFixtures.namedForm
import network.columba.app.ui.screens.WelcomeScreenFixtures.resText
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C (font scale 2) of the UI extraction harness for [WelcomeScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 103).
 *
 * The form is text-dominated — headline title, a two-line subtitle, a card heading plus explanation
 * and four text controls — so 2x font (≈1.7x effective per plan §2.1(2)) grows it well past a phone
 * frame while the 56dp button keeps its size, and nothing on this screen is pinned against scrolling
 * to compensate. `@GraphicsMode(NATIVE)` is what makes the growth observable at all: Robolectric's
 * legacy renderer stubs glyph widths, so text would stay 1x and the window would never overflow.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WelcomeScreenFontScaleTest : WelcomeScreenReachabilityFixture() {

    /** Measured in this window by the tail-bound probe (issue 146): 40.0dp below the footer. */
    override val maxTailBelowLastRowDp = 40.dp + 8.dp

    @Test
    fun largeFont_keepsTitleVisibleAndEveryWelcomeExitReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(WINDOW_HEIGHT_DP) {
                    WithFontScale(2f) {
                        WelcomeScreen(
                            state = namedForm,
                            onImportData = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertBrandingVisibleUnscrolled()
        assertBodyOverflowsThisWindow()
        assertExitReachable(resText(R.string.welcome_continue))
        assertExitReachable(resText(R.string.welcome_display_name))
        assertExitReachable(resText(R.string.welcome_skip))
        assertExitReachable(resText(R.string.welcome_restore_backup))
        assertLastRowReachable(resText(R.string.welcome_change_later))

        // Reaching the bottom of the form must not have broken any exit: the primary action is still
        // enabled after all that scrolling.
        composeRule.onNodeWithText(resText(R.string.welcome_continue), substring = false).assertIsEnabled()
    }

    private companion object {
        /** Short enough that the branding, card, three exits and footer cannot all fit at once. */
        const val WINDOW_HEIGHT_DP = 600
    }
}
