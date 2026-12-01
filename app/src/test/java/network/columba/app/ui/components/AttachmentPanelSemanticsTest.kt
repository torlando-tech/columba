package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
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
 * Layer A of the UI extraction harness for [AttachmentPanel]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility tree of
 * the panel as committed text.
 *
 * [AttachmentPanelTest] taps each action and checks the callback fires. What that
 * cannot see is the panel going unnameable: the three trailing icon buttons carry
 * their meaning entirely in `contentDescription`, and the big photo-picker target
 * is a `Column` with no role at all, so a lost description leaves a screen-reader
 * user with four silent buttons while every click still "works".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AttachmentPanelSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun attachmentPanel_rendersPhotoTargetAndThreeDescribedActions() {
        composeTestRule.setContent {
            AttachmentPanel(
                panelHeight = 280.dp,
                onPhotosClick = {},
                onGalleryClick = {},
                onFileClick = {},
                onVoiceClick = {},
            )
        }
        composeTestRule.waitForIdle()
        val tree = composeTestRule.onRoot().snapshotTree()

        assertSemanticsSnapshot(
            name = "AttachmentPanel",
            state = "attachment panel replacing the keyboard, 280dp tall, no attachments staged",
            tree = tree,
        )

        // Review gate: the snapshot only earns its keep while every entry point
        // still names itself — the photo target by its visible text, the three
        // icon buttons by their descriptions.
        assertTrue("photo picker entry missing:\n$tree", tree.contains("Choose photos"))
        assertTrue("gallery action unnamed:\n$tree", tree.contains(contentDescription("Gallery")))
        assertTrue("file action unnamed:\n$tree", tree.contains(contentDescription("File")))
        assertTrue(
            "voice action unnamed:\n$tree",
            tree.contains(contentDescription("Record a voice message")),
        )
        assertEquals(
            "one target per entry point (photo picker, gallery, file, voice):\n$tree",
            4,
            occurrences(tree, CLICK_ACTION),
        )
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
     * Pins down the one part of [snapshotTree] that is not content: a few semantics
     * values are a live object's default `toString()` — the rounded `Shape` of a
     * button or a `Switch`'s `FillableData`, say — and that identity hash differs
     * per JVM for an unchanged screen. Matched only when a whole quoted value has
     * that form, so no rendered text can be rewritten, and without a length floor
     * because Java does not pad identity hashes.
     */
    private fun String.stableForSnapshot(): String =
        OBJECT_TO_STRING.replace(this) { "'${it.groupValues[1]}@<id>'" }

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

    private fun contentDescription(value: String): String = "ContentDescription = '[$value]'"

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

        /** A semantics value that is entirely a Java `toString()`: `com.foo.Bar@1f2e3`. */
        val OBJECT_TO_STRING =
            Regex("'([A-Za-z_$][A-Za-z0-9_$]*(?:\\.[A-Za-z_$][A-Za-z0-9_$]*)*)@[0-9a-fA-F]+'")
    }
}
