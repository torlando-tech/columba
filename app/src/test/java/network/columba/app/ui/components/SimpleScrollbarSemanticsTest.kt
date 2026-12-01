package network.columba.app.ui.components

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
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
 * Layer A for `Modifier.simpleVerticalScrollbar`
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1). The modifier is
 * drawing-only — it renders the thumb in `drawWithContent` and contributes no
 * semantics of its own — so the unit under test is the host: a `LazyColumn` the
 * modifier is applied to, declared here in the test file, whose tree is recorded.
 *
 * What this pins for the eventual `:ui` extraction: applying the modifier neither
 * adds nor removes a single semantics node (a thumb that became an accessibility
 * element, or a `semantics {}` block bolted onto the draw modifier, fails here),
 * and the host list keeps rendering its rows in order. The thumb's own geometry
 * and visibility are pinned as pixels in `SimpleScrollbarTest`.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SimpleScrollbarSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun overflowingHost_matchesSemanticsSnapshot() {
        val state = LazyListState()
        composeRule.setContent {
            MaterialTheme {
                ScrollbarHost(state = state, itemCount = OVERFLOWING_ITEMS)
            }
        }
        composeRule.waitForIdle()
        val tree = hostTree()
        assertSnapshot(
            name = "SimpleScrollbar",
            state =
                "Host at rest: 200 x 60dp rows in a 200x300dp viewport with " +
                    "Modifier.simpleVerticalScrollbar applied; first 5 rows visible",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            "Row 0",
            "Row 1",
            "Row 4",
        )
    }

    @Test
    fun allContentVisibleHost_matchesSemanticsSnapshot() {
        val state = LazyListState()
        composeRule.setContent {
            MaterialTheme {
                ScrollbarHost(state = state, itemCount = ALL_VISIBLE_ITEMS)
            }
        }
        composeRule.waitForIdle()
        val tree = hostTree()
        assertSnapshot(
            name = "SimpleScrollbar-allVisible",
            state =
                "Short list whose content fits the viewport exactly (the scrollbar's " +
                    "thumb-unscaled branch): 5 rows, 200x300dp viewport",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            "Row 0",
            "Row 4",
        )
    }

    /** The host subtree; the modifier must contribute no node of its own to it. */
    private fun hostTree(): String {
        val collection = composeRule.onAllNodes(isRoot())
        val count = collection.fetchSemanticsNodes().size
        // REMOVE-AFTER-#1332 — ripple/autofill data leaks a per-JVM identity hash
        // (AndroidFillableData@…); normalized() folds it so recording and
        // comparison agree across runs.
        val trees = (0 until count).map { collection[it].snapshotTree().normalized() }
        val hostTrees = trees.filter { it.contains("Row 0") }
        assertTrue(
            "No semantics root carried the host list rows; the snapshot captured the wrong root.",
            hostTrees.isNotEmpty(),
        )
        return hostTrees.joinToString("\n")
    }

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the [expected] strings the host is supposed to expose.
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
        const val ALL_VISIBLE_ITEMS = 5

        const val OVERFLOWING_ITEMS = 200
    }
}

/**
 * Test-only host: `Modifier.simpleVerticalScrollbar` draws a thumb over the list
 * it is applied to and renders nothing on its own, so it is characterized through
 * this `LazyColumn` ([itemCount] rows, each 60dp, in a fixed 200x300dp frame).
 */
@Composable
private fun ScrollbarHost(
    state: LazyListState,
    itemCount: Int,
) {
    Box(
        modifier =
            Modifier
                .size(width = HOST_WIDTH_DP.dp, height = HOST_HEIGHT_DP.dp)
                .background(Color.White)
                .testTag(HOST_TAG),
    ) {
        LazyColumn(
            state = state,
            modifier =
                Modifier
                    .fillMaxSize()
                    .simpleVerticalScrollbar(state = state),
        ) {
            items(itemCount) { index ->
                Text(
                    text = "Row $index",
                    color = Color.Black,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(ROW_HEIGHT_DP.dp)
                            .background(Color.White),
                )
            }
        }
    }
}

private const val HOST_TAG = "simple-scrollbar-host"
private const val HOST_WIDTH_DP = 200
private const val HOST_HEIGHT_DP = 300
private const val ROW_HEIGHT_DP = 60
