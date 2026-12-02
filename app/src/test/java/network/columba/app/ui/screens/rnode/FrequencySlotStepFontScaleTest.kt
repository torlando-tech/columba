package network.columba.app.ui.screens.rnode

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.data.model.CommunitySlots
import network.columba.app.data.model.FrequencyRegion
import network.columba.app.data.model.FrequencySlotCalculator
import network.columba.app.data.model.ModemPreset
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import network.columba.app.viewmodel.RNodeWizardState
import network.columba.app.viewmodel.RNodeWizardViewModel
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C (harness plan §1/§4.6) for [FrequencySlotStep]: at the accessibility font-scale
 * condition (`WithFontScale(2f)` — an effective ~1.7x through Android's non-linear
 * font-scale table) the step must stay operable, not merely scrollable into pieces. The
 * step's primary control is the slot picker — the `Decrease slot` / `Increase slot`
 * buttons that set the transmit frequency — so both have to land inside the user's window
 * once scrolled to, the header must be readable without scrolling, and the last content
 * row, the final "Meshtastic Frequencies (Avoid)" entry, must still be scrollable into
 * view: a user who cannot see the interference list cannot know they are avoiding it.
 *
 * `@GraphicsMode(NATIVE)` per plan §2.1: text measurement, and therefore what overflows,
 * is unobservable under Robolectric's legacy text stubs.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FrequencySlotStepFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun fontScale2_pickerControlsAndLastRowStayReachable() {
        val viewModel = mockk<RNodeWizardViewModel>()
        every { viewModel.state } returns
            MutableStateFlow(
                RNodeWizardState(
                    selectedFrequencyRegion = region,
                    selectedModemPreset = ModemPreset.LONG_FAST,
                    selectedSlot = SLOT,
                ),
            )
        every { viewModel.getNumSlots() } returns NUM_SLOTS
        every { viewModel.getFrequencyForSlot(any()) } answers {
            FrequencySlotCalculator.calculateFrequency(region, BANDWIDTH, firstArg())
        }
        every { viewModel.getCommunitySlots() } answers { CommunitySlots.forRegion(region.id) }
        every { viewModel.getPopularPresetsForRegion() } returns emptyList()

        composeRule.setContent {
            WithFontScale(2f) {
                MaterialTheme {
                    FrequencySlotStep(viewModel = viewModel)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(TITLE).assertIsDisplayed()

        val page = composeRule.onNode(hasScrollAction())
        page.performScrollToNode(hasContentDescription(INCREASE))
        assertWithinWindow(composeRule.onNodeWithContentDescription(DECREASE)).assertIsDisplayed()
        assertWithinWindow(composeRule.onNodeWithContentDescription(INCREASE)).assertIsDisplayed()

        // The slider is the other half of the picker; at 2f it must still be present
        // somewhere on the page rather than dropped by a layout branch.
        composeRule
            .onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assertExists()

        page.performScrollToNode(hasText(NOVA_DESCRIPTION))
        composeRule.onNodeWithText(NOVA_DESCRIPTION).assertIsDisplayed()
    }

    private val region =
        FrequencyRegion(
            id = "us_915",
            name = "US / Americas (915 MHz)",
            frequencyStart = 902_000_000,
            frequencyEnd = 928_000_000,
            maxTxPower = 30,
            defaultTxPower = 17,
            dutyCycle = 100,
            descriptionRes = R.string.region_desc_us_915,
        )

    private companion object {
        const val BANDWIDTH = 250_000

        const val NUM_SLOTS = 104

        const val SLOT = 5

        const val TITLE = "Select Frequency Slot"

        const val DECREASE = "Decrease slot"

        const val INCREASE = "Increase slot"

        const val NOVA_DESCRIPTION = "Avoid - Northern Virginia Meshtastic mesh"
    }
}
