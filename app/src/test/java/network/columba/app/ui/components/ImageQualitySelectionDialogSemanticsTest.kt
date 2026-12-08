package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.data.model.ImageCompressionPreset
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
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
 * [androidx.compose.material3.AlertDialog], which composes into its own window;
 * the golden is taken through the shared `snapshotAllWindows()` helper, which
 * dumps every window deterministically. [assertSnapshotHasContent] still fails
 * the test loudly if the captured tree is an empty scaffold rather than the
 * dialog.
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
        val tree = composeRule.snapshotAllWindows()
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

    private companion object {
        const val TITLE = "Choose Image Quality"
        const val SEND_LABEL = "Send"
        const val CANCEL_LABEL = "Cancel"
    }
}
