package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
 * Layer A for the single-contact location-share sheet
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the merged accessibility
 * tree of [QuickShareLocationBottomSheet] recorded as text, so a later extraction
 * of `ui/components` into `:ui` can be shown to expose the same nodes — the
 * title, the "with <contact>" subtitle, the duration label, all five duration
 * chips and the Start Sharing button — in the same selected state.
 *
 * The sheet is a [androidx.compose.material3.ModalBottomSheet], whose content may
 * live in a window the plain test root does not cover. Rather than grab one root
 * blindly (which can capture an empty host window instead of the sheet), this test
 * walks every reachable semantics root — the same treatment [TextGoldens] uses for
 * dialogs/popups — and keeps only the roots that actually carry the sheet title, so
 * a snapshot that captured the wrong (empty) tree fails loudly instead of
 * recording a blank golden.
 *
 * Record mode follows the text-goldens convention ([TextGoldens]): run the
 * unit-test task with `-PrecordTexts` to rewrite the files under
 * `app/src/test/resources/semantics/` instead of asserting against them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class QuickShareLocationBottomSheetSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun defaultSheet_matchesSemanticsSnapshot() {
        renderSheet()
        val tree = sheetTree()
        assertSnapshot(
            name = "QuickShareLocationBottomSheet-default",
            state = "Default: title, 'with Alice' subtitle, duration label, all five chips with '1 hour' selected, enabled Start Sharing",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            SHEET_TITLE,
            "with Alice",
            "Duration:",
            "15 min",
            "1 hour",
            "4 hours",
            "Until midnight",
            "Until I stop",
            "Start Sharing",
        )
        composeRule.onNodeWithText("1 hour").assertIsSelected()
    }

    @Test
    fun selectingFifteenMinutes_matchesSemanticsSnapshot() {
        renderSheet()
        composeRule.onNodeWithText("15 min").performClick()
        composeRule.waitForIdle()
        val tree = sheetTree()
        assertSnapshot(
            name = "QuickShareLocationBottomSheet-duration15Min",
            state = "After tapping the '15 min' chip: the selected state has moved off '1 hour' onto '15 min'",
            tree = tree,
        )
        assertSnapshotHasContent(tree, SHEET_TITLE, "15 min", "Start Sharing")
        composeRule.onNodeWithText("15 min").assertIsSelected()
    }

    private fun renderSheet() {
        composeRule.setContent {
            MaterialTheme {
                QuickShareLocationBottomSheet(
                    contactName = "Alice",
                    onDismiss = {},
                    onStartSharing = {},
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                )
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * The sheet's merged semantics tree. A [androidx.compose.material3.ModalBottomSheet]
     * can contribute a semantics root separate from the host window, so rather than
     * assume which of [isRoot] the content landed in (grabbing the wrong one records
     * a blank golden) every root is snapshotted and only the roots that actually
     * carry the sheet title are kept — the same dialog/popups handling
     * [TextGoldens.dumpTexts] applies.
     */
    private fun sheetTree(): String {
        val collection = composeRule.onAllNodes(isRoot())
        val count = collection.fetchSemanticsNodes().size
        val trees = (0 until count).map { collection[it].snapshotTree() }
        val sheetTrees = trees.filter { it.contains(SHEET_TITLE) }
        assertTrue(
            "No semantics root carried the sheet title '$SHEET_TITLE'; the snapshot captured the wrong " +
                "root.\nTrees were:\n${trees.joinToString("\n---\n")}",
            sheetTrees.isNotEmpty(),
        )
        return sheetTrees.joinToString("\n")
    }

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the [expected] strings the sheet is supposed to expose, not just an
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

    private companion object {
        const val SHEET_TITLE = "Share your location"
    }
}
