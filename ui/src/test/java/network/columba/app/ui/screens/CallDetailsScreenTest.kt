package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import network.columba.app.test.CallDetailsTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.model.CodecProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B of the UI extraction harness for [CallDetailsScreen] (`.scratch/ui-extraction-harness/plan-harness.md`
 * §1): the screen wrapper's own contract — state in -> UI out. The content's branch switch and
 * action routing are pinned by [CallDetailsContentTest], the dialogs' accessibility trees by
 * [CallDetailsScreenSemanticsTest]. What is left for the screen itself: turning the hosted
 * confirmations' buttons into the ViewModel callbacks, surfacing a call-again failure and
 * consuming it exactly once, and routing View-peer through the current-destination resolver.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CallDetailsScreenTest {
    private val activityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(activityRule).around(composeRule)

    @Test
    fun `delete confirmation confirm button routes to onDelete`() {
        var deleted = false
        composeRule.setContent {
            CallDetailsScreen(
                state = CallDetailsTestFixtures.state(),
                callAgainFailureName = null,
                onBack = {},
                onCallAgain = { _, _, _ -> },
                onViewPeer = {},
                onToggleBlocked = {},
                onDelete = { deleted = true },
                onConsumeCallAgainFailure = {},
                onResolveCurrentPeerDestination = {},
                onGetRecommendedCodecProfile = { CodecProfile.DEFAULT },
            )
        }

        composeRule.onNodeWithContentDescription("Delete call record").performClick()
        composeRule.onNodeWithText("Delete call record?").assertIsDisplayed()
        composeRule.onNodeWithText("Delete").performClick()

        assertTrue("confirming the delete dialog must reach onDelete", deleted)
    }

    @Test
    fun `cancel discards the blackhole choice without toggling`() {
        var toggles = 0
        composeRule.setContent {
            CallDetailsScreen(
                state = CallDetailsTestFixtures.state(),
                callAgainFailureName = null,
                onBack = {},
                onCallAgain = { _, _, _ -> },
                onViewPeer = {},
                onToggleBlocked = { toggles++ },
                onDelete = {},
                onConsumeCallAgainFailure = {},
                onResolveCurrentPeerDestination = {},
                onGetRecommendedCodecProfile = { CodecProfile.DEFAULT },
            )
        }

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Block peer"))
        composeRule.onNodeWithText("Block peer").performClick()
        composeRule.onNodeWithText("Also blackhole this identity").performClick()
        composeRule.onNodeWithText("Cancel").performClick()

        assertEquals("cancelling the block dialog must not toggle the block state", 0, toggles)
        composeRule.onNodeWithText("Also blackhole this identity").assertDoesNotExist()
    }

    @Test
    fun `call again failure is surfaced and consumed exactly once`() {
        var consumed = 0
        composeRule.setContent {
            CallDetailsScreen(
                state = CallDetailsTestFixtures.state(),
                callAgainFailureName = "SERVICE_FAILURE",
                onBack = {},
                onCallAgain = { _, _, _ -> },
                onViewPeer = {},
                onToggleBlocked = {},
                onDelete = {},
                onConsumeCallAgainFailure = { consumed++ },
                onResolveCurrentPeerDestination = {},
                onGetRecommendedCodecProfile = { CodecProfile.DEFAULT },
            )
        }

        composeRule.onNodeWithText("Couldn’t start call").assertIsDisplayed()
        composeRule.waitForIdle()

        assertEquals("the failure must be consumed exactly once", 1, consumed)
    }

    @Test
    fun `view peer routes through the current-destination resolver`() {
        var viewed: String? = null
        var resolverInvocations = 0
        var resolved: ((String) -> Unit)? = null
        composeRule.setContent {
            CallDetailsScreen(
                state = CallDetailsTestFixtures.state(),
                callAgainFailureName = null,
                onBack = {},
                onCallAgain = { _, _, _ -> },
                onViewPeer = { viewed = it },
                onToggleBlocked = {},
                onDelete = {},
                onConsumeCallAgainFailure = {},
                onResolveCurrentPeerDestination = { onResolved ->
                    resolverInvocations++
                    resolved = onResolved
                },
                onGetRecommendedCodecProfile = { CodecProfile.DEFAULT },
            )
        }

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("View peer details"))
        composeRule.onNodeWithText("View peer details").performClick()
        composeRule.waitForIdle()

        assertEquals("the click must ask the resolver for the current destination", 1, resolverInvocations)
        resolved?.invoke("dddddddddddddddddddddddddddddddd")
        assertEquals("the resolver's answer must reach onViewPeer", "dddddddddddddddddddddddddddddddd", viewed)
    }
}
