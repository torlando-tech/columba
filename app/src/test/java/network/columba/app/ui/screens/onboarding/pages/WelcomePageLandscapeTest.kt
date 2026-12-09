package network.columba.app.ui.screens.onboarding.pages

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [WelcomePage] (issue 057): in a
 * 640x320 window the page scrolls; after one scroll the Restore link (last
 * content row) must sit inside the harness window, and the title above must be
 * reachable by scrolling back. The short-screen *device* shape is pinned with
 * the class-level qualifier per `ComposeUiHarness.withWindowHeightDp`'s
 * Robolectric caveat. `@GraphicsMode(NATIVE)` gives real text measurement —
 * the legacy renderer stubs glyph widths, so wrapped text would occupy the
 * wrong space.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h320dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WelcomePageLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun shortLandscape_keepsPrimaryActionReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
                    WelcomePage(
                        onGetStarted = {},
                        onRestoreFromBackup = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val restore = composeRule.onNodeWithText("Restore from backup")
        restore.performScrollTo()
        assertWithinWindow(restore)

        val getStarted = composeRule.onNodeWithText("Get Started")
        getStarted.performScrollTo()
        assertWithinWindow(getStarted)

        val title = composeRule.onNodeWithText("Welcome to Columba")
        title.performScrollTo()
        assertWithinWindow(title)
    }
}
