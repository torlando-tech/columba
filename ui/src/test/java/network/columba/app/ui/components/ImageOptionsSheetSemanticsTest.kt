package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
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
 *
 * The tree comes from the shared `snapshotAllWindows()` helper, which dumps every
 * compose window (host + sheet) deterministically.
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
        val tree = composeTestRule.snapshotAllWindows()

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

    private companion object {
        /** `printToString` marks a click action inside a node's `Actions` list. */
        val CLICK_ACTION = Regex("OnClick")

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
