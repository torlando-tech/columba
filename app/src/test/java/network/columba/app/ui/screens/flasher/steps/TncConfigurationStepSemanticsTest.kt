package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNode
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import network.columba.app.data.model.FrequencyRegion
import network.columba.app.data.model.FrequencyRegions
import network.columba.app.data.model.ModemPreset
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A for [TncConfigurationStep]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §2): the merged accessibility tree of the real
 * step over the states its parameters select — the post-flash entry state with no region chosen, the
 * region recap card that a chosen region adds, the advanced form with all five override fields,
 * the in-flight configuration (spinner, disabled controls), the same form locked while a write is in
 * progress, a reported configuration failure, and the standalone branch whose title and second action
 * differ from the post-flash one.
 *
 * The step composes no dialogs and no popups, so the single-root [snapshotTree] is enough, and its
 * scroll container is a plain `Column` + `verticalScroll` (`TncConfigurationStep.kt:89-94`), which
 * composes every child regardless of the viewport — so the recorded tree is the whole step, which each
 * state below proves by naming the step's last element ("Skip (configure later)" or "Cancel").
 *
 * The class pins a phone-portrait window so a click on a control behind the fold actually lands (the
 * golden text itself does not depend on the window: `snapshotTree` strips bounds and the step's strings
 * come from resources).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite the files under `app/src/test/resources/semantics/` instead of asserting.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
class TncConfigurationStepSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun postFlashInitial_matchesSemanticsSnapshot() {
        render()
        assertState(
            name = "TncConfigurationStep-postFlashInitial",
            state =
                "the post-flash entry state: the flash-successful heading, the standalone-mode note, " +
                    "the six common region chips with none selected and the show-all affordance, all " +
                    "eight modem presets with the default (Long Fast, tagged Recommended) selected, the " +
                    "collapsed advanced form, and the Apply / Skip actions — no region recap card, no " +
                    "error card",
            content =
                listOf(
                    "Flash Successful",
                    "Configure transport mode",
                    "microReticulum operates as a standalone transport node",
                    "Region",
                    "US / Americas",
                    "Europe 865-868 MHz",
                    "Australia / NZ",
                    "Japan",
                    "Korea",
                    "Show all regions",
                    "Modem Preset",
                    "Short Turbo",
                    "Long Fast",
                    "Good balance of speed and range",
                    "Recommended",
                    "SF11",
                    "250 kHz",
                    "4/5",
                    "Advanced Settings",
                    "Apply Configuration",
                    "Skip (configure later)",
                ),
            forbidden =
                listOf(
                    "Brazil",
                    "915.000 MHz",
                    "Frequency (MHz)",
                    "Configuring...",
                    "Transport Configuration",
                ),
        )
    }

    @Test
    fun regionSelected_matchesSemanticsSnapshot() {
        render(selectedRegion = US_915)
        assertState(
            name = "TncConfigurationStep-regionSelected",
            state =
                "the same step with the US / Americas region chosen: the chip reports itself selected " +
                    "and a recap card appears under the region list with the region's center frequency " +
                    "as three-decimal MHz and its default and maximum transmit power",
            content =
                listOf(
                    "US / Americas",
                    "915.000 MHz",
                    "TX: 17 dBm (max 30)",
                    "Skip (configure later)",
                ),
            forbidden = listOf("TX: 14 dBm", "Configuring...", "Frequency (MHz)"),
        )
    }

    @Test
    fun advancedFieldsOpen_matchesSemanticsSnapshot() {
        render(selectedRegion = US_915)
        openAdvanced()
        assertState(
            name = "TncConfigurationStep-advancedFieldsOpen",
            state =
                "the advanced form expanded over the region recap: five out-lined override fields — " +
                    "frequency in MHz, bandwidth in kHz and spreading factor on one row, coding rate " +
                    "and transmit power in dBm on the next — each carrying the value the caller holds, " +
                    "with the Apply / Skip actions still below them",
            content =
                listOf(
                    "Frequency (MHz)",
                    "BW (kHz)",
                    "SF (7-12)",
                    "CR (5-8)",
                    "TX Power (dBm)",
                    "915.0",
                    "250",
                    "11",
                    "Skip (configure later)",
                ),
            forbidden = listOf("Configuring...", "Show fewer"),
        )
    }

    @Test
    fun configuringInProgress_matchesSemanticsSnapshot() {
        render(selectedRegion = US_915, isConfiguring = true)
        assertState(
            name = "TncConfigurationStep-configuringInProgress",
            state =
                "a configuration write in flight: the primary action has swapped its label for the " +
                    "spinner caption, every region chip, every preset card and the skip action are " +
                    "disabled, and the region recap is still visible",
            content =
                listOf(
                    "Configuring...",
                    "915.000 MHz",
                    "Long Fast",
                ),
            forbidden = listOf("Apply Configuration", "Frequency (MHz)"),
        )
    }

    @Test
    fun configuringWithAdvancedOpen_matchesSemanticsSnapshot() {
        render(selectedRegion = US_915, isConfiguring = true)
        openAdvanced()
        assertState(
            name = "TncConfigurationStep-configuringWithAdvancedOpen",
            state =
                "the advanced form open while a write is in flight: all five override fields are still " +
                    "listed with their values and are locked against editing, and the primary action " +
                    "still reads as the in-flight caption",
            content =
                listOf(
                    "Frequency (MHz)",
                    "BW (kHz)",
                    "SF (7-12)",
                    "CR (5-8)",
                    "TX Power (dBm)",
                    "Configuring...",
                ),
            forbidden = listOf("Apply Configuration"),
        )
    }

    @Test
    fun configurationFailed_matchesSemanticsSnapshot() {
        render(selectedRegion = US_915, configError = "TNC did not acknowledge the configuration")
        assertState(
            name = "TncConfigurationStep-configurationFailed",
            state =
                "a failed configuration write: an error card carries the reported message verbatim " +
                    "between the modem presets and the actions, and both actions stay available so the " +
                    "user can retry or move on",
            content =
                listOf(
                    "TNC did not acknowledge the configuration",
                    "Apply Configuration",
                    "Skip (configure later)",
                ),
            forbidden = listOf("Configuring..."),
        )
    }

    @Test
    fun standaloneTransportBranch_matchesSemanticsSnapshot() {
        render(isStandaloneConfig = true, selectedRegion = EU_868_L, selectedPreset = ModemPreset.SHORT_FAST)
        assertState(
            name = "TncConfigurationStep-standaloneTransportBranch",
            state =
                "the standalone entry (configured from settings rather than straight after a flash): " +
                    "the transport-configuration heading replaces the flash-successful one and the " +
                    "secondary action is Cancel instead of Skip, because there is no flash to walk away " +
                    "from; the recap shows the Europe 868 band's own frequency and power limits",
            content =
                listOf(
                    "Transport Configuration",
                    "Europe 865-868 MHz",
                    "866.500 MHz",
                    "TX: 14 dBm (max 14)",
                    "Short Fast",
                    "Cancel",
                ),
            forbidden = listOf("Flash Successful", "Skip (configure later)"),
        )
    }

    private fun render(
        isConfiguring: Boolean = false,
        configError: String? = null,
        isStandaloneConfig: Boolean = false,
        selectedRegion: FrequencyRegion? = null,
        selectedPreset: ModemPreset = ModemPreset.DEFAULT,
    ) {
        composeRule.setContent {
            MaterialTheme {
                TncConfigurationStep(
                    frequencyMhz = "915.0",
                    bandwidthKhz = "250",
                    spreadingFactor = "11",
                    codingRate = "5",
                    txPower = "17",
                    isConfiguring = isConfiguring,
                    configError = configError,
                    isStandaloneConfig = isStandaloneConfig,
                    selectedRegion = selectedRegion,
                    selectedPreset = selectedPreset,
                    onRegionSelected = {},
                    onPresetSelected = {},
                    onFrequencyChanged = {},
                    onBandwidthChanged = {},
                    onSpreadingFactorChanged = {},
                    onCodingRateChanged = {},
                    onTxPowerChanged = {},
                    onApply = {},
                    onSkip = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    /** Opens the override form the same way a user does: the step keeps that open/closed state itself. */
    private fun openAdvanced() {
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Advanced Settings"))
        composeRule.onNodeWithText("Advanced Settings").performClick()
        composeRule.waitForIdle()
    }

    private fun assertState(
        name: String,
        state: String,
        content: List<String>,
        forbidden: List<String>,
    ) {
        val tree = composeRule.onRoot().snapshotTree()
        for (needle in content) {
            assertTrue("Semantics tree is missing '$needle':\n$tree", tree.contains(needle))
        }
        for (needle in forbidden) {
            assertTrue("Semantics tree must not contain '$needle':\n$tree", !tree.contains(needle))
        }
        assertSnapshot(name = name, state = state, tree = tree)
    }

    private fun assertSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = snapshotFile(name)
        val contents = "# $state\n${tree.trimEnd()}\n"
        if (recordRequested()) {
            file.parentFile?.mkdirs()
            file.writeText(contents, Charsets.UTF_8)
            return
        }
        assertTrue(
            "Semantics snapshot '${file.path}' is missing. Re-run with -PrecordTexts to record it.",
            file.exists(),
        )
        assertEquals(
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional)",
            file.readText(Charsets.UTF_8).trim(),
            contents.trim(),
        )
    }

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** Resolves the snapshot dir from the repo root, whatever the test task's working dir is. */
    private fun snapshotFile(name: String): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }

    companion object {
        /** The first common chip and the widest power limits (`RNodeRegionalPreset.kt:276-286`). */
        private val US_915: FrequencyRegion = FrequencyRegions.regions.first { it.id == "us_915" }

        /** The Europe 868 sub-band L region: 1% duty cycle, 14 dBm default and ceiling. */
        private val EU_868_L: FrequencyRegion = FrequencyRegions.regions.first { it.id == "eu_868_l" }
    }
}
