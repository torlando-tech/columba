package network.columba.app.ui.screens.onboarding

import android.app.Application
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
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
 * Layer C of the UI extraction harness for [OnboardingPagerScreen]: the flow's controls must stay
 * reachable and non-zero-height at font scale 2
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, §6.6).
 *
 * The pager's page is the only scrollable thing in the window (`HorizontalPager` has
 * `userScrollEnabled = false`, so a page that does not fit has to scroll itself), and the first-run
 * welcome page is the tallest content in the app: title, three privacy bullets, the primary button
 * and a restore link. Nothing in `OnboardingPagerScreenTest` renders the flow under an enlarged
 * font, so a padding or arrangement change that strands "Get Started" - the only way past the
 * first page, since swiping is disabled - below a large-font fold is invisible to the suite. Font
 * scale 2 is the condition the manual release checklist names; here it is a build-failing
 * assertion.
 *
 * `WithFontScale(2f)` reproduces the framework's non-linear font-scale curve, i.e. the ~1.7x a
 * real device applies at `fontScale = 2` (see `ComposeUiHarness`'s note on [WithFontScale]).
 *
 * `@GraphicsMode(NATIVE)` per plan §2.1: under Robolectric's legacy text stubs enlarged type is
 * still measured as if it were normal size, so the overflow this class exists to catch would be
 * invisible.
 *
 * Both flavor variants are rendered: the screen takes `crashReportingAvailable` as a plain
 * parameter, so this single-flavor module pins the welcome page with and without the
 * crash-reporting page in the flow.
 */
@OptIn(ExperimentalTestApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OnboardingPagerScreenFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun primaryActionsReachable_atFontScale2() {
        bothVariants { crashReportingAvailable ->
            renderWelcomePage(crashReportingAvailable)

            // The top bar's escape hatch must not move, and the page's CTA must be reachable by
            // scrolling the page - swipe is disabled on this pager, so the button is the only way on.
            assertWithinWindow(composeTestRule.onNodeWithText("Skip"))

            val callToAction = composeTestRule.onNodeWithText("Get Started")
            callToAction.performScrollTo()
            callToAction.assertIsDisplayed()
            assertWithinWindow(callToAction)
            callToAction.assertHeightIsAtLeast(MIN_ACTION_HEIGHT)

            val restore = composeTestRule.onNodeWithText("Restore from backup")
            restore.performScrollTo()
            assertWithinWindow(restore)
            restore.assertHeightIsAtLeast(MIN_ACTION_HEIGHT)
        }
    }

    // ========== Helpers ==========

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
            WithFontScale(FONT_SCALE) {
                fixture.Render()
            }
        }
        composeTestRule.waitForIdle()
        // Churn-by-default: the tree is measured after a recomposition.
        fixture.churn(composeTestRule)
    }

    private companion object {
        const val FONT_SCALE = 2f

        val MIN_ACTION_HEIGHT = 24.dp
    }
}
