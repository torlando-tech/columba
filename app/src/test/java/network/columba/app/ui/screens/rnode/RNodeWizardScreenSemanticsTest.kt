package network.columba.app.ui.screens.rnode

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.mockk.mockk
import androidx.compose.runtime.collectAsState
import network.columba.app.viewmodel.RNodeWizardState
import network.columba.app.data.model.FrequencyRegions
import network.columba.app.repository.InterfaceRepository
import network.columba.app.service.InterfaceConfigManager
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.RNodeWizardViewModel
import network.columba.app.viewmodel.WizardStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A for [RNodeWizardScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §2): one merged-accessibility
 * golden per wizard step, driven by the real [RNodeWizardViewModel] advanced via
 * its own `goToNextStep()` — the wizard's contract is step rendering, so per-step
 * trees beat one mega-tree. The real ViewModel over mocked repositories is the
 * construction precedent of `RNodeWizardViewModelTest`; nothing here needs live
 * BLE/USB state (scans only start on user actions, never during composition).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RNodeWizardScreenSemanticsTest {

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private lateinit var viewModel: RNodeWizardViewModel

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        viewModel = RNodeWizardViewModel(context, mockk<InterfaceRepository>(), mockk<InterfaceConfigManager>())
        // Steps past REGION_SELECTION render from the selected region; without one,
        // FrequencySlotStep returns before drawing any controls and the review step
        // skips its region summary, so those goldens would pin empty scaffolds.
        viewModel.selectFrequencyRegion(FrequencyRegions.findById("us_915")!!)
    }

    @Test
    fun deviceDiscoveryStep_matchesSemanticsSnapshot() {
        renderAndSettle()
        val tree = rootTree()
        assertSnapshot(
            name = "RNodeWizardScreen-deviceDiscovery",
            state = "step 1 DEVICE_DISCOVERY: 'Select RNode Device' title, connection-type choices, Next disabled (nothing selected)",
            tree = tree,
        )
        assertTreeHasContent(tree, "Select RNode Device", "Next")
    }

    @Test
    fun regionSelectionStep_matchesSemanticsSnapshot() {
        advance(WizardStep.REGION_SELECTION)
        renderAndSettle()
        val tree = rootTree()
        assertSnapshot(
            name = "RNodeWizardScreen-regionSelection",
            state = "step 2 REGION_SELECTION: 'Choose Region' title with the region list rendered from the ViewModel",
            tree = tree,
        )
        assertTreeHasContent(tree, "Choose Region", "Back")
    }

    @Test
    fun modemPresetStep_matchesSemanticsSnapshot() {
        advance(WizardStep.MODEM_PRESET)
        renderAndSettle()
        val tree = rootTree()
        assertSnapshot(
            name = "RNodeWizardScreen-modemPreset",
            state = "step 3 MODEM_PRESET: 'Select Modem Preset' title with the modem-preset list from the ViewModel",
            tree = tree,
        )
        assertTreeHasContent(tree, "Select Modem Preset", "Back")
    }

    @Test
    fun frequencySlotStep_matchesSemanticsSnapshot() {
        advance(WizardStep.FREQUENCY_SLOT)
        renderAndSettle()
        val tree = rootTree()
        assertSnapshot(
            name = "RNodeWizardScreen-frequencySlot",
            state = "step 4 FREQUENCY_SLOT for the us_915 region: 'Select Frequency Slot' title with slot controls from the ViewModel",
            tree = tree,
        )
        assertTreeHasContent(tree, "Select Frequency Slot", "Back", "Slot 9", "of 104 available slots")
    }

    @Test
    fun reviewConfigureStep_matchesSemanticsSnapshot() {
        advance(WizardStep.REVIEW_CONFIGURE)
        renderAndSettle()
        val tree = rootTree()
        assertSnapshot(
            name = "RNodeWizardScreen-reviewConfigure",
            state = "step 5 REVIEW_CONFIGURE: 'Review Settings' title, config summary, Save button",
            tree = tree,
        )
        assertTreeHasContent(tree, "Review Settings", "Save", "Back", "915.0 MHz", "Slot 50")
    }

    @Test
    fun reviewTransportMode_matchesSemanticsSnapshot() {
        viewModel.enableTransportMode()
        advance(WizardStep.REVIEW_CONFIGURE)
        renderAndSettle()
        val tree = rootTree()
        assertSnapshot(
            name = "RNodeWizardScreen-reviewTransportMode",
            state = "step 5 REVIEW_CONFIGURE with transportMode: 'Review Transport Config' title and 'Enable Transport' action replace the save flow",
            tree = tree,
        )
        assertTreeHasContent(tree, "Review Transport Config", "Enable Transport")
    }

    /** Walks the real ViewModel forward; the step transition animation must settle before snapshots. */
    private fun advance(target: WizardStep) {
        while (viewModel.state.value.currentStep != target) {
            viewModel.goToNextStep()
        }
    }

    private fun renderAndSettle() {
        composeRule.setContent {
            MaterialTheme {
                RNodeWizardScreen(
                    onNavigateBack = {},
                    onComplete = {},
                    state = viewModel.state.collectAsState().value,
                    actions = viewModel,
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(1000)
        composeRule.waitForIdle()
    }

    /** The merged tree of the single rendered composition root. */
    private fun rootTree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the [expected] strings the state is supposed to expose, not just an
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
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }
}
