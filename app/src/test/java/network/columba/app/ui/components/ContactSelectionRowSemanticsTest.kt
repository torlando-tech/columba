package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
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
 * Layer A of the UI extraction harness for [ContactSelectionRow]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility tree of one
 * selectable contact row as committed text.
 *
 * [ContactSelectionRowTest] taps the row and the box and checks which boolean each tap
 * requests. It cannot see the two things a screen reader has to work with instead: that
 * the row is a toggle at all (`ToggleableState`), and which way it is toggled. The avatar
 * is deliberately mute (`ProfileIcon` renders an identicon with no description), so the
 * display name is the row's whole label. Drop the `checked` argument or the row's
 * `clickable`, and the contact list still looks right while every row reads as an inert
 * label and multi-select becomes unusable non-visually.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ContactSelectionRowSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun unselectedRow_recordsToggleRowTree() {
        composeTestRule.setContent {
            ContactSelectionRow(
                displayName = "Alice",
                destinationHash = DESTINATION_HASH,
                isSelected = false,
                onSelectionChanged = {},
            )
        }
        composeTestRule.waitForIdle()
        val tree = composeTestRule.onRoot().snapshotTree()

        assertSemanticsSnapshot(
            name = "ContactSelectionRow-unselected",
            state = "one contact row, name Alice, isSelected = false, no custom profile icon",
            tree = tree,
        )

        assertTrue("the contact's name is the row's only label:\n$tree", tree.contains("Text = '[Alice]'"))
        assertEquals(
            "the toggle state must be published exactly once:\n$tree",
            1,
            TOGGLE_STATE.findAll(tree).count(),
        )
        assertTrue(
            "an unselected row must publish an Off toggle:\n$tree",
            tree.contains("ToggleableState = 'Off'"),
        )
        assertEquals(
            "the row and its checkbox publish one click target each - the pair is why the " +
                "tap-must-request-once contract is pinned in ContactSelectionRowTest:\n$tree",
            2,
            CLICK_ACTION.findAll(tree).count(),
        )
    }

    @Test
    fun selectedRow_recordsToggleStateOn() {
        composeTestRule.setContent {
            ContactSelectionRow(
                displayName = "Alice",
                destinationHash = DESTINATION_HASH,
                isSelected = true,
                onSelectionChanged = {},
            )
        }
        composeTestRule.waitForIdle()
        val tree = composeTestRule.onRoot().snapshotTree()

        assertSemanticsSnapshot(
            name = "ContactSelectionRow-selected",
            state = "the same row with isSelected = true",
            tree = tree,
        )

        assertTrue(
            "a selected row must publish an On toggle:\n$tree",
            tree.contains("ToggleableState = 'On'"),
        )
        assertEquals(
            "the two snapshots differ in the toggle state alone:\n$tree",
            0,
            Regex("ToggleableState = 'Off'").findAll(tree).count(),
        )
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
     * Folds the per-JVM identity hash `printToString` emits for live objects (a Material
     * `Checkbox` carries its autofill data this way) so a golden recorded in one test JVM
     * still matches in the next. Applied to the rendered tree before both recording and
     * comparing, so the file and the comparison agree. Anchoring on the closing quote
     * leaves rendered text that merely contains `@` alone. Local copy of a fold pending
     * in `ComposeUiHarness`
     * (`.scratch/ui-extraction-harness/findings/harness-wave1-snapshot-recipe.md` §1).
     * REMOVE-AFTER-#1332: delete this function and [IDENTITY_HASH] once
     * `ComposeUiHarness.sanitizeSnapshot()` folds identity hashes itself.
     */
    private fun String.normalized(): String = replace(IDENTITY_HASH) { "${it.groupValues[1]}@<id>" }

    private companion object {
        /** `printToString` marks a click action inside a node's `Actions` list. */
        val CLICK_ACTION = Regex("OnClick")

        /** The checkbox state published by the merged row. */
        val TOGGLE_STATE = Regex("ToggleableState = '[A-Za-z]+'")

        /** A destination-hash-shaped key so the identicon fallback has real input. */
        const val DESTINATION_HASH = "0f1e2d3c4b5a69788796a5b4c3d2e1f0"

        /**
         * A `Class@hex` property value, as `printToString` prints a live object.
         * REMOVE-AFTER-#1332 — see [normalized].
         */
        val IDENTITY_HASH = Regex("""([A-Z][A-Za-z0-9_$.]*)@([0-9a-fA-F]{1,8})(?=')""")
    }
}
