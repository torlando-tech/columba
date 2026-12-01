package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.service.SyncProgress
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
 * Layer A for the propagation-node sync sheet
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the merged accessibility
 * tree of [SyncStatusBottomSheet] recorded as text, so a later extraction of
 * `ui/components` into `:ui` can be shown to expose the same nodes — the header,
 * the per-state title/subtitle pair, and the progress percentage that only
 * appears once a download has begun.
 *
 * The sheet is a [androidx.compose.material3.ModalBottomSheet], whose content may
 * live in a window the plain test root does not cover. Rather than grab one root
 * blindly (which can capture an empty host window instead of the sheet), this test
 * walks every reachable semantics root — the same treatment [TextGoldens] uses for
 * dialogs/popups — and keeps only the roots that actually carry the sheet header,
 * so a snapshot that captured the wrong (empty) tree fails loudly instead of
 * recording a blank golden.
 *
 * Record mode follows the text-goldens convention ([TextGoldens]): run the
 * unit-test task with `-PrecordTexts` to rewrite the files under
 * `app/src/test/resources/semantics/` instead of asserting against them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SyncStatusBottomSheetSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val composeTestRule get() = composeRule

    @Test
    fun idleSheet_matchesSemanticsSnapshot() {
        renderSheet(SyncProgress.Idle)
        val tree = sheetTree()
        assertSnapshot(
            name = "SyncStatusBottomSheet-idle",
            state = "Idle: header, 'Ready' title and 'Not currently syncing' subtitle, no progress bar",
            tree = tree,
        )
        assertSnapshotHasContent(tree, titleText(), resText(R.string.sync_sheet_ready), resText(R.string.sync_sheet_ready_sub))
    }

    @Test
    fun startingSheet_matchesSemanticsSnapshot() {
        renderSheet(SyncProgress.Starting)
        val tree = sheetTree()
        assertSnapshot(
            name = "SyncStatusBottomSheet-starting",
            state = "Starting: header, 'Starting sync...' title and 'Initiating connection to relay' subtitle",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            titleText(),
            resText(R.string.sync_sheet_starting),
            resText(R.string.sync_sheet_starting_sub),
        )
    }

    @Test
    fun inProgressWithPercent_matchesSemanticsSnapshot() {
        renderSheet(SyncProgress.InProgress(stateName = "downloading", progress = 0.75f))
        val tree = sheetTree()
        assertSnapshot(
            name = "SyncStatusBottomSheet-inProgress75",
            state = "InProgress downloading 0.75: 'Downloading' title, 'Downloading messages...' subtitle and a 75% label",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            titleText(),
            "Downloading",
            resText(R.string.sync_sheet_state_downloading),
            "75%",
        )
    }

    @Test
    fun inProgressWithoutPercent_matchesSemanticsSnapshot() {
        renderSheet(SyncProgress.InProgress(stateName = "path_requested", progress = 0f))
        val tree = sheetTree()
        assertSnapshot(
            name = "SyncStatusBottomSheet-inProgressNoPercent",
            state = "InProgress path_requested progress 0: 'Path_requested' title and discovery subtitle, no percentage label",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            titleText(),
            "Path_requested",
            resText(R.string.sync_sheet_state_path_requested),
        )
        assertTrue(
            "Zero-progress sheet must not render a percentage label; tree was:\n$tree",
            tree.contains("%").not(),
        )
    }

    @Test
    fun completeSheet_matchesSemanticsSnapshot() {
        renderSheet(SyncProgress.Complete)
        val tree = sheetTree()
        assertSnapshot(
            name = "SyncStatusBottomSheet-complete",
            state = "Complete: header, 'Download complete' title and 'Messages received' subtitle",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            titleText(),
            resText(R.string.sync_sheet_complete),
            resText(R.string.sync_sheet_complete_sub),
        )
    }

    private fun renderSheet(progress: SyncProgress) {
        composeTestRule.setContent {
            MaterialTheme {
                SyncStatusBottomSheet(
                    syncProgress = progress,
                    onDismiss = {},
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                )
            }
        }
        composeTestRule.waitForIdle()
    }

    /**
     * The sheet's merged semantics tree. A [androidx.compose.material3.ModalBottomSheet]
     * can contribute a semantics root separate from the host window, so rather than
     * assume which of [isRoot] the content landed in (grabbing the wrong one records
     * a blank golden) every root is snapshotted and only the roots that actually
     * carry the sheet header are kept — the same dialog/popups handling
     * [TextGoldens.dumpTexts] applies.
     */
    private fun sheetTree(): String {
        val header = titleText()
        val collection = composeTestRule.onAllNodes(isRoot())
        val count = collection.fetchSemanticsNodes().size
        val trees = (0 until count).map { collection[it].snapshotTree() }
        val sheetTrees = trees.filter { it.contains(header) }
        assertTrue(
            "No semantics root carried the sheet header '$header'; the snapshot captured the wrong " +
                "root.\nTrees were:\n${trees.joinToString("\n---\n")}",
            sheetTrees.isNotEmpty(),
        )
        return sheetTrees.joinToString("\n")
    }

    private fun titleText(): String = resText(R.string.sync_sheet_title)

    private fun resText(id: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(id)

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the localized [expected] strings the state is supposed to expose, not
     * just an empty scaffold.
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
}
