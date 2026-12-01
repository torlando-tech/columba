package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import network.columba.app.test.ChatsScreenTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TestFactories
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
 * Layer A of the UI extraction harness for [ChatsScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility tree of the whole
 * Chats tab as committed text, one golden per top-level state the screen can be in.
 *
 * `ChatsScreenTest` asserts individual nodes exist ("Alice is displayed", "the spinner is
 * showing") but never the tree those assertions live in. This screen is the app's front door,
 * and everything a non-visual user relies on is contributed by four different collaborators:
 * the `SearchableTopAppBar` (title + search/sync/QR actions), `ChatsSegmentSelector`
 * (Text|Voice), `SearchFilterSummary` (the chip that keeps a dismissed filter visible) and
 * `ConversationCard` (whose only labels are its texts — every icon inside it passes
 * `contentDescription = null` except the star). A refactor that drops the segment selector,
 * renames a top-bar action or collapses a card's preview into its title leaves every
 * existing assertion green while the tab becomes a list of unlabeled rows.
 *
 * The four goldens are the screen's mutually exclusive `when` branches (loading, no-results,
 * empty, list) plus, in the list golden, the top bar and segment row that surround them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ChatsScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun chatsScreen_twoConversations_recordsTreeWithBothCards() {
        val now = System.currentTimeMillis()
        val viewModel =
            ChatsScreenTestFixtures.chatsViewModel(
                conversations =
                    listOf(
                        TestFactories.createConversation(
                            peerHash = "alice_hash",
                            peerName = "Alice",
                            lastMessage = "Are you there",
                            lastMessageTimestamp = now,
                            unreadCount = 3,
                        ),
                        TestFactories.createConversation(
                            peerHash = "bob_hash",
                            peerName = "Bob",
                            lastMessage = "See you at the hub",
                            lastMessageTimestamp = now,
                            unreadCount = 0,
                        ),
                    ),
                isContactSaved = true,
            )
        render(viewModel)

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "ChatsScreen-conversations",
            state = "text segment, two conversations (Alice unread 3 + saved, Bob read), not loading",
            tree = tree,
        )

        for (expected in LIST_STRINGS) {
            assertTrue("screen node missing from the accessibility tree: $expected\n$tree", tree.contains(expected))
        }
        assertEquals(
            "both cards must offer the long-press context menu:\n$tree",
            2,
            LONG_PRESS.findAll(tree).count(),
        )
        assertEquals(
            "one star toggle per card:\n$tree",
            2,
            STAR_TOGGLE.findAll(tree).count(),
        )
    }

    @Test
    fun chatsScreen_loadingWithNoConversations_recordsLoadingTree() {
        val viewModel = ChatsScreenTestFixtures.chatsViewModel(isLoading = true)
        render(viewModel)

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "ChatsScreen-loading",
            state = "text segment, isLoading with an empty conversation list",
            tree = tree,
        )

        assertTrue(
            "loading must be announced, not silence:\n$tree",
            tree.contains(LOADING_NODE),
        )
        assertTrue(
            "the empty state must not appear while loading:\n$tree",
            !tree.contains("No conversations yet"),
        )
    }

    @Test
    fun chatsScreen_noConversations_recordsEmptyTree() {
        val viewModel = ChatsScreenTestFixtures.chatsViewModel(isLoading = false)
        render(viewModel)

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "ChatsScreen-empty",
            state = "text segment, loaded, no conversations, no search query",
            tree = tree,
        )

        assertTrue(
            "the empty state must explain what to expect:\n$tree",
            tree.contains(EMPTY_NODE),
        )
    }

    @Test
    fun chatsScreen_searchWithoutMatches_recordsNoResultsTree() {
        val viewModel =
            ChatsScreenTestFixtures.chatsViewModel(
                conversations = emptyList(),
                searchQuery = "carol",
                isLoading = false,
            )
        render(viewModel)

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "ChatsScreen-searchNoResults",
            state = "text segment, loaded, no conversations, live query \"carol\"",
            tree = tree,
        )

        assertTrue(
            "a filtered empty list must name the query it found nothing for:\n$tree",
            tree.contains("No conversations match \"carol\""),
        )
        assertTrue(
            "the no-results state must offer a way out of the filter:\n$tree",
            tree.contains(CLEAR_ACTION),
        )
    }

    // ========== Helpers ==========

    private fun render(viewModel: network.columba.app.viewmodel.ChatsViewModel) {
        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = viewModel,
                settingsViewModel = ChatsScreenTestFixtures.settingsViewModel(),
                debugViewModel = ChatsScreenTestFixtures.debugViewModel(),
            )
        }
        composeTestRule.waitForIdle()
    }

    /** The merged tree — what a screen reader actually walks. */
    private fun screenTree(): String =
        composeTestRule
            .onRoot()
            .snapshotTree()
            .normalized()

    /**
     * Folds the per-JVM identity hash `printToString` emits for live objects (the lazy list
     * publishes its scroll state and the scrollbar its shape this way) so a golden recorded in
     * one test JVM still matches in the next. Applied before both recording and comparing, so
     * the file and the comparison agree; anchoring on the closing quote leaves rendered text
     * that merely contains `@` alone. Local copy of a fold pending in `ComposeUiHarness`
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
        while (dir.parentFile != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics")
    }

    private companion object {
        /**
         * The whole chrome in one list: the screen title, both cards as the merged `Text` list
         * a screen reader announces (an unread card leads with its badge count, so a card that
         * loses its preview or whose badge swallows the label drifts here), the top bar's two
         * icon actions, and the segment row with exactly one segment selected.
         */
        val LIST_STRINGS =
            listOf(
                "Text = '[Chats]'",
                "Text = '[3, Alice, Are you there, Now]'",
                "Text = '[Bob, See you at the hub, Now]'",
                "ContentDescription = '[Sync messages]'",
                "ContentDescription = '[QR Code]'",
                "Text = '[Voice]'",
                "Selected = 'true'",
            )

        /** The context menu is reachable by long-press only, so it must be on every card. */
        val LONG_PRESS = Regex("OnLongClick")

        /** Each card exposes its own save/remove star as a labelled button. */
        val STAR_TOGGLE = Regex("ContentDescription = '\\[Remove from contacts\\]'")

        const val LOADING_NODE = "Text = '[Loading conversations...]'"

        const val EMPTY_NODE = "Text = '[No conversations yet]'"

        const val CLEAR_ACTION = "Text = '[Clear search]'"

        val IDENTITY_HASH = Regex("""([A-Z][A-Za-z0-9_$.]*)@([0-9a-fA-F]{1,8})(?=')""")
    }
}
