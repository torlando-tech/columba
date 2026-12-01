package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import network.columba.app.rns.api.model.NodeType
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
 * Layer A of the UI extraction harness for [ContactFilterChips]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility tree of the
 * My-Contacts filter row as committed text.
 *
 * [ContactFilterChipsTest] drives the row and checks which set each tap emits. What it
 * cannot see is the row going mute: the chips carry no `contentDescription`, no test tag
 * and no role beyond what `FilterChip` supplies, so the only thing telling a
 * screen-reader user which contact types exist - and which one is currently filtering -
 * is the label text plus the `Selected` flag. A swapped string resource or a dropped
 * `selected =` argument keeps every emitted-set assertion green while the row silently
 * reads as "everything selected" or "nothing selectable".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ContactFilterChipsSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun unfilteredExpandedRow_recordsChipTreeWithAllChipActive() {
        composeTestRule.setContent {
            ContactFilterChips(selectedTypes = emptySet(), onTypesChange = {})
        }
        composeTestRule.waitForIdle()
        val tree = composeTestRule.onRoot().snapshotTree()

        assertSemanticsSnapshot(
            name = "ContactFilterChips-expanded-all",
            state = "expanded chip row, no type selected (All active)",
            tree = tree,
        )

        // Review gate: every contact type has to be spellable, and exactly one chip -
        // "All" - has to look active.
        for (label in CHIP_LABELS) {
            assertTrue("chip label missing from the accessibility tree: $label\n$tree", tree.contains("Text = '[$label]'"))
        }
        assertEquals(
            "the exclusive row exposes exactly one selected chip (All here):\n$tree",
            1,
            SELECTED_FLAG.findAll(tree).count(),
        )
        assertEquals(
            "every visible chip must be tappable:\n$tree",
            5,
            CLICK_ACTION.findAll(tree).count(),
        )
        assertTrue(
            "the collapsed pill must not be in the tree while expanded:\n$tree",
            !tree.contains(PILL_PREFIX),
        )
    }

    @Test
    fun singleTypeExpandedRow_recordsChipTreeWithThatChipActive() {
        composeTestRule.setContent {
            ContactFilterChips(selectedTypes = setOf(NodeType.NODE), onTypesChange = {})
        }
        composeTestRule.waitForIdle()
        val tree = composeTestRule.onRoot().snapshotTree()

        assertSemanticsSnapshot(
            name = "ContactFilterChips-expanded-sites",
            state = "expanded chip row, only NodeType.NODE selected",
            tree = tree,
        )

        // The selected flag is the only accessibility channel for "Sites is what is
        // filtering right now", and the exclusive contract means it appears once.
        assertEquals(
            "exactly one chip may read as selected:\n$tree",
            1,
            SELECTED_FLAG.findAll(tree).count(),
        )
        assertTrue(
            "the row must still name All and the unselected types:\n$tree",
            tree.contains("Text = '[All]'") && tree.contains("Text = '[Peers]'"),
        )
    }

    @Test
    fun collapsedRowWithActiveFilter_recordsPillTree() {
        composeTestRule.setContent {
            ContactFilterChips(
                selectedTypes = setOf(NodeType.PROPAGATION_NODE),
                onTypesChange = {},
                expanded = false,
            )
        }
        composeTestRule.waitForIdle()
        val tree = composeTestRule.onRoot().snapshotTree()

        assertSemanticsSnapshot(
            name = "ContactFilterChips-collapsed-relays",
            state = "collapsed row with only NodeType.PROPAGATION_NODE selected",
            tree = tree,
        )

        // Collapsed mode swaps the chips for the shared pill; what is left behind has to
        // still say which filter is on and that tapping it edits.
        assertTrue(
            "collapsed pill must announce the active filter and its action:\n$tree",
            tree.contains("ContentDescription = '[Active filters: Relays. Tap to edit.]'"),
        )
        assertTrue(
            "collapsed pill must show the Filtering: prefix and the active label:\n$tree",
            tree.contains("Text = '[Filtering: , Relays]'"),
        )
        assertEquals(
            "the collapsed pill is the row's only touch target:\n$tree",
            1,
            CLICK_ACTION.findAll(tree).count(),
        )
        for (label in listOf("Peers", "Sites", "Relays")) {
            assertTrue(
                "collapsed row must not keep chip $label on screen:\n$tree",
                !tree.contains("Text = '[$label]'"),
            )
        }
    }

    // --- snapshot plumbing (plan-harness §3)

    /**
     * Compares [tree] with the snapshot recorded as [name] under
     * `app/src/test/resources/semantics/`, recording it and then failing when the file is
     * absent: a golden can never reach review unread, and CI cannot pass by regenerating
     * it.
     */
    private fun assertSemanticsSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = File(semanticsDir(), "$name.txt")
        val rendered = "# $state\n${tree.normalized().trim()}\n"
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(rendered)
            throw AssertionError(
                "Recorded new semantics snapshot ${file.path}. Review that it carries the " +
                    "texts, click labels and states you expect, then re-run.",
            )
        }
        assertEquals(
            "Semantics drift in $name (recorded in ${file.path}; re-record only for an " +
                "intentional change):\n$rendered",
            file.readText(),
            rendered,
        )
    }

    private fun semanticsDir(): File {
        var dir = File("").absoluteFile
        while (dir.parentFile != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics")
    }

    /**
     * Folds the per-JVM identity hash `printToString` emits for live objects (a `LazyRow`
     * publishes its scroll clip shape this way) so a golden recorded in one test JVM still
     * matches in the next. Applied to the rendered tree before both recording and
     * comparing, so the file and the comparison agree. Anchoring on the closing quote
     * leaves rendered text that merely contains `@` alone. Local copy of a fold pending in
     * `ComposeUiHarness`
     * (`.scratch/ui-extraction-harness/findings/harness-wave1-snapshot-recipe.md` §1).
     * REMOVE-AFTER-#1332: delete this function and [IDENTITY_HASH] once
     * `ComposeUiHarness.sanitizeSnapshot()` folds identity hashes itself.
     */
    private fun String.normalized(): String = replace(IDENTITY_HASH) { "${it.groupValues[1]}@<id>" }

    private companion object {
        /** `printToString` marks a click action inside a node's `Actions` list. */
        val CLICK_ACTION = Regex("OnClick")

        /** The `selectable` flag `FilterChip` publishes for its selected chip. */
        val SELECTED_FLAG = Regex("Selected = 'true'")

        /** Label of the collapsed active-filter pill (GH issue #922). */
        const val PILL_PREFIX = "Filtering: "

        val CHIP_LABELS = listOf("All", "Peers", "Sites", "Relays", "Audio")

        /**
         * A `Class@hex` property value, as `printToString` prints a live object.
         * REMOVE-AFTER-#1332 — see [normalized].
         */
        val IDENTITY_HASH = Regex("""([A-Z][A-Za-z0-9_$.]*)@([0-9a-fA-F]{1,8})(?=')""")
    }
}
