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
 * Layer C, short-landscape variant for [IdentityPage] (issue 055): in a
 * 640x320 window the page scrolls; after one scroll the Continue button (last
 * content row) must sit inside the harness window, and the display-name field
 * above it must be reachable by scrolling back. The short-screen *device*
 * shape is pinned with the class-level qualifier per
 * `ComposeUiHarness.withWindowHeightDp`'s Robolectric caveat.
 * `@GraphicsMode(NATIVE)` gives real text measurement — the legacy renderer
 * stubs glyph widths, so wrapped text would occupy the wrong space.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h320dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IdentityPageLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun shortLandscape_keepsNavigationReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
                    IdentityPage(
                        displayName = "Alice",
                        onDisplayNameChange = {},
                        onBack = {},
                        onContinue = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val continueButton = composeRule.onNodeWithText("Continue")
        continueButton.performScrollTo()
        assertWithinWindow(continueButton)

        val helper =
            composeRule.onNodeWithText(
                "You can change this anytime, or create multiple identities for different contexts.",
            )
        helper.performScrollTo()
        assertWithinWindow(helper)
    }
}
