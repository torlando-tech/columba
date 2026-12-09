package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
 * Layer A for the wizard card and bottom bar
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the merged accessibility
 * trees of [CustomSettingsCard] and [WizardBottomBar] recorded as text, so a later
 * extraction of `ui/components` into `:ui` can be shown to expose the same nodes —
 * the title/description pair, the "Selected" check the selected card announces,
 * and the action button with the `Enabled` state and indeterminate progress node
 * the can-proceed / is-saving guards drive.
 *
 * Record mode follows the text-goldens convention ([TextGoldens]): run the
 * unit-test task with `-PrecordTexts` to rewrite the files under
 * `app/src/test/resources/semantics/` instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WizardComponentsSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun unselectedCard_matchesSemanticsSnapshot() {
        renderCard(isSelected = false)
        val tree = rootTree()
        assertSnapshot(
            name = "WizardComponents-cardUnselected",
            state = "CustomSettingsCard(isSelected = false): title + description, no announced 'Selected' check",
            tree = tree,
        )
        assertTreeHasContent(tree, "Custom Settings", "Enter your own server details")
        assertTreeLacksContent(tree, "Selected")
    }

    @Test
    fun selectedCard_matchesSemanticsSnapshot() {
        renderCard(isSelected = true)
        val tree = rootTree()
        assertSnapshot(
            name = "WizardComponents-cardSelected",
            state = "CustomSettingsCard(isSelected = true): same title/description plus the announced 'Selected' check icon",
            tree = tree,
        )
        assertTreeHasContent(tree, "Custom Settings", "Enter your own server details", "Selected")
    }

    @Test
    fun barNextStep_matchesSemanticsSnapshot() {
        render {
            WizardBottomBar(
                currentStepIndex = 0,
                totalSteps = 2,
                buttonText = "Next",
                canProceed = true,
                isSaving = false,
                onButtonClick = {},
            )
        }
        val tree = rootTree()
        assertSnapshot(
            name = "WizardComponents-barNextStep",
            state = "WizardBottomBar step 1 of 2, canProceed, not saving: enabled 'Next' button, no progress node",
            tree = tree,
        )
        assertTreeHasContent(tree, "Next")
        assertTreeLacksContent(tree, "ProgressBarRange")
    }

    @Test
    fun barSaving_matchesSemanticsSnapshot() {
        render {
            WizardBottomBar(
                currentStepIndex = 1,
                totalSteps = 2,
                buttonText = "Save",
                canProceed = true,
                isSaving = true,
                onButtonClick = {},
            )
        }
        val tree = rootTree()
        assertSnapshot(
            name = "WizardComponents-barSaving",
            state = "WizardBottomBar saving: indeterminate progress node beside the 'Save' label, button disabled",
            tree = tree,
        )
        assertTreeHasContent(tree, "Save", "ProgressBarRange")
    }

    private fun renderCard(isSelected: Boolean) {
        render {
            CustomSettingsCard(
                title = "Custom Settings",
                description = "Enter your own server details",
                isSelected = isSelected,
                onClick = {},
            )
        }
    }

    private fun render(content: @Composable () -> Unit) {
        composeRule.setContent {
            MaterialTheme {
                content()
            }
        }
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

    private fun assertTreeLacksContent(
        tree: String,
        vararg forbidden: String,
    ) {
        val present = forbidden.filter { tree.contains(it) }
        assertTrue(
            "Semantics snapshot must not contain $present; the captured tree was:\n$tree",
            present.isEmpty(),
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

    /** Same record switch as [TextGoldens]: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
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
