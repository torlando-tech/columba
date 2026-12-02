package network.columba.app.ui.screens.flasher

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.FlasherStep
import network.columba.app.viewmodel.FlasherUiState
import network.columba.app.viewmodel.FlasherViewModel
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C of the UI extraction harness for [RNodeFlasherScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): reachability in a short landscape window.
 *
 * A phone turned sideways leaves ~320dp for the `TopAppBar`, the step indicator, the body and the
 * bottom bar stacked together. The device shape is pinned with `@Config(qualifiers)` (a JUnit rule
 * cannot resize the activity window — see `ComposeUiHarness`'s note on [withWindowHeightDp]); the
 * frame the assertions measure against is the same size, established by the helper. Any change that
 * adds a row above the body or grows the bar until Continue or the back button leaves the window
 * fails here instead of on a manual checklist.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w640dp-h320dp", application = Application::class)
class RNodeFlasherScreenLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val composeTestRule get() = composeRule

    @Test
    fun shortLandscape_continueActionStaysWithinWindow() {
        renderInShortWindow()

        assertWithinWindow(composeTestRule.onNodeWithText("Continue"))
    }

    @Test
    fun shortLandscape_backAffordanceStaysWithinWindow() {
        renderInShortWindow()

        assertWithinWindow(composeTestRule.onNodeWithContentDescription("Back"))
    }

    private fun renderInShortWindow() {
        val viewModel = mockk<FlasherViewModel>()
        every { viewModel.state } returns MutableStateFlow(FlasherUiState(currentStep = FlasherStep.DEVICE_SELECTION))
        every { viewModel.canProceedFromDeviceSelection() } returns true
        composeTestRule.setContent {
            withWindowHeightDp(WINDOW_HEIGHT_DP) {
                RNodeFlasherScreen(onNavigateBack = {}, onComplete = {}, viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()
    }

    private companion object {
        const val WINDOW_HEIGHT_DP = 320
    }
}
