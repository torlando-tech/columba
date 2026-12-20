package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
 * callbacks that carry a value) with the exact argument, plus the step's gating rules — these are its
 * only validation, since the composable is stateless and the caller owns the values:
 *
 * 1. the region chips (both the common six and the expanded remainder, which the step guards with a
 *    separate `enabled` of its own), the preset cards, all five override fields and the skip action are
 *    locked while a configuration write is in flight
 *    (`TncConfigurationStep.kt:169,196,248,275,291,300,317,326,376`);
 * 2. the primary Apply action additionally needs a chosen region (`TncConfigurationStep.kt:358`), so the
 *    step cannot be applied to no region at all.
 *
 * The guarded paths are proven by the callback count, not only by the disabled flag: a disabled
 * Material 3 control keeps its click semantics and ignores them, so clicking it is what shows the
 * callback is unreachable (the same reasoning as `ThreadRenameDialogTest`).
 *
 * Every callback test ends in [assertOnlyCallbacksFired], which compares the whole callback ledger — so
 * a click that also reached some other seam fails even when it fired the callback the test is named for.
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
        assertOnlyCallbacksFired(ON_REGION to 1)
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
        assertOnlyCallbacksFired(ON_REGION to 1)
    }

    @Test
    fun presetCard_reportsOnlyThePresetItIsLabelledWith() {
        render()

        scrollToAndClick("Long Slow")
        composeRule.waitForIdle()

        assertEquals(listOf(ModemPreset.LONG_SLOW), presetChoices)
        assertOnlyCallbacksFired(ON_PRESET to 1)
    }

    @Test
    fun applyNeedsARegionAndReportsNothingWithoutOne() {
        render()

        scrollTo("Apply Configuration")
        val apply = composeRule.onNodeWithText("Apply Configuration", substring = false)
        apply.assertIsNotEnabled()
        apply.performClick()
        composeRule.waitForIdle()

        assertOnlyCallbacksFired()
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

        assertOnlyCallbacksFired(ON_APPLY to 1)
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

        assertOnlyCallbacksFired()
    }

    @Test
    fun skip_reportsSkipAndNothingElse() {
        render()

        scrollToAndClick("Skip (configure later)")

        assertOnlyCallbacksFired(ON_SKIP to 1)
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

        assertOnlyCallbacksFired()
    }

    @Test
    fun regionChipsLockWhileAWriteIsInFlight() {
        configuring = true
        render()

        val chip = composeRule.onNodeWithText("US / Americas", substring = false)
        chip.assertIsNotEnabled()
        chip.performClick()
        composeRule.waitForIdle()

        assertOnlyCallbacksFired()
    }

    /**
     * The list behind "Show all regions" is a second `FilterChip` block with its own
     * `enabled = !isConfiguring` (`TncConfigurationStep.kt:189-198`), so the lock above says nothing
     * about it: without this case the expanded list could stay live during a write and the suite would
     * not notice. The toggle itself is not gated, which is what makes the case reachable at all.
     */
    @Test
    fun expandedRegionListAlsoLocksWhileAWriteIsInFlight() {
        configuring = true
        render()

        scrollToAndClick("Show all regions")
        scrollTo("Brazil")
        val chip = composeRule.onNodeWithText("Brazil", substring = false)
        chip.assertIsNotEnabled()
        chip.performClick()
        composeRule.waitForIdle()

        assertEquals("an expanded-region chip must not be selectable mid-write", emptyList<FrequencyRegion>(), regionChoices)
        assertOnlyCallbacksFired()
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

        assertOnlyCallbacksFired()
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
        assertOnlyCallbacksFired()
    }

    @Test
    fun standaloneBranch_swapsTheHeadingAndOffersCancelInPlaceOfSkip() {
        standalone = true
        render()

        composeRule.onNodeWithText("Transport Configuration", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("Flash Successful", substring = false).assertDoesNotExist()
        composeRule.onNodeWithText("Skip (configure later)", substring = false).assertDoesNotExist()
        scrollToAndClick("Cancel")

        assertOnlyCallbacksFired(ON_SKIP to 1)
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
        assertOnlyCallbacksFired()
    }

    @Test
    fun frequencyField_reportsItsTypedValueToItsOwnCallback() {
        frequency = ""
        assertFieldWiring("Frequency (MHz)", "916.5", frequencyEdits, ON_FREQUENCY)
    }

    @Test
    fun bandwidthField_reportsItsTypedValueToItsOwnCallback() {
        bandwidth = ""
        assertFieldWiring("BW (kHz)", "125", bandwidthEdits, ON_BANDWIDTH)
    }

    @Test
    fun spreadingFactorField_reportsItsTypedValueToItsOwnCallback() {
        spreadingFactor = ""
        assertFieldWiring("SF (7-12)", "9", spreadingFactorEdits, ON_SPREADING_FACTOR)
    }

    @Test
    fun codingRateField_reportsItsTypedValueToItsOwnCallback() {
        codingRate = ""
        assertFieldWiring("CR (5-8)", "8", codingRateEdits, ON_CODING_RATE)
    }

    @Test
    fun txPowerField_reportsItsTypedValueToItsOwnCallback() {
        txPower = ""
        assertFieldWiring("TX Power (dBm)", "22", txPowerEdits, ON_TX_POWER)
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
        assertOnlyCallbacksFired()
    }

    /**
     * The field labelled [label] is editable, hands exactly [typed] to its own callback ([callbackName])
     * and to no other seam. Rendered with every override value empty, so the argument is the typed text
     * and not that text appended to whatever the caller holds.
     */
    private fun assertFieldWiring(
        label: String,
        typed: String,
        edits: MutableList<String>,
        callbackName: String,
    ) {
        render()
        openAdvanced()

        scrollTo(label)
        val field = composeRule.onNode(hasText(label, substring = false) and hasSetTextAction())
        field.assertExists()
        field.performTextInput(typed)
        composeRule.waitForIdle()

        assertEquals(listOf(typed), edits)
        assertOnlyCallbacksFired(callbackName to 1)
    }

    /**
     * The callback ledger: [expected] pairs a callback with the number of times it must have fired, and
     * every callback of the step not listed must have fired zero times. Listing a callback the step does
     * not have is caught too, because the filter only matches known names.
     */
    private fun assertOnlyCallbacksFired(vararg expected: Pair<String, Int>) {
        val ledger =
            linkedMapOf(
                ON_REGION to regionChoices.size,
                ON_PRESET to presetChoices.size,
                ON_FREQUENCY to frequencyEdits.size,
                ON_BANDWIDTH to bandwidthEdits.size,
                ON_SPREADING_FACTOR to spreadingFactorEdits.size,
                ON_CODING_RATE to codingRateEdits.size,
                ON_TX_POWER to txPowerEdits.size,
                ON_APPLY to applyCalls,
                ON_SKIP to skipCalls,
            )
        for ((name, count) in expected) {
            assertEquals("$name fired the wrong number of times", count, ledger[name])
        }
        val strays =
            ledger.filterKeys { name -> name !in expected.map { it.first } }.filterValues { it != 0 }
        assertEquals("callbacks fired that the scenario must not reach", emptyMap<String, Int>(), strays)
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
        /** The step's callback names, as the ledger keys them. */
        private const val ON_REGION = "onRegionSelected"
        private const val ON_PRESET = "onPresetSelected"
        private const val ON_FREQUENCY = "onFrequencyChanged"
        private const val ON_BANDWIDTH = "onBandwidthChanged"
        private const val ON_SPREADING_FACTOR = "onSpreadingFactorChanged"
        private const val ON_CODING_RATE = "onCodingRateChanged"
        private const val ON_TX_POWER = "onTxPowerChanged"
        private const val ON_APPLY = "onApply"
        private const val ON_SKIP = "onSkip"

        /** The step's five override fields, top to bottom. */
        private val OVERRIDE_FIELDS =
            listOf("Frequency (MHz)", "BW (kHz)", "SF (7-12)", "CR (5-8)", "TX Power (dBm)")

        private val US_915: FrequencyRegion = FrequencyRegions.regions.first { it.id == "us_915" }
        private val BR_902: FrequencyRegion = FrequencyRegions.regions.first { it.id == "br_902" }
        private val EU_868_L: FrequencyRegion = FrequencyRegions.regions.first { it.id == "eu_868_l" }
    }
}
