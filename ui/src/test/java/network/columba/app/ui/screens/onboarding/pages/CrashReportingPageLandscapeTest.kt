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
import network.columba.app.test.assertWithinWindow
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C (harness plan §1/§4.6) for [CrashReportingPage] in a short landscape window:
 * with the device reporting a `w640dp-h320dp` screen (the qualifier pins the *device*
 * shape per plan §2.1) the page's copy is taller than the frame, so the contract here is
 * that everything a user needs stays *reachable* inside it: the title without scrolling,
 * the consent switch and its helper line (the promise that the choice is reversible in
 * Settings), and — after scrolling the page — both navigation actions, the only way out
 * of onboarding.
 *
 * The buttons genuinely sit below the fold at rest in this shape (the recorded tree puts
 * them at t=420..476 of a window ending at 320, with `ScrollAxisRange(maxValue = 180)`),
 * which is fine for a scrollable page; what must not happen is them becoming
 * unreachable, and that is what the scroll steps below pin.
 *
 * `@GraphicsMode(NATIVE)` per plan §2.1 for real text measurement.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h320dp")
class CrashReportingPageLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun shortLandscape_everyActionAndConsentRowStaysReachable() {
        composeRule.setContent {
            MaterialTheme {
                CrashReportingPage(
                    crashReportingEnabled = false,
                    onCrashReportingToggle = {},
                    onBack = {},
                    onContinue = {},
                )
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
