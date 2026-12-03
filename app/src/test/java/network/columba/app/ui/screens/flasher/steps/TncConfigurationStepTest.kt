package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import network.columba.app.data.model.FrequencyRegion
import network.columba.app.data.model.FrequencyRegions
import network.columba.app.data.model.ModemPreset
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [TncConfigurationStep] (`.scratch/ui-extraction-harness/plan-harness.md` §5): every
 * callback of the real step, each asserted with the others known not to fire and (for the two form
 * callbacks that carry a value) with the exact argument, plus the step's five gating rules — these are
 * its only validation, since the composable is stateless and the caller owns the values:
 *
 * 1. the region chips, the preset cards, all five override fields and the skip action are locked while
 *    a configuration write is in flight (`enabled = !isConfiguring`, `TncConfigurationStep.kt:169,196,248,275,291,300,317,326,376`);
 * 2. the primary Apply action additionally needs a chosen region
 *    (`TncConfigurationStep.kt:358`), so the step cannot be applied to no region at all.
 *
 * The guarded paths are proven by the callback count, not only by the disabled flag: a disabled
 * Material 3 control keeps its click semantics and ignores them, so clicking it is what shows the
 * callback is unreachable (the same reasoning as `ThreadRenameDialogTest`).
 *
 * The class pins a phone-portrait window because the step is a scrolling column and a click injected
 * outside the window is dropped silently rather than reported; scrolling is explicit via the step's own
 * scroll container, which a plain `Column` + `verticalScroll` publishes (proven in
 * `findings/robolectric-verticalscroll-scroll-execution.md`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
class TncConfigurationStepTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    // Caller-side state; each test sets the fields its scenario needs before rendering.
    private var region: FrequencyRegion? = null
    private var preset: ModemPreset = ModemPreset.DEFAULT
    private var configuring = false
    private var standalone = false
    private var error: String? = null
    private var frequency = "915.0"
    private var bandwidth = "250"
    private var spreadingFactor = "11"
    private var codingRate = "5"
    private var txPower = "17"

    // What the step actually reported back.
    private val regionChoices = mutableListOf<FrequencyRegion>()
    private val presetChoices = mutableListOf<ModemPreset>()
    private val frequencyEdits = mutableListOf<String>()
    private val bandwidthEdits = mutableListOf<String>()
    private val spreadingFactorEdits = mutableListOf<String>()
    private val codingRateEdits = mutableListOf<String>()
    private val txPowerEdits = mutableListOf<String>()
    private var applyCalls = 0
    private var skipCalls = 0

    @Test
    fun regionChip_reportsOnlyTheRegionItIsLabelledWith() {
        render()

        composeRule.onNodeWithText("US / Americas", substring = false).performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(US_915), regionChoices)
        assertEquals(0, presetChoices.size)
        assertEquals(0, applyCalls)
        assertEquals(0, skipCalls)
    }

    @Test
    fun showAllRegions_revealsTheRemainingRegionsThenCollapsesAgain() {
        render()

        composeRule.onNodeWithText("Brazil", substring = false).assertDoesNotExist()
        scrollToAndClick("Show all regions")
        composeRule.onNodeWithText("Brazil", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("Show all regions", substring = false).assertDoesNotExist()

        scrollToAndClick("Brazil")
        assertEquals(listOf(BR_902), regionChoices)

        scrollToAndClick("Show fewer")
        composeRule.onNodeWithText("Brazil", substring = false).assertDoesNotExist()
        composeRule.onNodeWithText("Show all regions", substring = false).assertIsDisplayed()
    }

    @Test
    fun presetCard_reportsOnlyThePresetItIsLabelledWith() {
        render()

        scrollToAndClick("Long Slow")
        composeRule.waitForIdle()

        assertEquals(listOf(ModemPreset.LONG_SLOW), presetChoices)
        assertEquals(0, regionChoices.size)
        assertEquals(0, applyCalls)
        assertEquals(0, skipCalls)
    }

    @Test
    fun applyNeedsARegionAndReportsNothingWithoutOne() {
        render()

        scrollTo("Apply Configuration")
        val apply = composeRule.onNodeWithText("Apply Configuration", substring = false)
        apply.assertIsNotEnabled()
        apply.performClick()
        composeRule.waitForIdle()

        assertEquals(0, applyCalls)
        assertEquals(0, skipCalls)
    }

    @Test
    fun applyWithARegionChosen_reportsApplyAndNothingElse() {
        region = US_915
        render()

        scrollTo("Apply Configuration")
        val apply = composeRule.onNodeWithText("Apply Configuration", substring = false)
        apply.assertIsEnabled()
        apply.performClick()
        composeRule.waitForIdle()

        assertEquals(1, applyCalls)
        assertEquals(0, skipCalls)
    }

    @Test
    fun applyLocksWhileAWriteIsInFlightEvenWithARegionChosen() {
        region = US_915
        configuring = true
        render()

        scrollTo("Configuring...")
        composeRule.onNodeWithText("Configuring...", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("Apply Configuration", substring = false).assertDoesNotExist()
        composeRule.onNodeWithText("Configuring...", substring = false).performClick()
        composeRule.waitForIdle()

        assertEquals(0, applyCalls)
        assertEquals(0, skipCalls)
    }

    @Test
    fun skip_reportsSkipAndNothingElse() {
        render()

        scrollToAndClick("Skip (configure later)")

        assertEquals(1, skipCalls)
        assertEquals(0, applyCalls)
    }

    @Test
    fun skipLocksWhileAWriteIsInFlight() {
        configuring = true
        render()

        scrollTo("Skip (configure later)")
        val skip = composeRule.onNodeWithText("Skip (configure later)", substring = false)
        skip.assertIsNotEnabled()
        skip.performClick()
        composeRule.waitForIdle()

        assertEquals(0, skipCalls)
    }

    @Test
    fun regionChipsLockWhileAWriteIsInFlight() {
        configuring = true
        render()

        val chip = composeRule.onNodeWithText("US / Americas", substring = false)
        chip.assertIsNotEnabled()
        chip.performClick()
        composeRule.waitForIdle()

        assertEquals(0, regionChoices.size)
    }

    @Test
    fun presetCardsLockWhileAWriteIsInFlight() {
        configuring = true
        render()

        scrollTo("Long Slow")
        val card = composeRule.onNodeWithText("Long Slow", substring = false)
        card.assertIsNotEnabled()
        card.performClick()
        composeRule.waitForIdle()

        assertEquals(0, presetChoices.size)
        assertEquals(0, applyCalls)
    }

    @Test
    fun overrideFieldsLockWhileAWriteIsInFlight() {
        configuring = true
        render()
        openAdvanced()

        for (label in OVERRIDE_FIELDS) {
            scrollTo(label)
            composeRule.onNodeWithText(label, substring = false).assertIsDisplayed()
            composeRule.onNode(hasText(label, substring = false) and hasSetTextAction()).assertDoesNotExist()
        }
        assertEquals(
            "no override callback may fire while a write is in flight",
            0,
            frequencyEdits.size +
                bandwidthEdits.size +
                spreadingFactorEdits.size +
                codingRateEdits.size +
                txPowerEdits.size,
        )
    }

    @Test
    fun standaloneBranch_swapsTheHeadingAndOffersCancelInPlaceOfSkip() {
        standalone = true
        render()

        composeRule.onNodeWithText("Transport Configuration", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("Flash Successful", substring = false).assertDoesNotExist()
        composeRule.onNodeWithText("Skip (configure later)", substring = false).assertDoesNotExist()
        scrollToAndClick("Cancel")

        assertEquals(1, skipCalls)
        assertEquals(0, applyCalls)
    }

    @Test
    fun regionRecapCarriesTheChosenRegionsOwnFrequencyAndPowerLimits() {
        region = EU_868_L
        render()

        composeRule.onNodeWithText("866.500 MHz", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("TX: 14 dBm (max 14)", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("915.000 MHz", substring = false).assertDoesNotExist()
    }

    @Test
    fun overrideFormStaysClosedUntilItIsRequested() {
        render()

        composeRule.onNodeWithText("Frequency (MHz)", substring = false).assertDoesNotExist()
        openAdvanced()
        for (label in OVERRIDE_FIELDS) {
            scrollTo(label)
            composeRule.onNodeWithText(label, substring = false).assertIsDisplayed()
        }

        scrollToAndClick("Advanced Settings")
        composeRule.onNodeWithText("Frequency (MHz)", substring = false).assertDoesNotExist()
    }

    @Test
    fun frequencyField_reportsItsTypedValueToItsOwnCallback() {
        frequency = ""
        assertFieldWiring("Frequency (MHz)", "916.5", frequencyEdits)
    }

    @Test
    fun bandwidthField_reportsItsTypedValueToItsOwnCallback() {
        bandwidth = ""
        assertFieldWiring("BW (kHz)", "125", bandwidthEdits)
    }

    @Test
    fun spreadingFactorField_reportsItsTypedValueToItsOwnCallback() {
        spreadingFactor = ""
        assertFieldWiring("SF (7-12)", "9", spreadingFactorEdits)
    }

    @Test
    fun codingRateField_reportsItsTypedValueToItsOwnCallback() {
        codingRate = ""
        assertFieldWiring("CR (5-8)", "8", codingRateEdits)
    }

    @Test
    fun txPowerField_reportsItsTypedValueToItsOwnCallback() {
        txPower = ""
        assertFieldWiring("TX Power (dBm)", "22", txPowerEdits)
    }

    @Test
    fun aFailedWriteSurfacesTheMessageAndKeepsBothActions() {
        region = US_915
        error = "TNC did not acknowledge the configuration"
        render()

        scrollTo("TNC did not acknowledge the configuration")
        composeRule
            .onNodeWithText("TNC did not acknowledge the configuration", substring = false)
            .assertIsDisplayed()
        scrollTo("Apply Configuration")
        composeRule.onNodeWithText("Apply Configuration", substring = false).assertIsEnabled()
        composeRule.onNodeWithText("Skip (configure later)", substring = false).assertIsEnabled()
    }

    /**
     * The field labelled [label] is editable, hands exactly [typed] to its own callback, and nothing to
     * the four others. Rendered with every override value empty, so the argument is the typed text and
     * not that text appended to whatever the caller holds.
     */
    private fun assertFieldWiring(
        label: String,
        typed: String,
        edits: MutableList<String>,
    ) {
        val otherEdits: List<MutableList<String>> =
            listOf(frequencyEdits, bandwidthEdits, spreadingFactorEdits, codingRateEdits, txPowerEdits)
                .filterNot { it === edits }
        render()
        openAdvanced()

        scrollTo(label)
        val field = composeRule.onNode(hasText(label, substring = false) and hasSetTextAction())
        field.assertExists()
        field.performTextInput(typed)
        composeRule.waitForIdle()

        assertEquals(listOf(typed), edits)
        for (other in otherEdits) {
            assertEquals(0, other.size)
        }
        assertEquals(0, applyCalls)
    }

    private fun render() {
        composeRule.setContent {
            MaterialTheme {
                TncConfigurationStep(
                    frequencyMhz = frequency,
                    bandwidthKhz = bandwidth,
                    spreadingFactor = spreadingFactor,
                    codingRate = codingRate,
                    txPower = txPower,
                    isConfiguring = configuring,
                    configError = error,
                    isStandaloneConfig = standalone,
                    selectedRegion = region,
                    selectedPreset = preset,
                    onRegionSelected = { regionChoices += it },
                    onPresetSelected = { presetChoices += it },
                    onFrequencyChanged = { frequencyEdits += it },
                    onBandwidthChanged = { bandwidthEdits += it },
                    onSpreadingFactorChanged = { spreadingFactorEdits += it },
                    onCodingRateChanged = { codingRateEdits += it },
                    onTxPowerChanged = { txPowerEdits += it },
                    onApply = { applyCalls++ },
                    onSkip = { skipCalls++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun openAdvanced() = scrollToAndClick("Advanced Settings")

    private fun scrollTo(text: String) {
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(text, substring = false))
        composeRule.waitForIdle()
    }

    private fun scrollToAndClick(text: String) {
        scrollTo(text)
        composeRule.onNodeWithText(text, substring = false).performClick()
        composeRule.waitForIdle()
    }

    companion object {
        /** The step's five override fields, top to bottom. */
        private val OVERRIDE_FIELDS =
            listOf("Frequency (MHz)", "BW (kHz)", "SF (7-12)", "CR (5-8)", "TX Power (dBm)")

        private val US_915: FrequencyRegion = FrequencyRegions.regions.first { it.id == "us_915" }
        private val BR_902: FrequencyRegion = FrequencyRegions.regions.first { it.id == "br_902" }
        private val EU_868_L: FrequencyRegion = FrequencyRegions.regions.first { it.id == "eu_868_l" }
    }
}
