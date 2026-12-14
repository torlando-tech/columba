package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.data.repository.Announce
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TestFactories
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [PeerContextMenu], mounted alone rather than through a
 * long-pressed announce card in `AnnounceStreamScreen` (issue 161, `plan-harness.md` §1).
 *
 * Unlike a plain `DropdownMenu`, every item here owns its dismissal: the action runs and then the
 * menu closes. The pair and its order are pinned — a host that flips the favorite flag inside
 * `onDismiss` (or a menu that dismisses before the action lands) changes what the re-rendered list
 * shows, so `action, dismiss` is a contract, not noise.
 *
 * Two state inputs are pinned on their own axis: `announce.isFavorite` decides only the first
 * item's label (Save Peer ↔ Remove from Saved), and `announce.aspect` decides only whether `Start
 * Chat` exists — an audio-call peer has no chat to start, but must keep details and delete.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PeerContextMenuTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val calls = mutableListOf<String>()

    @Test
    fun closedMenu_offersNoItemAtAll() {
        mount(expanded = false, announce = peer(aspect = "lxmf.delivery"))

        listOf(saveLabel, chatLabel, detailsLabel, deleteLabel).forEach { label ->
            composeRule.onNodeWithText(label).assertDoesNotExist()
        }
        assertEquals("a collapsed menu was never open, so nothing should have been routed", emptyList<String>(), calls)
    }

    @Test
    fun deliveryPeerMenu_listsSaveThenChatThenDetailsThenDelete() {
        mount(expanded = true, announce = peer(aspect = "lxmf.delivery"))

        val labels = listOf(saveLabel, chatLabel, detailsLabel, deleteLabel)
        labels.forEach { label -> composeRule.onNodeWithText(label).assertIsDisplayed() }

        val tops = labels.map { label -> composeRule.onNodeWithText(label).fetchSemanticsNode().boundsInRoot.top }
        for (i in 1 until tops.size) {
            assertTrue(
                "${labels[i]} is at y=${tops[i]}, above ${labels[i - 1]} at y=${tops[i - 1]}: the menu items were " +
                    "reordered",
                tops[i] > tops[i - 1],
            )
        }
    }

    @Test
    fun savedPeer_offersRemoveFromSavedInsteadOfSavePeer() {
        mount(expanded = true, announce = peer(aspect = "lxmf.delivery", isFavorite = true))

        composeRule.onNodeWithText(unsaveLabel).assertIsDisplayed()
        composeRule.onNodeWithText(saveLabel).assertDoesNotExist()
        // The favorite flag gates only that label.
        composeRule.onNodeWithText(chatLabel).assertIsDisplayed()
    }

    @Test
    fun audioCallPeer_omitsStartChatAndKeepsTheOtherActions() {
        mount(expanded = true, announce = peer(aspect = "lxst.telephony"))

        composeRule.onNodeWithText(chatLabel).assertDoesNotExist()
        listOf(saveLabel, detailsLabel, deleteLabel).forEach { label -> composeRule.onNodeWithText(label).assertIsDisplayed() }
    }

    @Test
    fun eachItem_runsItsOwnActionThenDismissesTheMenu() {
        mount(expanded = true, announce = peer(aspect = "lxmf.delivery"))

        listOf(saveLabel, chatLabel, detailsLabel, deleteLabel).forEach { label -> composeRule.onNodeWithText(label).performClick() }
        composeRule.waitForIdle()

        assertEquals(
            "every item must run its own action once and then close the menu, in that order",
            listOf("favorite", "dismiss", "chat", "dismiss", "details", "dismiss", "delete", "dismiss"),
            calls,
        )
    }

    private fun peer(
        aspect: String?,
        isFavorite: Boolean = false,
    ): Announce = TestFactories.createAnnounce(peerName = "Relay Milo", isFavorite = isFavorite).copy(aspect = aspect)

    private fun mount(
        expanded: Boolean,
        announce: Announce,
    ) {
        composeRule.setContent {
            MaterialTheme {
                PeerContextMenu(
                    expanded = expanded,
                    onDismiss = { calls += "dismiss" },
                    announce = announce,
                    onToggleFavorite = { calls += "favorite" },
                    onStartChat = { calls += "chat" },
                    onViewDetails = { calls += "details" },
                    onDeleteAnnounce = { calls += "delete" },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private val saveLabel get() = resText(R.string.announce_menu_save)
    private val unsaveLabel get() = resText(R.string.announce_menu_unsave)
    private val chatLabel get() = resText(R.string.announce_start_chat)
    private val detailsLabel get() = resText(R.string.announce_view_details)
    private val deleteLabel get() = resText(R.string.delete)
}
