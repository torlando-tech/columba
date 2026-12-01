package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import network.columba.app.data.model.ImageCompressionPreset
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
 * Layer A for the image-quality dialog
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the merged accessibility
 * tree of [ImageQualitySelectionDialog] recorded as text, so a later extraction of
 * `ui/components` into `:ui` can be shown to expose the same nodes — the title, the
 * preset rows, and the Cancel / Send buttons — unchanged.
 *
 * The dialog is rendered by the generic `QualitySelectionDialog` inside an
 * [androidx.compose.material3.AlertDialog], whose content may live in a window the
 * plain test root does not cover. Rather than grab one root blindly (which can
 * capture an empty host window instead of the dialog), this test walks every
 * reachable semantics root and keeps only the roots that actually carry the dialog
 * title, so a snapshot that captured the wrong tree fails loudly instead of
 * recording a blank golden.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the file under `app/src/test/resources/semantics/`
 * instead of asserting against it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ImageQualitySelectionDialogSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun defaultDialog_matchesSemanticsSnapshot() {
        renderDialog()
        val tree = dialogTree()
        assertSnapshot(
            name = "ImageQualitySelectionDialog-default",
            state = "Default: single image, MEDIUM recommended, no link state; title 'Choose Image Quality', preset rows, Cancel and Send buttons",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            TITLE,
            "Low",
            SEND_LABEL,
            CANCEL_LABEL,
        )
    }

    private fun renderDialog() {
        composeRule.setContent {
            ImageQualitySelectionDialog(
                recommendedPreset = ImageCompressionPreset.MEDIUM,
                linkState = null,
                transferTimeEstimates = emptyMap(),
                onSelect = {},
                onDismiss = {},
            )
        }
        composeRule.waitForIdle()
    }

    /**
     * The dialog's merged semantics tree. An [androidx.compose.material3.AlertDialog]
     * contributes a semantics root separate from the host window, so rather than
     * assume which root the content landed in (grabbing the wrong one records a blank
     * golden) every root is snapshotted and only the roots that carry the dialog title
     * are kept.
     */
    private fun dialogTree(): String {
        val collection = composeRule.onAllNodes(isRoot())
        val count = collection.fetchSemanticsNodes().size
        // REMOVE-AFTER-#1332 — the preset LazyColumn leaks a per-JVM identity hash
        // into its clip shape (ScrollableClipShape@…) and its clickable rows
        // (AndroidFillableData@…); normalized() folds them so recording and
        // comparison agree across runs.
        val trees = (0 until count).map { collection[it].snapshotTree().normalized() }
        val dialogTrees = trees.filter { it.contains(TITLE) }
        assertTrue(
            "No semantics root carried the dialog title '$TITLE'; the snapshot captured the wrong " +
                "root.\nTrees were:\n${trees.joinToString("\n---\n")}",
            dialogTrees.isNotEmpty(),
        )
        return dialogTrees.joinToString("\n")
    }

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the [expected] strings the dialog is supposed to expose, not just an
     * empty scaffold.
     */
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
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }

    // REMOVE-AFTER-#1332 (W1B recipe, findings/harness-wave1-006-007-013.md §1)
    private fun String.normalized(): String = replace(identityHash) { "${it.groupValues[1]}@<id>" }

    // REMOVE-AFTER-#1332 — identity hashes are ints printed as 1-8 hex digits;
    // anchoring on the closing quote keeps ordinary text that contains '@' out.
    private val identityHash = Regex("""([A-Z][A-Za-z0-9_$.]*)@([0-9a-fA-F]{1,8})(?=')""")

    private companion object {
        const val TITLE = "Choose Image Quality"
        const val SEND_LABEL = "Send"
        const val CANCEL_LABEL = "Cancel"
    }
}
