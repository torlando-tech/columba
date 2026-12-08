package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import network.columba.app.test.ChatsScreenTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TestFactories
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C of the UI extraction harness for [ChatsScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): reachability in a short landscape
 * window.
 *
 * A phone turned sideways gives this screen ~320dp of height for a top bar, a Text|Voice
 * segment row, an optional filter chip and then the conversation list. The list is the only
 * scrollable thing in that stack, so any change that adds a row above it (a banner, a taller
 * app bar) or removes its bottom clearance strands content with no way to reach it. The
 * device shape is pinned with `@Config(qualifiers)` because a JUnit rule cannot resize the
 * activity's window (see `ComposeUiHarness`'s note on [withWindowHeightDp]); the frame the
 * assertions measure against is the same size, established by the helper.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w640dp-h320dp", application = Application::class)
class ChatsScreenLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun chatsScreen_shortLandscape_topBarActionsStayWithinWindow() {
        renderInShortWindow()

        for (action in PRIMARY_TOP_BAR_ACTIONS) {
            assertWithinWindow(
                composeTestRule.onNodeWithContentDescription(action),
            )
        }
    }

    @Test
    fun chatsScreen_shortLandscape_lastConversationScrollsIntoWindow() {
        renderInShortWindow()

        // Same contract as font scale, and the same reason the request goes to the list by
        // index: only composed rows exist. The last conversation must be reachable and must
        // land inside the 320dp a sideways phone actually has.
        composeTestRule
            .onNode(hasScrollAction())
            .performScrollToIndex(LAST_INDEX - 1)

        composeTestRule.onNodeWithText(LAST_PEER).assertIsDisplayed()
        assertWithinWindow(composeTestRule.onNodeWithText(LAST_PEER))
    }

    private fun renderInShortWindow() {
        val now = System.currentTimeMillis()
        val viewModel =
            ChatsScreenTestFixtures.chatsViewModel(
                conversations =
                    (1..LAST_INDEX).map { index ->
                        TestFactories.createConversation(
                            peerHash = "peer_$index",
                            peerName = if (index == LAST_INDEX) LAST_PEER else "Peer $index",
                            lastMessage = "Message $index",
                            lastMessageTimestamp = now,
                        )
                    },
            )
        composeTestRule.setContent {
            withWindowHeightDp(WINDOW_HEIGHT_DP) {
                ChatsScreen(
                    onChatClick = { _, _ -> },
                    onViewPeerDetails = {},
                    viewModel = viewModel,
                    settingsViewModel = ChatsScreenTestFixtures.settingsViewModel(),
                    debugViewModel = ChatsScreenTestFixtures.debugViewModel(),
                )
            }
        }
        composeTestRule.waitForIdle()
    }

    private companion object {
        const val WINDOW_HEIGHT_DP = 320

        const val LAST_INDEX = 6

        const val LAST_PEER = "Peer 6"

        val PRIMARY_TOP_BAR_ACTIONS = listOf("QR Code", "Sync messages")
    }
}
