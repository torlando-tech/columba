package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.theme.ColumbaTheme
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
 * Layer A for [DataMigrationCard] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the
 * accessibility tree of the real card over its whole seam — the expansion flag plus two value-sink
 * callbacks — in both shapes the Settings screen can put it in.
 *
 * The card reads no ViewModel, no ambient capability and no navigation host
 * (`DataMigrationCard.kt:21-25`): plan §8 triage finds nothing to seed, so each golden is produced by
 * pinning `isExpanded` and nothing else. That is also what makes the tree worth recording in full —
 * everything the card shows is either passed in or a string resource, and a `:ui` extraction could
 * silently swap either the description or the action label, or stop routing the chevron state.
 *
 * The card has exactly two states, so both are recorded: expanded (description + action visible) and
 * collapsed (header only, the animated body not composed at all). A golden of a card this small is
 * short by nature; the `assertTree*` guards around each capture are what keep a wrong-root capture
 * (an empty scaffold, or the host viewport instead of the card) from recording as a passing golden.
 *
 * Trees are single-window (`onAllNodes(isRoot())[0]`): the card hosts no dialog or sheet. Each is
 * captured inside [withWindowHeightDp] at [GOLDEN_WINDOW_HEIGHT_DP] so the whole card fits the frame
 * and the recorded tree is the card, not a viewport slice (plan §2.1 item 4).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite the files under `app/src/test/resources/semantics/` instead of asserting; compare runs must
 * omit the flag entirely.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DataMigrationCardSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun expandedCard_matchesSemanticsSnapshot() {
        renderCard(isExpanded = true)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_migration_title),
            resText(R.string.settings_migration_description),
            resText(R.string.settings_migration_export_import),
            resText(R.string.collapsible_card_collapse),
        )
        assertTreeLacksContent(tree, resText(R.string.collapsible_card_expand))
        assertSnapshot(
            "DataMigrationCard-expanded",
            "expanded card: header title and collapse chevron, the export/import description and the " +
                "full-width 'Export / Import Data' action beneath it",
            tree,
        )
    }

    /**
     * Collapsed is the card's default on first visit (`SettingsScreen.kt:640` falls back to `false`), so
     * this golden is the tree a user actually meets: the body lives inside the `AnimatedVisibility` that
     * `CollapsibleSettingsCard.kt:136-145` does not compose when hidden, which is why the action label is
     * absent from the tree rather than merely off-screen.
     */
    @Test
    fun collapsedCard_matchesSemanticsSnapshot() {
        renderCard(isExpanded = false)

        val tree = tree()
        assertTreeHasContent(tree, resText(R.string.settings_migration_title), resText(R.string.collapsible_card_expand))
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_collapse),
            resText(R.string.settings_migration_description),
            resText(R.string.settings_migration_export_import),
        )
        assertSnapshot(
            "DataMigrationCard-collapsed",
            "collapsed card: header title and the expand chevron only, the description and the " +
                "'Export / Import Data' action still uncomposed",
            tree,
        )
    }

    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun renderCard(isExpanded: Boolean) {
        composeRule.setContent {
            ColumbaTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    DataMigrationCard(
                        isExpanded = isExpanded,
                        onExpandedChange = {},
                        onNavigateToMigration = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still name the [expected]
     * strings the state is supposed to expose, not just an empty scaffold.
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

    /**
     * Record-or-compare against `app/src/test/resources/semantics/<name>.txt`, header line included —
     * the `# <state>` line is part of the golden, so a re-record that changes the described state
     * changes the file byte-for-byte and shows up in review.
     */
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
        assertTrue(
            "Semantics snapshot '${file.path}' is ${file.length()} bytes: an empty golden compares " +
                "against nothing and passes vacuously. Delete the file and re-record.",
            file.length() > 0L,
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

    /** Resolves `ui/src/test/resources/semantics/<name>.txt`, from the module or the repo root. */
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

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    companion object {
        /** Tall enough that the whole card fits the frame, so the tree is the card, not a viewport slice. */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 1600
    }
}
