package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import network.columba.app.data.model.InterfaceType
import network.columba.app.rns.api.model.NodeType
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A of the UI extraction harness for [AnnounceFilterChips]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility tree of
 * the component as committed text.
 *
 * Layer B ([AnnounceFilterChipsTest]) proves taps reach the right callbacks. It
 * cannot see a semantics regression: a chip that keeps working while losing its
 * selection state, or a collapsed pill row whose accessibility label stops naming
 * the active filter, stays green there. The snapshots below pin what a screen
 * reader sees in each of the component's three shapes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AnnounceFilterChipsSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun expandedWithSiteFilter_chipRowsKeepExclusiveSelectionStates() {
        composeTestRule.setContent {
            AnnounceFilterChips(
                selectedNodeTypes = setOf(NodeType.NODE),
                showAudio = false,
                selectedInterfaceTypes = emptySet(),
                onNodeTypesChange = {},
                onShowAudioChange = {},
                onInterfaceTypesChange = {},
                expanded = true,
            )
        }
        composeTestRule.waitForIdle()
        val tree = composeTestRule.onRoot().snapshotTree()

        assertSemanticsSnapshot(
            name = "AnnounceFilterChips",
            state = "expanded; aspect row = Sites only, interface row = All",
            tree = tree,
        )

        // Review gate for the snapshot above: it is only worth pinning while the
        // chip rows are in it and carry the exclusive highlight — exactly one lit
        // chip per row, Sites in the aspect row, All in the interface row.
        val sitesChips = nodeBlocks(tree).filter { it.contains(chipText("Sites")) }
        assertEquals("exactly one Sites chip:\n$tree", 1, sitesChips.size)
        assertTrue("the Sites chip must expose its selected state:\n${sitesChips.single()}", sitesChips.single().contains(SELECTED))

        val allChips = nodeBlocks(tree).filter { it.contains(chipText("All")) }
        assertEquals("one All chip per row:\n$tree", 2, allChips.size)
        assertEquals(
            "only the interface row's All chip is lit; the aspect row filters by Sites:\n$tree",
            1,
            allChips.count { it.contains(SELECTED) },
        )

        // …and nothing else is lit: a second highlight alongside All would
        // contradict the exclusive contract this component exists to enforce.
        val litChips = nodeBlocks(tree).filter { it.contains(SELECTED) }
        assertEquals("exactly one lit chip per row, no more:\n$tree", 2, litChips.size)
        assertTrue(
            "the lit chips must be the aspect row's Sites and the interface row's All:\n${litChips.joinToString("\n")}",
            litChips.all { block -> block.contains(chipText("Sites")) || block.contains(chipText("All")) },
        )
    }

    @Test
    fun collapsedWithAspectAndInterfaceFilters_pillRowCarriesAccessibilityLabel() {
        composeTestRule.setContent {
            AnnounceFilterChips(
                selectedNodeTypes = setOf(NodeType.NODE),
                showAudio = false,
                selectedInterfaceTypes = setOf(InterfaceType.TCP_CLIENT),
                onNodeTypesChange = {},
                onShowAudioChange = {},
                onInterfaceTypesChange = {},
                expanded = false,
            )
        }
        composeTestRule.waitForIdle()
        val tree = composeTestRule.onRoot().snapshotTree()

        assertSemanticsSnapshot(
            name = "AnnounceFilterChips_collapsed",
            state = "collapsed; aspect = Sites, interface = TCP",
            tree = tree,
        )

        // The pill row's whole point for accessibility: the joined filter is
        // readable, and the strip is one touch target that says what it does.
        assertTrue("active-filter label missing:\n$tree", tree.contains("Active filters: Sites • TCP. Tap to edit."))
        assertTrue("static pill prefix missing:\n$tree", tree.contains("Filtering: "))
        assertTrue("joined filter text missing:\n$tree", tree.contains("Sites • TCP"))
        assertEquals("the pill row is a single touch target:\n$tree", 1, occurrences(tree, CLICK_ACTION))
    }

    @Test
    fun collapsedWithNoActiveFilter_snapshotsEmptyStripWithoutTouchTargets() {
        composeTestRule.setContent {
            AnnounceFilterChips(
                selectedNodeTypes = setOf(NodeType.PEER, NodeType.NODE, NodeType.PROPAGATION_NODE),
                showAudio = true,
                selectedInterfaceTypes = emptySet(),
                onNodeTypesChange = {},
                onShowAudioChange = {},
                onInterfaceTypesChange = {},
                expanded = false,
            )
        }
        composeTestRule.waitForIdle()
        val tree = composeTestRule.onRoot().snapshotTree()

        assertSemanticsSnapshot(
            name = "AnnounceFilterChips_collapsed_unfiltered",
            state = "collapsed; both rows = All (no filter restricting the view)",
            tree = tree,
        )

        // Unfiltered collapsed mode must hand the announce list the whole window:
        // no chip, no pill, and nothing left that a tap could land on.
        assertFalse("a chip leaked into the collapsed unfiltered tree:\n$tree", tree.contains(chipText("Peers")))
        assertFalse("a pill row leaked into the collapsed unfiltered tree:\n$tree", tree.contains("Filtering: "))
        assertFalse("a touch target survived in the collapsed unfiltered tree:\n$tree", tree.contains(CLICK_ACTION))
    }

    // --- snapshot plumbing (plan-harness §3)

    /**
     * Compares [tree] with the recorded snapshot [name], recording it when absent.
     * A missing file is recorded and then failed rather than silently accepted, so
     * a snapshot can never reach review unread and CI cannot "pass" by
     * regenerating goldens.
     */
    private fun assertSemanticsSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = File(semanticsDir(), "$name.txt")
        val expected = "# $state\n${tree.stableForSnapshot()}\n"
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(expected)
            throw AssertionError(
                "Recorded new semantics snapshot ${file.path}. Review that it carries the " +
                    "texts, click labels and states you expect, then re-run.",
            )
        }
        val actual = file.readText()
        if (actual != expected) throw AssertionError(driftMessage(name, actual, expected))
    }

    /**
     * Pins down the one part of [snapshotTree] that is not content: some semantics
     * values are a live object's default `toString()` — both chip rows' scrollable
     * clip `Shape` does this — and that identity hash differs per JVM for an
     * unchanged screen. Matched only when a whole quoted value has that form, so no
     * rendered text can be rewritten, and without a length floor because Java does
     * not pad identity hashes.
     */
    private fun String.stableForSnapshot(): String = OBJECT_TO_STRING.replace(this) { "'${it.groupValues[1]}@<id>'" }

    private fun driftMessage(
        name: String,
        actual: String,
        expected: String,
    ): String {
        val recorded = actual.lines()
        val current = expected.lines()
        val firstDiff =
            (0 until maxOf(recorded.size, current.size)).firstOrNull {
                recorded.getOrElse(it) { null } != current.getOrElse(it) { null }
            } ?: 0
        return "Semantics drift in $name (line ${firstDiff + 1}):\n" +
            "  recorded: ${recorded.getOrElse(firstDiff) { "<eof>" }}\n" +
            "  current:  ${current.getOrElse(firstDiff) { "<eof>" }}\n" +
            "Full current tree:\n$current"
    }

    /**
     * One entry per node: its header line plus the semantics lines that follow,
     * up to the next node. Lets an assertion talk about a specific chip instead
     * of matching against the whole tree.
     */
    private fun nodeBlocks(tree: String): List<String> {
        val blocks = mutableListOf<String>()
        for (line in tree.lines()) {
            if (line.trimEnd().endsWith(NODE_HEADER_SUFFIX)) {
                blocks.add(line)
            } else if (blocks.isNotEmpty()) {
                blocks[blocks.lastIndex] = "${blocks.last()}\n$line"
            }
        }
        return blocks
    }

    private fun chipText(label: String): String = "Text = '[$label]'"

    private fun occurrences(
        haystack: String,
        needle: String,
    ): Int {
        var count = 0
        var index = haystack.indexOf(needle)
        while (index >= 0) {
            count++
            index = haystack.indexOf(needle, index + needle.length)
        }
        return count
    }

    private fun semanticsDir(): File {
        var dir = File("").absoluteFile
        while (dir.parentFile != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics")
    }

    private companion object {
        /** `printToString` marks a click action inside a node's `Actions` list. */
        const val CLICK_ACTION = "OnClick"

        /** A lit `FilterChip` reports this in its merged semantics. */
        const val SELECTED = "Selected = 'true'"

        const val NODE_HEADER_SUFFIX = "Node"

        /** A semantics value that is entirely a Java `toString()`: `com.foo.Bar@1f2e3`. */
        val OBJECT_TO_STRING =
            Regex("'([A-Za-z_$][A-Za-z0-9_$]*(?:\\.[A-Za-z_$][A-Za-z0-9_$]*)*)@[0-9a-fA-F]+'")
    }
}
