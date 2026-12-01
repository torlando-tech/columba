package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import network.columba.app.test.MessagingScreenHarnessFixtures
import network.columba.app.test.MessagingTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C of the UI extraction harness for [MessagingScreen]: the composer's actions and the
 * newest message must stay reachable and non-zero-height at font scale 2
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, §6.6).
 *
 * This is the one screen in the app where a control can genuinely leave the viewport: a full
 * conversation, a top bar that grows with the peer's link status line, and a composer whose
 * voice panel, reply bar and attachment preview each add a band. Nothing in `MessagingScreenTest`
 * renders the screen under an enlarged font, so padding or arrangement changes that strand the
 * send button - the app's whole purpose on this screen - are invisible to the suite. Font scale 2
 * is the condition the manual release checklist names; here it is a build-failing assertion.
 *
 * The last bubble, not the first: a bottom-anchored conversation survives the `LazyColumn`
 * extraction while an unreachable newest message does not.
 *
 * `WithFontScale(2f)` reproduces the framework's non-linear font-scale curve, i.e. the ~1.7x a
 * real device applies at `fontScale = 2` (see `ComposeUiHarness`'s note on [WithFontScale]).
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MessagingScreenFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun primaryActionsReachable_atFontScale2() {
        renderLongConversation()

        // The composer's controls are the last row of the Scaffold: with twelve messages and
        // 1.7x type in an 800dp-tall window, a layout regression that pushes them out fails here.
        for (label in PRIMARY_ACTION_LABELS) {
            assertWithinWindow(composeTestRule.onNodeWithContentDescription(label))
        }
        scrollToLastBubble()
    }

    // ========== Helpers ==========

    private fun renderLongConversation() {
        val viewModel =
            MessagingScreenHarnessFixtures.messagingViewModel(
                messages = MessagingTestFixtures.createMultipleMessages(MESSAGE_COUNT),
            )
        composeTestRule.setContent {
            WithFontScale(FONT_SCALE) {
                MessagingScreen(
                    destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                    peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                    onBackClick = {},
                    viewModel = viewModel,
                )
            }
        }
        composeTestRule.waitForIdle()
    }

    /**
     * The newest row, brought to the viewport by index: twelve bubbles at 1.7x type do not fit in
     * 800dp, so "reachable" has to mean the list can scroll it into view - and once scrolled it
     * must land inside the window a thumb can actually hit, not merely into the tree.
     */
    private fun scrollToLastBubble() {
        composeTestRule
            .onNode(messageListMatcher())
            .performScrollToIndex(MESSAGE_COUNT - 1)

        val newest = composeTestRule.onAllNodesWithText(LAST_BUBBLE_TEXT).onFirst()
        newest.assertIsDisplayed()
        assertWithinWindow(newest)
        newest.assertHeightIsAtLeast(MIN_BUBBLE_HEIGHT)
    }

    /**
     * The conversation list, addressed as the window's one collection: the composer's
     * `BasicTextField` is scrollable as well, so `hasScrollAction()` matches two nodes here.
     */
    private fun messageListMatcher(): SemanticsMatcher =
        SemanticsMatcher.keyIsDefined(SemanticsProperties.CollectionInfo)

    private companion object {
        const val FONT_SCALE = 2f

        /** Enough messages that the conversation overflows a large-font window. */
        const val MESSAGE_COUNT = 12

        /** `createMultipleMessages` numbers its rows, and its even rows are the sent ones. */
        const val LAST_BUBBLE_TEXT = "Sent message 12"

        /** The controls needed to reply or to call. */
        val PRIMARY_ACTION_LABELS = listOf("Send message", "Attach", "Voice call")

        val MIN_BUBBLE_HEIGHT = 24.dp
    }
}
