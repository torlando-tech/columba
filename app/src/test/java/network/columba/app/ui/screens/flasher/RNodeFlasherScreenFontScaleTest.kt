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
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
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
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): reachability at font scale 2.
 *
 * The wizard's only user action is the bottom-bar Continue button, and the top bar's back
 * affordance is the only escape from a middle step; both are `sp`-sized and live at the ends of a
 * `Scaffold`. `WithFontScale(2f)` applies Android's non-linear font-scale curve (~1.7x, see
 * `ComposeUiHarness`'s note on [WithFontScale]); the step indicator and `TopAppBar` grow with it.
 * Nothing in [RNodeFlasherScreenTest] renders the wizard under an enlarged font, so a padding or
 * arrangement change that strands the Continue action or the back button off-screen is invisible to
 * the suite. Here it is a build-failing assertion.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class RNodeFlasherScreenFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val composeTestRule get() = composeRule

    @Test
    fun fontScale2_continueActionStaysWithinWindow() {
        renderAtLargeFont()

        assertWithinWindow(composeTestRule.onNodeWithText("Continue"))
    }

    @Test
    fun fontScale2_backAffordanceStaysWithinWindow() {
        renderAtLargeFont()

        assertWithinWindow(composeTestRule.onNodeWithContentDescription("Back"))
    }

    private fun renderAtLargeFont() {
        val viewModel = mockk<FlasherViewModel>()
        every { viewModel.state } returns MutableStateFlow(FlasherUiState(currentStep = FlasherStep.DEVICE_SELECTION))
        every { viewModel.canProceedFromDeviceSelection() } returns true
        composeTestRule.setContent {
            WithFontScale(FONT_SCALE) {
                RNodeFlasherScreen(onNavigateBack = {}, onComplete = {}, viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()
    }

    private companion object {
        const val FONT_SCALE = 2f
    }
}
