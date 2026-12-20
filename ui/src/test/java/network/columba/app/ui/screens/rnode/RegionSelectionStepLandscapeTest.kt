package network.columba.app.ui.screens.rnode

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.RNodeWizardState
import network.columba.app.ui.screens.rnode.RNodeWizardActions
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [RegionSelectionStep] (issue 062): in a
 * 640x320 window the primary action (first frequency-region card) must be
 * inside the harness window and the last content row must reach it through the
 * list's own scroll action. The short-screen *device* shape is pinned with the
 * class-level qualifier per `ComposeUiHarness.withWindowHeightDp`'s Robolectric
 * caveat. `@GraphicsMode(NATIVE)` gives real text measurement — the legacy
 * renderer stubs glyph widths, so wrapped text would occupy the wrong space.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h320dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RegionSelectionStepLandscapeTest {
    private var lastRenderedState = RNodeWizardState()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun shortLandscape_keepsRegionListScrollableToLastRow() {
        val viewModel = mockk<RNodeWizardActions>()
        lastRenderedState = RNodeWizardState(showPopularPresets = true)
        every { viewModel.getFrequencyRegions() } returns
            RegionSelectionStepSemanticsTest.REGIONS
        every { viewModel.getFilteredCountries() } returns
            listOf("Germany", "United States")
        every { viewModel.getPresetsForSelectedCountry() } returns emptyList()
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
                    RegionSelectionStep(state = lastRenderedState, actions = viewModel)
                }
            }
        }
        composeRule.waitForIdle()

        val first = composeRule.onNodeWithText("US / Americas (915 MHz)")
        assertWithinWindow(first)

        composeRule.onNode(hasScrollAction()).performScrollToIndex(7)
        val last = composeRule.onNodeWithText("United States")
        assertWithinWindow(last)
    }
}
