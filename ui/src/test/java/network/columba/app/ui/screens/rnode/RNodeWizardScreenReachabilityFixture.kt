package network.columba.app.ui.screens.rnode

import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.viewmodel.RNodeWizardState
import network.columba.app.ui.screens.rnode.RNodeWizardActions
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [RNodeWizardScreen] (issue 061).
 *
 * The wizard's primary action is the Scaffold-pinned bottom bar (Next / Save),
 * never a lazy list row, so the reachability contract is: the current step's
 * title and the bottom-bar action stay inside the window — unlike the
 * lazy-list screens, no scroll-to-index is involved.
 *
 * The runners live in `RNodeWizardScreenFontScaleTest` /
 * `RNodeWizardScreenLandscapeTest` — one class per file so CI's filename-based
 * test-shard discovery selects them.
 */
abstract class RNodeWizardScreenReachabilityFixture {
    protected var lastRenderedState = RNodeWizardState()

    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** A discovery-step ViewModel double pinned to `canProceed = true` so the action is live. */
    protected fun discoveryViewModel(): RNodeWizardActions {
        val viewModel = mockk<RNodeWizardActions>()
        every { viewModel.blePermissionsGranted() } returns false
        lastRenderedState = RNodeWizardState()
        every { viewModel.canProceed() } returns true
        every { viewModel.goToNextStep() } just Runs
        return viewModel
    }

    /**
     * Step title and the primary bottom-bar action must sit inside the harness
     * window ([withWindowHeightDp]'s marker box - that is the contract
     * [assertWithinWindow] measures; `assertIsDisplayed` measures the physical
     * 320px Robolectric viewport instead and would report the right-aligned
     * action as missing purely as a rendering artifact).
     */
    protected fun assertWizardActionsReachable(title: String) {
        assertWithinWindow(composeRule.onNodeWithText(title))
        assertWithinWindow(composeRule.onNodeWithText("Next"))
    }
}
