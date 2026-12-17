package network.columba.app.ui.screens.rnode

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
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
 * Layer C, font-scale variant for [RegionSelectionStep] (issue 062): at 2x
 * font in a phone-sized window the primary action (the first frequency-region
 * card) must be inside the harness window at rest, and the last content row
 * (bottom country of the expanded presets section) must reach the window via
 * the list's own scroll action (Wave-2 recipe: scroll through the LazyColumn).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RegionSelectionStepFontScaleTest {
    private var lastRenderedState = RNodeWizardState()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun largeFont_keepsPrimaryCardAndLastRowReachable() {
        val viewModel = mockk<RNodeWizardActions>()
        lastRenderedState = RNodeWizardState(showPopularPresets = true)
        every { viewModel.getFrequencyRegions() } returns
            RegionSelectionStepSemanticsTest.REGIONS
        every { viewModel.getFilteredCountries() } returns
            listOf("Germany", "United States")
        every { viewModel.getPresetsForSelectedCountry() } returns emptyList()
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
                        RegionSelectionStep(state = lastRenderedState, actions = viewModel)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val first = composeRule.onNodeWithText("US / Americas (915 MHz)")
        first.assertIsDisplayed()
        assertWithinWindow(first)

        // layout with two region stubs: …, 5 search, 6-7 countries, 8 spacer
        composeRule.onNode(hasScrollAction()).performScrollToIndex(7)
        val last = composeRule.onNodeWithText("United States")
        assertWithinWindow(last)
    }
}
