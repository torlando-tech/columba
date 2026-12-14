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
import network.columba.app.data.model.ModemPreset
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
 * Layer A for [ModemPresetStep] (`.scratch/ui-extraction-harness/plan-harness.md` §2):
 * the merged accessibility tree of the LazyColumn over the real
 * [ModemPreset.entries] list with a ViewModel seam pinned to two states — the
 * default selection (`RNodeWizardState.selectedModemPreset` is non-null and
 * defaults to `ModemPreset.DEFAULT == LONG_FAST`, so a null selection is
 * unreachable in this step) and a moved selection, proving the check indicator
 * and the Recommended chip follow the state.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `ui/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ModemPresetStepSemanticsTest {
    private var lastRenderedState = RNodeWizardState()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    companion object {
        private val DEFAULT_INDEX = ModemPreset.entries.indexOf(ModemPreset.DEFAULT)
        private val LAST_INDEX = ModemPreset.entries.size - 1
    }

    @Test
    fun selectedDefault_matchesSemanticsSnapshot() {
        render(RNodeWizardState())
        // the list is lazy: bring the DEFAULT row into the viewport first
        // (Wave-2 recipe #1), so the golden pins its selection affordances
        composeRule.onNode(hasScrollAction()).performScrollToIndex(DEFAULT_INDEX)
        val tree = rootTree()
        assertSnapshot(
            name = "ModemPresetStep-selectedDefault",
            state = "default wizard state: LONG_FAST selected (check indicator), Recommended chip on the DEFAULT row, SF/BW/CR chips",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Select Modem Preset",
            "Long Fast",
            "Recommended",
            "SF11",
            "250 kHz",
            "4/5",
            "Selected",
        )
    }

    @Test
    fun selectionMoved_matchesSemanticsSnapshot() {
        render(RNodeWizardState(selectedModemPreset = ModemPreset.LONG_SLOW))
        composeRule.onNode(hasScrollAction()).performScrollToIndex(LAST_INDEX)
        val tree = rootTree()
        assertSnapshot(
            name = "ModemPresetStep-selectionMoved",
            state = "selection moved to LONG_SLOW (scrolled to the list end): check indicator follows the state; the Recommended chip lives on the DEFAULT row, outside this viewport",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Long Slow",
            "Maximum range, slowest speed",
            "SF12",
            "125 kHz",
            "4/8",
        )
    }

    private fun render(state: RNodeWizardState) {
        val viewModel = mockk<RNodeWizardActions>()
        lastRenderedState = state
        every { viewModel.getModemPresets() } returns ModemPreset.entries
        composeRule.setContent {
            MaterialTheme {
                ModemPresetStep(state = lastRenderedState, actions = viewModel)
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
