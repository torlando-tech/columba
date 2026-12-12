package network.columba.app.ui.screens.onboarding

import android.app.Application
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import network.columba.app.test.OnboardingScreenTestFixtures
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
 * Layer C of the UI extraction harness for [OnboardingPagerScreen] in short landscape
 * (`w800dp-h400dp`), the other condition the release checklist names
 * (`.scratch/ui-extraction-harness/plan-harness.md` §6.6).
 *
 * First-run setup in a 400dp-tall landscape window is the worst case this flow sees: the status
 * inset, the top bar, the page and the page-indicator row all claim part of it, and the pager
 * cannot be swiped - so if the page's primary button ends up unreachable, the user cannot leave
 * the welcome page at all. The extraction replaces the screen's `Column`/`HorizontalPager`
 * arrangement, and no existing test renders it in landscape.
 *
 * `@GraphicsMode(NATIVE)` per plan §2.1: text measurement, and therefore what overflows a short
 * landscape window, is unobservable under Robolectric's legacy text stubs.
 *
 * Both flavor variants are rendered: the screen takes `crashReportingAvailable` as a plain
 * parameter, so this single-flavor module pins the welcome page with and without the
 * crash-reporting page in the flow.
 */
@OptIn(ExperimentalTestApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp", sdk = [34], application = Application::class)
class OnboardingPagerScreenLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun primaryActionsReachable_inShortLandscape() {
        bothVariants { crashReportingAvailable ->
            renderWelcomePage(crashReportingAvailable)

            assertWithinWindow(composeTestRule.onNodeWithText("Skip"))

            // Swiping is disabled, so the page's own CTA is the only way forward: it must be brought
            // to a position inside the window, not merely composed somewhere below it.
            val callToAction = composeTestRule.onNodeWithText("Get Started")
            callToAction.performScrollTo()
            assertWithinWindow(callToAction)
            callToAction.assertHeightIsAtLeast(MIN_ACTION_HEIGHT)
        }
    }

    private val crashReportingAvailableState = mutableStateOf(false)
    private var currentContent by mutableStateOf<@Composable () -> Unit>({})

    private fun bothVariants(body: (crashReportingAvailable: Boolean) -> Unit) {
        crashReportingAvailableState.value = false
        composeTestRule.setContent {
            key(crashReportingAvailableState.value) {
                currentContent()
            }
        }
        composeTestRule.waitForIdle()
        body(false)
        crashReportingAvailableState.value = true
        composeTestRule.waitForIdle()
        body(true)
    }

    private fun renderWelcomePage(crashReportingAvailable: Boolean) {
        val pages = onboardingPages(crashReportingAvailable)
        val fixture =
            OnboardingScreenTestFixtures(
                crashReportingAvailable = crashReportingAvailable,
                currentPage = pages.indexOf(OnboardingPage.WELCOME),
            )
        currentContent = {
            fixture.Render()
        }
        composeTestRule.waitForIdle()
        // Churn-by-default: the tree is measured after a recomposition.
        fixture.churn(composeTestRule)
    }

    private companion object {
        val MIN_ACTION_HEIGHT = 24.dp
    }
}
