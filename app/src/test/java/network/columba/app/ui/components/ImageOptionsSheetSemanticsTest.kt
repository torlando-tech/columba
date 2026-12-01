package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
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
 * Layer A of the UI extraction harness for [ImageOptionsSheet]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility tree of the
 * image-attachment sheet as committed text.
 *
 * [ImageOptionsSheetTest] checks each label is on screen and that tapping a row fires its
 * callback. What no assertion there can see is that the two rows are labelled purely by
 * their text (`Icon(contentDescription = null)` on both), that the "Image" header is the
 * only thing distinguishing this sheet from the file sheet's identical "Save to device"
 * row, and that dismissal exists at all: `onDismiss` is reachable only through the
 * `Close sheet` scrim node and the drag handle. A swapped string resource or a dropped
 * supporting line still satisfies every display assertion.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ImageOptionsSheetSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun imageSheet_recordsTreeWithSaveAndShareRows() {
        composeTestRule.setContent {
            ImageOptionsSheet(
                onSaveToDevice = {},
                onShare = {},
                onDismiss = {},
            )
        }
        composeTestRule.waitForIdle()
        val tree = sheetTree(TITLE)

        assertSemanticsSnapshot(
            name = "ImageOptionsSheet",
            state = "image attachment sheet opened with no options",
            tree = tree,
        )

        for (expected in TREE_STRINGS) {
            assertTrue("sheet node missing from the accessibility tree: $expected\n$tree", tree.contains(expected))
        }
        assertTrue(
            "the sheet must offer its own dismissal (scrim node):\n$tree",
            tree.contains("ContentDescription = '[Close sheet]'"),
        )
        assertEquals(
            "scrim + drag handle + the two option rows, each one click target:\n$tree",
            CLICK_TARGETS,
            CLICK_ACTION.findAll(tree).count(),
        )
    }

    // --- snapshot plumbing (plan-harness §3)

    /**
     * The semantics tree of the sheet's own window. A [androidx.compose.material3.ModalBottomSheet]
     * hosts its content in a window of its own, so the composition root the rule reports
     * first is the empty host: every root is snapshotted and the one carrying [title] is
     * kept (the handling [TextGoldens.dumpTexts] applies to dialogs and popups). Grabbing
     * the wrong root would record a blank golden that passes forever.
     */
    private fun sheetTree(title: String): String {
        val collection = composeTestRule.onAllNodes(isRoot())
        val trees = (0 until collection.fetchSemanticsNodes().size).map { collection[it].snapshotTree().normalized() }
        val matches = trees.filter { it.contains(title) }
        assertEquals(
            "exactly one compose window should carry the sheet content ('$title'); " +
                "root line counts were ${trees.map { it.lines().size }}:\n${trees.joinToString("\n---\n")}",
            1,
            matches.size,
        )
        return matches.single()
    }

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
        val rendered = "# $state\n${tree.trim()}\n"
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
     * Folds the per-JVM identity hash `printToString` emits for live objects (a bottom
     * sheet publishes its scroll clip shape and its drag handle's autofill data this way)
     * so a golden recorded in one test JVM still matches in the next. Applied before both
     * recording and comparing, so the file and the comparison agree; anchoring on the
     * closing quote leaves rendered text that merely contains `@` alone. Local copy of a
     * fold pending in `ComposeUiHarness`
     * (`.scratch/ui-extraction-harness/findings/harness-wave1-snapshot-recipe.md` §1).
     * REMOVE-AFTER-#1332: delete this function and [IDENTITY_HASH] once
     * `ComposeUiHarness.sanitizeSnapshot()` folds identity hashes itself.
     */
    private fun String.normalized(): String = replace(IDENTITY_HASH) { "${it.groupValues[1]}@<id>" }

    private companion object {
        /** `printToString` marks a click action inside a node's `Actions` list. */
        val CLICK_ACTION = Regex("OnClick")

        /**
         * A `Class@hex` property value, as `printToString` prints a live object.
         * REMOVE-AFTER-#1332 — see [normalized].
         */
        val IDENTITY_HASH = Regex("""([A-Z][A-Za-z0-9_$.]*)@([0-9a-fA-F]{1,8})(?=')""")

        /** The sheet header, which also identifies its window among the test's roots. */
        const val TITLE = "Image"

        /**
         * `ListItem` merges headline and supporting text into one semantics node, so each
         * option is pinned as the pair the printer emits - a row that loses its
         * explanation, or whose headline is reworded, drifts here.
         */
        val TREE_STRINGS =
            listOf(
                "Text = '[$TITLE]'",
                "Text = '[Save to device, Save to a folder on your device]'",
                "Text = '[Share, Share via another app]'",
            )

        /** Scrim + drag handle + the two option rows. */
        const val CLICK_TARGETS = 4
    }
}
