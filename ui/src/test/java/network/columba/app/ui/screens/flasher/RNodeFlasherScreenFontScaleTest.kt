package network.columba.app.ui.screens.flasher

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.test.HARNESS_WINDOW_TAG
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertHarnessWindowFitsViewport
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withPhoneWindow
import network.columba.app.viewmodel.FlasherStep
import network.columba.app.viewmodel.FlasherUiState
import network.columba.app.ui.screens.flasher.FlasherActions
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.unit.dp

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
 * the suite. Here it is a build-failing assertion — with the window pinned to a phone's 411x891dp,
 * the 2x font actually has room to inflate the Scaffold.
 *
 * The window is a frame, not a resized display: `@Config(qualifiers)` pins the device shape (the
 * `h947dp` qualifier leaves the viewport taller than the 891dp window — Robolectric's fake system
 * bars take ~56dp off a `h…dp` qualifier) and [assertHarnessWindowFitsViewport] certifies the frame
 * before any content assertion. The assertions are full-containment, not overlap: a control
 * half-clipped at the bottom edge is unreachable to a thumb.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h947dp-xhdpi", application = Application::class)
class RNodeFlasherScreenFontScaleTest {
    private var lastRenderedState = FlasherUiState()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val composeTestRule get() = composeRule

    @Test
    fun fontScale2_continueActionStaysWithinWindow() {
        renderAtLargeFont()

        assertWhollyInWindow(composeTestRule.onNodeWithText("Continue"), "the Continue action")
    }

    @Test
    fun fontScale2_backAffordanceStaysWithinWindow() {
        renderAtLargeFont()

        assertWhollyInWindow(
            composeTestRule.onNodeWithContentDescription("Back"),
            "the back affordance",
        )
    }

    private fun renderAtLargeFont() {
        val viewModel = mockk<FlasherActions>()
        lastRenderedState = FlasherUiState(currentStep = FlasherStep.DEVICE_SELECTION)
        every { viewModel.canProceedFromDeviceSelection() } returns true
        composeTestRule.setContent {
            withPhoneWindow(WINDOW_WIDTH_DP, WINDOW_HEIGHT_DP) {
                WithFontScale(FONT_SCALE) {
                    RNodeFlasherScreen(onNavigateBack = {}, onComplete = {}, state = lastRenderedState, actions = viewModel)
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.assertHarnessWindowFitsViewport(WINDOW_WIDTH_DP, WINDOW_HEIGHT_DP)
    }

    /** A node's whole measured box inside the harness window, plus the shared overlap/lineage check. */
    private fun assertWhollyInWindow(
        node: SemanticsNodeInteraction,
        what: String,
    ) {
        assertWithinWindow(node)
        val bounds = node.getUnclippedBoundsInRoot()
        val frame = composeTestRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()
        assertTrue(
            "$what at $bounds is not wholly inside the harness window $frame — the control is " +
                "partly outside the window a user has, which the overlap check alone would pass",
            bounds.left >= frame.left - CONTAINMENT_TOLERANCE_DP &&
                bounds.top >= frame.top - CONTAINMENT_TOLERANCE_DP &&
                bounds.right <= frame.right + CONTAINMENT_TOLERANCE_DP &&
                bounds.bottom <= frame.bottom + CONTAINMENT_TOLERANCE_DP,
        )
    }

    private companion object {
        const val WINDOW_WIDTH_DP = 411
        const val WINDOW_HEIGHT_DP = 891
        const val FONT_SCALE = 2f

        /** Slack for the px→dp rounding of two independently computed edges. */
        val CONTAINMENT_TOLERANCE_DP = 0.5.dp
    }
}
