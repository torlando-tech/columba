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
 * Layer C (harness plan §1/§4.6) for [FrequencySlotStep] in a short landscape window: the
 * device reports `w640dp-h320dp` (the qualifier pins the *device* shape per plan §2.1),
 * and this step is the longest in the RNode wizard — header, selection card, spectrum bar,
 * band-edge labels, picker, presets and the interference list all stack in one scrolling
 * column. So the contract is that nothing needed is stranded outside the frame: the header
 * reads without scrolling, the `Decrease slot` / `Increase slot` picker — the control that
 * sets the transmit frequency — lands inside the window once scrolled to, the slider stays
 * part of the page, and the last row, the final "Meshtastic Frequencies (Avoid)" entry a
 * user must be able to consult, is still scrollable into view.
 *
 * `@GraphicsMode(NATIVE)` per plan §2.1 for real text measurement.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h320dp")
class FrequencySlotStepLandscapeTest {
    private var lastRenderedState = RNodeWizardState()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun shortLandscape_pickerControlsAndLastRowStayReachable() {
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
            MaterialTheme {
                FrequencySlotStep(state = lastRenderedState, actions = viewModel)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(TITLE).assertIsDisplayed()

        val page = composeRule.onNode(hasScrollAction())
        page.performScrollToNode(hasContentDescription(INCREASE))
        assertWithinWindow(composeRule.onNodeWithContentDescription(DECREASE)).assertIsDisplayed()
        assertWithinWindow(composeRule.onNodeWithContentDescription(INCREASE)).assertIsDisplayed()

        composeRule
            .onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assertExists()

        // Each preset card puts a place name, a description line and a frequency label in
        // one row; in a 320dp-tall window all of them have to stay inside it, or the user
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
