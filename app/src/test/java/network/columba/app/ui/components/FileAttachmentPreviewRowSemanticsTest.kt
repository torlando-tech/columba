package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.ui.util.FileAttachment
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
 * Layer A of the UI extraction harness for [FileAttachmentPreviewRow]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility tree of
 * the pending-attachment strip as committed text.
 *
 * `FileAttachmentPreviewRowTest` (19 cases) pins the interaction contract: every
 * filename, per-file and total size, per-MIME icon, and each remove click firing
 * with its own index. What it cannot see is the strip going anonymous: the chip's
 * only non-text affordance is the remove button's `contentDescription`
 * ("Remove <filename>"), and the whole layout - a `horizontalScroll` Row whose clip
 * shape the accessibility printer emits as a live object, chips before the total
 * badge - is semantics structure that no text assertion touches. This file pins all
 * of it byte-for-byte.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FileAttachmentPreviewRowSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun attachmentsWithTotal_recordsChipsBadgeAndRemoveLabels() {
        composeTestRule.setContent {
            FileAttachmentPreviewRow(
                attachments =
                    listOf(
                        attachment("document.pdf", "application/pdf", 50 * 1024),
                        attachment("song.mp3", "audio/mpeg", 200 * 1024),
                    ),
                totalSizeBytes = 250 * 1024,
                onRemove = {},
            )
        }
        composeTestRule.waitForIdle()
        val tree = composeTestRule.onRoot().snapshotTree()

        assertSemanticsSnapshot(
            name = "FileAttachmentPreviewRow",
            state = "two pending attachments (50 KB pdf, 200 KB mp3) with a 250 KB total",
            tree = tree,
        )

        // Review gate: each chip names itself, sizes itself and labels its remove
        // button with that filename; the total badge trails them.
        assertTrue("pdf filename missing:\n$tree", tree.contains("Text = '[document.pdf]'"))
        assertTrue("mp3 filename missing:\n$tree", tree.contains("Text = '[song.mp3]'"))
        assertTrue("pdf size missing:\n$tree", tree.contains("Text = '[50.0 KB]'"))
        assertTrue("mp3 size missing:\n$tree", tree.contains("Text = '[200.0 KB]'"))
        assertTrue(
            "remove buttons must name the file they remove:\n$tree",
            tree.contains("ContentDescription = '[Remove document.pdf]'"),
        )
        assertTrue(
            "remove buttons must name the file they remove:\n$tree",
            tree.contains("ContentDescription = '[Remove song.mp3]'"),
        )
        assertTrue("total badge missing:\n$tree", tree.contains("Text = '[Total: 250.0 KB]'"))
        assertEquals(
            "one remove affordance per attachment:\n$tree",
            2,
            occurrences(tree, "ContentDescription = '[Remove "),
        )
        // The row's horizontalScroll installs a clip shape the printer emits as a
        // live JVM object; the snapshot sanitizer must fold it to `@<id>` or the
        // golden drifts on every fresh JVM.
        assertTrue(
            "the scroll clip shape is not identity-normalized:\n$tree",
            tree.contains("@<id>"),
        )
    }

    @Test
    fun emptyAttachmentList_recordsTotalOnlyTree() {
        composeTestRule.setContent {
            FileAttachmentPreviewRow(
                attachments = emptyList(),
                totalSizeBytes = 0,
                onRemove = {},
            )
        }
        composeTestRule.waitForIdle()
        val tree = composeTestRule.onRoot().snapshotTree()

        assertSemanticsSnapshot(
            name = "FileAttachmentPreviewRow-empty",
            state = "no pending attachments, total zero",
            tree = tree,
        )

        // The strip keeps existing for the total badge; nothing removable is offered.
        assertTrue("total badge missing:\n$tree", tree.contains("Text = '[Total: 0 B]'"))
        assertFalse(
            "an empty strip must not offer removal:\n$tree",
            tree.contains("ContentDescription = '[Remove "),
        )
    }

    // --- fixtures

    private fun attachment(
        filename: String,
        mimeType: String,
        sizeBytes: Int,
    ): FileAttachment =
        FileAttachment(
            filename = filename,
            data = ByteArray(sizeBytes),
            mimeType = mimeType,
            sizeBytes = sizeBytes,
        )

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
        val expected = "# $state\n${tree.trim()}\n"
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
}
