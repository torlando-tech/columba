package network.columba.app.ui.screens.rnode

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.ui.R
import network.columba.app.data.model.CommunitySlots
import network.columba.app.data.model.FrequencyRegion
import network.columba.app.data.model.FrequencySlotCalculator
import network.columba.app.data.model.ModemPreset
import network.columba.app.data.model.RNodeRegionalPreset
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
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
    private var lastRenderedState = RNodeWizardState()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun fontScale2_pickerControlsAndLastRowStayReachable() {
        val viewModel = mockk<RNodeWizardActions>()
        lastRenderedState = RNodeWizardState(
                    selectedFrequencyRegion = region,
                    selectedModemPreset = ModemPreset.LONG_FAST,
                    selectedSlot = SLOT,
                )
        every { viewModel.getNumSlots() } returns NUM_SLOTS
        every { viewModel.getFrequencyForSlot(any()) } answers {
            FrequencySlotCalculator.calculateFrequency(region, BANDWIDTH, firstArg())
        }
        every { viewModel.getCommunitySlots() } answers { CommunitySlots.forRegion(region.id) }
        every { viewModel.getPopularPresetsForRegion() } returns listOf(alignedPreset, offGridPreset)

        composeRule.setContent {
            WithFontScale(2f) {
                MaterialTheme {
                    FrequencySlotStep(state = lastRenderedState, actions = viewModel)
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

        // Each preset card puts a place name, a description line and a frequency label in
        // one row; at large type all of them have to stay inside the window, or the user
        // cannot tell which community configuration they are choosing.
        page.performScrollToNode(hasText(ALIGNED_CITY))
        assertWithinWindow(composeRule.onNode(hasText(ALIGNED_CITY), useUnmergedTree = true)).assertIsDisplayed()
        assertWithinWindow(
            composeRule.onNode(hasText(ALIGNED_DESCRIPTION), useUnmergedTree = true),
        ).assertIsDisplayed()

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

    private val alignedPreset =
        RNodeRegionalPreset(
            id = "test_us_aligned",
            countryCode = "US",
            countryName = "United States",
            cityOrRegion = ALIGNED_CITY,
            frequency = 907_125_000,
            bandwidth = BANDWIDTH,
            spreadingFactor = 11,
            codingRate = 5,
            descriptionRes = R.string.preset_desc_us_default,
        )

    private val offGridPreset =
        RNodeRegionalPreset(
            id = "test_us_off_grid",
            countryCode = "US",
            countryName = "United States",
            cityOrRegion = "Off Grid City",
            frequency = 903_300_000,
            bandwidth = BANDWIDTH,
            spreadingFactor = 11,
            codingRate = 5,
            descriptionRes = R.string.preset_desc_us_chicago,
        )

    private companion object {
        const val BANDWIDTH = 250_000

        const val NUM_SLOTS = 104

        const val SLOT = 5

        const val TITLE = "Select Frequency Slot"

        const val DECREASE = "Decrease slot"

        const val INCREASE = "Increase slot"

        const val NOVA_DESCRIPTION = "Avoid - Northern Virginia Meshtastic mesh"

        const val ALIGNED_CITY = "Aligned City"

        const val ALIGNED_DESCRIPTION = "915 MHz ISM band (default)"
    }
}
