package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.navigation.NavTab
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
 * Layer A for [BottomNavigationCard] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the
 * accessibility tree of the real card over its plain-data seam — the expansion flag and the persisted
 * `List<NavTab>` — for every shape the Settings screen can put it in.
 *
 * The card takes no ViewModel, reads no ambient capability and touches no navigation host
 * (`BottomNavigationCard.kt:41-46`): its four parameters are the whole input, and both callbacks are
 * plain value sinks, so each golden is produced by pinning a tab list and nothing else. That is also
 * why the tree is worth recording in full here — the card derives three things from that one list (which
 * rows appear and in what order, whether the remove affordance exists at all, and whether the add-chip
 * section reads "Add a shortcut:" or "Remove a tab to add another"), and a `:ui` extraction could
 * silently re-derive any of them.
 *
 * Trees are single-window (`onAllNodes(isRoot())[0]`): the card hosts no dialog or sheet; its chips are
 * rows of its own body. Each is captured inside [withWindowHeightDp] at [GOLDEN_WINDOW_HEIGHT_DP] so
 * the whole card fits the frame and the recorded tree is the card, not a viewport slice (plan §2.1
 * item 4).
 *
 * One branch is deliberately not characterized: `if (available.isNotEmpty())` has a false side only if
 * `tabs` holds five or more shortcuts, and `NavTab.sanitize` — the only producer of this list — clamps
 * it to `MAX_TABS - 1` editable tabs plus the pinned Settings, so six configurable tabs can never
 * reach the card.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite the files under `ui/src/test/resources/semantics/` instead of asserting; compare runs must
 * omit the flag entirely.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BottomNavigationCardSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun expandedCardWithDefaultShortcuts_matchesSemanticsSnapshot() {
        renderCard(tabs = NavTab.DEFAULT)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_bnav_title),
            resText(R.string.settings_bnav_description, NavTab.MAX_TABS),
            resText(R.string.collapsible_card_collapse),
            tabLabel(NavTab.CHATS),
            tabLabel(NavTab.CONTACTS),
            tabLabel(NavTab.MAP),
            tabLabel(NavTab.SETTINGS),
            resText(R.string.settings_bnav_pinned),
            removeLabel(NavTab.CHATS),
            removeLabel(NavTab.CONTACTS),
            removeLabel(NavTab.MAP),
            moveUpLabel(NavTab.CHATS),
            moveUpLabel(NavTab.CONTACTS),
            moveDownLabel(NavTab.MAP),
            resText(R.string.settings_bnav_add_shortcut),
            tabLabel(NavTab.VOICE),
            tabLabel(NavTab.ANNOUNCES),
            tabLabel(NavTab.NOMADNET),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_expand),
            resText(R.string.settings_bnav_remove_to_add),
            // The pinned row has no remove affordance at all, whatever the tab list holds.
            removeLabel(NavTab.SETTINGS),
        )
        assertSnapshot(
            "BottomNavigationCard-expanded",
            "expanded card holding the default bar (Chats, Contacts, Map, Settings): one row per " +
                "shortcut with remove and reorder controls, the pinned Settings row with its lock, and " +
                "the three unchosen shortcuts as add-chips",
            tree,
        )
    }

    @Test
    fun collapsedCard_matchesSemanticsSnapshot() {
        renderCard(tabs = NavTab.DEFAULT, isExpanded = false)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_bnav_title),
            resText(R.string.collapsible_card_expand),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_collapse),
            resText(R.string.settings_bnav_description, NavTab.MAX_TABS),
            tabLabel(NavTab.CHATS),
            tabLabel(NavTab.SETTINGS),
            resText(R.string.settings_bnav_pinned),
            resText(R.string.settings_bnav_add_shortcut),
        )
        assertSnapshot(
            "BottomNavigationCard-collapsed",
            "collapsed card: header title and the expand chevron only, every tab row and the add-chip " +
                "section inside the animated body that is not composed",
            tree,
        )
    }

    /**
     * Four shortcuts plus the pinned Settings row is `NavTab.MAX_TABS`: the card keeps offering its two
     * remaining shortcuts as chips, but disables them and replaces the "Add a shortcut:" caption with
     * the advice that a slot has to be freed first. The disabled state itself prints in the tree, so a
     * mutation that drops `enabled = !atCapacity` drifts this golden as well as the layer-B check.
     */
    @Test
    fun cardAtTabCapacity_matchesSemanticsSnapshot() {
        renderCard(tabs = listOf(NavTab.CHATS, NavTab.VOICE, NavTab.ANNOUNCES, NavTab.CONTACTS, NavTab.SETTINGS))

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_bnav_remove_to_add),
            tabLabel(NavTab.MAP),
            tabLabel(NavTab.NOMADNET),
            tabLabel(NavTab.VOICE),
            removeLabel(NavTab.CHATS),
        )
        assertTreeLacksContent(tree, resText(R.string.settings_bnav_add_shortcut))
        assertSnapshot(
            "BottomNavigationCard-atCapacity",
            "expanded card at the five-tab ceiling (Chats, Voice, Announces, Contacts, Settings): the " +
                "add-chip section still lists the two remaining shortcuts, disabled, under the " +
                "'remove one to add another' caption instead of 'Add a shortcut:'",
            tree,
        )
    }

    /**
     * One shortcut beside the pinned Settings row: the card withholds the remove affordance entirely so
     * the bar can never be reduced to Settings alone.
     */
    @Test
    fun cardWithOneShortcut_matchesSemanticsSnapshot() {
        renderCard(tabs = listOf(NavTab.CHATS, NavTab.SETTINGS))

        val tree = tree()
        assertTreeHasContent(
            tree,
            tabLabel(NavTab.CHATS),
            tabLabel(NavTab.SETTINGS),
            resText(R.string.settings_bnav_pinned),
            moveUpLabel(NavTab.CHATS),
            moveDownLabel(NavTab.CHATS),
            resText(R.string.settings_bnav_add_shortcut),
        )
        assertTreeLacksContent(tree, removeLabel(NavTab.CHATS))
        assertSnapshot(
            "BottomNavigationCard-singleShortcut",
            "expanded card with a single shortcut (Chats) beside pinned Settings: its reorder buttons " +
                "still render (disabled, as the only row) and its remove button is absent",
            tree,
        )
    }

    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun renderCard(
        tabs: List<NavTab>,
        isExpanded: Boolean = true,
    ) {
        composeRule.setContent {
            ColumbaTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    BottomNavigationCard(
                        isExpanded = isExpanded,
                        onExpandedChange = {},
                        tabs = tabs,
                        onTabsChange = {},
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
     * Record-or-compare against `ui/src/test/resources/semantics/<name>.txt`, header line included —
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
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        // Module-aware: this test lives in :ui, so its goldens live in :ui's test
        // resources; the bare-module spelling covers a test task whose working
        // dir is the module dir, the "ui/" spelling one whose dir is the repo root.
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(dir, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return File(it, "$name.txt") }
        return File(dir, "ui/src/test/resources/semantics/$name.txt")
    }

    private fun tabLabel(tab: NavTab): String = resText(tab.labelRes)

    private fun removeLabel(tab: NavTab): String = resText(R.string.settings_bnav_remove, tabLabel(tab))

    private fun moveUpLabel(tab: NavTab): String = resText(R.string.settings_bnav_move_up, tabLabel(tab))

    private fun moveDownLabel(tab: NavTab): String = resText(R.string.settings_bnav_move_down, tabLabel(tab))

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id, *args)

    companion object {
        /** Tall enough that the whole card fits the frame, so the tree is the card, not a viewport slice. */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 1600
    }
}
