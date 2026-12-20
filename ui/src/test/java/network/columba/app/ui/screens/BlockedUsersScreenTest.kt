package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.data.db.entity.BlockedPeerEntity
import network.columba.app.test.BlockedUsersScreenFixture
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/**
 * Layer B for [BlockedUsersScreen] (issue 069): the interaction contract, which for this
 * screen is a confirm-then-persist flow, so both halves of it are pinned — every action
 * is recorded with the right argument, and the guarded path (open the dialog, cancel it)
 * persists nothing.
 *
 * Covered: the back action; one card per blocked peer with its display name or truncated
 * hash prefix and the formatted blocked-on date; the blackhole switch reflecting the
 * persisted flag and persisting its inverse per peer; the unblock action opening a
 * dialog naming that peer without persisting; cancel leaving the peer blocked with no
 * toast; confirm persisting exactly that peer, closing the dialog and toasting it.
 *
 * The fixture is the seam: the screen's row actions and dialog confirm record into its
 * call lists instead of being stubbed on a mock, so there are no relaxed mocks. The row
 * actions and the dialog's confirm share the label "Unblock", and the dialog lives in its
 * own compose window, so [clickDialogConfirm] selects it by window rather than by text.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BlockedUsersScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun backAction_click_firesOnBackClickOnce() {
        var backClicks = 0
        val fixture = render(onBackClick = { backClicks++ })

        composeRule.onNodeWithContentDescription(resText(R.string.back)).performClick()
        fixture.churn(composeRule) // forced recomposition between interactions (recompositional transparency)

        assertEquals(1, backClicks)
    }

    @Test
    fun twoBlockedPeers_rendersOneCardPerPeerWithPersistedFields() {
        render()

        composeRule.onNodeWithText(NAMED_PEER.displayName!!).assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.blocked_users_blocked_on, "Dec 1, 2025"))
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.blocked_users_blocked_on, "Jul 1, 2025"))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule
            .onAllNodesWithText(resText(R.string.blocked_users_unblock))
            .assertCountEquals(2)
        composeRule
            .onAllNodesWithText(resText(R.string.blocked_users_blackhole))
            .assertCountEquals(2)
    }

    @Test
    fun unnamedPeer_cardLabelsItByTruncatedHash() {
        render()

        composeRule.onNodeWithText("deadbeefcafebabe...").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(UNNAMED_PEER.peerHash).assertDoesNotExist()
    }

    @Test
    fun namedPeer_blackholeOn_switchShowsOn() {
        render()

        composeRule.onAllNodes(isToggleable())[0].assertIsOn()
    }

    @Test
    fun unnamedPeer_blackholeOff_switchShowsOff() {
        render()

        composeRule.onAllNodes(isToggleable())[1].performScrollTo().assertIsOff()
    }

    @Test
    fun blackholeSwitch_on_clicked_persistsDisabledForThatPeerOnly() {
        val fixture = render()

        composeRule.onAllNodes(isToggleable())[0].performClick()
        fixture.churn(composeRule) // forced recomposition between interactions (recompositional transparency)

        assertEquals(listOf(NAMED_PEER to false), fixture.toggleBlackholeCalls)
        // the screen never flips the flag itself: with the list pinned the switch keeps the
        // persisted value until the repository republishes it
        composeRule.onAllNodes(isToggleable())[0].assertIsOn()
    }

    @Test
    fun blackholeSwitch_off_clicked_persistsEnabledForThatPeerOnly() {
        val fixture = render()

        composeRule.onAllNodes(isToggleable())[1].performScrollTo().performClick()
        fixture.churn(composeRule) // forced recomposition between interactions (recompositional transparency)

        assertEquals(listOf(UNNAMED_PEER to true), fixture.toggleBlackholeCalls)
        // the same guard on the off state: no optimistic toggle either way
        composeRule.onAllNodes(isToggleable())[1].performScrollTo().assertIsOff()
    }

    @Test
    fun unblockAction_click_opensDialogNamingPeerWithoutPersisting() {
        val fixture = render()

        composeRule.onAllNodesWithText(resText(R.string.blocked_users_unblock))[0].performClick()
        fixture.churn(composeRule) // forced recomposition between interactions (recompositional transparency)

        composeRule.onNodeWithText("Unblock Alice Nomad?").assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.blocked_users_unblock_body))
            .assertIsDisplayed()
        assertTrue(fixture.unblockCalls.isEmpty())
    }

    @Test
    fun unblockAction_clickOnUnnamedPeer_dialogTitlesItByHashPrefix() {
        render()

        composeRule
            .onAllNodesWithText(resText(R.string.blocked_users_unblock))[1]
            .performScrollTo()
            .performClick()

        // the dialog title takes the 16-char prefix with no ellipsis, unlike the card label
        composeRule.onNodeWithText("Unblock deadbeefcafebabe?").assertIsDisplayed()
    }

    @Test
    fun unblockDialog_cancel_closesWithoutUnblockingOrToasting() {
        val fixture = render()
        openUnblockDialog(index = 0)
        fixture.churn(composeRule) // forced recomposition between interactions (recompositional transparency)

        composeRule.onNodeWithText(resText(R.string.cancel)).performClick()
        fixture.churn(composeRule) // forced recomposition between interactions (recompositional transparency)

        composeRule.onNodeWithText("Unblock Alice Nomad?").assertDoesNotExist()
        assertTrue(fixture.unblockCalls.isEmpty())
        assertNull(ShadowToast.getTextOfLatestToast())
        composeRule.onNodeWithText(NAMED_PEER.displayName!!).assertIsDisplayed()
    }

    @Test
    fun unblockDialog_confirm_unblocksThatPeerClosesDialogAndToasts() {
        val fixture = render()
        openUnblockDialog(index = 0)
        fixture.churn(composeRule) // forced recomposition between interactions (recompositional transparency)

        clickDialogConfirm()
        fixture.churn(composeRule) // forced recomposition between interactions (recompositional transparency)

        assertEquals(listOf(NAMED_PEER), fixture.unblockCalls)
        composeRule.onNodeWithText("Unblock Alice Nomad?").assertDoesNotExist()
        assertEquals("Unblocked Alice Nomad", ShadowToast.getTextOfLatestToast())
        // the row disappears because the repository's flow changes, not because the screen
        // removed it: with the list pinned here the card must survive the confirm
        composeRule.onNodeWithText(NAMED_PEER.displayName!!).assertIsDisplayed()
    }

    private fun openUnblockDialog(index: Int) {
        composeRule
            .onAllNodesWithText(resText(R.string.blocked_users_unblock))[index]
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
    }

    /**
     * The dialog's confirm button carries byte-identical semantics to every row's Unblock
     * action and lives in the dialog's own compose window, so no text matcher can single it
     * out. Locate it by window instead — the root that hosts the dialog title — then deliver a
     * real touch at its centre, so this stays the user's path: a confirm that stops accepting
     * taps fails the recorded-call assertion rather than passing on a stored callback.
     */
    private fun clickDialogConfirm() {
        val title = resText(R.string.blocked_users_unblock_title, NAMED_PEER.displayName!!)
        val dialogRoots = composeRule.onAllNodes(isRoot())
        val index =
            (0 until dialogRoots.fetchSemanticsNodes().size).first { i ->
                dialogRoots[i].fetchSemanticsNode().subtree().any { node -> node.hasText(title) }
            }
        val label = resText(R.string.blocked_users_unblock)
        val confirm =
            dialogRoots[index].fetchSemanticsNode().subtree().drop(1).first { node ->
                node.config.contains(SemanticsActions.OnClick) && node.hasText(label)
            }
        val center = confirm.boundsInRoot.center
        dialogRoots[index].performTouchInput {
            down(center)
            up()
        }
        composeRule.waitForIdle()
    }

    /** True when this node's `Text` semantics contain exactly [text]. */
    private fun SemanticsNode.hasText(text: String): Boolean =
        config.contains(SemanticsProperties.Text) &&
            config[SemanticsProperties.Text].any { value -> value.text == text }

    /** This node plus every merged-tree descendant, this node first. */
    private fun SemanticsNode.subtree(): List<SemanticsNode> {
        val nodes = mutableListOf(this)
        children.forEach { nodes += it.subtree() }
        return nodes
    }

    private fun render(onBackClick: () -> Unit = {}): BlockedUsersScreenFixture {
        val fixture = BlockedUsersScreenFixture(PEERS)
        composeRule.setContent {
            MaterialTheme {
                fixture.Render(onBackClick = onBackClick)
            }
        }
        composeRule.waitForIdle()
        return fixture
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    companion object {
        /** Mid-afternoon UTC timestamps, so `MMM d, yyyy` cannot flip a day across clock zones. */
        val NAMED_PEER =
            BlockedPeerEntity(
                peerHash = "0f1e2d3c4b5a697887695a4b3c2d1e0f0f1e2d3c",
                identityHash = "local-identity",
                peerIdentityHash = "alice-identity-hash",
                displayName = "Alice Nomad",
                blockedTimestamp = 1764601200000L,
                isBlackholeEnabled = true,
            )

        val UNNAMED_PEER =
            BlockedPeerEntity(
                peerHash = "deadbeefcafebabe0123456789abcdef",
                identityHash = "local-identity",
                peerIdentityHash = null,
                displayName = null,
                blockedTimestamp = 1751382000000L,
                isBlackholeEnabled = false,
            )

        val PEERS = listOf(NAMED_PEER, UNNAMED_PEER)
    }
}
