package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.AnnounceFilterUiState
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
 * Layer A for [AnnounceFilterScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §2): the merged accessibility
 * tree of the real screen over a state seam pinned to one [AnnounceFilterUiState] per
 * key state — defaults (empty custom list, unlimited hops), a populated custom
 * aspect list, and the pending-restart condition (`announceFilterPending` is a
 * pure derivation of the state, so a diverging `announceFilterMaxHops` drives it).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AnnounceFilterScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun defaults_matchesSemanticsSnapshot() {
        render(AnnounceFilterUiState())
        val tree = rootTree()
        assertSnapshot(
            name = "AnnounceFilterScreen-defaults",
            state = "default filter state: master switch, locked always-received rows, optional toggles, unlimited hops, empty custom list, no restart bar",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Announce Filtering",
            "Filter Announces",
            "Always Received",
            "Unlimited",
            "Add Announce Type",
        )
        assertTreeLacksContent(tree, "Restart required to apply")
    }

    @Test
    fun customAspectsPopulated_matchesSemanticsSnapshot() {
        render(AnnounceFilterUiState(announceFilterCustomAspects = listOf("myapp.feature", "peer.sync")))
        val tree = rootTree()
        assertSnapshot(
            name = "AnnounceFilterScreen-customAspectsPopulated",
            state = "custom aspect list with two entries: monospace rows each with a 'Remove <aspect>' action",
            tree = tree,
        )
        assertTreeHasContent(tree, "myapp.feature", "peer.sync", "Remove myapp.feature", "Remove peer.sync")
    }

    @Test
    fun pendingRestart_matchesSemanticsSnapshot() {
        // appliedAnnounceFilter stays default while the persisted hops diverge ->
        // announceFilterPending == true -> the inline restart bar renders.
        render(AnnounceFilterUiState(announceFilterMaxHops = 8, announceFilterPending = true))
        val tree = rootTree()
        assertSnapshot(
            name = "AnnounceFilterScreen-pendingRestart",
            state = "persisted filter diverges from the applied snapshot: '8 hops' value plus the inline 'Restart required to apply' bar",
            tree = tree,
        )
        assertTreeHasContent(tree, "8 hops", "Restart required to apply", "Restart")
    }

    private fun render(state: AnnounceFilterUiState) {
        composeRule.setContent {
            MaterialTheme {
                AnnounceFilterScreen(
                    state = state,
                    onNavigateBack = {},
                )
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

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** Resolves the snapshot dir from the repo root, whatever the test task's working dir is. */
    private fun snapshotFile(name: String): File {
        val cwd = File("").absoluteFile
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(cwd, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return File(it, "$name.txt") }
        var dir = cwd
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "ui/src/test/resources/semantics/$name.txt")
    }
}
