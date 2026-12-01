package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import network.columba.app.test.MessagingScreenHarnessFixtures
import network.columba.app.test.MessagingTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C of the UI extraction harness for [MessagingScreen] in short landscape
 * (`w800dp-h400dp`), the other condition the release checklist names
 * (`.scratch/ui-extraction-harness/plan-harness.md` §6.6).
 *
 * A landscape conversation window is 400dp tall before the IME, so the composer's row and the
 * newest bubble have almost nothing to share: the top bar's second line (link status) plus a
 * twelve-message thread is enough to push the composer's send control out of a window this short.
 * The extraction replaces this screen's `Scaffold`/`Column` arrangement wholesale, and no existing
 * test renders it in landscape, so nothing else would notice.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp", sdk = [34], application = Application::class)
class MessagingScreenLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun primaryActionsReachable_inShortLandscape() {
        val viewModel =
            MessagingScreenHarnessFixtures.messagingViewModel(
                messages = MessagingTestFixtures.createMultipleMessages(MESSAGE_COUNT),
            )
        composeTestRule.setContent {
            MessagingScreen(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
                viewModel = viewModel,
            )
        }
        composeTestRule.waitForIdle()

        for (label in PRIMARY_ACTION_LABELS) {
            assertWithinWindow(composeTestRule.onNodeWithContentDescription(label))
        }

        // Twelve bubbles do not fit in 400dp, so the newest one counts as reachable when the list
        // can bring it to a position inside the window - not merely into the tree.
        composeTestRule
            .onNode(messageListMatcher())
            .performScrollToIndex(MESSAGE_COUNT - 1)

        val newest = composeTestRule.onAllNodesWithText(LAST_BUBBLE_TEXT).onFirst()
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
        const val MESSAGE_COUNT = 12

        /** `createMultipleMessages` numbers its rows, and its even rows are the sent ones. */
        const val LAST_BUBBLE_TEXT = "Sent message 12"

        val PRIMARY_ACTION_LABELS = listOf("Send message", "Attach", "Voice call")

        val MIN_BUBBLE_HEIGHT = 24.dp
    }
}
