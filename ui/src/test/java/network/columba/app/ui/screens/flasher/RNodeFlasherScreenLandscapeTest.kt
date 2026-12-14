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
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): reachability in a short landscape window.
 *
 * A phone turned sideways leaves ~320dp for the `TopAppBar`, the step indicator, the body and the
 * bottom bar stacked together. The device shape is pinned with `@Config(qualifiers)`, with more height
 * than the 320dp window asks for: `requiredSize` draws the frame past a viewport that is too short for
 * it and Compose centres the excess, so [assertHarnessWindowFitsViewport] — which runs before any
 * content assertion — fails a frame that is not inside the screen the rule shows (Robolectric's fake
 * system bars take ~56dp off a `h…dp` qualifier). The assertions are full-containment, not overlap:
 * a control half-clipped at the bottom edge is unreachable to a thumb.
 *
 * Any change that adds a row above the body or grows the bar until the Continue action or the back
 * affordance leaves the window fails here instead of on a manual checklist.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w640dp-h400dp-xhdpi", application = Application::class)
class RNodeFlasherScreenLandscapeTest {
    private var lastRenderedState = FlasherUiState()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val composeTestRule get() = composeRule

    @Test
    fun shortLandscape_continueActionStaysWithinWindow() {
        renderInShortWindow()

        assertWhollyInWindow(composeTestRule.onNodeWithText("Continue"), "the Continue action")
    }

    @Test
    fun shortLandscape_backAffordanceStaysWithinWindow() {
        renderInShortWindow()

        assertWhollyInWindow(
            composeTestRule.onNodeWithContentDescription("Back"),
            "the back affordance",
        )
    }

    private fun renderInShortWindow() {
        val viewModel = mockk<FlasherActions>()
        lastRenderedState = FlasherUiState(currentStep = FlasherStep.DEVICE_SELECTION)
        every { viewModel.canProceedFromDeviceSelection() } returns true
        composeTestRule.setContent {
            withPhoneWindow(WINDOW_WIDTH_DP, WINDOW_HEIGHT_DP) {
                RNodeFlasherScreen(onNavigateBack = {}, onComplete = {}, state = lastRenderedState, actions = viewModel)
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
        const val WINDOW_WIDTH_DP = 640
        const val WINDOW_HEIGHT_DP = 320

        /** Slack for the px→dp rounding of two independently computed edges. */
        val CONTAINMENT_TOLERANCE_DP = 0.5.dp
    }
}
