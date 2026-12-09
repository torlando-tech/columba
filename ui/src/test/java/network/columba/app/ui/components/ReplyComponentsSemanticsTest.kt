package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.ui.model.ReplyPreviewUi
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
 * Layer A for the reply components
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the merged accessibility
 * tree of [ReplyPreviewBubble], [ReplyInputBar] and [SwipeableMessageBubble]
 * recorded as text, so a later extraction of `ui/components` into `:ui` can be
 * shown to expose the same nodes — sender/content text, the attachment indicator
 * content descriptions, the deleted-placeholder and empty-message fallbacks, the
 * clickable/jump-to-original affordance and the cancel-reply button.
 *
 * Each state is captured from its own composition root and guarded with
 * [assertSnapshotHasContent] so a snapshot that captured the wrong (empty) tree
 * fails loudly instead of recording a blank golden.
 *
 * Record mode follows the text-goldens convention ([TextGoldens]): run the
 * unit-test task with `-PrecordTexts` to rewrite the files under
 * `app/src/test/resources/semantics/` instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReplyComponentsSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val composeTestRule get() = composeRule

    @Test
    fun previewBubbleWithSenderAndContent_matchesSemanticsSnapshot() {
        composeTestRule.setContent {
            MaterialTheme {
                ReplyPreviewBubble(
                    replyPreview =
                        ReplyPreviewUi(
                            messageId = "msg-1",
                            senderName = "Alice",
                            contentPreview = "Hello there",
                        ),
                    isFromMe = false,
                    onClick = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        val tree = treeOf("Alice")
        assertSnapshot(
            name = "ReplyComponents-previewBubbleText",
            state = "preview bubble with sender 'Alice' and content 'Hello there' (jump-to-original clickable surface)",
            tree = tree,
        )
        assertSnapshotHasContent(tree, "Alice", "Hello there")
    }

    @Test
    fun previewBubbleImageAndFileAttachment_matchesSemanticsSnapshot() {
        composeTestRule.setContent {
            MaterialTheme {
                ReplyPreviewBubble(
                    replyPreview =
                        ReplyPreviewUi(
                            messageId = "msg-2",
                            senderName = "Bob",
                            contentPreview = "See attachment",
                            hasImage = true,
                            hasFileAttachment = true,
                            firstFileName = "report.pdf",
                        ),
                    isFromMe = false,
                    onClick = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        val tree = treeOf("Bob")
        assertSnapshot(
            name = "ReplyComponents-previewBubbleImageAndFile",
            state = "preview bubble with an image and a file attachment named report.pdf plus content text",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            resText(R.string.reply_comp_image),
            resText(R.string.attachment_file),
            "report.pdf",
            "See attachment",
        )
    }

    @Test
    fun previewBubbleDeletedPlaceholder_matchesSemanticsSnapshot() {
        // Real deleted placeholders carry no sender name (MessagingViewModel builds
        // them empty), which is the branch ReplyPreviewBubble uses to hide the sender
        // row entirely. Capturing it here pins that no stray sender text leaks back in
        // when the original is gone.
        val deleted = resText(R.string.message_deleted)
        composeTestRule.setContent {
            MaterialTheme {
                ReplyPreviewBubble(
                    replyPreview =
                        ReplyPreviewUi(
                            messageId = "msg-deleted",
                            senderName = "",
                            contentPreview = "original gone",
                            isDeletedPlaceholder = true,
                        ),
                    isFromMe = false,
                    onClick = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        val tree = treeOf(deleted)
        assertSnapshot(
            name = "ReplyComponents-previewBubbleDeleted",
            state = "preview bubble over a deleted original with no sender: sender row hidden, body shows only the deleted-message label",
            tree = tree,
        )
        assertSnapshotHasContent(tree, deleted)
        assertTrue(
            "Empty-sender deleted placeholder must merge to just the deleted label with no sender text; " +
                "tree was:\n$tree",
            tree.contains("Text = '[$deleted]'"),
        )
    }

    @Test
    fun previewBubbleEmptyContent_matchesSemanticsSnapshot() {
        composeTestRule.setContent {
            MaterialTheme {
                ReplyPreviewBubble(
                    replyPreview =
                        ReplyPreviewUi(
                            messageId = "msg-empty",
                            senderName = "Frank",
                            contentPreview = "",
                            hasImage = false,
                            hasFileAttachment = false,
                        ),
                    isFromMe = false,
                    onClick = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        val tree = treeOf("Frank")
        assertSnapshot(
            name = "ReplyComponents-previewBubbleEmpty",
            state = "preview bubble with no content and no attachments: italic 'Message' fallback label",
            tree = tree,
        )
        assertSnapshotHasContent(tree, "Frank", resText(R.string.reply_comp_message))
    }

    @Test
    fun inputBarWithPreview_matchesSemanticsSnapshot() {
        composeTestRule.setContent {
            MaterialTheme {
                ReplyInputBar(
                    replyPreview =
                        ReplyPreviewUi(
                            messageId = "msg-bar",
                            senderName = "Grace",
                            contentPreview = "Replying target",
                        ),
                    onCancelReply = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        val tree = treeOf("Grace")
        assertSnapshot(
            name = "ReplyComponents-inputBarPreview",
            state = "reply input bar: 'Replying to Grace' header, content preview and the cancel-reply button",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            stringFormat(R.string.reply_comp_replying_to, "Grace"),
            "Replying target",
            resText(R.string.reply_comp_cancel_reply),
        )
    }

    @Test
    fun inputBarImageAndFile_matchesSemanticsSnapshot() {
        composeTestRule.setContent {
            MaterialTheme {
                ReplyInputBar(
                    replyPreview =
                        ReplyPreviewUi(
                            messageId = "msg-bar-att",
                            senderName = "Dave",
                            contentPreview = "",
                            hasImage = true,
                            hasFileAttachment = true,
                            firstFileName = "notes.txt",
                        ),
                    onCancelReply = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        val tree = treeOf("Dave")
        assertSnapshot(
            name = "ReplyComponents-inputBarImageAndFile",
            state = "reply input bar over an image + file preview: photo label, the file name and the attachment icons",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            stringFormat(R.string.reply_comp_replying_to, "Dave"),
            resText(R.string.reply_comp_photo),
            "notes.txt",
        )
    }

    @Test
    fun swipeableBubbleReceived_matchesSemanticsSnapshot() {
        composeTestRule.setContent {
            MaterialTheme {
                SwipeableMessageBubble(
                    isFromMe = false,
                    onReply = {},
                ) {
                    Text("Swipe me")
                }
            }
        }
        composeTestRule.waitForIdle()
        val tree = treeOf("Swipe me")
        assertSnapshot(
            name = "ReplyComponents-swipeableBubbleReceived",
            state = "received-message swipe wrapper: wrapped bubble content and the reply affordance behind it",
            tree = tree,
        )
        assertSnapshotHasContent(tree, "Swipe me", resText(R.string.reply_comp_reply))
    }

    /**
     * Snapshot of the composable under test. A content-less host root can appear
     * alongside the rendered tree, so every reachable [isRoot] is captured and
     * only the roots that actually carry [marker] (a string the composition is
     * expected to expose) are kept — the same dialog/popups handling
     * [TextGoldens.dumpTexts] applies.
     */
    private fun treeOf(marker: String): String {
        val collection = composeTestRule.onAllNodes(isRoot())
        val count = collection.fetchSemanticsNodes().size
        val trees = (0 until count).map { collection[it].snapshotTree() }
        val kept = trees.filter { it.contains(marker) }
        assertTrue(
            "No semantics root carried '$marker'; the snapshot captured the wrong root.\n" +
                "Trees were:\n${trees.joinToString("\n---\n")}",
            kept.isNotEmpty(),
        )
        return kept.joinToString("\n")
    }

    private fun resText(id: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun stringFormat(
        id: Int,
        arg: String,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, arg)

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the localized [expected] strings the state is supposed to expose, not
     * just an empty scaffold.
     */
    private fun assertSnapshotHasContent(
        tree: String,
        vararg expected: String,
    ) {
        val missing = expected.filterNot { tree.contains(it) }
        assertTrue(
            "Semantics snapshot is missing $missing; the captured tree was:\n$tree",
            missing.isEmpty(),
        )
    }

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
        assertEquals(
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional)",
            file.readText(Charsets.UTF_8).trim(),
            contents.trim(),
        )
    }

    /** Same record switch as [TextGoldens]: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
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
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }
}
