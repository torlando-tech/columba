package network.columba.app.ui.screens.rnode

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performScrollToIndex
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.ui.R
import network.columba.app.data.model.FrequencyRegion
import network.columba.app.data.model.RNodeRegionalPreset
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.RNodeWizardState
import network.columba.app.ui.screens.rnode.RNodeWizardActions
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
 * Layer A for [RegionSelectionStep] (`.scratch/ui-extraction-harness/plan-harness.md` §2):
 * the merged accessibility tree with a ViewModel seam pinned to three key
 * states — a frequency region selected (check indicator, duty-cycle chip on
 * EU), the popular-presets section expanded over the country list (search
 * field visible, no selection), and a country chosen (back button, preset
 * cards with the selected preset's check and TX/airtime chips).
 *
 * The ViewModel seam returns a small deterministic region/preset list (the
 * real lists are 22 regions / hundreds of presets; the harness characterizes
 * the rendering rules, and the list shape is covered here through the same
 * `items()` call sites). The list is lazy (Wave-2 recipe #1): goldens pin the
 * scrolled viewport that shows the region under test.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `ui/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RegionSelectionStepSemanticsTest {
    private var lastRenderedState = RNodeWizardState()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    companion object {
        val US =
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
        val EU_L =
            FrequencyRegion(
                id = "eu_868_l",
                name = "Europe 865-868 MHz (1%)",
                frequencyStart = 865_000_000,
                frequencyEnd = 868_000_000,
                maxTxPower = 14,
                defaultTxPower = 14,
                dutyCycle = 1,
                descriptionRes = R.string.region_desc_eu_868_l,
            )
        val US_DEFAULT_PRESET =
            RNodeRegionalPreset(
                id = "us_default_test",
                countryCode = "US",
                countryName = "United States",
                cityOrRegion = null,
                frequency = 915_000_000,
                bandwidth = 500_000,
                spreadingFactor = 9,
                codingRate = 7,
                descriptionRes = R.string.region_desc_us_915,
            )
        val BERLIN_PRESET =
            RNodeRegionalPreset(
                id = "de_berlin_test",
                countryCode = "DE",
                countryName = "Germany",
                cityOrRegion = "Berlin",
                frequency = 869_500_000,
                bandwidth = 125_000,
                spreadingFactor = 12,
                codingRate = 8,
                txPower = 20,
                longTermAirtimeLimit = 10,
                descriptionRes = R.string.modem_desc_long_slow,
            )
        val REGIONS = listOf(US, EU_L)
        private val COUNTRIES = listOf("Germany", "United States")
        val US_PRESETS = listOf(US_DEFAULT_PRESET, BERLIN_PRESET)

        // LazyColumn item layout (section expanded, country list):
        // 0-1 regions, 2 custom, 3 divider, 4 header, 5 search, 6-7 countries, 8 spacer
        private const val LAST_ROW_INDEX = 7
    }

    @Test
    fun regionSelected_matchesSemanticsSnapshot() {
        render(RNodeWizardState(selectedFrequencyRegion = US))
        val tree = rootTree()
        assertSnapshot(
            name = "RegionSelectionStep-regionSelected",
            state = "US region selected: check indicator on the US card, no duty chip (100% duty), EU card carries its 1% duty chip",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Select Frequency Region",
            "US / Americas (915 MHz)",
            "902-928 MHz ISM band",
            "30 dBm",
            "Selected",
            "Europe 865-868 MHz (1%)",
            "1% duty",
        )
    }

    @Test
    fun presetsExpandedCountryList_matchesSemanticsSnapshot() {
        render(RNodeWizardState(showPopularPresets = true))
        // the expanded-section header (with its Collapse indicator) first, at
        // its own viewport position; then the golden pins the search field +
        // country list
        composeRule.onNode(hasScrollAction()).performScrollToIndex(4)
        assertTreeHasContent(rootTree(), "Popular Local Presets", "Collapse")
        composeRule.onNode(hasScrollAction()).performScrollToIndex(LAST_ROW_INDEX)
        val tree = rootTree()
        assertSnapshot(
            name = "RegionSelectionStep-presetsExpandedCountryList",
            state = "popular presets expanded, no country selected: collapsible header (Collapse indicator), search field, country list",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Search countries",
            "Germany",
            "United States",
        )
    }

    @Test
    fun countrySelected_matchesSemanticsSnapshot() {
        render(
            RNodeWizardState(
                showPopularPresets = true,
                selectedCountry = "United States",
                selectedPreset = BERLIN_PRESET,
            ),
        )
        // bring the country header row (index 5 in this layout) into view; the
        // preset rows follow within the composed window
        composeRule.onNode(hasScrollAction()).performScrollToIndex(5)
        val tree = rootTree()
        assertSnapshot(
            name = "RegionSelectionStep-countrySelected",
            state =
                "United States chosen: back button + country header replace the search field, " +
                    "preset cards render (default preset unlabelled, Berlin with TX-power and " +
                    "LT-airtime chips, check indicator follows selectedPreset)",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Back to countries",
            "United States",
            "Default",
            "Berlin",
            "SF9",
            "500 kHz",
            "20 dBm",
            "10% LT",
            "Selected",
        )
    }

    private fun render(state: RNodeWizardState) {
        val viewModel = mockk<RNodeWizardActions>()
        lastRenderedState = state
        every { viewModel.getFrequencyRegions() } returns REGIONS
        every { viewModel.getFilteredCountries() } returns COUNTRIES
        every { viewModel.getPresetsForSelectedCountry() } returns US_PRESETS
        composeRule.setContent {
            MaterialTheme {
                RegionSelectionStep(state = lastRenderedState, actions = viewModel)
            }
        }
        composeRule.waitForIdle()
    }

    /** The merged tree of the single rendered composition root. */
    private fun rootTree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the expected strings the state is supposed to expose, not just an
     * empty scaffold.
     */
    private fun assertTreeHasContent(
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
}
