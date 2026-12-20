package network.columba.app.ui.screens.onboarding.pages

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C (harness plan §1/§4.6) for [CrashReportingPage]: at the accessibility
 * font-scale condition (`WithFontScale(2f)` — an effective ~1.7x through Android's
 * non-linear font-scale table) the consent screen must stay operable. The title has to
 * be readable without any scrolling; the consent switch and the helper line beside it —
 * the promise that opting in is reversible — have to be scrollable into the window; and
 * both navigation actions, the only way forward or back, have to land inside the user's
 * window once the page is scrolled to them. A consent screen whose accept button ends up
 * permanently off-frame at large type is exactly what this class turns into a build failure.
 *
 * `@GraphicsMode(NATIVE)` per plan §2.1: text measurement, and therefore what
 * overflows, is unobservable under Robolectric's legacy text stubs.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CrashReportingPageFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun fontScale2_everyActionAndConsentRowStaysReachable() {
        composeRule.setContent {
            WithFontScale(2f) {
                MaterialTheme {
                    CrashReportingPage(
                        crashReportingEnabled = false,
                        onCrashReportingToggle = {},
                        onBack = {},
                        onContinue = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(TITLE).assertIsDisplayed()

        val page = composeRule.onNode(hasScrollAction())
        page.performScrollToNode(isToggleable())
        assertWithinWindow(composeRule.onAllNodes(isToggleable()).onFirst()).assertIsDisplayed()
        composeRule.onNodeWithText(TOGGLE_HELPER).assertIsDisplayed()

        page.performScrollToNode(hasText(CONTINUE))
        assertWithinWindow(composeRule.onNodeWithText(BACK)).assertIsDisplayed()
        assertWithinWindow(composeRule.onNodeWithText(CONTINUE)).assertIsDisplayed()
    }

    private companion object {
        const val TITLE = "Help Us Improve"

        const val BACK = "Back"

        const val CONTINUE = "Continue"

        const val TOGGLE_HELPER = "You can change this anytime in Settings → Advanced"
    }
}
