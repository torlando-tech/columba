package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import io.mockk.every
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.test.MessagingScreenHarnessFixtures
import network.columba.app.test.MessagingTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.test.waitForCondition
import network.columba.app.viewmodel.MessagingViewModel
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
 * Layer A of the UI extraction harness for [MessagingScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility tree of the app's
 * deepest screen as committed text, one golden per composer/conversation state.
 *
 * `MessagingScreenTest` (110 tests) asserts individual nodes - this bubble shows this status,
 * this button is enabled - but never the tree those assertions live in. On this screen the
 * unnamed surface is large: `MessageBubble` marks itself clickable with `mergedChildren = false`
 * and carries its content inside click + long-click actions, the long-press overlay stacks a row
 * of labelled action icons over the bubble it came from, and the composer's three modes
 * (keyboard, attachment panel, voice panel) swap one row for another while keeping the same send
 * button. A refactor that drops the reply preview, renames the attach toggle or collapses the
 * attachment panel's options leaves every existing assertion green while a screen reader walks
 * something else entirely.
 *
 * The four goldens are the states the issue names: a conversation with a sent and a received
 * message, an empty conversation, the attachment panel open, and a pending image sitting above
 * the composer.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MessagingScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun messagingScreen_withSentAndReceivedMessages_recordsBubbleAndComposerTree() {
        val viewModel =
            MessagingScreenHarnessFixtures.messagingViewModel(
                messages =
                    listOf(
                        MessagingTestFixtures.createReceivedMessage(),
                        MessagingTestFixtures.createDeliveredMessage(),
                    ),
            )
        render(viewModel)
        awaitMessagesLoaded()

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "MessagingScreen-messages",
            state = "conversation with one received and one delivered sent message, keyboard composer",
            tree = tree,
        )

        for (expected in MESSAGES_STRINGS) {
            assertTrue("screen node missing from the accessibility tree: $expected\n$tree", tree.contains(expected))
        }
        assertEquals(
            "every bubble must offer the swipe-to-reply affordance a sighted user taps:\n$tree",
            2,
            REPLIES.findAll(tree).count(),
        )
    }

    @Test
    fun messagingScreen_emptyConversation_recordsEmptyStateTree() {
        val viewModel = MessagingScreenHarnessFixtures.messagingViewModel(messages = emptyList())
        render(viewModel)

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "MessagingScreen-empty",
            state = "conversation with no messages, keyboard composer",
            tree = tree,
        )

        assertTrue(
            "the empty state must say how to start:\n$tree",
            tree.contains("Text = '[Send a message to start the conversation]'"),
        )
    }

    @Test
    fun messagingScreen_attachmentPanelOpen_recordsPanelOptions() {
        val viewModel = MessagingScreenHarnessFixtures.messagingViewModel(messages = emptyList())
        render(viewModel)

        composeTestRule.onNodeWithContentDescription("Attach").performClick()
        composeTestRule.waitForIdle()

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "MessagingScreen-attachmentPanel",
            state = "attachment panel open over an empty conversation",
            tree = tree,
        )

        for (expected in ATTACHMENT_PANEL_STRINGS) {
            assertTrue("attachment option missing from the accessibility tree: $expected\n$tree", tree.contains(expected))
        }
    }

    @Test
    fun messagingScreen_pendingImage_recordsComposerPreviewRow() {
        val viewModel = MessagingScreenHarnessFixtures.messagingViewModel(messages = emptyList())
        every { viewModel.selectedImageData } returns
            MutableStateFlow(MessagingTestFixtures.createTestImageData())
        render(viewModel)

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "MessagingScreen-pendingImage",
            state = "image picked into the composer, panel closed",
            tree = tree,
        )

        assertTrue(
            "a pending attachment must be announced as removable:\n$tree",
            tree.contains("ContentDescription = '[Remove image]'"),
        )
    }

    // ========== Helpers ==========

    private fun render(viewModel: MessagingViewModel) {
        composeTestRule.setContent {
            MessagingScreen(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
                viewModel = viewModel,
            )
        }
        composeTestRule.waitForIdle()
    }

    /** Paging settles asynchronously; the empty state leaves once a page arrives. */
    private fun awaitMessagesLoaded() {
        composeTestRule.waitForCondition(timeoutMillis = 10_000) {
            composeTestRule
                .onAllNodesWithText("No messages yet")
                .fetchSemanticsNodes()
                .isEmpty()
        }
        composeTestRule.waitForIdle()
    }

    /** The merged tree - what a screen reader actually walks. */
    private fun screenTree(): String = composeTestRule.onRoot().snapshotTree().normalized()

    /**
     * Folds the per-JVM identity hash `printToString` emits for live objects (the pager's
     * scroll state and the lazy list's clip shape are printed this way) so a golden recorded in
     * one test JVM still matches in the next. Applied before both recording and comparing, so
     * the file and the comparison agree. Local copy of a fold pending in `ComposeUiHarness`
     * (`.scratch/ui-extraction-harness/findings/harness-wave1-snapshot-recipe.md` §1).
     * REMOVE-AFTER-#1332: delete this function and [IDENTITY_HASH] once
     * `ComposeUiHarness.sanitizeSnapshot()` folds identity hashes itself.
     */
    private fun String.normalized(): String = replace(IDENTITY_HASH) { "${it.groupValues[1]}@<id>" }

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
        while (!File(dir, "settings.gradle.kts").exists()) {
            dir = requireNotNull(dir.parentFile) { "no Gradle root above ${dir.path}" }
        }
        return File(dir, "app/src/test/resources/semantics")
    }

    private companion object {
        /**
         * The chrome plus both bubbles: the peer title, the top-bar actions that carry meaning
         * only as labels, the composer's send control, and each bubble's text - a bubble whose
         * content stops being announced, or a top-bar icon that loses its label, drifts here.
         */
        val MESSAGES_STRINGS =
            listOf(
                "Text = '[Test Peer]'",
                "Text = '[This is a received message, Just now]'",
                "Text = '[Delivered message, Just now",
                "ContentDescription = '[Voice call]'",
                "ContentDescription = '[Attach]'",
                "ContentDescription = '[Send message]'",
            )

        /** The three routes the attachment panel offers. */
        val ATTACHMENT_PANEL_STRINGS =
            listOf(
                "Text = '[Gallery]'",
                "Text = '[File]'",
                "Text = '[Voice]'",
            )

        /** Each bubble announces its swipe-to-reply shortcut; two bubbles, two affordances. */
        val REPLIES = Regex("ContentDescription = '\\[Reply\\]'")

        val IDENTITY_HASH = Regex("""([A-Z][A-Za-z0-9_$.]*)@([0-9a-fA-F]{1,8})(?=')""")
    }
}
