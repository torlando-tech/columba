package network.columba.app.ui.screens.rnode

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.RNodeWizardState
import network.columba.app.ui.screens.rnode.RNodeWizardActions
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [RegionSelectionStep] (`.scratch/ui-extraction-harness/plan-harness.md` §3):
 * every interaction callback the step exposes, asserted against a strict
 * ViewModel seam with the exact argument the UI must pass — region card click,
 * Custom Settings click, popular-presets toggle, search text input, country
 * card click, back-to-countries click, and preset card click. No existing
 * test suite covers this step.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RegionSelectionStepTest {

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun regionCardClick_selectsThatRegion() {
        val viewModel = render(RNodeWizardState())

        composeRule.onNodeWithText("US / Americas (915 MHz)").performClick()

        verify(exactly = 1) { viewModel.selectFrequencyRegion(RegionSelectionStepSemanticsTest.US) }
        composeRule.onNodeWithText("US / Americas (915 MHz)").assertIsDisplayed()
    }

    @Test
    fun customSettingsClick_enablesCustomMode() {
        val viewModel = render(RNodeWizardState())

        composeRule.onNode(hasScrollAction()).performScrollToIndex(2)
        composeRule.onNodeWithText("Custom Settings").performClick()

        verify(exactly = 1) { viewModel.enableCustomMode() }
        composeRule.onNodeWithText("Configure all parameters manually").assertIsDisplayed()
    }

    @Test
    fun presetsHeaderClick_togglesSection() {
        val viewModel = render(RNodeWizardState())

        composeRule.onNode(hasScrollAction()).performScrollToIndex(4)
        composeRule.onNodeWithText("Popular Local Presets").performClick()

        verify(exactly = 1) { viewModel.togglePopularPresets() }
        composeRule.onNodeWithText("Popular Local Presets").assertIsDisplayed()
    }

    @Test
    fun searchFieldInput_updatesQueryAndRendersState() {
        val stateFlow = MutableStateFlow(RNodeWizardState(showPopularPresets = true))
        val viewModel = render(stateFlow)

        composeRule.onNode(hasScrollAction()).performScrollToIndex(5)
        composeRule.onNodeWithText("Search countries").performTextInput("ger")

        verify(exactly = 1) { viewModel.updateSearchQuery("ger") }
        // the field renders later query changes back out of the state
        // (controlled input): publish a different query than the typed text
        stateFlow.value = RNodeWizardState(showPopularPresets = true, searchQuery = "united")
        composeRule.onNodeWithText("united").assertIsDisplayed()
    }

    @Test
    fun countryCardClick_selectsCountry() {
        val viewModel = render(RNodeWizardState(showPopularPresets = true))

        composeRule.onNode(hasScrollAction()).performScrollToIndex(7)
        composeRule.onNodeWithText("United States").performClick()

        verify(exactly = 1) { viewModel.selectCountry("United States") }
        composeRule.onNodeWithText("United States").assertIsDisplayed()
    }

    @Test
    fun backButtonClick_clearsCountry() {
        val viewModel =
            render(
                RNodeWizardState(
                    showPopularPresets = true,
                    selectedCountry = "United States",
                ),
            )

        composeRule.onNode(hasScrollAction()).performScrollToIndex(5)
        composeRule.onNodeWithContentDescription("Back to countries").performClick()

        verify(exactly = 1) { viewModel.selectCountry(null) }
        // the click landed on the back button, not a preset row behind it
        composeRule.onNodeWithText("Berlin").assertIsDisplayed()
    }

    @Test
    fun presetCardClick_selectsThatPreset() {
        val viewModel =
            render(
                RNodeWizardState(
                    showPopularPresets = true,
                    selectedCountry = "United States",
                ),
            )

        composeRule.onNode(hasScrollAction()).performScrollToIndex(7)
        composeRule.onNodeWithText("Berlin").performClick()

        verify(exactly = 1) {
            viewModel.selectPreset(RegionSelectionStepSemanticsTest.BERLIN_PRESET)
        }
        composeRule.onNodeWithText("Berlin").assertIsDisplayed()
    }

    private fun render(state: RNodeWizardState) = render(MutableStateFlow(state))

    private fun render(stateFlow: MutableStateFlow<RNodeWizardState>): RNodeWizardActions {
        val viewModel = mockk<RNodeWizardActions>()
        every { viewModel.getFrequencyRegions() } returns
            RegionSelectionStepSemanticsTest.REGIONS
        every { viewModel.getFilteredCountries() } returns
            listOf("Germany", "United States")
        every { viewModel.getPresetsForSelectedCountry() } returns
            RegionSelectionStepSemanticsTest.US_PRESETS
        every { viewModel.selectFrequencyRegion(any()) } just Runs
        every { viewModel.enableCustomMode() } just Runs
        every { viewModel.togglePopularPresets() } just Runs
        every { viewModel.updateSearchQuery(any()) } just Runs
        every { viewModel.selectCountry(any()) } just Runs
        every { viewModel.selectPreset(any()) } just Runs
        composeRule.setContent {
            MaterialTheme {
                RegionSelectionStep(state = stateFlow.collectAsState().value, actions = viewModel)
            }
        }
        composeRule.waitForIdle()
        return viewModel
    }
}
