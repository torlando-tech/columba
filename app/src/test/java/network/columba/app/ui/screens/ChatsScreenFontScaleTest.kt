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
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C of the UI extraction harness for [ChatsScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): reachability at font scale 2.
 *
 * The tab's primary actions live at both ends of the window - the top bar's search/sync/QR
 * buttons and the conversation the user has to scroll to - and every one of them is sized in
 * `sp`-derived type. On a large-font display the top bar grows, which pushes the list down;
 * nothing in `ChatsScreenTest` renders the screen under an enlarged font, so a padding or
 * arrangement change that strands the sync button off-screen, or makes the last conversation
 * unreachable, is invisible to the suite. Font scale 2 is the condition the manual release
 * checklist names; here it is a build-failing assertion.
 *
 * `WithFontScale(2f)` reproduces the framework's non-linear font-scale curve, i.e. the ~1.7x
 * a real device applies at `fontScale = 2` (see `ComposeUiHarness`'s note on [WithFontScale]).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ChatsScreenFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun chatsScreen_fontScale2_topBarActionsStayWithinWindow() {
        renderAtLargeFont()

        for (action in PRIMARY_TOP_BAR_ACTIONS) {
            assertWithinWindow(
                composeTestRule.onNodeWithContentDescription(action),
            )
        }
    }

    @Test
    fun chatsScreen_fontScale2_lastConversationScrollsIntoWindow() {
        renderAtLargeFont()

        // A lazy list composes only its visible rows, so the request goes to the list by
        // index: the last conversation must be reachable at all, and must land inside the
        // window a thumb can actually hit at this font scale - not merely into the tree.
        composeTestRule
            .onNode(hasScrollAction())
            .performScrollToIndex(LAST_INDEX - 1)

        composeTestRule.onNodeWithText(LAST_PEER).assertIsDisplayed()
        assertWithinWindow(composeTestRule.onNodeWithText(LAST_PEER))
    }

    private fun renderAtLargeFont() {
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
            WithFontScale(FONT_SCALE) {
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
        const val FONT_SCALE = 2f

        /** Enough cards that the list genuinely overflows a large-font window. */
        const val LAST_INDEX = 6

        const val LAST_PEER = "Peer 6"

        /** Every icon action the text segment offers in the top bar. */
        val PRIMARY_TOP_BAR_ACTIONS = listOf("QR Code", "Sync messages")
    }
}
