package network.columba.app.ui.screens

import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.data.db.entity.BlockedPeerEntity
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.viewmodel.BlockedUsersViewModel
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [BlockedUsersScreen] (issue 069).
 *
 * The screen has one pinned action and one list: the top bar's back action, and an Unblock
 * action inside every blocked-peer card. Reachability contract — the back action and the
 * first card's Unblock must sit inside the harness window without scrolling, and the last
 * card must be reachable at all and must land inside that window once scrolled to. A row is
 * only composed while visible, so the scroll request goes to the list by index; asking the
 * row itself would pass vacuously when it is not there.
 *
 * The runners live in `BlockedUsersScreenFontScaleTest` /
 * `BlockedUsersScreenLandscapeTest` — one class per file so CI's filename-based
 * test-shard discovery selects them.
 */
abstract class BlockedUsersScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    protected fun pinnedPeersViewModel(): BlockedUsersViewModel {
        val viewModel = mockk<BlockedUsersViewModel>()
        every { viewModel.blockedPeers } returns MutableStateFlow(peers)
        return viewModel
    }

    protected fun assertActionsReachable() {
        assertWithinWindow(composeRule.onNodeWithContentDescription("Back"))
        assertWithinWindow(composeRule.onAllNodesWithText("Unblock")[0])

        composeRule.onNode(hasScrollAction()).performScrollToIndex(PEER_COUNT - 1)

        composeRule.onNodeWithText(LAST_PEER).assertExists()
        assertWithinWindow(composeRule.onNodeWithText(LAST_PEER))
        // nothing composes after the last card, so the deepest Unblock is its own
        assertWithinWindow(composeRule.onAllNodesWithText("Unblock").onLast())
    }

    companion object {
        /** Enough cards that the list genuinely overflows a large-font or landscape window. */
        const val PEER_COUNT = 4

        const val LAST_PEER = "Peer 4"

        val peers: List<BlockedPeerEntity> =
            (1..PEER_COUNT).map { index ->
                BlockedPeerEntity(
                    peerHash = "peerhash$index" + "0".repeat(30),
                    identityHash = "local-identity",
                    peerIdentityHash = "identity-$index",
                    displayName = "Peer $index",
                    blockedTimestamp = 1764601200000L,
                    isBlackholeEnabled = index % 2 == 0,
                )
            }
    }
}
