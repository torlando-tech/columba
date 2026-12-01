package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.runtime.Composable
import network.columba.app.R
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
 * Layer A for [SearchFilterSummary] and [SearchNoResultsState]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the merged accessibility
 * trees of the chip summary with and without a match count, and of the
 * matched-nothing empty state — recorded as text under
 * `app/src/test/resources/semantics/`.
 *
 * Record mode follows the text-goldens convention ([TextGoldens]): run the
 * unit-test task with `-PrecordTexts` to rewrite the files under
 * `app/src/test/resources/semantics/` instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SearchFilterSummarySemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun chipWithCount_matchesSemanticsSnapshot() {
        render {
            SearchFilterSummary(
                query = "nomad",
                matchCount = 3,
                onClearSearch = {},
            )
        }
        val tree = rootTree()
        assertSnapshot(
            name = "SearchFilterSummary-withCount",
            state = "query 'nomad' with 3 matches: 'Filtering: \"nomad\"' chip (close icon) plus the plural count label",
            tree = tree,
        )
        assertTreeHasContent(tree, "Filtering: \"nomad\"", "Clear search", "3 matches")
    }

    @Test
    fun chipWithoutCount_matchesSemanticsSnapshot() {
        render {
            SearchFilterSummary(
                query = "nomad",
                matchCount = null,
                onClearSearch = {},
            )
        }
        val tree = rootTree()
        assertSnapshot(
            name = "SearchFilterSummary-withoutCount",
            state = "query 'nomad' while the count is unavailable: chip only, no count text",
            tree = tree,
        )
        assertTreeHasContent(tree, "Filtering: \"nomad\"", "Clear search")
        assertTreeLacksContent(tree, "match")
    }

    @Test
    fun noResultsState_matchesSemanticsSnapshot() {
        render {
            SearchNoResultsState(
                titleRes = R.string.search_no_results_title_conversations,
                query = "nomad",
                onClearSearch = {},
            )
        }
        val tree = rootTree()
        assertSnapshot(
            name = "SearchFilterSummary-noResults",
            state = "matched-nothing empty state: quoted title, hint, 'Clear search' action",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "No conversations match \"nomad\"",
            "Try a different search, or clear it to see everything.",
            "Clear search",
        )
    }

    private fun render(content: @Composable () -> Unit) {
        composeRule.setContent {
            content()
        }
        composeRule.waitForIdle()
    }

    /** The merged tree of the single rendered composition root. */
    private fun rootTree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree().normalized()

    // REMOVE-AFTER-#1332: printToString renders scroll-container shapes and autofill
    // payloads via Object.toString(), so `…@<hex>` drifts per JVM; fold the hash to a
    // fixed token until snapshotTree itself sanitizes it
    // (findings/harness-wave1-006-007-013.md §1).
    private fun String.normalized(): String = replace(IDENTITY_HASH) { "${it.groupValues[1]}@<id>" }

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

    private companion object {
        // Identity hashes are ints printed as 1-8 hex digits; anchoring on the
        // closing quote keeps text that merely contains '@' untouched.
        val IDENTITY_HASH = Regex("""([A-Z][A-Za-z0-9_$.]*)@([0-9a-fA-F]{1,8})(?=')""")
    }
}
