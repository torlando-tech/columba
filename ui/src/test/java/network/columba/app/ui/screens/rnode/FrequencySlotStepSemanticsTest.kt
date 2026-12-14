package network.columba.app.ui.screens.rnode

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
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
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.RNodeWizardState
import network.columba.app.ui.screens.rnode.RNodeWizardActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A for the RNode wizard's frequency-slot step
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the merged accessibility tree in
 * the two states the step is defined by.
 *
 * - `-validSlot` (slot 5): the whole step — header naming the band, the current-selection
 *   card announcing `Slot 5`, its frequency and the slot budget, the spectrum section with
 *   its two band-edge labels, the slot picker with its `Decrease slot` / `Increase slot`
 *   controls, the community presets, and the Meshtastic list to avoid.
 * - `-meshtasticWarning` (slot 20): the same tree with the interference warning card
 *   injected (`Meshtastic Interference` plus a body naming the offending slot) and the
 *   aligned preset reporting itself selected (`ContentDescription = 'Selected'`), which is
 *   the semantics-visible half of the selection highlight.
 *
 * The warning card is the step's only safety message — picking a Meshtastic slot means a
 * user silently jams a local mesh — so its presence here, and its absence in the first
 * golden, is the point of the pair. The cards' container colors (error vs primary
 * container) and the spectrum bar's drawing are not announced and are out of reach.
 *
 * The view model is a strict mock with `getFrequencyForSlot` answering through the
 * production calculator, so the numbers in these goldens are the real ones.
 *
 * Record mode: `-PrecordTexts` rewrites the files under `ui/src/test/resources/semantics/`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FrequencySlotStepSemanticsTest {
    private var lastRenderedState = RNodeWizardState()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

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
            cityOrRegion = "Aligned City",
            frequency = FREQUENCY_SLOT_20,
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
            frequency = FREQUENCY_OFF_GRID,
            bandwidth = BANDWIDTH,
            spreadingFactor = 11,
            codingRate = 5,
            descriptionRes = R.string.preset_desc_us_chicago,
        )

    private fun render(slot: Int) {
        val viewModel = mockk<RNodeWizardActions>()
        lastRenderedState = RNodeWizardState(
                    selectedFrequencyRegion = region,
                    selectedModemPreset = ModemPreset.LONG_FAST,
                    selectedSlot = slot,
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
    }

    @Test
    fun validSlot_matchesSemanticsSnapshot() {
        render(slot = SLOT_VALID)

        val tree = composeRule.onRoot().snapshotTree()
        assertSnapshot(
            name = "FrequencySlotStep-validSlot",
            state =
                "FrequencySlotStep(us_915, slot = 5, no custom frequency): header naming the band, " +
                    "the Slot 5 selection card with its frequency and slot budget, the spectrum " +
                    "section, the slot picker, the community presets and the Meshtastic list",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            TITLE,
            "Slot $SLOT_VALID",
            FREQUENCY_903_TEXT,
            "of $NUM_SLOTS available slots",
            SPECTRUM,
            DECREASE,
            INCREASE,
            POPULAR,
            ALIGNED_CITY,
            MESHTASTIC_SECTION,
            NOVA_DESCRIPTION,
        )
        assertFalse(
            "a slot clear of Meshtastic must not show the interference warning; tree was:\n$tree",
            tree.contains(WARNING_TITLE),
        )
    }

    @Test
    fun meshtasticWarning_matchesSemanticsSnapshot() {
        render(slot = SLOT_WARN)

        val tree = composeRule.onRoot().snapshotTree()
        assertSnapshot(
            name = "FrequencySlotStep-meshtasticWarning",
            state =
                "FrequencySlotStep(us_915, slot = 20): the same step with the Meshtastic " +
                    "interference warning card and the slot-aligned preset reporting itself selected",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            TITLE,
            WARNING_TITLE,
            "Slot $SLOT_WARN overlaps with Meshtastic",
            "Slot $SLOT_WARN",
            FREQUENCY_907_TEXT,
            SELECTED,
        )
    }

    /** Guards against a snapshot of the wrong node: the tree must still name [expected]. */
    private fun assertSnapshotHasContent(
        tree: String,
        vararg expected: String,
    ) {
        val missing = expected.filterNot { tree.contains(it) }
        assertTrue(
            "Semantics snapshot is missing $missing; the captured tree was:\n$tree",
            missing.isEmpty(),
        )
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
        return File(dir, "ui/src/test/resources/semantics/$name.txt")
    }

    private companion object {
        const val BANDWIDTH = 250_000

        const val NUM_SLOTS = 104

        const val SLOT_VALID = 5

        const val SLOT_WARN = 20

        const val FREQUENCY_SLOT_20 = 907_125_000L

        const val FREQUENCY_OFF_GRID = 903_300_000L

        const val FREQUENCY_903_TEXT = "903.375 MHz"

        const val FREQUENCY_907_TEXT = "907.125 MHz"

        const val TITLE = "Select Frequency Slot"

        const val SPECTRUM = "Frequency Spectrum"

        const val POPULAR = "Popular RNode Frequencies"

        const val MESHTASTIC_SECTION = "Meshtastic Frequencies (Avoid)"

        const val NOVA_DESCRIPTION = "Avoid - Northern Virginia Meshtastic mesh"

        const val WARNING_TITLE = "Meshtastic Interference"

        const val SELECTED = "Selected"

        const val DECREASE = "Decrease slot"

        const val INCREASE = "Increase slot"

        const val ALIGNED_CITY = "Aligned City"
    }
}
