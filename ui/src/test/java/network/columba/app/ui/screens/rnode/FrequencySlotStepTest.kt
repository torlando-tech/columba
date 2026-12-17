package network.columba.app.ui.screens.rnode

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.ui.R
import network.columba.app.data.model.CommunitySlots
import network.columba.app.data.model.FrequencyRegion
import network.columba.app.data.model.FrequencySlotCalculator
import network.columba.app.data.model.ModemPreset
import network.columba.app.data.model.RNodeRegionalPreset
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
 * Layer B for the RNode wizard's frequency-slot step
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): every callback the step can
 * fire, in both directions and in isolation, plus the paths where it must stay silent.
 *
 * The step is a pure view over [RNodeWizardViewModel]: it reads `state`, asks the VM for
 * derived data (`getNumSlots`, `getFrequencyForSlot`, `getCommunitySlots`,
 * `getPopularPresetsForRegion`), and writes back through exactly two callbacks —
 * [RNodeWizardViewModel.selectSlot] and [RNodeWizardViewModel.selectPresetFrequency].
 * Those two are what these tests pin. The VM is a strict mock (explicit stubs only, per
 * the repo's no-relaxed-mocks rule), with `getFrequencyForSlot` answering through the
 * production calculator so the frequencies on screen stay the real ones.
 *
 * The spectrum bar's tap-to-select (`FrequencySpectrumBar` runs `detectTapGestures` over a
 * `Canvas`) is deliberately not clicked: a tap coordinate there is a function of the drawn
 * bar, so such a test would assert pixel geometry rather than the contract. The same
 * `selectSlot` callback is exercised through the picker buttons and the preset cards,
 * which is also how a user reaches it without dragging the bar.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FrequencySlotStepTest {
    private var lastRenderedState = RNodeWizardState()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private lateinit var viewModel: RNodeWizardActions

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

    /** Slot-aligned community preset: lands exactly on slot 20's frequency. */
    private val alignedPreset =
        RNodeRegionalPreset(
            id = "test_us_aligned",
            countryCode = "US",
            countryName = "United States",
            cityOrRegion = "Aligned City",
            frequency = FREQUENCY_SLOT_20,
            bandwidth = BANDWIDTH,
            spreadingFactor = 11,
            codingRate = 5,
            descriptionRes = R.string.preset_desc_us_default,
        )

    /** Off-grid preset: sits between slots, so it can only be chosen by frequency. */
    private val offGridPreset =
        RNodeRegionalPreset(
            id = "test_us_off_grid",
            countryCode = "US",
            countryName = "United States",
            cityOrRegion = "Off Grid City",
            frequency = FREQUENCY_OFF_GRID,
            bandwidth = BANDWIDTH,
            spreadingFactor = 11,
            codingRate = 5,
            descriptionRes = R.string.preset_desc_us_chicago,
        )

    private fun stubViewModel(
        state: RNodeWizardState,
        numSlots: Int = NUM_SLOTS,
    ): RNodeWizardActions {
        val mock = mockk<RNodeWizardActions>()
        lastRenderedState = state
        every { mock.getNumSlots() } returns numSlots
        every { mock.getFrequencyForSlot(any()) } answers {
            FrequencySlotCalculator.calculateFrequency(region, BANDWIDTH, firstArg())
        }
        every { mock.getCommunitySlots() } answers { CommunitySlots.forRegion(region.id) }
        every { mock.getPopularPresetsForRegion() } returns listOf(alignedPreset, offGridPreset)
        every { mock.selectSlot(any()) } returns Unit
        every { mock.selectPresetFrequency(any()) } returns Unit
        return mock
    }

    private fun render(
        slot: Int = SLOT_VALID,
        numSlots: Int = NUM_SLOTS,
        region: FrequencyRegion? = this.region,
    ) {
        viewModel =
            stubViewModel(
                state =
                    RNodeWizardState(
                        selectedFrequencyRegion = region,
                        selectedModemPreset = ModemPreset.LONG_FAST,
                        selectedSlot = slot,
                    ),
                numSlots = numSlots,
            )
        composeRule.setContent {
            MaterialTheme {
                FrequencySlotStep(state = lastRenderedState, actions = viewModel)
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun decreaseButton_reportsThePreviousSlot() {
        render(slot = SLOT_VALID)

        composeRule.onNodeWithContentDescription(DECREASE).performScrollTo().performClick()

        verify(exactly = 1) { viewModel.selectSlot(SLOT_VALID - 1) }
        verify(exactly = 0) { viewModel.selectPresetFrequency(any()) }

        // A controlled step: reporting intent must not move the picker's own value.
        composeRule.onNodeWithText("$SLOT_VALID").assertIsDisplayed()
    }

    @Test
    fun increaseButton_reportsTheNextSlot() {
        render(slot = SLOT_VALID)

        composeRule.onNodeWithContentDescription(INCREASE).performScrollTo().performClick()

        verify(exactly = 1) { viewModel.selectSlot(SLOT_VALID + 1) }
        verify(exactly = 0) { viewModel.selectPresetFrequency(any()) }

        composeRule.onNodeWithText("$SLOT_VALID").assertIsDisplayed()
    }

    @Test
    fun sliderDrag_reportsTheSlotItIsSetTo() {
        render(slot = SLOT_VALID)

        composeRule
            .onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .performSemanticsAction(SemanticsActions.SetProgress) { setProgress ->
                setProgress.invoke(SLOT_DRAG.toFloat())
            }

        verify(exactly = 1) { viewModel.selectSlot(SLOT_DRAG) }
        verify(exactly = 0) { viewModel.selectPresetFrequency(any()) }

        composeRule.onNodeWithText("$SLOT_VALID").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun atSlotZero_theDecreaseButtonIsInert() {
        render(slot = 0)

        composeRule
            .onNodeWithContentDescription(DECREASE)
            .performScrollTo()
            .assertIsNotEnabled()
            .performClick()

        verify(exactly = 0) { viewModel.selectSlot(any()) }
        composeRule.onNodeWithContentDescription(INCREASE).assertIsEnabled()
    }

    @Test
    fun atTheLastSlot_theIncreaseButtonIsInert() {
        render(slot = NUM_SLOTS - 1)

        composeRule
            .onNodeWithContentDescription(INCREASE)
            .performScrollTo()
            .assertIsNotEnabled()
            .performClick()

        verify(exactly = 0) { viewModel.selectSlot(any()) }
        composeRule.onNodeWithContentDescription(DECREASE).assertIsEnabled()
    }

    @Test
    fun aSingleSlotBand_showsNoPickerControlsAndFiresNothing() {
        render(slot = 0, numSlots = 1)

        composeRule.onNodeWithText(SINGLE_SLOT_MESSAGE).performScrollTo().assertIsDisplayed()
        composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertDoesNotExist()
        composeRule
            .onNodeWithContentDescription(DECREASE)
            .performScrollTo()
            .assertIsNotEnabled()
            .performClick()
        composeRule
            .onNodeWithContentDescription(INCREASE)
            .performScrollTo()
            .assertIsNotEnabled()
            .performClick()

        verify(exactly = 0) { viewModel.selectSlot(any()) }
        verify(exactly = 0) { viewModel.selectPresetFrequency(any()) }
    }

    @Test
    fun aSlotAlignedPreset_selectsThatSlotAndNotAFrequency() {
        render(slot = SLOT_VALID)

        composeRule.onNodeWithText(ALIGNED_CITY).performScrollTo().performClick()

        verify(exactly = 1) { viewModel.selectSlot(SLOT_ALIGNED) }
        verify(exactly = 0) { viewModel.selectPresetFrequency(any()) }

        composeRule.onNodeWithText(ALIGNED_DESCRIPTION).assertIsDisplayed()
    }

    @Test
    fun anOffGridPreset_selectsItsFrequencyAndNotASlot() {
        render(slot = SLOT_VALID)

        composeRule.onNodeWithText(OFF_GRID_CITY).performScrollTo().performClick()

        verify(exactly = 1) { viewModel.selectPresetFrequency(offGridPreset) }
        verify(exactly = 0) { viewModel.selectSlot(any()) }

        composeRule.onNodeWithText(FREQUENCY_OFF_GRID_TEXT).assertIsDisplayed()
    }

    @Test
    fun withoutAFrequencyRegion_theStepRendersNothingAndFiresNothing() {
        viewModel = stubViewModel(state = RNodeWizardState(selectedFrequencyRegion = null))
        composeRule.setContent {
            MaterialTheme {
                FrequencySlotStep(state = lastRenderedState, actions = viewModel)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(TITLE).assertDoesNotExist()
        verify(exactly = 0) { viewModel.selectSlot(any()) }
        verify(exactly = 0) { viewModel.selectPresetFrequency(any()) }
    }

    private companion object {
        const val BANDWIDTH = 250_000

        const val NUM_SLOTS = 104

        const val SLOT_VALID = 5

        /** A slot the slider can be dragged to; far from both bounds and from [SLOT_VALID]. */
        const val SLOT_DRAG = 42

        /** The slot [FrequencySlotStepTest.alignedPreset]'s frequency maps to. */
        const val SLOT_ALIGNED = 20

        const val FREQUENCY_SLOT_20 = 907_125_000L

        const val FREQUENCY_OFF_GRID = 903_300_000L

        /** The off-grid preset card's own frequency line, as the step renders it. */
        const val FREQUENCY_OFF_GRID_TEXT = "903.300 MHz"

        const val DECREASE = "Decrease slot"

        const val INCREASE = "Increase slot"

        const val TITLE = "Select Frequency Slot"

        /** The slot-aligned preset card's own description line. */
        const val ALIGNED_DESCRIPTION = "915 MHz ISM band (default)"

        const val SINGLE_SLOT_MESSAGE =
            "Only one frequency slot available for this region/preset combination"

        const val ALIGNED_CITY = "Aligned City"

        const val OFF_GRID_CITY = "Off Grid City"
    }
}
