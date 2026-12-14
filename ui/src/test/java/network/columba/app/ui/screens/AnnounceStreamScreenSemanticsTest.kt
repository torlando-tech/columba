package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import network.columba.app.data.repository.Announce
import network.columba.app.test.AnnounceStreamTestFixtures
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
 * Layer A of the UI extraction harness for [AnnounceStreamScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility tree of the
 * Discovered Nodes tab as committed text, one golden per state the tab can be in,
 * including the surfaces that host their content in a window of their own
 * ([PeerContextMenu], [DeleteAnnounceDialog], [ClearAllAnnouncesDialog]).
 *
 * `AnnounceStreamScreenTest` and `AnnounceFilterChipsTest` assert individual nodes
 * ("the Sites chip is displayed", "Announce now is enabled"), never the tree those
 * assertions live in. What this tab contributes to a non-visual user comes from five
 * collaborators: `SearchableTopAppBar` (title, reachable-node subtitle, search / filter /
 * announce / overflow actions), `AnnounceFilterChips`, `PeerCard` (whose only spoken labels
 * are its texts plus one star — every other icon inside it passes
 * `contentDescription = null`), the long-press-only [PeerContextMenu], and the two
 * confirmation dialogs. A refactor that drops the subtitle count, collapses a card's
 * abbreviated hash into its title, or makes the context menu offer "Start Chat" for a peer
 * that cannot receive a chat leaves every existing assertion green.
 *
 * The goldens are the screen's mutually exclusive list branches (rows / empty /
 * no-search-results), both menu shapes (delivery peer vs unknown-aspect peer — the guarded
 * path), and both dialogs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AnnounceStreamScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun announceStreamScreen_twoPeersOneSaved_recordsTreeWithBothCards() {
        render(listOf(deliveryPeer(), plainRelay()), reachableCount = 2)

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "AnnounceStreamScreen-peers",
            state = "two loaded peers (Alice Site saved and lxmf.delivery, Relay Hub unsaved), filters expanded, no search",
            tree = tree,
        )

        for (expected in CHROME_STRINGS) {
            assertTrue("screen chrome missing from the accessibility tree: $expected\n$tree", tree.contains(expected))
        }
        assertEquals(
            "one star toggle per loaded card:\n$tree",
            2,
            STAR_TOGGLE.findAll(tree).count(),
        )
        assertTrue(
            "the saved row must announce itself as a removal, not as a save action:\n$tree",
            tree.contains(SAVED_STAR),
        )
        assertEquals(
            "each card is reachable by long-press only, so both must carry the gesture:\n$tree",
            2,
            LONG_PRESS.findAll(tree).count(),
        )
    }

    @Test
    fun announceStreamScreen_noPeers_recordsEmptyTree() {
        render(emptyList())

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "AnnounceStreamScreen-empty",
            state = "no announces loaded, no search query",
            tree = tree,
        )

        assertTrue("empty state title missing:\n$tree", tree.contains(EMPTY_TITLE))
        assertTrue("the screen must say it is still listening:\n$tree", tree.contains(LISTENING_TITLE))
        assertEquals(
            "an empty list must still expose the top-bar actions:\n$tree",
            1,
            ANNOUNCE_ACTION.findAll(tree).count(),
        )
    }

    @Test
    fun announceStreamScreen_searchWithoutMatches_recordsNoResultsTree() {
        render(emptyList(), searchQuery = "alice")

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "AnnounceStreamScreen-searchNoResults",
            state = "search query 'alice' with no matching announce",
            tree = tree,
        )

        assertTrue(
            "a filtered empty list must name the query that filtered it:\n$tree",
            tree.contains("No nodes match \"alice\""),
        )
        assertTrue(
            "the no-results state must offer a way out of the filter:\n$tree",
            tree.contains(CLEAR_ACTION),
        )
        assertTrue(
            "the unfiltered empty state must not stand in for a filtered one:\n$tree",
            !tree.contains(EMPTY_TITLE),
        )
    }

    @Test
    fun announceStreamScreen_deliveryPeerMenu_recordsEveryAction() {
        render(listOf(deliveryPeer()))

        openContextMenu(DELIVERY_PEER)

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "AnnounceStreamScreen-peerContextMenuDelivery",
            state = "long-pressed context menu on a saved lxmf.delivery peer (Alice Site)",
            tree = tree,
        )

        for (expected in DELIVERY_MENU_LABELS) {
            assertTrue("context menu action missing: $expected\n$tree", tree.contains(expected))
        }
        assertEquals(
            "exactly one Start Chat entry for a delivery peer:\n$tree",
            1,
            START_CHAT.findAll(tree).count(),
        )
    }

    @Test
    fun announceStreamScreen_unknownAspectPeerMenu_omitsChatAction() {
        render(listOf(otherAspectPeer()))

        openContextMenu(OTHER_ASPECT_PEER)

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "AnnounceStreamScreen-peerContextMenuOtherAspect",
            state = "long-pressed context menu on a peer with an unrecognized aspect",
            tree = tree,
        )

        assertTrue("the save entry must be there for an unsaved peer:\n$tree", tree.contains(SAVE_MENU_LABEL))
        assertTrue("View Details is the only way to that peer:\n$tree", tree.contains(VIEW_DETAILS_LABEL))
        assertTrue("Delete is offered for any row:\n$tree", tree.contains(DELETE_LABEL))
        assertEquals(
            "a peer with no lxmf.delivery aspect cannot receive a chat:\n$tree",
            -1,
            tree.indexOf(START_CHAT_LABEL),
        )
        assertTrue(
            "an unrecognized aspect must be badged Other, not as a node type:\n$tree",
            tree.contains(OTHER_BADGE),
        )
    }

    @Test
    fun announceStreamScreen_deleteConfirmation_recordsDialogTree() {
        render(listOf(deliveryPeer()))
        openContextMenu(DELIVERY_PEER)
        composeTestRule.onNodeWithText(DELETE_LABEL).performClick()

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "AnnounceStreamScreen-deleteDialog",
            state = "delete-announce confirmation for Alice Site, opened from the context menu",
            tree = tree,
        )

        assertTrue(
            "the dialog must name the peer it will remove:\n$tree",
            tree.contains("Remove $DELIVERY_PEER from the list?"),
        )
        for (expected in listOf(DELETE_LABEL, CANCEL_LABEL)) {
            assertTrue("the dialog must offer both answers ($expected):\n$tree", tree.contains(expected))
        }
    }

    @Test
    fun announceStreamScreen_clearAllConfirmation_recordsDialogTree() {
        render(listOf(deliveryPeer()))
        composeTestRule.onNodeWithContentDescription(OVERFLOW_LABEL).performClick()
        composeTestRule.onNodeWithText(CLEAR_ALL_MENU_LABEL).performClick()

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "AnnounceStreamScreen-clearAllDialog",
            state = "clear-all confirmation opened from the overflow menu",
            tree = tree,
        )

        assertTrue("the clear-all title must be spoken:\n$tree", tree.contains("Clear All Announces?"))
        assertTrue(
            "the dialog must say saved contacts survive the wipe:\n$tree",
            tree.contains("except those saved in My Contacts"),
        )
        assertTrue("the destructive action must be labelled:\n$tree", tree.contains(CLEAR_ALL_LABEL))
    }

    // ========== Helpers ==========

    private fun deliveryPeer(): Announce =
        AnnounceStreamTestFixtures.announce(
            destinationHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa1",
            peerName = DELIVERY_PEER,
            aspect = "lxmf.delivery",
            nodeType = "PEER",
            isFavorite = true,
        )

    private fun plainRelay(): Announce =
        AnnounceStreamTestFixtures.announce(
            destinationHash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb2",
            peerName = RELAY_PEER,
            nodeType = "PROPAGATION_NODE",
        )

    private fun otherAspectPeer(): Announce =
        AnnounceStreamTestFixtures.announce(
            destinationHash = "ccccccccccccccccccccccccccccccc3",
            peerName = OTHER_ASPECT_PEER,
            aspect = "custom.service",
            nodeType = "NODE",
        )

    private fun render(
        announces: List<Announce>,
        reachableCount: Int = announces.size,
        searchQuery: String = "",
    ) {
        val stub =
            AnnounceStreamTestFixtures.announceStreamStub(
                reachableCount = reachableCount,
                searchQuery = searchQuery,
                announces = announces,
            )
        composeTestRule.setContent {
            AnnounceStreamTestFixtures.AnnounceStreamScreenWithStub(stub)
        }
        composeTestRule.waitForIdle()
    }

    /** The merged tree of every window — what a screen reader actually walks. */
    private fun screenTree(): String = composeTestRule.snapshotAllWindows()

    /**
     * Long-press [peerName]'s card until its context menu is on screen.
     *
     * The wait is for the menu, not for a fixed delay: the menu content lives in a popup
     * window that Compose attaches asynchronously, and a zero-size first layout pass (see
     * the flakes registry) makes the first press land nowhere.
     */
    private fun openContextMenu(peerName: String) {
        val card = composeTestRule.onNode(hasText(peerName))
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            card.fetchSemanticsNode("card for $peerName").boundsInRoot.width > 0f
        }
        var attempts = 0
        while (!menuIsOpen() && attempts < MAX_MENU_ATTEMPTS) {
            card.performTouchInput { longClick() }
            composeTestRule.waitForIdle()
            attempts++
        }
        assertTrue("the context menu for $peerName never opened after $attempts presses", menuIsOpen())
    }

    private fun menuIsOpen(): Boolean =
        composeTestRule
            .onAllNodes(hasText(VIEW_DETAILS_LABEL))
            .fetchSemanticsNodes()
            .isNotEmpty()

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
        val cwd = File("").absoluteFile
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(cwd, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return it }
        var dir = cwd
        while (dir.parentFile != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        return File(dir, "ui/src/test/resources/semantics")
    }

    private companion object {
        const val DELIVERY_PEER = "Alice Site"
        const val RELAY_PEER = "Relay Hub"
        const val OTHER_ASPECT_PEER = "Weather Station"

        const val OVERFLOW_LABEL = "More options"
        const val CLEAR_ALL_MENU_LABEL = "Clear All Announces"
        const val CLEAR_ALL_LABEL = "Clear All"
        const val DELETE_LABEL = "Delete"
        const val CANCEL_LABEL = "Cancel"
        const val VIEW_DETAILS_LABEL = "View Details"
        const val START_CHAT_LABEL = "Start Chat"
        const val SAVE_MENU_LABEL = "Save Peer"

        /** The badge slot of the merged card text list: name, hash, time, badge, hops. */
        const val OTHER_BADGE = ", Other, 1 hop]'"

        const val EMPTY_TITLE = "No nodes discovered yet"

        const val LISTENING_TITLE = "Listening for announces..."

        const val CLEAR_ACTION = "Clear search"

        /** The announce action is the tab's own write; exactly one exists per state. */
        val ANNOUNCE_ACTION = Regex("ContentDescription = '\\[Announce now\\]'")

        val START_CHAT = Regex(START_CHAT_LABEL)

        /**
         * The surround of the list branch: the screen title, the reachable-node subtitle
         * (the only place that number appears), the announce action, and both cards with
         * their abbreviated hashes.
         */
        val CHROME_STRINGS =
            listOf(
                "Discovered Nodes",
                "2 nodes in range (active paths)",
                "ContentDescription = '[Announce now]'",
                "ContentDescription = '[More options]'",
                DELIVERY_PEER,
                RELAY_PEER,
            )

        /** Menu entries an lxmf.delivery peer gets; the aspect guard only moves Start Chat. */
        val DELIVERY_MENU_LABELS =
            listOf(
                "Remove from Saved",
                START_CHAT_LABEL,
                VIEW_DETAILS_LABEL,
                DELETE_LABEL,
            )

        /** The star is the only labelled icon on a card; one per row is the contract. */
        val STAR_TOGGLE = Regex("ContentDescription = '\\[(Save to contacts|Remove from contacts)\\]'")

        const val SAVED_STAR = "ContentDescription = '[Remove from contacts]'"

        val LONG_PRESS = Regex("OnLongClick")

        const val MAX_MENU_ATTEMPTS = 3
    }
}
