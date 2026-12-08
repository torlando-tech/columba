package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
 * Layer C of the UI extraction harness for [MessagingScreen]: the composer's actions and the far
 * end of a long conversation must stay reachable and non-zero-height at font scale 2
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, §6.6).
 *
 * This is the one screen in the app where a control can genuinely leave the viewport: a full
 * conversation, a top bar that grows with the peer's link status line, and a composer whose
 * voice panel, reply bar and attachment preview each add a band. Nothing in `MessagingScreenTest`
 * renders the screen under an enlarged font, so padding or arrangement changes that strand the
 * send button - the app's whole purpose on this screen - are invisible to the suite. Font scale 2
 * is the condition the manual release checklist names; here it is a build-failing assertion.
 *
 * The conversation is fed newest-first, as the view model delivers it, and the list is
 * `reverseLayout`, so index 0 - the newest - sits at the bottom beside the composer. The test
 * therefore checks the *other* end: a long history must still scroll back to its oldest loaded
 * row, which is the position no shorter list exercises.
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
        // Height matters as much as position: a zero-height control is inside the window and
        // untappable.
        for (label in PRIMARY_ACTION_LABELS) {
            val action = composeTestRule.onNodeWithContentDescription(label)
            assertWithinWindow(action)
            action.assertHeightIsAtLeast(MIN_ACTION_HEIGHT)
        }
        scrollToFarEndOfHistory()
    }

    // ========== Helpers ==========

    private fun renderLongConversation() {
        val viewModel =
            MessagingScreenHarnessFixtures.messagingViewModel(
                // Newest first, the order the view model pages them in
                messages = MessagingTestFixtures.createMultipleMessages(MESSAGE_COUNT).reversed(),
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
     * The conversation is `reverseLayout` and fed newest-first, so index 0 (the newest) is already
     * on screen next to the composer. The row that costs something to reach is the last one - the
     * oldest of the page - so that is where this scrolls, and once there the row must land inside
     * the window a thumb can hit, not merely into the tree.
     */
    private fun scrollToFarEndOfHistory() {
        composeTestRule
            .onNode(messageListMatcher())
            .performScrollToIndex(MESSAGE_COUNT - 1)

        val farthest = composeTestRule.onAllNodesWithText(FARTHEST_ROW_TEXT).onFirst()
        farthest.assertIsDisplayed()
        assertWithinWindow(farthest)
        farthest.assertHeightIsAtLeast(MIN_ROW_HEIGHT)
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

        /** `createMultipleMessages(12).reversed()` ends on its oldest row. */
        const val FARTHEST_ROW_TEXT = "Received message 1"

        /** The controls needed to reply or to call. */
        val PRIMARY_ACTION_LABELS = listOf("Send message", "Attach", "Voice call")

        val MIN_ACTION_HEIGHT = 24.dp

        val MIN_ROW_HEIGHT = 24.dp
    }
}
