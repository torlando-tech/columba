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
 * Layer A for [RNodeFlasherCard] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the
 * accessibility tree of the real card over its whole seam — the expansion flag plus three callbacks,
 * two of which are distinct routes — in both shapes the Settings screen can put it in.
 *
 * The card reads no ViewModel, no ambient capability and no navigation host
 * (`RNodeFlasherCard.kt:36-41`): plan §8 triage finds nothing to seed, so each golden is produced by
 * pinning `isExpanded` and nothing else. That narrow seam is also what makes the tree worth recording
 * in full — everything the card shows is passed in or a string resource, and a `:ui` extraction could
 * silently swap the description, the second hint line, or either of the two action labels, or stop
 * routing the chevron state, with nothing else in the app noticing.
 *
 * The card has exactly two states, so both are recorded: expanded (two hint lines plus *both* route
 * actions visible) and collapsed (header only, the animated body not composed at all). This card is the
 * one settings card with two destinations (`SettingsScreen.kt:623-628`: `onOpenFlasher` and
 * `onOpenPyxisUpdater`), so each golden names both labels — a collapsed card must name neither.
 *
 * Trees are single-window (`onAllNodes(isRoot())[0]`): the card hosts no dialog or sheet. Each is
 * captured inside [withWindowHeightDp] at [GOLDEN_WINDOW_HEIGHT_DP] so the whole card fits the frame and
 * the recorded tree is the card, not a viewport slice (plan §2.1 item 4).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite the files under `app/src/test/resources/semantics/` instead of asserting; compare runs must
 * omit the flag entirely (plan §7.0 "vacuous-compare hazard").
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RNodeFlasherCardSemanticsTest {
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
            resText(R.string.firmware_flashers_title),
            resText(R.string.firmware_flashers_description),
            resText(R.string.firmware_flashers_pyxis_preserves_data),
            resText(R.string.firmware_flashers_open_rnode),
            resText(R.string.pyxis_update_attachment_action),
            resText(R.string.collapsible_card_collapse),
        )
        assertTreeLacksContent(tree, resText(R.string.collapsible_card_expand))
        assertSnapshot(
            "RNodeFlasherCard-expanded",
            "expanded card: header title and collapse chevron, the two hint lines, the full-width " +
                "'Open RNode Flasher' button and the full-width 'Update Pyxis' outlined button beneath it",
            tree,
        )
    }

    /**
     * Collapsed is the card's default on first visit (`SettingsScreen.kt:624` falls back to `false`), so
     * this golden is the tree a user actually meets: the body lives inside the `AnimatedVisibility` that
     * `CollapsibleSettingsCard.kt:136-145` does not compose when hidden, which is why *neither* route
     * label is in the tree rather than merely off-screen.
     */
    @Test
    fun collapsedCard_matchesSemanticsSnapshot() {
        renderCard(isExpanded = false)

        val tree = tree()
        assertTreeHasContent(tree, resText(R.string.firmware_flashers_title), resText(R.string.collapsible_card_expand))
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_collapse),
            resText(R.string.firmware_flashers_description),
            resText(R.string.firmware_flashers_pyxis_preserves_data),
            resText(R.string.firmware_flashers_open_rnode),
            resText(R.string.pyxis_update_attachment_action),
        )
        assertSnapshot(
            "RNodeFlasherCard-collapsed",
            "collapsed card: header title and the expand chevron only, both hint lines and both route " +
                "actions still uncomposed",
            tree,
        )
    }

    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun renderCard(isExpanded: Boolean) {
        composeRule.setContent {
            ColumbaTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    RNodeFlasherCard(
                        isExpanded = isExpanded,
                        onExpandedChange = {},
                        onOpenFlasher = {},
                        onOpenPyxisUpdater = {},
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

    /**
     * The counterpart guard: a state that must NOT expose something has to fail on presence, so a golden
     * recorded from the other expansion state cannot pass the collapsed capture (and vice versa).
     */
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

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    companion object {
        /** Tall enough that the whole card fits the frame, so the tree is the card, not a viewport slice. */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 1600
    }
}
