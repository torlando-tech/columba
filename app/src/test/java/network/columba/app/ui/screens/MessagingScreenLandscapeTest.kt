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
 * conversation have almost nothing to share: the top bar's second line (link status) plus a
 * twelve-message thread is enough to push the composer's send control out of a window this short.
 * The extraction replaces this screen's `Scaffold`/`Column` arrangement wholesale, and no existing
 * test renders it in landscape, so nothing else would notice.
 *
 * As in the font-scale class, the page is newest-first and the list `reverseLayout`, so the newest
 * row is already on screen; what is tested is the far end - the oldest loaded row of a long
 * history, the position a short list never reaches.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h400dp", sdk = [34], application = Application::class)
class MessagingScreenLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    // Left on the v1 rule deliberately: the v2 StandardTestDispatcher environment's idling/clock
    // strategy changes what is composed when the recorded semantics goldens are captured
    // ("Semantics drift"), and re-recording fixtures is out of scope for the migration. Keep v1
    // pending a dedicated v2 migration + golden re-record PR.
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun primaryActionsReachable_inShortLandscape() {
        val viewModel =
            MessagingScreenHarnessFixtures.messagingViewModel(
                // Newest first, the order the view model pages them in
                messages = MessagingTestFixtures.createMultipleMessages(MESSAGE_COUNT).reversed(),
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

        // Position and height both matter: a control squeezed to zero height is inside the window
        // and untappable.
        for (label in PRIMARY_ACTION_LABELS) {
            val action = composeTestRule.onNodeWithContentDescription(label)
            assertWithinWindow(action)
            action.assertHeightIsAtLeast(MIN_ACTION_HEIGHT)
        }

        // The oldest loaded row is the one that costs something to reach in a bottom-anchored
        // conversation; it must come to a position inside the window, not merely into the tree.
        composeTestRule
            .onNode(messageListMatcher())
            .performScrollToIndex(MESSAGE_COUNT - 1)

        val farthest = composeTestRule.onAllNodesWithText(FARTHEST_ROW_TEXT).onFirst()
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
        const val MESSAGE_COUNT = 12

        /** `createMultipleMessages(12).reversed()` ends on its oldest row. */
        const val FARTHEST_ROW_TEXT = "Received message 1"

        val PRIMARY_ACTION_LABELS = listOf("Send message", "Attach", "Voice call")

        val MIN_ACTION_HEIGHT = 24.dp

        val MIN_ROW_HEIGHT = 24.dp
    }
}
